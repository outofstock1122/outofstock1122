package am.myfinance.notifications.parser

import am.myfinance.core.money.AmountParser
import am.myfinance.domain.model.ParsedKind
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Shared multilingual extraction helpers used by all parsers. */
object TextExtractors {

    /** Currency token → ISO code. Order matters: longer tokens first. */
    private val currencyTokens: List<Pair<String, String>> = listOf(
        "AMD" to "AMD", "֏" to "AMD", "դրամ" to "AMD", "դր." to "AMD", "dram" to "AMD", "драм" to "AMD", "др." to "AMD",
        "USD" to "USD", "US$" to "USD", "$" to "USD", "долл" to "USD", "դոլար" to "USD",
        "EUR" to "EUR", "€" to "EUR", "евро" to "EUR", "եվրո" to "EUR",
        "RUB" to "RUB", "RUR" to "RUB", "₽" to "RUB", "руб" to "RUB", "ռուբլի" to "RUB",
        "GEL" to "GEL", "₾" to "GEL", "лари" to "GEL",
        "GBP" to "GBP", "£" to "GBP",
        "CHF" to "CHF", "CNY" to "CNY", "AED" to "AED", "TRY" to "TRY", "KZT" to "KZT", "UAH" to "UAH",
    )

    private const val NUM = "\\d{1,3}(?:[ ,.\\u00A0\\u202F']\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?"

    private val curAlternation = currencyTokens.map { Regex.escape(it.first) }.joinToString("|")
    private val amountBefore = Regex("(?iu)(?<![\\w])($NUM)\\s?($curAlternation)")
    private val amountAfter = Regex("(?iu)($curAlternation)\\s?($NUM)(?![\\d])")

    private val balanceKeywords = listOf(
        "balance", "bal.", "avail", "available", "остаток", "баланс", "доступно", "մնացորդ", "հասանելի",
        "limit", "лимит", "սահմանաչափ",
    )

    data class AmountHit(val amount: BigDecimal, val currency: String, val start: Int, val end: Int, val isBalance: Boolean)

    fun currencyCode(token: String): String? =
        currencyTokens.firstOrNull { it.first.equals(token, ignoreCase = true) }?.second

    fun findAmounts(text: String): List<AmountHit> {
        val hits = mutableListOf<AmountHit>()
        fun add(numStr: String, curStr: String, start: Int, end: Int) {
            val amount = AmountParser.parse(numStr) ?: return
            if (amount.signum() == 0) return
            val cur = currencyCode(curStr) ?: return
            if (hits.any { start < it.end && end > it.start }) return
            val before = text.substring(maxOf(0, start - 25), start).lowercase()
            val isBalance = balanceKeywords.any { before.contains(it) }
            hits += AmountHit(amount.abs(), cur, start, end, isBalance)
        }
        amountAfter.findAll(text).forEach { add(it.groupValues[2], it.groupValues[1], it.range.first, it.range.last + 1) }
        amountBefore.findAll(text).forEach { add(it.groupValues[1], it.groupValues[2], it.range.first, it.range.last + 1) }
        return hits.sortedBy { it.start }
    }

    /** First non-balance amount. */
    fun primaryAmount(text: String): AmountHit? = findAmounts(text).firstOrNull { !it.isBalance }

    fun balanceAmount(text: String): AmountHit? = findAmounts(text).firstOrNull { it.isBalance }

    private val cardPatterns = listOf(
        Regex("(?iu)(?:card|карт[аыеу]?|քարտ\\w*)\\s*(?:no\\.?|№|#|ending(?:\\s+in)?)?\\s*[*•.x×X]+\\s?(\\d{4})(?!\\d)"),
        Regex("(?iu)(?:visa|mastercard|master card|mc|arca|mir|мир|maestro|amex|unionpay)\\s*[*•.x×]*\\s?(\\d{4})(?!\\d)"),
        Regex("(?iu)(?:ending in|оканчивающ\\w+ на)\\s*(\\d{4})"),
        Regex("[*•×]{2,}\\s?(\\d{4})(?!\\d)"),
        Regex("(?iu)(?<![\\w])x{2,}(\\d{4})(?!\\d)"),
    )

    fun cardSuffix(text: String): String? {
        for (p in cardPatterns) p.find(text)?.let { return it.groupValues[1] }
        return null
    }

    private val dateTime = Regex("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{2,4})[,\\s]+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val timeOnly = Regex("(?<![\\d:])(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?![\\d:])")

    /**
     * Transaction time stated in the text, interpreted in [zone]. Returns null when absent or implausible
     * (more than 7 days before or 10 minutes after the notification was posted).
     */
    fun statedTime(text: String, postedAt: Long, zone: ZoneId): Long? {
        val candidate: Long? = dateTime.find(text)?.let { m ->
            val (d, mo, yRaw, h, mi) = m.destructured
            val sec = m.groupValues[6].ifEmpty { "0" }
            val y = yRaw.toInt().let { if (it < 100) 2000 + it else it }
            runCatching {
                LocalDateTime.of(LocalDate.of(y, mo.toInt(), d.toInt()), LocalTime.of(h.toInt(), mi.toInt(), sec.toInt()))
                    .atZone(zone).toInstant().toEpochMilli()
            }.getOrNull()
        } ?: timeOnly.find(text)?.let { m ->
            runCatching {
                val t = LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { "0" }.toInt())
                val postedDate = java.time.Instant.ofEpochMilli(postedAt).atZone(zone).toLocalDate()
                var ms = postedDate.atTime(t).atZone(zone).toInstant().toEpochMilli()
                if (ms > postedAt + 10 * 60_000) ms = postedDate.minusDays(1).atTime(t).atZone(zone).toInstant().toEpochMilli()
                ms
            }.getOrNull()
        }
        return candidate?.takeIf { it in (postedAt - 7 * 86_400_000L)..(postedAt + 10 * 60_000L) }
    }

    /** Keyword table for kind detection, checked in priority order. */
    private val kindKeywords: List<Pair<ParsedKind, List<String>>> = listOf(
        ParsedKind.DECLINED to listOf("declined", "rejected", "insufficient funds", "not enough funds", "отказ", "отклонен", "недостаточно средств", "մերժվ", "անբավարար"),
        ParsedKind.REVERSAL to listOf("reversal", "reversed", "сторно", "отмена операции", "отмена покупки", "հետկանչ", "գործարքի չեղարկում"),
        ParsedKind.CANCELLATION to listOf("cancelled", "canceled", "cancellation", "отменен", "отмена", "չեղարկվ", "չեղարկում"),
        ParsedKind.REFUND to listOf("refund", "returned", "return of", "возврат", "վերադարձ"),
        ParsedKind.CASH_WITHDRAWAL to listOf("atm", "cash withdrawal", "withdrawal", "снятие наличных", "выдача наличных", "банкомат", "կանխիկացում", "բանկոմատ", "կանխիկ"),
        ParsedKind.COMMISSION to listOf("commission", " fee", "service charge", "комиссия", "плата за обслуживание", "միջնորդավճար", "սպասարկման վճար"),
        ParsedKind.LOAN_REPAYMENT to listOf("loan repayment", "loan payment", "погашение кредита", "оплата кредита", "վարկի մարում", "վարկի վճար"),
        ParsedKind.CARD_REPAYMENT to listOf("credit card repayment", "card repayment", "погашение задолженности по карте", "քարտի պարտքի մարում"),
        ParsedKind.PENDING_HOLD to listOf(" on hold", " hold ", "hold:", "blocked", "pending", "authorization", "authorisation", "заблокирован", "холд", "резерв", "ожидает", "ամրագրվ", "արգելափակվ"),
        ParsedKind.INCOME to listOf("salary", "payroll", "зарплата", "заработн", "աշխատավարձ"),
        ParsedKind.TRANSFER_IN to listOf("received", "incoming transfer", "credited", "deposit", "зачислен", "поступлен", "пополнен", "перевод от", "մուտքագրվ", "ստացվ", "համալրվ"),
        ParsedKind.TRANSFER_OUT to listOf("transfer to", "sent to", "transfer", "перевод", "փոխանցում"),
        ParsedKind.PURCHASE to listOf("purchase", "payment", "paid", "spent", "debited", " pos ", "pos:", "покупка", "оплата", "списан", "списание", "գնում", "վճարում", "ելքագր", "դուրսգր"),
    )

    /** Returns the detected kind, or null when no financial keyword is present. */
    fun detectKind(text: String): ParsedKind? {
        val t = " " + text.lowercase() + " "
        for ((kind, words) in kindKeywords) if (words.any { t.contains(it) }) return kind
        return null
    }

    private val merchantLabel = Regex(
        "(?iu)(?<!\\p{L})(?:merchant|store|shop|place|payee|at|from|магазин|от|место|получатель|торговая точка|в магазине|վաճառող|առևտրի կետ|ստացող|խանութ)(?:\\s*[:\\-՝]\\s*|\\s+)([^,;\\n]{2,60})",
    )

    /**
     * Merchant extraction from labelled text ("at SAS", "Магазин: SAS", "Վաճառող՝ ՍԱՍ").
     * Returns null rather than guessing.
     */
    fun labelledMerchant(text: String): String? {
        for (m in merchantLabel.findAll(text)) {
            stripNoise(m.groupValues[1])?.let { return it }
        }
        return null
    }

    /**
     * Merchant extraction from comma/line separated SMS formats such as
     * "PURCHASE: 5,500.00 AMD, SAS SUPERMARKET, YEREVAN, card ***1234, 15.11.26 14:32, Balance: 120,000 AMD".
     * Picks the first segment after the amount that still contains a name once card/date/amount fragments are removed.
     */
    fun segmentMerchant(text: String, amount: AmountHit?): String? {
        val tail = if (amount != null) text.substring(amount.end) else text
        for (seg in tail.split(Regex("[,;\\n|]|[.։]\\s"))) {
            val lower = seg.lowercase()
            if (balanceKeywords.any { lower.contains(it) }) continue
            val s = stripNoise(seg) ?: continue
            if (detectKind(s) != null && s.split(' ').size <= 2) continue
            if (s.lowercase() in places) continue
            return s
        }
        return null
    }

    private val places = setOf("yerevan", "armenia", "am", "arm", "ереван", "երևան", "gyumri", "vanadzor", "ru", "usa")
    private val labelWords = Regex("(?iu)^(?:card|карта|карты|քարտ|քարտով|with|с картой|date|дата|time|время)\\b.*")

    /** Removes card numbers, dates/times and amounts from a fragment; returns a clean name or null. */
    fun stripNoise(fragment: String): String? {
        var s = fragment.split(Regex("[.։](?:\\s|$)")).first()
        findAmounts(s).firstOrNull()?.let { s = s.substring(0, it.start) }
        for (p in cardPatterns) s = p.replace(s, " ")
        s = dateTime.replace(s, " ")
        s = timeOnly.replace(s, " ")
        s = s.replace(Regex("(?iu)(?<!\\p{L})(?:card|карта|карты|карте|քարտ|քարտով|with|с картой)(?!\\p{L})"), " ")
        val cleaned = cleanMerchant(s) ?: return null
        if (labelWords.matches(cleaned)) return null
        return cleaned
    }

    private val promoWords = listOf(
        "cashback", "offer", "discount", "% off", "promo", "win ", "bonus", "акция", "скидк", "кэшбэк", "бонус",
        "акции", "ակցիա", "զեղչ", "բոնուս", "քեշբեք",
    )

    fun looksPromotional(text: String): Boolean {
        val t = text.lowercase()
        return promoWords.any { t.contains(it) }
    }

    fun cleanMerchant(raw: String?): String? {
        val s = raw?.trim()?.trim('.', ':', '-', '—', '"', '«', '»', '\'', '՝')?.replace(Regex("\\s+"), " ") ?: return null
        if (s.length < 2 || s.none { it.isLetter() }) return null
        if (s.length > 60) return null
        return s
    }
}
