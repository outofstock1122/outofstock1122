package am.myfinance.data.repo

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.text.MerchantNormalizer
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.MerchantEntity
import am.myfinance.data.db.TransactionAuditLogEntity
import am.myfinance.data.db.TransactionEntity
import am.myfinance.domain.accounting.AccountingRules
import am.myfinance.domain.model.ChangeActor
import java.math.BigDecimal
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The only code path that writes transactions. On every write it:
 *  - links/creates the merchant record and normalized key,
 *  - converts to the primary currency ONLY with a user-configured rate (else primaryAmountMinor = null),
 *  - recomputes the accounting classification,
 *  - records a field-level audit log entry.
 * Callers wrap multi-step operations in `db.withTransaction` for crash consistency.
 */
@Singleton
class TransactionWriter @Inject constructor(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    suspend fun prepare(e: TransactionEntity): TransactionEntity {
        val prefs = settings.current()
        val key = MerchantNormalizer.normalize(e.merchantRaw)
        var merchantId = e.merchantId
        if (merchantId == null && key.isNotEmpty() && !e.merchantRaw.isNullOrBlank()) {
            val existing = db.merchants().byKey(key)
            merchantId = existing?.id ?: db.merchants().insert(MerchantEntity(0, e.merchantRaw.trim(), key, null, null, null, clock.now()))
                .takeIf { it > 0 } ?: db.merchants().byKey(key)?.id
        }
        val primary = prefs.regional.primaryCurrency
        val (primaryMinor, rate) = convert(e.amountMinor, e.currency, primary, e.occurredAt, prefs.regional.zoneId)
        val withConv = e.copy(merchantKey = key, merchantId = merchantId, primaryAmountMinor = primaryMinor, conversionRate = rate)
        val kind = AccountingRules.classify(withConv.toDomain(), prefs.accounting)
        return withConv.copy(accountingKind = kind)
    }

    private suspend fun convert(amountMinor: Long, currency: String, primary: CurrencyCode, at: Long, zone: java.time.ZoneId): Pair<Long?, String?> {
        if (currency == primary.code) return amountMinor to null
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toEpochDay()
        val rate = db.rates().rateFor(currency, day) ?: return null to null
        val money = Money(amountMinor, CurrencyCode.of(currency)).convert(BigDecimal(rate.rateToPrimary), primary)
        return money.minor to rate.rateToPrimary
    }

    suspend fun insert(e: TransactionEntity, actor: ChangeActor, reason: String?): Long {
        val prepared = prepare(e.copy(createdAt = e.createdAt.takeIf { it > 0 } ?: clock.now(), updatedAt = clock.now()))
        val id = db.transactions().insert(prepared)
        log(id, "CREATED", null, null, describe(prepared), actor, reason)
        return id
    }

    suspend fun update(old: TransactionEntity, new: TransactionEntity, changeType: String, actor: ChangeActor, reason: String?): TransactionEntity {
        val prepared = prepare(new.copy(updatedAt = clock.now()))
        if (prepared == old.copy(updatedAt = prepared.updatedAt)) return old
        db.transactions().update(prepared)
        diff(old, prepared).forEach { (field, o, n) -> log(old.id, changeType, field, o, n, actor, reason) }
        return prepared
    }

    suspend fun delete(old: TransactionEntity, actor: ChangeActor, reason: String?) {
        log(old.id, "DELETED", null, describe(old), null, actor, reason)
        db.transactions().delete(old.id)
    }

    suspend fun log(txId: Long, type: String, field: String?, old: String?, new: String?, actor: ChangeActor, reason: String?) {
        db.auditLog().insert(TransactionAuditLogEntity(0, txId, clock.now(), type, field, old, new, actor, reason))
    }

    private fun describe(e: TransactionEntity) =
        "${Money(e.amountMinor, CurrencyCode.of(e.currency))} ${e.type}/${e.status} ${e.merchantRaw.orEmpty()}".trim()

    companion object {
        private val ignored = setOf("updatedAt", "merchantKey", "accountingKind", "primaryAmountMinor", "conversionRate", "createdAt")

        fun diff(a: TransactionEntity, b: TransactionEntity): List<Triple<String, String?, String?>> {
            val fields = TransactionEntity::class.java.declaredFields.filter { it.name !in ignored && !it.isSynthetic && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
            return fields.mapNotNull { f ->
                f.isAccessible = true
                val o = f.get(a)?.toString(); val n = f.get(b)?.toString()
                if (o != n) Triple(f.name, o, n) else null
            }
        }
    }
}

/** Injectable clock for deterministic tests. */
interface Clock { fun now(): Long }
class SystemClock @Inject constructor() : Clock { override fun now() = System.currentTimeMillis() }
