package am.myfinance.data.repo

import am.myfinance.analytics.BudgetProgress
import am.myfinance.core.time.DateRange
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.BudgetEntity
import am.myfinance.data.db.BudgetPeriod
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import javax.inject.Singleton

data class BudgetStatus(
    val budget: BudgetEntity, val range: DateRange, val progress: BudgetProgress, val label: String,
    /** Reserve budgets: unused amount carried from earlier months (negative after overspending). Included in progress.limitMinor. */
    val carryMinor: Long = 0,
    /** First month whose leftover is carried over; null = not a reserve. */
    val reserveSince: java.time.YearMonth? = null,
) {
    val limitMinor get() = progress.limitMinor
    val spentMinor get() = progress.spentMinor
}

@Singleton
class BudgetRepository @Inject constructor(private val db: AppDatabase, private val settings: SettingsRepository) {

    fun periodRange(b: BudgetEntity, today: LocalDate, firstDow: DayOfWeek = DayOfWeek.MONDAY): DateRange = when (b.period) {
        BudgetPeriod.MONTHLY -> DateRange(today.withDayOfMonth(1), today.with(TemporalAdjusters.lastDayOfMonth()))
        BudgetPeriod.WEEKLY -> today.with(TemporalAdjusters.previousOrSame(firstDow)).let { DateRange(it, it.plusDays(6)) }
        BudgetPeriod.YEARLY -> DateRange(today.withDayOfYear(1), today.with(TemporalAdjusters.lastDayOfYear()))
        BudgetPeriod.CUSTOM -> DateRange(LocalDate.ofEpochDay(b.customStartEpochDay ?: today.toEpochDay()), LocalDate.ofEpochDay(b.customEndEpochDay ?: today.toEpochDay()))
    }

    suspend fun status(b: BudgetEntity, today: LocalDate): BudgetStatus {
        val rs = settings.current().regional
        val range = periodRange(b, today, rs.firstDayOfWeek)
        val spent = db.transactions().expenseFiltered(range.startMillis(rs), range.endMillisExclusive(rs), b.categoryId, b.expenseGroupId)?.total ?: 0
        val label = b.categoryId?.let { db.categories().get(it)?.name } ?: b.expenseGroupId?.let { id -> db.groups().all().firstOrNull { it.id == id }?.name } ?: "All expenses"
        val since = if (b.period == BudgetPeriod.MONTHLY) reserveSince(b.id) else null
        var carry = 0L
        if (since != null) {
            var m: java.time.YearMonth = since
            val current = java.time.YearMonth.from(today)
            while (m < current) {
                val r = DateRange(m.atDay(1), m.atEndOfMonth())
                val s = db.transactions().expenseFiltered(r.startMillis(rs), r.endMillisExclusive(rs), b.categoryId, b.expenseGroupId)?.total ?: 0
                carry += b.limitMinor - s
                m = m.plusMonths(1)
            }
        }
        return BudgetStatus(b, range, BudgetProgress(b.limitMinor + carry, spent, b.warnPercent), label, carry, since)
    }

    /** Reserve ("sinking fund") budgets keep what was not spent: the leftover of each month from [reserveSince] is added to the next. */
    suspend fun reserveSince(id: Long): java.time.YearMonth? =
        settings.get("budget.reserve.$id")?.let { runCatching { java.time.YearMonth.parse(it) }.getOrNull() }

    suspend fun setReserve(id: Long, on: Boolean, today: LocalDate) {
        val key = "budget.reserve.$id"
        if (!on) settings.put(key, null)
        else if (settings.get(key) == null) settings.put(key, java.time.YearMonth.from(today).toString())
    }

    suspend fun all(today: LocalDate): List<BudgetStatus> = db.budgets().all().filter { it.active }.map { status(it, today) }

    /** The overall monthly budget if defined; otherwise the sum of monthly category budgets. */
    suspend fun overallMonthly(today: LocalDate): BudgetProgress? {
        val monthly = db.budgets().all().filter { it.active && it.period == BudgetPeriod.MONTHLY }
        val overall = monthly.firstOrNull { it.categoryId == null && it.expenseGroupId == null }
        if (overall != null) return status(overall, today).progress
        val cats = monthly.filter { it.categoryId != null }
        if (cats.isEmpty()) return null
        val st = cats.map { status(it, today).progress }
        return BudgetProgress(st.sumOf { it.limitMinor }, st.sumOf { it.spentMinor })
    }

    suspend fun save(b: BudgetEntity): Long {
        require(b.limitMinor > 0) { "Budget must be positive" }
        return if (b.id == 0L) db.budgets().insert(b) else { db.budgets().update(b); b.id }
    }

    suspend fun delete(id: Long) = db.budgets().delete(id)
}
