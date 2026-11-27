package am.myfinance.analytics

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate

class AnalyticsTest {
    @Test fun `monthly subscription is detected with next date estimate`() {
        val occ = (0 until 5).map { Occurrence(it.toLong(), LocalDate.of(2026, 6 + it, 3), 4_990_00) }
        val r = RecurringDetector.detect("netflix", occ)!!
        assertThat(r.cadence).isEqualTo(Cadence.MONTHLY)
        assertThat(r.nextExpectedDate).isEqualTo(LocalDate.of(2026, 11, 3))
        assertThat(r.expectedAmountMinor).isEqualTo(4_990_00)
    }

    @Test fun `irregular purchases are not recurring`() {
        val days = listOf(1, 3, 15, 16, 40, 41)
        val occ = days.mapIndexed { i, d -> Occurrence(i.toLong(), LocalDate.of(2026, 1, 1).plusDays(d.toLong()), 5_000_00) }
        assertThat(RecurringDetector.detect("sas", occ)).isNull()
    }

    @Test fun `false positive guard - normal variation is not an anomaly`() {
        val hist = (1..20).map { AnomalyDetector.Txn(it.toLong(), "sas", 1L, 5_000_00L + it * 50_00, it * 86_400_000L, false) }
        val cand = AnomalyDetector.Txn(100, "sas", 1, 7_500_00, 0, false)
        assertThat(AnomalyDetector.largePurchases(hist, listOf(cand))).isEmpty()
        val big = cand.copy(amountMinor = 60_000_00)
        assertThat(AnomalyDetector.largePurchases(hist, listOf(big))).hasSize(1)
        assertThat(AnomalyDetector.largePurchases(hist, listOf(big.copy(recurring = true)))).isEmpty()
    }

    @Test fun `repeated charge within a day is flagged`() {
        val a = AnomalyDetector.Txn(1, "netflix", 1, 4_990_00, 0, false)
        val b = a.copy(id = 2, atMillis = 3_600_000)
        assertThat(AnomalyDetector.repeatedCharges(listOf(a, b))).hasSize(1)
        assertThat(AnomalyDetector.repeatedCharges(listOf(a, b.copy(atMillis = 30 * 86_400_000L)))).isEmpty()
    }

    @Test fun `budget states`() {
        assertThat(BudgetProgress(100_000_00, 50_000_00).state).isEqualTo(BudgetState.OK)
        assertThat(BudgetProgress(100_000_00, 85_000_00).state).isEqualTo(BudgetState.WARNING)
        assertThat(BudgetProgress(100_000_00, 100_000_01).state).isEqualTo(BudgetState.EXCEEDED)
        assertThat(BudgetProgress(100_000_00, 120_000_00).remainingMinor).isEqualTo(-20_000_00)
    }

    @Test fun `savings rate and category increase`() {
        assertThat(ReportMath.savingsRateBp(500_000_00, 400_000_00)).isEqualTo(2000)
        assertThat(ReportMath.savingsRateBp(0, 1)).isNull()
        assertThat(AnomalyDetector.categoryIncreases(mapOf(1L to 90_000_00, 2L to 11_000_00), mapOf(1L to 50_000_00, 2L to 5_000_00))).containsExactly(1L to 40_000_00L)
    }

    @Test fun `high spend days`() {
        val base = (1..20).associate { LocalDate.of(2026, 11, it) to 10_000_00L }
        val withSpike = base + (LocalDate.of(2026, 11, 21) to 200_000_00L)
        assertThat(CalendarStats.highSpendDays(withSpike)).containsExactly(LocalDate.of(2026, 11, 21))
    }
}
