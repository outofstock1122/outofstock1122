package am.myfinance.core.money

/**
 * ISO-4217 currency code with its minor-unit exponent.
 *
 * Amounts are always stored as [Long] minor units ("cents"), never as floating point.
 * Unknown codes default to exponent 2, which matches the large majority of currencies.
 */
@JvmInline
value class CurrencyCode private constructor(val code: String) {

    val exponent: Int get() = EXPONENTS[code] ?: 2

    val symbol: String get() = SYMBOLS[code] ?: code

    override fun toString(): String = code

    companion object {
        val AMD = CurrencyCode("AMD")
        val USD = CurrencyCode("USD")
        val EUR = CurrencyCode("EUR")
        val RUB = CurrencyCode("RUB")
        val GEL = CurrencyCode("GEL")
        val GBP = CurrencyCode("GBP")

        private val EXPONENTS = mapOf(
            "AMD" to 2, "USD" to 2, "EUR" to 2, "RUB" to 2, "GEL" to 2, "GBP" to 2,
            "CHF" to 2, "CNY" to 2, "AED" to 2, "TRY" to 2, "KZT" to 2, "UAH" to 2,
            "JPY" to 0, "KRW" to 0, "IRR" to 2, "BYN" to 2, "PLN" to 2, "CAD" to 2,
        )

        private val SYMBOLS = mapOf(
            "AMD" to "֏", "USD" to "$", "EUR" to "€", "RUB" to "₽", "GEL" to "₾", "GBP" to "£",
        )

        /** Codes the app offers in pickers. Any other valid 3-letter code is also accepted. */
        val COMMON: List<CurrencyCode> = listOf(AMD, USD, EUR, RUB, GEL, GBP) +
            listOf("CHF", "CNY", "AED", "TRY", "KZT", "UAH", "JPY", "CAD", "PLN").map { CurrencyCode(it) }

        fun of(raw: String): CurrencyCode {
            val c = raw.trim().uppercase()
            require(c.length == 3 && c.all { it in 'A'..'Z' }) { "Invalid currency code: '$raw'" }
            return CurrencyCode(c)
        }

        fun ofOrNull(raw: String?): CurrencyCode? =
            raw?.trim()?.uppercase()?.takeIf { it.length == 3 && it.all { ch -> ch in 'A'..'Z' } }?.let { CurrencyCode(it) }
    }
}
