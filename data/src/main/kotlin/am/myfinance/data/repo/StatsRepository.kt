package am.myfinance.data.repo

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.time.DateRange
import am.myfinance.core.time.PeriodPreset
import am.myfinance.core.time.RegionalSettings
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.KindSum
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

data class PeriodTotals(
    val range: DateRange,
    val currency: CurrencyCode,
    /** Expenses net of refunds. */
    val expenseMinor: Long,
    val grossExpenseMinor: Long,
    val refundsMinor: Long,
    val incomeMinor: Long,
    val transactionCount: Int,
    /** Transactions in foreign currencies without a configured rate — excluded from the sums above. */
    val unconvertedCount: Int,
    /**
     * Days of the range that were actually tracked: from the later of range start and the tracking start
     * (app install or first transaction) up to today. Averages use this, so days before the app existed
     * and days still to come don't dilute them.
     */
    val trackedDays: Long = range.days,
) {
    val netCashFlowMinor: Long get() = incomeMinor - expenseMinor
    val averageDailyMinor: Long get() = if (trackedDays <= 0) 0 else Math.floorDiv(expenseMinor, trackedDays)
    fun money(minor: Long) = Money(minor, currency)
}

data class Slice(val id: Long?, val key: String?, val label: String, val colorArgb: Long?, val amountMinor: Long, val count: Int)
data class DayPoint(val date: LocalDate, val expenseMinor: Long, val incomeMinor: Long, val count: Int)
data class MonthPoint(val month: YearMonth, val expenseMinor: Long, val incomeMinor: Long)

data class Dashboard(
    val currency: CurrencyCode,
    val today: Long, val yesterday: Long, val last7: Long,
    val month: PeriodTotals, val year: PeriodTotals,
    val uncategorized: Int, val possibleDuplicates: Int,
    val budgetRemainingMinor: Long?, val budgetLimitMinor: Long?,
)

/** All statistics are computed in SQL from stored transactions (see AccountingRules for what counts). */
@Singleton
class StatsRepository @Inject constructor(private val db: AppDatabase, private val settings: SettingsRepository) {
    private val tx get() = db.transactions()

    /** Emits on every transaction change (debounced by conflation). */
    val changes: Flow<Unit> = combine(db.changes().observeStamp(), settings.preferences) { _, _ -> }.conflate()

    suspend fun regional(): RegionalSettings = settings.current().regional

    suspend fun totals(range: DateRange): PeriodTotals {
        val rs = regional()
        val from = range.startMillis(rs); val to = range.endMillisExclusive(rs)
        return totalsFrom(range, rs, tx.sumsByKind(from, to), tx.observeUnconvertedCountOnce(from, to)).copy(trackedDays = trackedDays(range, rs))
    }

    /** First tracked day: the earlier of the app's install day and the first stored transaction. */
    suspend fun trackingStart(rs: RegionalSettings): LocalDate? {
        val installed = settings.get(SettingsRepository.K.TRACKING_START)?.toLongOrNull()?.let { LocalDate.ofEpochDay(it) }
        val firstTx = tx.firstOccurredAt()?.let { Instant.ofEpochMilli(it).atZone(rs.zoneId).toLocalDate() }
        return listOfNotNull(installed, firstTx).minOrNull()
    }

    suspend fun trackedDays(range: DateRange, rs: RegionalSettings): Long {
        val start = maxOf(range.start, trackingStart(rs) ?: range.start)
        val end = minOf(range.endInclusive, today(rs))
        return if (end.isBefore(start)) 0 else java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1
    }

    private suspend fun am.myfinance.data.db.TransactionDao.observeUnconvertedCountOnce(from: Long, to: Long): Int =
        observeUnconvertedCount(from, to).first()

    private fun totalsFrom(range: DateRange, rs: RegionalSettings, sums: List<KindSum>, unconverted: Int): PeriodTotals {
        fun s(k: String) = sums.firstOrNull { it.accountingKind == k }
        val gross = s("EXPENSE")?.total ?: 0
        val refunds = s("EXPENSE_REDUCTION")?.total ?: 0
        return PeriodTotals(
            range, rs.primaryCurrency, gross - refunds, gross, refunds, s("INCOME")?.total ?: 0,
            sums.filter { it.accountingKind != "NONE" }.sumOf { it.cnt }, unconverted,
        )
    }

    suspend fun byCategory(range: DateRange): List<Slice> {
        val rs = regional()
        val cats = db.categories().all().associateBy { it.id }
        return tx.expenseByCategory(range.startMillis(rs), range.endMillisExclusive(rs)).map {
            val c = it.key?.let(cats::get)
            Slice(it.key, c?.systemKey, c?.name ?: "Uncategorized", c?.colorArgb, it.total, it.cnt)
        }
    }

    suspend fun byGroup(range: DateRange): List<Slice> {
        val rs = regional()
        val groups = db.groups().all().associateBy { it.id }
        return tx.expenseByGroup(range.startMillis(rs), range.endMillisExclusive(rs)).map {
            val g = it.key?.let(groups::get)
            Slice(it.key, g?.systemKey, g?.name ?: "No group", g?.colorArgb, it.total, it.cnt)
        }
    }

    suspend fun byCard(range: DateRange): List<Slice> {
        val rs = regional()
        val cards = db.cards().all().associateBy { it.id }
        return tx.expenseByCard(range.startMillis(rs), range.endMillisExclusive(rs)).map {
            val c = it.key?.let(cards::get)
            Slice(it.key, null, c?.let { card -> "${card.name} •${card.lastFour}" } ?: "Unknown card", null, it.total, it.cnt)
        }
    }

    suspend fun byMerchant(range: DateRange, limit: Int = 15): List<Slice> {
        val rs = regional()
        return tx.expenseByMerchant(range.startMillis(rs), range.endMillisExclusive(rs), limit).map {
            Slice(null, it.key, it.label ?: it.key ?: "?", null, it.total, it.cnt)
        }
    }

    suspend fun daily(range: DateRange): List<DayPoint> {
        val rs = regional()
        val from = range.startMillis(rs)
        val offset = rs.zoneId.rules.getOffset(Instant.ofEpochMilli(from)).totalSeconds * 1000L
        val rows = tx.daily(from, range.endMillisExclusive(rs), offset).associateBy { it.day }
        return generateSequence(range.start) { it.plusDays(1) }.takeWhile { !it.isAfter(range.endInclusive) }.map { d ->
            val r = rows[d.toEpochDay()]
            DayPoint(d, r?.expense ?: 0, r?.income ?: 0, r?.cnt ?: 0)
        }.toList()
    }

    suspend fun monthly(range: DateRange): List<MonthPoint> =
        daily(range).groupBy { YearMonth.from(it.date) }.map { (m, days) -> MonthPoint(m, days.sumOf { it.expenseMinor }, days.sumOf { it.incomeMinor }) }

    fun today(rs: RegionalSettings): LocalDate = LocalDate.now(rs.zoneId)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun dashboard(budgets: BudgetRepository): Flow<Dashboard> = changes.mapLatest {
        val rs = regional()
        val today = today(rs)
        val month = totals(PeriodPreset.CURRENT_MONTH.resolve(today))
        val overall = budgets.overallMonthly(today)
        Dashboard(
            rs.primaryCurrency,
            totals(PeriodPreset.TODAY.resolve(today)).expenseMinor,
            totals(PeriodPreset.YESTERDAY.resolve(today)).expenseMinor,
            totals(PeriodPreset.LAST_7_DAYS.resolve(today)).expenseMinor,
            month,
            totals(PeriodPreset.CURRENT_YEAR.resolve(today)),
            tx.observeUncategorizedCount().first(),
            tx.observePossibleDuplicateCount().first(),
            overall?.let { it.limitMinor - it.spentMinor }, overall?.limitMinor,
        )
    }
}
