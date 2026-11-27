package am.myfinance.notifications.parser

/**
 * Selects and runs parsers for a notification. New bank parsers are added by implementing
 * [NotificationParser] and registering them in [builtIn]; users can add regex [TemplateParser]s at runtime.
 */
class ParserRegistry(
    builtIn: List<NotificationParser> = defaultParsers(),
) {
    private val builtInParsers = builtIn.sortedByDescending { it.priority }

    data class Result(val outcome: ParseOutcome, val parserId: String?, val attempts: List<Pair<String, String>>)

    fun parse(input: NotificationInput, templates: List<ParserTemplate> = emptyList()): Result {
        val all = (builtInParsers + templates.map { TemplateParser(it) }).sortedByDescending { it.priority }
        if (SensitiveContentFilter.isSensitive(input.fullText)) {
            return Result(ParseOutcome.Sensitive, null, emptyList())
        }
        val attempts = mutableListOf<Pair<String, String>>()
        var firstFailure: Result? = null
        for (p in all) {
            if (!p.canHandle(input)) continue
            when (val out = p.parse(input)) {
                is ParseOutcome.Parsed -> return Result(out, p.id, attempts + (p.id to "parsed"))
                is ParseOutcome.Sensitive -> return Result(out, p.id, emptyList())
                is ParseOutcome.Failed -> {
                    attempts += p.id to "failed: ${out.reason}"
                    if (firstFailure == null) firstFailure = Result(out, p.id, attempts.toList())
                }
                is ParseOutcome.NotFinancial -> attempts += p.id to "not financial: ${out.reason}"
            }
        }
        val fail = firstFailure
        return if (fail != null) fail.copy(attempts = attempts.toList())
        else Result(ParseOutcome.NotFinancial(attempts.lastOrNull()?.second ?: "no parser"), null, attempts.toList())
    }

    val parsers: List<NotificationParser> get() = builtInParsers

    companion object {
        fun defaultParsers(): List<NotificationParser> = listOf(GoogleWalletParser(), SamsungWalletParser(), ArcaPipeParser(), GenericBankParser())
    }
}

/** Samsung Wallet uses the same "merchant as title, amount + card in text" pattern as Google Wallet. */
class SamsungWalletParser : NotificationParser {
    private val delegate = GoogleWalletParser()
    override val id = "samsung_wallet"
    override val displayName = "Samsung Wallet"
    override val priority = 100
    override fun canHandle(input: NotificationInput) = input.packageName == "com.samsung.android.spay"
    override fun parse(input: NotificationInput): ParseOutcome = when (val o = delegate.parse(input)) {
        is ParseOutcome.Parsed -> {
            val merchant = o.transaction.merchant?.takeUnless { it.contains("Samsung", true) }
            ParseOutcome.Parsed(o.transaction.copy(parserId = id, merchant = merchant, parserConfidence = if (merchant != null) 85 else 65))
        }
        is ParseOutcome.Failed -> o.copy(parserId = id)
        else -> o
    }
}
