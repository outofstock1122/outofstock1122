package am.myfinance.notifications

import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.ParsedTransaction
import am.myfinance.notifications.parser.NotificationInput
import am.myfinance.notifications.parser.ParseOutcome
import am.myfinance.notifications.parser.ParserRegistry
import am.myfinance.notifications.parser.ParserTemplate
import am.myfinance.notifications.parser.TemplateParser
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Realistic sample notifications (synthetic, for tests only — never inserted as user data).
 */
class ParserTest {
    private val registry = ParserRegistry()
    private val zone = ZoneId.of("Asia/Yerevan")
    private val posted = ZonedDateTime.of(2026, 11, 15, 14, 33, 0, 0, zone).toInstant().toEpochMilli()

    private fun parse(pkg: String, title: String?, text: String, templates: List<ParserTemplate> = emptyList()) =
        registry.parse(NotificationInput(pkg, title, text, postedAt = posted, zoneId = zone), templates).outcome

    private fun parsed(pkg: String, title: String?, text: String): ParsedTransaction {
        val out = parse(pkg, title, text)
        assertThat(out).isInstanceOf(ParseOutcome.Parsed::class.java)
        return (out as ParseOutcome.Parsed).transaction
    }

    @Test fun `evocabank sms payment with code prefix`() {
        val t = parsed("com.google.android.apps.messaging", "EVOCABANK", "Code: 12345 - payment at SAMPLE SHOP.\nCard ************1234.\nAmount: 7,500.00 AMD.")
        assertThat(t.kind).isEqualTo(ParsedKind.PURCHASE)
        assertThat(t.amount).isEqualTo(BigDecimal("7500.00"))
        assertThat(t.currency).isEqualTo("AMD")
        assertThat(t.merchant).isEqualTo("SAMPLE SHOP")
        assertThat(t.cardSuffix).isEqualTo("1234")
    }

    @Test fun `google wallet english`() {
        val t = parsed("com.google.android.apps.walletnfcrel", "SAS Supermarket", "֏5,500.00 with Visa •••• 1234")
        assertThat(t.kind).isEqualTo(ParsedKind.PURCHASE)
        assertThat(t.amount).isEqualTo(BigDecimal("5500.00"))
        assertThat(t.currency).isEqualTo("AMD")
        assertThat(t.merchant).isEqualTo("SAS Supermarket")
        assertThat(t.cardSuffix).isEqualTo("1234")
    }

    @Test fun `google wallet russian with trailing currency`() {
        val t = parsed("com.google.android.apps.walletnfcrel", "Ереван Сити", "5 500,00 ֏, карта Mastercard •• 4321")
        assertThat(t.amount).isEqualTo(BigDecimal("5500.00"))
        assertThat(t.merchant).isEqualTo("Ереван Сити")
        assertThat(t.cardSuffix).isEqualTo("4321")
    }

    @Test fun `google wallet usd`() {
        val t = parsed("com.google.android.apps.walletnfcrel", "Starbucks", "$4.75 with Mastercard ••••9876")
        assertThat(t.currency).isEqualTo("USD")
        assertThat(t.amount).isEqualTo(BigDecimal("4.75"))
    }

    @Test fun `english bank sms with balance and time`() {
        val t = parsed(
            "com.samsung.android.messaging", "EXAMPLEBANK",
            "PURCHASE: 5,500.00 AMD, SAS SUPERMARKET, YEREVAN, card ***1234, 15.11.26 14:32. Balance: 120,000.00 AMD",
        )
        assertThat(t.kind).isEqualTo(ParsedKind.PURCHASE)
        assertThat(t.amount).isEqualTo(BigDecimal("5500.00"))
        assertThat(t.merchant).isEqualTo("SAS SUPERMARKET")
        assertThat(t.cardSuffix).isEqualTo("1234")
        assertThat(t.balanceAfter).isEqualTo(BigDecimal("120000.00"))
        assertThat(t.statedTime).isEqualTo(ZonedDateTime.of(2026, 11, 15, 14, 32, 0, 0, zone).toInstant().toEpochMilli())
    }

    @Test fun `russian bank notification`() {
        val t = parsed(
            "am.examplebank.mobile", "Покупка",
            "Покупка 12 900,00 AMD. Карта *5678. Магазин: YEREVAN CITY. 15.11.2026 10:05. Доступно: 85 000,00 AMD",
        )
        assertThat(t.kind).isEqualTo(ParsedKind.PURCHASE)
        assertThat(t.amount).isEqualTo(BigDecimal("12900.00"))
        assertThat(t.merchant).isEqualTo("YEREVAN CITY")
        assertThat(t.cardSuffix).isEqualTo("5678")
    }

    @Test fun `armenian bank notification`() {
        val t = parsed(
            "am.examplebank.mobile", "Գործարք",
            "Գնում՝ 3,000 AMD, COFFEE HOUSE, քարտ ****1111, 15/11/2026 09:00, Մնացորդ՝ 50,000 AMD",
        )
        assertThat(t.kind).isEqualTo(ParsedKind.PURCHASE)
        assertThat(t.amount).isEqualTo(BigDecimal("3000"))
        assertThat(t.merchant).isEqualTo("COFFEE HOUSE")
        assertThat(t.cardSuffix).isEqualTo("1111")
    }

    @Test fun `armenian dram word`() {
        val t = parsed("am.examplebank.mobile", null, "Վճարում 2 500 դրամ, Yandex Go, քարտ ****2222")
        assertThat(t.currency).isEqualTo("AMD")
        assertThat(t.amount).isEqualTo(BigDecimal("2500"))
        assertThat(t.merchant).isEqualTo("Yandex Go")
    }

    @Test fun `armenian salary is income`() {
        val t = parsed("am.examplebank.mobile", null, "Ձեր հաշվին մուտքագրվել է 450,000 AMD աշխատավարձ")
        assertThat(t.kind).isEqualTo(ParsedKind.INCOME)
    }

    @Test fun `refund declined reversal cash and commission kinds`() {
        assertThat(parsed("b", null, "Refund 5,000.00 AMD from ZARA, card *1234").let { it.kind to it.merchant }).isEqualTo(ParsedKind.REFUND to "ZARA")
        assertThat(parsed("b", null, "Отказ: недостаточно средств. Покупка 15 000 AMD ZIGZAG карта *1234").kind).isEqualTo(ParsedKind.DECLINED)
        assertThat(parsed("b", null, "Reversal of purchase 7,000 AMD WILDBERRIES card *1234").kind).isEqualTo(ParsedKind.REVERSAL)
        assertThat(parsed("b", null, "ATM withdrawal 20,000 AMD, card *1234").kind).isEqualTo(ParsedKind.CASH_WITHDRAWAL)
        assertThat(parsed("b", null, "Комиссия за обслуживание 500 AMD").kind).isEqualTo(ParsedKind.COMMISSION)
        assertThat(parsed("b", null, "Покупка 8 000 AMD заблокирована (холд), SHELL, карта *1234").kind).isEqualTo(ParsedKind.PENDING_HOLD)
    }

    @Test fun `usd purchase merchant after amount`() {
        val t = parsed("b", null, "Purchase USD 12.99 NETFLIX.COM card *1234")
        assertThat(t.currency).isEqualTo("USD")
        assertThat(t.merchant).isEqualTo("NETFLIX.COM")
    }

    @Test fun `otp and security messages are sensitive and dropped`() {
        assertThat(parse("b", "Bank", "Your one-time code is 123456. Do not share it.")).isEqualTo(ParseOutcome.Sensitive)
        assertThat(parse("b", "Банк", "Код подтверждения: 4321. Никому не сообщайте.")).isEqualTo(ParseOutcome.Sensitive)
        assertThat(parse("b", "Բանկ", "Ձեր միանգամյա գաղտնաբառն է 5555")).isEqualTo(ParseOutcome.Sensitive)
    }

    @Test fun `non financial and promo messages are ignored`() {
        assertThat(parse("b", "Bank", "Your statement is ready")).isInstanceOf(ParseOutcome.NotFinancial::class.java)
        assertThat(parse("b", "Bank", "Get 10% cashback on all purchases this weekend!")).isInstanceOf(ParseOutcome.NotFinancial::class.java)
        assertThat(parse("b", "Bank", "Your balance: 50,000 AMD")).isInstanceOf(ParseOutcome.NotFinancial::class.java)
    }

    @Test fun `financial message without amount fails visibly`() {
        val out = parse("b", "Bank", "Purchase completed successfully at SAS")
        assertThat(out).isInstanceOf(ParseOutcome.Failed::class.java)
    }

    @Test fun `missing merchant is reported not invented`() {
        val t = parsed("b", null, "Списание 5 500 AMD, карта *1234")
        assertThat(t.merchant).isNull()
        assertThat(t.missingFields).contains("merchant")
    }

    @Test fun `user template parser takes precedence for its package`() {
        val tpl = ParserTemplate(
            1, "My bank", "am.mybank",
            "Debit (?<amount>[\\d,.]+) (?<currency>[A-Z]{3}) @ (?<merchant>[^/]+)/(?<card>\\d{4})", ParsedKind.PURCHASE, null,
        )
        assertThat(TemplateParser.validate(tpl.pattern)).isNull()
        val out = parse("am.mybank", null, "Debit 1,250.50 AMD @ Tashir Pizza/7777", listOf(tpl)) as ParseOutcome.Parsed
        assertThat(out.transaction.parserId).isEqualTo("template_1")
        assertThat(out.transaction.merchant).isEqualTo("Tashir Pizza")
        assertThat(out.transaction.amount).isEqualTo(BigDecimal("1250.50"))
    }

    @Test fun `messaging sender filter`() {
        assertThat(MessagingSources.senderAllowed("EXAMPLEBANK", listOf("examplebank"))).isTrue()
        assertThat(MessagingSources.senderAllowed("Mom", listOf("examplebank"))).isFalse()
    }

    @Test fun `long newsletter mentioning paid services is not a failure`() {
        val email = "Updates to Discord's Policies. We wanted to let you know that we're updating our Terms of Service, Privacy Policy, and Paid Services Terms. " +
            "These updates reflect how our business and services are evolving, address changes in applicable laws, and provide greater clarity about using our services."
        assertThat(parse("com.google.android.gm", "Discord", email)).isInstanceOf(ParseOutcome.NotFinancial::class.java)
        assertThat(MessagingSources.isMessagingApp("com.google.android.gm")).isTrue()
    }

    @Test fun `ameria arca c2c line`() {
        val t = parsed("am.ameriabank.mobile", "ԱՐՔԱ գործարքներ", "C2C | 1,000.00 AMD | 4083***2876, | AMERIABANK API GATE, AM | 28.11.2026 01:39")
        assertThat(t.parserId).isEqualTo("arca_pipe")
        assertThat(t.kind).isEqualTo(ParsedKind.TRANSFER_OUT)
        assertThat(t.amount).isEqualTo(BigDecimal("1000.00"))
        assertThat(t.cardSuffix).isEqualTo("2876")
        assertThat(t.merchant).isEqualTo("AMERIABANK API GATE")
    }

    @Test fun `ameria arca purchase with balance`() {
        val t = parsed("am.ameriabank.mobile", "ԱՐՔԱ գործարքներ", "PURCHASE | 5,500.00 AMD | 4083***2876 | SAS SUPERMARKET, AM | 28.11.2026 14:32 | BALANCE: 120,000.00 AMD")
        assertThat(t.kind).isEqualTo(ParsedKind.PURCHASE)
        assertThat(t.merchant).isEqualTo("SAS SUPERMARKET")
        assertThat(t.balanceAfter).isEqualTo(BigDecimal("120000.00"))
    }

    @Test fun `ameria status message transfer to card`() {
        val t = parsed("am.ameriabank.mobile", "Կատարված է", "1500 AMD փոխանցումը քարտին կատարվել է")
        assertThat(t.kind).isEqualTo(ParsedKind.TRANSFER_OUT)
        assertThat(t.amount).isEqualTo(BigDecimal("1500"))
    }
}
