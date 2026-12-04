package am.myfinance.data

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.data.TestEnv.Companion.WALLET
import am.myfinance.data.TestEnv.Companion.at
import am.myfinance.data.db.BudgetEntity
import am.myfinance.data.db.BudgetPeriod
import am.myfinance.data.repo.BudgetRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class ReserveBudgetTest {
    private fun amd(v: Int) = Money.of(BigDecimal(v), CurrencyCode.AMD).minor

    @Test fun `reserve budget carries unused amount and overspending to later months`() = runTest {
        val e = TestEnv.inMemory(); e.setup()
        e.notify(WALLET, "SAS Supermarket", "֏5,500.00 with Visa •••• 1234", at(14, 32)) // 15 Nov 2026
        val repo = BudgetRepository(e.db, e.settings)
        val id = repo.save(BudgetEntity(0, "Reserve", null, null, amd(10_000), "AMD", BudgetPeriod.MONTHLY, null, null, 80, true, null))
        val plain = repo.status(e.db.budgets().all().first(), LocalDate.of(2026, 12, 10))
        assertThat(plain.carryMinor).isEqualTo(0)
        repo.setReserve(id, true, LocalDate.of(2026, 10, 3))
        val st = repo.status(e.db.budgets().all().first(), LocalDate.of(2026, 12, 10))
        // October unused 10,000 + November 10,000 − 5,500 = 14,500 carried into December.
        assertThat(st.carryMinor).isEqualTo(amd(14_500))
        assertThat(st.progress.limitMinor).isEqualTo(amd(24_500))
        repo.setReserve(id, false, LocalDate.of(2026, 12, 10))
        assertThat(repo.status(e.db.budgets().all().first(), LocalDate.of(2026, 12, 10)).carryMinor).isEqualTo(0)
    }
}
