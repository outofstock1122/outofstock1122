package am.myfinance.core.money

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Formats money for display. Formatting only — never used for calculations. */
object MoneyFormatter {

    fun format(money: Money, showFraction: Boolean? = null, locale: Locale = Locale.US): String {
        val fraction = showFraction ?: (money.minor % pow10(money.currency.exponent) != 0L)
        val symbols = DecimalFormatSymbols(locale).apply {
            groupingSeparator = ','
            decimalSeparator = '.'
        }
        val pattern = if (fraction && money.currency.exponent > 0) "#,##0." + "0".repeat(money.currency.exponent) else "#,##0"
        val df = DecimalFormat(pattern, symbols).apply { roundingMode = RoundingMode.HALF_EVEN }
        val body = df.format(money.decimal.abs())
        val sign = if (money.minor < 0) "−" else ""
        return "$sign$body ${money.currency.symbol}"
    }

    fun formatSigned(money: Money): String =
        if (money.minor > 0) "+" + format(money) else format(money)

    private fun pow10(e: Int): Long { var r = 1L; repeat(e) { r *= 10 }; return r }
}
