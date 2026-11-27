package am.myfinance.domain.model

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money

/**
 * A unified financial transaction. One real-world event = one Transaction, regardless of
 * how many notifications described it.
 *
 * Time fields:
 *  - [occurredAt]   best-known actual transaction time (parsed from text when available, else notification time)
 *  - [postedAt]     when the first notification was posted by the source app
 *  - [settledAt]    settlement/confirmation time when known (pending → confirmed)
 *  - [createdAt]    when MyFinance processed/created the record
 */
data class Transaction(
    val id: Long = 0,
    val amount: Money,
    /** Amount in the primary currency; null when the transaction is in another currency and no rate is configured. */
    val primaryAmountMinor: Long?,
    /** Rate used for [primaryAmountMinor], as plain string, for audit. Null if same currency or not converted. */
    val conversionRate: String? = null,
    val merchantId: Long? = null,
    val merchantRaw: String? = null,
    val description: String? = null,
    val occurredAt: Long,
    val timeSource: TimeSource,
    val postedAt: Long? = null,
    val settledAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val categorySource: CategorySource = CategorySource.NONE,
    val categoryRuleId: Long? = null,
    val categoryConfidence: Int = 0,
    val expenseGroupId: Long? = null,
    val cardId: Long? = null,
    val cardSuffix: String? = null,
    val type: TransactionType,
    val direction: Direction,
    val status: TransactionStatus,
    val notes: String? = null,
    val excluded: Boolean = false,
    val dedupStatus: DedupStatus = DedupStatus.UNIQUE,
    val duplicateOfId: Long? = null,
    val origin: TransactionOrigin,
    val refundOfId: Long? = null,
    val reversalOfId: Long? = null,
    val transferPeerId: Long? = null,
    val recurringId: Long? = null,
    /** Set when the source didn't provide enough data (e.g. no merchant). Shown in Data Quality. */
    val incomplete: Boolean = false,
    val accountingKind: AccountingKind = AccountingKind.NONE,
) {
    val currency: CurrencyCode get() = amount.currency
}
