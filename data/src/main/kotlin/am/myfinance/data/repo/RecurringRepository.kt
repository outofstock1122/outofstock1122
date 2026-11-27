package am.myfinance.data.repo

import am.myfinance.analytics.Occurrence
import am.myfinance.analytics.RecurringDetector
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.RecurringPaymentEntity
import am.myfinance.data.db.RecurringStatus
import am.myfinance.domain.model.AccountingKind
import am.myfinance.domain.model.ChangeActor
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Recurring payments are detected (suggested) from history or marked manually. Predictions are estimates only:
 * no transaction is ever created from a prediction.
 */
@Singleton
class RecurringRepository @Inject constructor(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val writer: TransactionWriter,
    private val clock: Clock,
) {
    val visible: Flow<List<RecurringPaymentEntity>> = db.recurring().observeVisible()

    /** Scans the last 15 months; updates suggestions without touching DISMISSED ones. */
    suspend fun detect(): Int {
        val zone = settings.current().regional.zoneId
        val rows = db.transactions().between(clock.now() - 460L * 86_400_000, clock.now())
            .filter { it.accountingKind == AccountingKind.EXPENSE && it.merchantKey.isNotEmpty() }
        var found = 0
        for ((key, txs) in rows.groupBy { it.merchantKey to it.currency }) {
            val occ = txs.map { Occurrence(it.id, Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate(), it.amountMinor) }
            val cand = RecurringDetector.detect(key.first, occ) ?: continue
            val existing = db.recurring().find(key.first, key.second)
            if (existing?.status == RecurringStatus.DISMISSED) continue
            val name = txs.maxBy { it.occurredAt }.let { t -> t.merchantId?.let { db.merchants().get(it) }?.let { it.displayName ?: it.originalName } ?: t.merchantRaw ?: key.first }
            val id = db.recurring().upsert(
                RecurringPaymentEntity(
                    existing?.id ?: 0, key.first, name, cand.cadence.name, cand.expectedAmountMinor, key.second, cand.amountVaries,
                    cand.nextExpectedDate.toEpochDay(), cand.occurrences.last().date.toEpochDay(), cand.occurrences.size, cand.confidence,
                    existing?.status ?: RecurringStatus.SUGGESTED, txs.last().categoryId, clock.now(),
                ),
            ).let { if (it == -1L) existing!!.id else it }
            db.withTransaction {
                for (t in txs) if (t.recurringId == null && cand.occurrences.any { it.transactionId == t.id }) {
                    db.transactions().update(t.copy(recurringId = id))
                }
            }
            found++
        }
        return found
    }

    suspend fun setStatus(id: Long, status: RecurringStatus) {
        db.recurring().get(id)?.let { db.recurring().update(it.copy(status = status, updatedAt = clock.now())) }
    }

    /** Manually marks a transaction (and its merchant) as recurring. */
    suspend fun markRecurring(transactionId: Long, cadence: String = "MONTHLY") = db.withTransaction {
        val t = db.transactions().get(transactionId) ?: return@withTransaction
        val key = t.merchantKey.ifEmpty { "tx-$transactionId" }
        val existing = db.recurring().find(key, t.currency)
        val next = Instant.ofEpochMilli(t.occurredAt).atZone(settings.current().regional.zoneId).toLocalDate().plusMonths(1)
        val id = existing?.id ?: db.recurring().upsert(
            RecurringPaymentEntity(0, key, t.merchantRaw ?: "Recurring payment", cadence, t.amountMinor, t.currency, false, next.toEpochDay(), null, 1, 100, RecurringStatus.CONFIRMED, t.categoryId, clock.now()),
        )
        existing?.let { db.recurring().update(it.copy(status = RecurringStatus.CONFIRMED, updatedAt = clock.now())) }
        writer.update(t, t.copy(recurringId = id), "MARKED_RECURRING", ChangeActor.MANUAL, null)
    }

    suspend fun history(r: RecurringPaymentEntity) = db.transactions().byMerchantKey(r.merchantKey).filter { it.currency == r.currency }
}
