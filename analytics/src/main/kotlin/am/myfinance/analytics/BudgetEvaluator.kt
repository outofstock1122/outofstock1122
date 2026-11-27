package am.myfinance.analytics

enum class BudgetState { OK, WARNING, EXCEEDED }

data class BudgetProgress(val limitMinor: Long, val spentMinor: Long, val warnPercent: Int = 80) {
    val remainingMinor: Long get() = limitMinor - spentMinor
    /** Percent used, integer floor. */
    val percentUsed: Int get() = if (limitMinor <= 0) 0 else ((spentMinor.coerceAtLeast(0) * 100) / limitMinor).toInt()
    val state: BudgetState get() = when {
        spentMinor > limitMinor -> BudgetState.EXCEEDED
        percentUsed >= warnPercent -> BudgetState.WARNING
        else -> BudgetState.OK
    }
}

object CalendarStats {
    /** Days whose expense exceeds max(2 × median of spending days, mean + 2σ). */
    fun highSpendDays(dailyExpense: Map<java.time.LocalDate, Long>): Set<java.time.LocalDate> {
        val values = dailyExpense.values.filter { it > 0 }
        if (values.size < 5) return emptySet()
        val sorted = values.sorted()
        val median = sorted[sorted.size / 2]
        val mean = values.average()
        val sd = kotlin.math.sqrt(values.map { (it - mean) * (it - mean) }.average())
        val threshold = maxOf(median * 2.0, mean + 2 * sd)
        return dailyExpense.filterValues { it > threshold }.keys
    }
}

object ReportMath {
    /** Savings rate = (income − expenses) / income, in basis points; null when there's no income data. */
    fun savingsRateBp(incomeMinor: Long, expenseMinor: Long): Int? =
        if (incomeMinor <= 0) null else (((incomeMinor - expenseMinor) * 10_000) / incomeMinor).toInt()

    fun averageMinor(totalMinor: Long, count: Long): Long = if (count <= 0) 0 else Math.floorDiv(totalMinor, count)
}
