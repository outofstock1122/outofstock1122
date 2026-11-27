package am.myfinance.domain

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.domain.accounting.AccountingRules
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.IncomingNotification
import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.ParsedTransaction
import am.myfinance.domain.model.TimeSource
import am.myfinance.domain.model.Transaction
import am.myfinance.domain.model.TransactionOrigin
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import am.myfinance.domain.reconciliation.Candidate
import am.myfinance.domain.reconciliation.LinkedSource
import java.math.BigDecimal
import java.time.ZonedDateTime
import java.time.ZoneId

object Fixtures {
    const val WALLET = "com.google.android.apps.walletnfcrel"
    const val BANK = "am.examplebank.mobile"
    val YEREVAN: ZoneId = ZoneId.of("Asia/Yerevan")

    fun at(h: Int, m: Int, day: Int = 15): Long =
        ZonedDateTime.of(2026, 11, day, h, m, 0, 0, YEREVAN).toInstant().toEpochMilli()

    private var nextRaw = 1L

    fun incoming(
        pkg: String,
        amount: String,
        merchant: String?,
        postedAt: Long,
        card: String? = null,
        kind: ParsedKind = ParsedKind.PURCHASE,
        stated: Long? = null,
        currency: String = "AMD",
        key: String? = null,
        text: String = "$pkg|$amount|$merchant|$card|$kind|${nextRaw}",
    ) = IncomingNotification(
        rawNotificationId = nextRaw++,
        sourcePackage = pkg,
        postedAt = postedAt,
        contentHash = text.hashCode().toString(),
        notificationKey = key,
        parsed = ParsedTransaction(kind, am.myfinance.core.money.AmountParser.parse(amount)!!, currency, merchant, card, stated, null, null, "test", 90),
    )

    fun txFrom(id: Long, n: IncomingNotification, type: TransactionType = TransactionType.EXPENSE, status: TransactionStatus = TransactionStatus.CONFIRMED): Transaction =
        AccountingRules.withAccounting(
            Transaction(
                id = id,
                amount = Money.of(n.parsed.amount, CurrencyCode.of(n.parsed.currency)),
                primaryAmountMinor = null,
                merchantRaw = n.parsed.merchant,
                occurredAt = n.parsed.statedTime ?: n.postedAt,
                timeSource = TimeSource.NOTIFICATION_POSTED,
                postedAt = n.postedAt,
                createdAt = n.postedAt,
                updatedAt = n.postedAt,
                cardSuffix = n.parsed.cardSuffix,
                type = type,
                direction = if (type == TransactionType.REFUND || type == TransactionType.INCOME) Direction.CREDIT else Direction.DEBIT,
                status = status,
                origin = TransactionOrigin.NOTIFICATION,
            ),
        )

    fun candidate(t: Transaction, vararg sources: IncomingNotification, refunded: Long = 0) = Candidate(
        t,
        sources.map { LinkedSource(it.sourcePackage, it.notificationKey, it.contentHash, it.postedAt, it.parsed.kind) },
        refunded,
    )
}
