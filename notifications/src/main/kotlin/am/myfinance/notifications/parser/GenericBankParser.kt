package am.myfinance.notifications.parser

import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.ParsedTransaction

/**
 * Fallback parser for banking apps and bank SMS in English, Russian and Armenian.
 *
 * It requires BOTH a financial keyword and an amount with a currency. Merchant, card and time are extracted
 * only when clearly present. Confidence is lower than for app-specific parsers; low-confidence results are
 * still recorded but surfaced in Data Quality.
 */
class GenericBankParser : NotificationParser {
    override val id = "generic_bank"
    override val displayName = "Generic bank / SMS (EN/RU/HY)"
    override val priority = 0

    override fun canHandle(input: NotificationInput) = true

    override fun parse(input: NotificationInput): ParseOutcome {
        val text = input.fullText
        val kind = TextExtractors.detectKind(text)
        val amount = TextExtractors.primaryAmount(input.body) ?: TextExtractors.primaryAmount(text)
        if (kind == null && amount == null) return ParseOutcome.NotFinancial("no financial keywords or amounts")
        if (amount == null && TextExtractors.looksPromotional(text)) return ParseOutcome.NotFinancial("promotional message")
        // Real payment alerts are short. A long text with a payment-ish word but no amount (newsletters, policy
        // e-mails mentioning "paid services") is not a failed payment — don't flood diagnostics with it.
        if (amount == null && text.length > 300) return ParseOutcome.NotFinancial("long message without an amount")
        if (amount == null) return ParseOutcome.Failed("financial keyword '${kind}' found but no amount with currency", id)
        if (kind == null && TextExtractors.looksPromotional(text)) return ParseOutcome.NotFinancial("promotional message")
        if (kind == null) {
            // An amount alone (e.g. "Your balance is 50,000 AMD", promo "win 1,000,000 AMD") is not a transaction.
            return if (TextExtractors.balanceAmount(text) != null) ParseOutcome.NotFinancial("balance-only message")
            else ParseOutcome.Failed("amount found but transaction type unclear", id)
        }

        val merchant = when (kind) {
            ParsedKind.PURCHASE, ParsedKind.PENDING_HOLD, ParsedKind.REFUND, ParsedKind.REVERSAL,
            ParsedKind.CANCELLATION, ParsedKind.DECLINED ->
                TextExtractors.labelledMerchant(input.body) ?: TextExtractors.segmentMerchant(input.body, TextExtractors.primaryAmount(input.body))
            ParsedKind.TRANSFER_OUT, ParsedKind.TRANSFER_IN -> TextExtractors.labelledMerchant(input.body)
            else -> null
        }
        var confidence = 60
        if (merchant != null) confidence += 10
        val card = TextExtractors.cardSuffix(text)
        if (card != null) confidence += 10
        val stated = TextExtractors.statedTime(text, input.postedAt, input.zoneId)
        if (stated != null) confidence += 5

        return ParseOutcome.Parsed(
            ParsedTransaction(
                kind = kind,
                amount = amount.amount,
                currency = amount.currency,
                merchant = merchant,
                cardSuffix = card,
                statedTime = stated,
                description = SensitiveContentFilter.redact(input.body).take(300),
                balanceAfter = TextExtractors.balanceAmount(text)?.amount,
                parserId = id,
                parserConfidence = confidence,
            ),
        )
    }
}
