package am.myfinance.core.money

import java.math.BigDecimal

/**
 * Parses human-written amounts found in notifications, e.g.
 * "5,500.00", "5 500,00", "5.500,00", "5500", "1,234,567.8", "12'500".
 *
 * Disambiguation rules:
 *  - If both '.' and ',' are present, the right-most one is the decimal separator.
 *  - If only one kind is present and it appears once followed by exactly 1-2 digits, it is decimal.
 *  - If it is followed by exactly 3 digits (or appears multiple times), it is a thousands separator.
 * Returns null when the text cannot be interpreted unambiguously as a number.
 */
object AmountParser {

    private val cleanup = Regex("[\\s\\u00A0\\u202F'’]")

    fun parse(raw: String): BigDecimal? {
        var s = raw.trim().replace(cleanup, "")
        if (s.isEmpty()) return null
        var negative = false
        if (s.startsWith("-") || s.startsWith("−")) { negative = true; s = s.substring(1) }
        if (s.startsWith("+")) s = s.substring(1)
        if (s.isEmpty() || !s.all { it.isDigit() || it == '.' || it == ',' }) return null
        if (!s.first().isDigit()) return null

        val lastDot = s.lastIndexOf('.')
        val lastComma = s.lastIndexOf(',')
        val normalized: String = when {
            lastDot >= 0 && lastComma >= 0 -> {
                val decimalSep = if (lastDot > lastComma) '.' else ','
                val thousandSep = if (decimalSep == '.') ',' else '.'
                if (s.count { it == decimalSep } != 1) return null
                s.replace(thousandSep.toString(), "").replace(decimalSep, '.')
            }
            lastDot >= 0 || lastComma >= 0 -> {
                val sep = if (lastDot >= 0) '.' else ','
                val count = s.count { it == sep }
                val tail = s.length - s.lastIndexOf(sep) - 1
                when {
                    count == 1 && tail in 1..2 -> s.replace(sep, '.')
                    tail == 3 && s.split(sep).drop(1).all { it.length == 3 } -> s.replace(sep.toString(), "")
                    else -> return null
                }
            }
            else -> s
        }
        return try {
            val v = BigDecimal(normalized)
            if (negative) v.negate() else v
        } catch (e: NumberFormatException) {
            null
        }
    }
}
