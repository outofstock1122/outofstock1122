package am.myfinance.data

import am.myfinance.core.time.DateRange
import am.myfinance.data.TestEnv.Companion.BANK
import am.myfinance.data.TestEnv.Companion.WALLET
import am.myfinance.data.TestEnv.Companion.at
import am.myfinance.data.export.AiExportBuilder
import am.myfinance.data.repo.BudgetRepository
import am.myfinance.data.repo.StatsRepository
import am.myfinance.data.repo.TransactionQueryRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class AiExportTest {
    @Test fun `export has totals, categories and transactions but no card numbers`() = runTest {
        val e = TestEnv.inMemory(); e.setup()
        e.notify(WALLET, "SAS Supermarket", "֏5,500.00 with Visa •••• 1234", at(14, 32))
        e.notify(BANK, "Purchase", "PURCHASE: 5,500.00 AMD, SAS SUPERMARKET, YEREVAN, card ***1234, 15.11.26 14:32. Balance: 120,000.00 AMD", at(14, 33))
        e.notify(WALLET, "Yerevan City", "֏12,300.00 with Visa •••• 1234", at(18, 5))
        val stats = StatsRepository(e.db, e.settings)
        val md = AiExportBuilder(e.db, stats, BudgetRepository(e.db, e.settings), TransactionQueryRepository(e.db))
            .build(DateRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
        assertThat(md).contains("# My finances: 01.11.2026 – 30.11.2026")
        assertThat(md).contains("Expenses (net of refunds): 17,800 AMD")
        assertThat(md).contains("## Spending by category")
        assertThat(md).contains("## Transactions")
        assertThat(md).contains("-5,500 AMD")
        assertThat(md).contains("-12,300 AMD")
        assertThat(md).doesNotContain("1234")
        assertThat(md).doesNotContain("Balance")
        // A calendar month is compared with the previous calendar month, not "the 30 days before".
        val dec = AiExportBuilder(e.db, stats, BudgetRepository(e.db, e.settings), TransactionQueryRepository(e.db))
            .build(DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
        assertThat(dec).contains("Previous period (01.11.2026 – 30.11.2026)")
    }
}
