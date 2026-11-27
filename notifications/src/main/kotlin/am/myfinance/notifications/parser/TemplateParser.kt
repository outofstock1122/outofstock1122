package am.myfinance.notifications.parser

import am.myfinance.core.money.AmountParser
import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.ParsedTransaction

/**
 * User-defined parser: a regular expression with named groups, created in Settings → Parsers
 * for a bank whose format the built-in parsers don't understand. No code changes needed.
 *
 * Supported groups: amount (required), currency, merchant, card, day, month, year, hour, minute.
 * Example: "Purchase (?<amount>[\d,.]+) (?<currency>AMD) at (?<merchant>.+?), card \*(?<card>\d{4})"
 */
data class ParserTemplate(
    val id: Long,
    val name: String,
    val packageName: String,
    val pattern: String,
    val kind: ParsedKind,
    val defaultCurrency: String?,
    val active: Boolean = true,
)

class TemplateParser(private val template: ParserTemplate) : NotificationParser {
    override val id = "template_${template.id}"
    override val displayName = template.name
    override val priority = 50

    private val regex: Regex? = runCatching { Regex(template.pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)) }.getOrNull()

    val isValid: Boolean get() = regex != null && template.pattern.contains("(?<amount>")

    override fun canHandle(input: NotificationInput) = template.active && isValid && input.packageName == template.packageName

    override fun parse(input: NotificationInput): ParseOutcome {
        val m = regex?.find(input.fullText) ?: return ParseOutcome.Failed("template '${template.name}' did not match", id)
        fun g(name: String): String? = runCatching { m.groups[name]?.value }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val amount = g("amount")?.let { AmountParser.parse(it) }?.abs()
            ?: return ParseOutcome.Failed("template matched but amount unreadable", id)
        val currency = g("currency")?.let { TextExtractors.currencyCode(it) ?: it.uppercase() } ?: template.defaultCurrency
            ?: return ParseOutcome.Failed("template matched but no currency", id)
        return ParseOutcome.Parsed(
            ParsedTransaction(
                kind = template.kind,
                amount = amount,
                currency = currency,
                merchant = TextExtractors.cleanMerchant(g("merchant")),
                cardSuffix = g("card")?.takeLast(4),
                statedTime = TextExtractors.statedTime(input.fullText, input.postedAt, input.zoneId),
                description = SensitiveContentFilter.redact(input.body).take(300),
                parserId = id,
                parserConfidence = 85,
            ),
        )
    }

    companion object {
        /** Validates a pattern for the settings editor; returns an error message or null. */
        fun validate(pattern: String): String? {
            if (!pattern.contains("(?<amount>")) return "Pattern must contain a named group (?<amount>…)"
            return runCatching { Regex(pattern); null }.getOrElse { it.message ?: "Invalid regular expression" }
        }
    }
}
