package am.myfinance.data.repo

import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.RawNotificationEntity
import am.myfinance.data.db.TransactionEntity
import am.myfinance.domain.model.Direction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class QualityCounts(
    val uncategorized: Int, val possibleDuplicates: Int, val unmatchedRefunds: Int, val unresolvedReversals: Int,
    val failedParses: Int, val incomplete: Int, val openAiFindings: Int,
) {
    val total get() = uncategorized + possibleDuplicates + unmatchedRefunds + unresolvedReversals + failedParses + incomplete
}

data class TransferSuggestion(val outgoing: TransactionEntity, val incoming: TransactionEntity)

@Singleton
class DataQualityRepository @Inject constructor(private val db: AppDatabase, private val clock: Clock) {
    private val t get() = db.transactions()

    val counts: Flow<QualityCounts> = combine(
        combine(t.observeUncategorizedCount(), t.observePossibleDuplicateCount(), t.observeUnmatchedRefundCount(), t.observeUnresolvedReversalCount()) { a, b, c, d -> listOf(a, b, c, d) },
        db.notifications().observeFailedCount(), t.observeIncompleteCount(), db.ai().observeOpenCount(),
    ) { l, failed, incomplete, ai -> QualityCounts(l[0], l[1], l[2], l[3], failed, incomplete, ai) }

    val uncategorizedCount: Flow<Int> = t.observeUncategorizedCount()

    val failedNotifications: Flow<List<RawNotificationEntity>> = db.notifications().observeFailed()
    fun recentNotifications(limit: Int = 300): Flow<List<RawNotificationEntity>> = db.notifications().observeRecent(limit)

    /** Unlinked transfer pairs (opposite direction, same amount/currency, within 2 days) — suggestions only. */
    suspend fun potentialInternalTransfers(): List<TransferSuggestion> {
        val list = t.unlinkedTransfers(clock.now() - 120L * 86_400_000)
        val outs = list.filter { it.direction == Direction.DEBIT }
        val ins = list.filter { it.direction == Direction.CREDIT }
        return outs.mapNotNull { o ->
            ins.firstOrNull { i -> i.amountMinor == o.amountMinor && i.currency == o.currency && abs(i.occurredAt - o.occurredAt) <= 2 * 86_400_000L && i.cardId != o.cardId }
                ?.let { TransferSuggestion(o, it) }
        }.distinctBy { it.incoming.id }
    }

    /** Suspicious inconsistencies: refunds larger than their original, settled-before-occurred, merged rows with conflicting cards. */
    suspend fun inconsistencies(): List<Pair<TransactionEntity, String>> {
        val out = mutableListOf<Pair<TransactionEntity, String>>()
        for (tx in t.between(clock.now() - 400L * 86_400_000, clock.now() + 86_400_000)) {
            if (tx.refundOfId != null) {
                val o = t.get(tx.refundOfId)
                if (o != null && t.refundedSum(o.id) > o.amountMinor) out += tx to "Refunds exceed the original purchase"
            }
            if (tx.settledAt != null && tx.settledAt < tx.occurredAt - 86_400_000) out += tx to "Settled before the transaction time"
            if (tx.occurredAt > clock.now() + 86_400_000) out += tx to "Transaction date is in the future"
        }
        return out
    }

    suspend fun dismissFailed(id: Long) = db.notifications().dismiss(id)
    suspend fun dismissAllFailed() = db.notifications().dismissAllFailed()

    suspend fun pruneDiagnostics(retentionDays: Int) = db.notifications().pruneDiagnostics(clock.now() - retentionDays * 86_400_000L)
}
