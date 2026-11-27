package am.myfinance.core

import am.myfinance.core.money.AmountParser
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.money.MoneyFormatter
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.math.BigDecimal

class MoneyTest {
    private val amd = CurrencyCode.AMD

    @Test fun `parses common notification amount formats`() {
        assertThat(AmountParser.parse("5,500.00")).isEqualTo(BigDecimal("5500.00"))
        assertThat(AmountParser.parse("5 500,00")).isEqualTo(BigDecimal("5500.00"))
        assertThat(AmountParser.parse("5.500,50")).isEqualTo(BigDecimal("5500.50"))
        assertThat(AmountParser.parse("5500")).isEqualTo(BigDecimal("5500"))
        assertThat(AmountParser.parse("1,234,567.8")).isEqualTo(BigDecimal("1234567.8"))
        assertThat(AmountParser.parse("12,5")).isEqualTo(BigDecimal("12.5"))
        assertThat(AmountParser.parse("5,500")).isEqualTo(BigDecimal("5500"))
        assertThat(AmountParser.parse("5 500")).isEqualTo(BigDecimal("5500"))
        assertThat(AmountParser.parse("abc")).isNull()
        assertThat(AmountParser.parse("1.2.3,4,5")).isNull()
    }

    @Test fun `money arithmetic is exact`() {
        val a = Money.of("0.10", amd)
        var sum = Money.zero(amd)
        repeat(10) { sum += a }
        assertThat(sum).isEqualTo(Money.of("1.00", amd))
        assertThat(Money.of("5500", amd).minor).isEqualTo(550000)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `mixing currencies is rejected`() {
        Money.of("1", amd) + Money.of("1", CurrencyCode.USD)
    }

    @Test fun `conversion uses explicit rate and half-even rounding`() {
        val usd = Money.of("12.34", CurrencyCode.USD)
        assertThat(usd.convert(BigDecimal("387.25"), amd)).isEqualTo(Money.of("4778.66", amd)) // 4778.665 → half-even → 4778.66
    }

    @Test fun `formatting hides zero fraction`() {
        assertThat(MoneyFormatter.format(Money.of("5500", amd))).isEqualTo("5,500 ֏")
        assertThat(MoneyFormatter.format(Money.of("12.5", CurrencyCode.USD))).isEqualTo("12.50 $")
        assertThat(MoneyFormatter.format(Money.of("-3", amd))).isEqualTo("−3 ֏")
    }
}
