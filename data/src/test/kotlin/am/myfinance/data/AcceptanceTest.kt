package am.myfinance.data

import am.myfinance.categorization.CorrectionScope
import am.myfinance.core.time.DateRange
import am.myfinance.data.TestEnv.Companion.BANK
import am.myfinance.data.TestEnv.Companion.SMS
import am.myfinance.data.TestEnv.Companion.WALLET
import am.myfinance.data.TestEnv.Companion.at
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.ParseStatus
import am.myfinance.data.ingest.IngestionResult
import am.myfinance.data.repo.ManualTransaction
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AcceptanceTest {
    private val nov15 = DateRange(LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 15))
    private val november = DateRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))

    private fun env() = TestEnv.inMemory()

    private suspend fun TestEnv.expense(range: DateRange = nov15) = stats.totals(range).expenseMinor

    @Test fun `1 wallet plus bank notification counts one expense`() = runTest {
        val e = env(); e.setup()
        e.notify(WALLET, "SAS Supermarket", "֏5,500.00 with Visa •••• 1234", at(14, 32))
        val r = e.notify(BANK, "Purchase", "PURCHASE: 5,500.00 AMD, SAS SUPERMARKET, YEREVAN, card ***1234, 15.11.26 14:32. Balance: 120,000.00 AMD", at(14, 33))
        assertThat(r).isInstanceOf(IngestionResult.Recorded::class.java)
        assertThat(e.db.transactions().count()).isEqualTo(1)
        assertThat(e.expense()).isEqualTo(5_500_00)
        val t = e.db.transactions().all().single()
        assertThat(e.db.notifications().forTransaction(t.id)).hasSize(2) // both originals preserved
        assertThat(t.dedupStatus).isEqualTo(DedupStatus.MERGED)
    }

    @Test fun `2 two identical purchases at same merchant stay two`() = runTest {
        val e = env(); e.setup()
        e.notify(WALLET, "SAS Supermarket", "֏5,500.00 with Visa •••• 1234", at(14, 32))
        e.notify(BANK, null, "PURCHASE: 5,500.00 AMD, SAS SUPERMARKET, card ***1234", at(14, 32))
        e.notify(WALLET, "SAS Supermarket", "֏5,500.00 with Visa •••• 1234", at(14, 36))
        e.notify(BANK, null, "PURCHASE: 5,500.00 AMD, SAS SUPERMARKET, card ***1234", at(14, 36))
        assertThat(e.db.transactions().count()).isEqualTo(2)
        assertThat(e.expense()).isEqualTo(11_000_00)
    }

    @Test fun `3 delayed bank notification matches earlier wallet payment`() = runTest {
        val e = env(); e.setup()
        e.notify(WALLET, "Yerevan City", "֏12,900.00 with Mastercard •••• 5678", at(10, 5))
        e.notify(BANK, null, "Покупка 12 900,00 AMD. Карта *5678. Магазин: YEREVAN CITY. Доступно: 85 000,00 AMD", at(11, 50))
        assertThat(e.db.transactions().count()).isEqualTo(1)
        assertThat(e.expense()).isEqualTo(12_900_00)
    }

    @Test fun `repeated notification after restart is ignored`() = runTest {
        val e = env(); e.setup()
        e.notify(WALLET, "SAS", "֏5,500.00 with Visa •••• 1234", at(14, 32), notifKey = "same")
        val again = e.notify(WALLET, "SAS", "֏5,500.00 with Visa •••• 1234", at(14, 32), notifKey = "same")
        assertThat(again).isEqualTo(IngestionResult.Duplicate)
        assertThat(e.db.transactions().count()).isEqualTo(1)
    }

    @Test fun `4 cancelled payment is not counted`() = runTest {
        val e = env(); e.setup()
        e.notify(BANK, null, "Purchase 7,000 AMD, WILDBERRIES, card *1234", at(10, 0, day = 14))
        e.notify(BANK, null, "Cancelled: purchase 7,000 AMD, WILDBERRIES, card *1234", at(10, 0))
        val t = e.db.transactions().all().single()
        assertThat(t.status).isEqualTo(TransactionStatus.CANCELLED)
        assertThat(e.expense(november)).isEqualTo(0)
    }

    @Test fun `5 full refund offsets the purchase and 6 partial refund reduces it`() = runTest {
        val e = env(); e.setup()
        e.notify(BANK, null, "Purchase 20,000 AMD, ZARA, card *1234", at(10, 0, day = 1))
        e.notify(BANK, null, "Refund 5,000 AMD from ZARA, card *1234", at(10, 0, day = 5))
        assertThat(e.expense(november)).isEqualTo(15_000_00)
        val original = e.db.transactions().all().first { it.type == TransactionType.EXPENSE }
        assertThat(original.status).isEqualTo(TransactionStatus.PARTIALLY_REFUNDED)
        assertThat(original.amountMinor).isEqualTo(20_000_00) // original preserved
        e.notify(BANK, null, "Refund 15,000 AMD from ZARA, card *1234", at(10, 0, day = 6))
        assertThat(e.expense(november)).isEqualTo(0)
        assertThat(e.db.transactions().get(original.id)!!.status).isEqualTo(TransactionStatus.FULLY_REFUNDED)
        // category breakdown nets out too
        assertThat(e.stats.byCategory(november).sumOf { it.amountMinor }).isEqualTo(0)
    }

    @Test fun `unmatched refund goes to review`() = runTest {
        val e = env(); e.setup()
        e.notify(BANK, null, "Refund 3,000 AMD from ACME, card *1234", at(10, 0))
        val r = e.db.transactions().all().single()
        assertThat(r.refundOfId).isNull()
        assertThat(e.events.reviews).contains("Refund needs linking")
    }

    @Test fun `7 internal transfer between own cards is not counted`() = runTest {
        val e = env(); e.setup()
        e.addCard("1111"); e.addCard("2222")
        e.notify(BANK, null, "Transfer to own account 50,000 AMD, card *1111", at(9, 0))
        e.notify(BANK, null, "Incoming transfer received 50,000 AMD, card *2222", at(9, 1))
        val all = e.db.transactions().all()
        assertThat(all.map { it.type }.toSet()).containsExactly(TransactionType.INTERNAL_TRANSFER)
        assertThat(e.stats.totals(nov15).expenseMinor).isEqualTo(0)
        assertThat(e.stats.totals(nov15).incomeMinor).isEqualTo(0)
    }

    @Test fun `8 and 9 category correction scopes`() = runTest {
        val e = env(); e.setup()
        val other = e.db.categories().bySystemKey("other")!!.id
        val family = e.db.categories().bySystemKey("family")!!.id
        e.notify(BANK, null, "Purchase 1,000 AMD, ACME TRADE, card *1234", at(9, 0, day = 1))
        e.notify(BANK, null, "Purchase 2,000 AMD, ACME TRADE, card *1234", at(9, 0, day = 2))
        e.notify(BANK, null, "Purchase 3,000 AMD, ZETA LLC, card *1234", at(9, 0, day = 3))
        val (a1, a2, z) = e.db.transactions().all()
        assertThat(a1.categoryId).isNull() // unknown merchant stays uncategorized
        // manual "other" on a2 must survive a SIMILAR_HISTORICAL correction
        e.service.applyCategoryChange(a2.id, other, null, CorrectionScope.CURRENT_ONLY)
        e.service.applyCategoryChange(a1.id, family, null, CorrectionScope.FUTURE)
        assertThat(e.db.transactions().get(a2.id)!!.categoryId).isEqualTo(other) // history not silently changed
        assertThat(e.db.transactions().get(z.id)!!.categoryId).isNull()            // unrelated untouched
        // future transaction of same merchant follows the new rule
        e.notify(BANK, null, "Purchase 4,000 AMD, ACME TRADE, card *1234", at(9, 0, day = 4))
        assertThat(e.db.transactions().all().last().categoryId).isEqualTo(family)
        // explicit ALL_MATCHING after preview changes history
        val preview = e.service.previewCategoryChange(a1.id, family, CorrectionScope.ALL_MATCHING)
        assertThat(preview.affected.map { it.id }).containsExactly(a2.id)
        e.service.applyCategoryChange(a1.id, family, null, CorrectionScope.ALL_MATCHING)
        assertThat(e.db.transactions().get(a2.id)!!.categoryId).isEqualTo(family)
        assertThat(e.db.auditLog().forTransaction(a2.id).map { it.changeType }).contains("CATEGORY_BULK_CHANGED")
    }

    @Test fun `10 statistics stay correct after edits`() = runTest {
        val e = env(); e.setup()
        e.notify(BANK, null, "Purchase 10,000 AMD, SAS, card *1234", at(9, 0, day = 3))
        e.notify(BANK, null, "Purchase 4,000 AMD, SAS, card *1234", at(9, 0, day = 20))
        val year = DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        assertThat(e.expense(november)).isEqualTo(14_000_00)
        val t = e.db.transactions().all().first()
        e.service.edit(t.id) { it.copy(amountMinor = 12_000_00) }
        assertThat(e.expense(november)).isEqualTo(16_000_00)
        e.service.edit(t.id) { it.copy(occurredAt = at(9, 0, day = 3, month = 10)) }
        assertThat(e.expense(november)).isEqualTo(4_000_00)
        assertThat(e.expense(year)).isEqualTo(16_000_00)
        e.service.setExcluded(t.id, true)
        assertThat(e.expense(year)).isEqualTo(4_000_00)
        assertThat(e.stats.monthly(year).first { it.month.monthValue == 11 }.expenseMinor).isEqualTo(4_000_00)
    }

    @Test fun `11 data survives closing and reopening the database`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.deleteDatabase("persist.db")
        val db1 = Room.databaseBuilder(ctx, AppDatabase::class.java, "persist.db").allowMainThreadQueries().build()
        val e1 = TestEnv(db1); e1.setup()
        e1.notify(BANK, null, "Purchase 9,999 AMD, SAS, card *1234", at(9, 0))
        db1.close()
        val db2 = Room.databaseBuilder(ctx, AppDatabase::class.java, "persist.db").allowMainThreadQueries().build()
        val e2 = TestEnv(db2)
        assertThat(e2.expense()).isEqualTo(9_999_00)
        assertThat(db2.notifications().all()).hasSize(1)
        db2.close()
    }

    @Test fun `14 parsing failures are visible and create no transaction`() = runTest {
        val e = env(); e.setup()
        val r = e.notify(BANK, "Bank", "Purchase completed successfully at SAS", at(9, 0))
        assertThat(r).isInstanceOf(IngestionResult.Failed::class.java)
        assertThat(e.db.transactions().count()).isEqualTo(0)
        assertThat(e.db.notifications().all().single().parseStatus).isEqualTo(ParseStatus.FAILED)
        assertThat(e.events.reviews).contains("Notification not understood")
    }

    @Test fun `otp and personal sms are never stored`() = runTest {
        val e = env(); e.setup()
        assertThat(e.notify(BANK, "Bank", "Your one-time code is 123456", at(9, 0))).isEqualTo(IngestionResult.Sensitive)
        assertThat(e.notify(SMS, "Mom", "I paid 5000 AMD for dinner", at(9, 1))).isEqualTo(IngestionResult.SenderNotAllowed)
        assertThat(e.notify("com.unknown.app", "x", "Purchase 1,000 AMD", at(9, 2))).isEqualTo(IngestionResult.NotMonitored)
        assertThat(e.db.notifications().all()).isEmpty()
        assertThat(e.notify(SMS, "EXAMPLEBANK", "PURCHASE: 2,000 AMD, SAS, card ***1234", at(9, 3))).isInstanceOf(IngestionResult.Recorded::class.java)
    }

    @Test fun `possible duplicate is excluded until reviewed then resolved`() = runTest {
        val e = env(); e.setup()
        e.notify(WALLET, "SAS", "֏5,500.00 with Visa", at(14, 32))
        e.notify(BANK, null, "Списание 5 500 AMD", at(14, 33))
        assertThat(e.db.transactions().count()).isEqualTo(2)
        assertThat(e.expense()).isEqualTo(5_500_00) // suspected duplicate not counted
        val dup = e.db.transactions().all().first { it.dedupStatus == DedupStatus.POSSIBLE_DUPLICATE }
        e.service.resolveDuplicate(dup.id, isDuplicate = false)
        assertThat(e.expense()).isEqualTo(11_000_00)
    }

    @Test fun `confirming a duplicate merges and preserves both notifications`() = runTest {
        val e = env(); e.setup()
        e.notify(WALLET, "SAS", "֏5,500.00 with Visa", at(14, 32))
        e.notify(BANK, null, "Списание 5 500 AMD", at(14, 33))
        val dup = e.db.transactions().all().first { it.dedupStatus == DedupStatus.POSSIBLE_DUPLICATE }
        e.service.resolveDuplicate(dup.id, isDuplicate = true)
        assertThat(e.db.transactions().count()).isEqualTo(1)
        assertThat(e.db.notifications().forTransaction(e.db.transactions().all().single().id)).hasSize(2)
        // and separation restores it
        val t = e.db.transactions().all().single()
        e.service.separate(t.id, e.db.notifications().forTransaction(t.id).last().id)
        assertThat(e.db.transactions().count()).isEqualTo(2)
    }

    @Test fun `foreign currency is not converted without an explicit rate`() = runTest {
        val e = env(); e.setup()
        e.notify(WALLET, "Netflix", "$12.99 with Visa •••• 1234", at(9, 0))
        val p = e.stats.totals(nov15)
        assertThat(p.expenseMinor).isEqualTo(0)
        assertThat(p.unconvertedCount).isEqualTo(1)
        e.db.rates().upsert(am.myfinance.data.db.CurrencyRateEntity(0, "USD", "387.50", LocalDate.of(2026, 1, 1).toEpochDay(), 0))
        e.service.recomputeAll("rate added")
        assertThat(e.stats.totals(nov15).expenseMinor).isEqualTo(5_033_62) // 12.99 × 387.50 = 5033.625 → half-even → 5033.62
    }

    @Test fun `manual transactions and loan repayment`() = runTest {
        val e = env(); e.setup()
        e.clock.t = at(8, 0)
        e.service.addManual(ManualTransaction(BigDecimal("45000"), "AMD", "Bank loan", at(8, 0), TransactionType.LOAN_REPAYMENT))
        assertThat(e.expense()).isEqualTo(45_000_00)
        assertThat(e.db.transactions().all().single().categoryId).isEqualTo(e.db.categories().bySystemKey("loans_financial")!!.id)
    }

    @Test fun `ameria status plus arca line is one transfer and two transfers stay two`() = runTest {
        val e = env(); e.setup()
        val ameria = BANK
        e.notify(ameria, "Կատարված է", "1000 AMD փոխանցումը քարտին կատարվել է", at(1, 38))
        e.notify(ameria, "ԱՐՔԱ գործարքներ", "C2C | 1,000.00 AMD | 4083***2876, | AMERIABANK API GATE, AM | 15.11.2026 01:39", at(1, 39))
        assertThat(e.db.transactions().count()).isEqualTo(1)
        assertThat(e.db.transactions().all().single().cardSuffix).isEqualTo("2876")
        // a second, genuinely separate 1000 AMD transfer two minutes later
        e.notify(ameria, "Կատարված է", "1000 AMD փոխանցումը քարտին կատարվել է", at(1, 41))
        e.notify(ameria, "ԱՐՔԱ գործարքներ", "C2C | 1,000.00 AMD | 4083***2876, | AMERIABANK API GATE, AM | 15.11.2026 01:41", at(1, 41))
        assertThat(e.db.transactions().count()).isEqualTo(2)
        assertThat(e.db.transactions().all().all { e.db.notifications().forTransaction(it.id).size == 2 }).isTrue()
        assertThat(e.expense()).isEqualTo(2_000_00)
    }

    @Test fun `notifications that failed with an older parser are re-parsed`() = runTest {
        val e = env(); e.setup()
        e.db.notifications().insert(am.myfinance.data.db.RawNotificationEntity(
            sourcePackage = BANK, notificationKey = "old", postedAt = at(1, 39), receivedAt = at(1, 39), title = "ԱՐՔԱ գործարքներ",
            text = "C2C | 1,000.00 AMD | 4083***2876, | AMERIABANK API GATE, AM | 15.11.2026 01:39", contentHash = "x",
            parseStatus = am.myfinance.data.db.ParseStatus.FAILED, parserId = "generic_bank", parseError = "old", parsedKind = null, parsedAmount = null,
            parsedCurrency = null, parsedMerchant = null, parsedCard = null, parsedTime = null, parserConfidence = null, transactionId = null, decisionLog = null, matchScore = null,
        ))
        assertThat(e.ingestion.reprocessFailed()).isEqualTo(1)
        assertThat(e.db.transactions().count()).isEqualTo(1)
        assertThat(e.db.notifications().failedList()).isEmpty()
    }
}
