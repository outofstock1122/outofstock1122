package am.myfinance.core.money

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * An exact monetary amount: integer minor units + currency.
 *
 * Rules (see docs/FINANCIAL_RULES.md):
 *  - storage and summation use Long minor units only;
 *  - parsing/conversion goes through BigDecimal;
 *  - rounding to minor units uses HALF_EVEN (banker's rounding) to avoid systematic bias;
 *  - arithmetic between different currencies is rejected.
 */
data class Money(val minor: Long, val currency: CurrencyCode) : Comparable<Money> {

    val decimal: BigDecimal get() = BigDecimal.valueOf(minor, currency.exponent)

    val isZero: Boolean get() = minor == 0L
    val isNegative: Boolean get() = minor < 0L

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.addExact(minor, other.minor), currency)
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.subtractExact(minor, other.minor), currency)
    }

    operator fun unaryMinus(): Money = Money(Math.negateExact(minor), currency)

    fun abs(): Money = if (minor < 0) -this else this

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return minor.compareTo(other.minor)
    }

    /**
     * Converts using an explicit rate: 1 unit of this currency = [rate] units of [target].
     * Callers must obtain the rate from user-configured data; this function never assumes one.
     */
    fun convert(rate: BigDecimal, target: CurrencyCode): Money {
        require(rate.signum() > 0) { "Exchange rate must be positive" }
        val converted = decimal.multiply(rate).setScale(target.exponent, RoundingMode.HALF_EVEN)
        return Money(converted.unscaledValue().longValueExact(), target)
    }

    private fun requireSameCurrency(other: Money) {
        require(currency == other.currency) { "Currency mismatch: $currency vs ${other.currency}" }
    }

    override fun toString(): String = "${decimal.toPlainString()} $currency"

    companion object {
        fun zero(currency: CurrencyCode) = Money(0, currency)

        fun of(amount: BigDecimal, currency: CurrencyCode): Money {
            val scaled = amount.setScale(currency.exponent, RoundingMode.HALF_EVEN)
            return Money(scaled.unscaledValue().longValueExact(), currency)
        }

        fun of(amount: String, currency: CurrencyCode): Money = of(BigDecimal(amount), currency)

        fun sum(items: Iterable<Money>, currency: CurrencyCode): Money =
            items.fold(zero(currency)) { acc, m -> acc + m }
    }
}
