package am.myfinance.domain.model

import java.math.BigDecimal

/** What a notification says happened. Produced by parsers, consumed by reconciliation. */
enum class ParsedKind {
    PURCHASE,
    PENDING_HOLD,
    DECLINED,
    REFUND,
    REVERSAL,
    CANCELLATION,
    INCOME,
    TRANSFER_OUT,
    TRANSFER_IN,
    CASH_WITHDRAWAL,
    COMMISSION,
    LOAN_REPAYMENT,
    CARD_REPAYMENT,
}

/**
 * Structured data extracted from one notification. Fields are null when the notification did not contain them —
 * parsers must never invent values.
 */
data class ParsedTransaction(
    val kind: ParsedKind,
    val amount: BigDecimal,
    val currency: String,
    val merchant: String? = null,
    val cardSuffix: String? = null,
    /** Transaction time stated inside the text (epoch millis), if any. */
    val statedTime: Long? = null,
    val description: String? = null,
    val balanceAfter: BigDecimal? = null,
    val parserId: String,
    /** 0..100 — how sure the parser is about its interpretation. */
    val parserConfidence: Int,
) {
    val missingFields: List<String>
        get() = buildList {
            if (merchant.isNullOrBlank() && kind in setOf(ParsedKind.PURCHASE, ParsedKind.PENDING_HOLD, ParsedKind.REFUND)) add("merchant")
            if (cardSuffix.isNullOrBlank()) add("card")
            if (statedTime == null) add("transaction time")
        }
}

/** Input to reconciliation: a parsed notification plus its envelope metadata. */
data class IncomingNotification(
    val rawNotificationId: Long,
    val sourcePackage: String,
    val postedAt: Long,
    val contentHash: String,
    /** Android StatusBarNotification key; stable across re-posts of the same notification. */
    val notificationKey: String? = null,
    val parsed: ParsedTransaction,
)
