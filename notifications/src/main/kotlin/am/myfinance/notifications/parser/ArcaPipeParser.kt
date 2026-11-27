package am.myfinance.notifications.parser

import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.ParsedTransaction

/**
 * Card-network (ArCa) pipe-separated notifications used by Armenian banks, e.g. My Ameria:
 *   "C2C | 1,000.00 AMD | 4083***2876, | AMERIABANK API GATE, AM | 28.11.2026 01:39 | ..."
 *   "PURCHASE | 5,500.00 AMD | 4083***2876 | SAS SUPERMARKET, AM | 28.11.2026 14:32 | BALANCE: 120,000.00 AMD"
 * Field 1 = operation code, then amount, masked card, merchant[, country], date/time, optional balance.
 */
class ArcaPipeParser : NotificationParser {
    override val id = "arca_pipe"
    override val displayName = "ArCa card notifications (Ameria and others)"
    override val priority = 80

    private val masked = Regex("""\d{4,6}\*{2,}\d{4}|[*•]{2,}\d{4}""")

    override fun canHandle(input: NotificationInput): Boolean {
        val b = input.body
        return b.count { it == '|' } >= 2 && TextExtractors.primaryAmount(b) != null
    }

    override fun parse(input: NotificationInput): ParseOutcome {
        val fields = input.body.split('|').map { it.trim().trim(',').trim() }.filter { it.isNotEmpty() }
        val amountIdx = fields.indexOfFirst { TextExtractors.findAmounts(it).any { a -> !a.isBalance } }
        if (amountIdx < 0) return ParseOutcome.Failed("ArCa format without amount", id)
        val amount = TextExtractors.findAmounts(fields[amountIdx]).first()
        val code = fields.take(amountIdx).joinToString(" ").uppercase()
        val cardField = fields.firstOrNull { masked.containsMatchIn(it) }
        val card = cardField?.let { Regex("""(\d{4})\D*$""").find(masked.find(it)!!.value)?.groupValues?.get(1) }
        val merchant = fields.drop(amountIdx + 1)
            .filter { it != cardField && TextExtractors.findAmounts(it).isEmpty() && !Regex("""\d{1,2}[./]\d{1,2}[./]\d{2,4}""").containsMatchIn(it) }
            .firstOrNull { f -> f.any { it.isLetter() } && !f.contains("BALANCE", true) && !f.contains("ՄՆԱՑՈՐԴ", true) && !f.contains("ОСТАТОК", true) }
            ?.replace(Regex(""",\s*[A-Z]{2,3}$"""), "")?.trim()
        val keywordKind = TextExtractors.detectKind(code + " " + input.title.orEmpty())
        val kind = when {
            code.contains("REVERS") -> ParsedKind.REVERSAL
            code.contains("CANCEL") -> ParsedKind.CANCELLATION
            code.contains("REFUND") || code.contains("RETURN") -> ParsedKind.REFUND
            code.contains("DECLIN") || code.contains("REJECT") -> ParsedKind.DECLINED
            code.contains("ATM") || code.contains("CASH") -> ParsedKind.CASH_WITHDRAWAL
            code.contains("CREDIT") || code.contains("DEPOSIT") || code.contains("INCOM") -> ParsedKind.TRANSFER_IN
            code.contains("C2C") || code.contains("P2P") || code.contains("TRANSFER") -> ParsedKind.TRANSFER_OUT
            code.contains("FEE") || code.contains("COMMISSION") -> ParsedKind.COMMISSION
            code.contains("PURCHASE") || code.contains("POS") || code.contains("PAYMENT") || code.contains("ECOM") || code.contains("E-COM") -> ParsedKind.PURCHASE
            keywordKind != null -> keywordKind
            else -> ParsedKind.PURCHASE // card-network debit lines are purchases by default; confidence is lowered
        }
        val known = keywordKind != null || code.isNotBlank() && kind != ParsedKind.PURCHASE || code.contains("PURCHASE") || code.contains("POS")
        return ParseOutcome.Parsed(
            ParsedTransaction(
                kind = kind, amount = amount.amount, currency = amount.currency, merchant = TextExtractors.cleanMerchant(merchant),
                cardSuffix = card, statedTime = TextExtractors.statedTime(input.body, input.postedAt, input.zoneId),
                description = (if (code.isNotBlank()) "$code · " else "") + (merchant ?: ""),
                balanceAfter = TextExtractors.balanceAmount(input.body)?.amount, parserId = id, parserConfidence = if (known) 85 else 55,
            ),
        )
    }
}
