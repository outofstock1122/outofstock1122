package am.myfinance.core.time

import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** A half-open date range [start, endExclusive) expressed in local dates. */
data class DateRange(val start: LocalDate, val endInclusive: LocalDate) {
    init { require(!endInclusive.isBefore(start)) { "Range end before start" } }

    val days: Long get() = java.time.temporal.ChronoUnit.DAYS.between(start, endInclusive) + 1

    fun startMillis(rs: RegionalSettings) = rs.startOfDay(start)
    fun endMillisExclusive(rs: RegionalSettings) = rs.endOfDay(endInclusive)

    /** The equal-length range immediately before this one (used for period comparison). */
    fun previous(): DateRange = DateRange(start.minusDays(days), start.minusDays(1))

    operator fun contains(d: LocalDate) = !d.isBefore(start) && !d.isAfter(endInclusive)
}

enum class PeriodPreset {
    TODAY, YESTERDAY, LAST_7_DAYS, LAST_30_DAYS, CURRENT_MONTH, PREVIOUS_MONTH, CURRENT_YEAR, PREVIOUS_YEAR, CUSTOM;

    fun resolve(today: LocalDate, custom: DateRange? = null): DateRange = when (this) {
        TODAY -> DateRange(today, today)
        YESTERDAY -> today.minusDays(1).let { DateRange(it, it) }
        LAST_7_DAYS -> DateRange(today.minusDays(6), today)
        LAST_30_DAYS -> DateRange(today.minusDays(29), today)
        CURRENT_MONTH -> DateRange(today.withDayOfMonth(1), today.with(TemporalAdjusters.lastDayOfMonth()))
        PREVIOUS_MONTH -> today.minusMonths(1).let { DateRange(it.withDayOfMonth(1), it.with(TemporalAdjusters.lastDayOfMonth())) }
        CURRENT_YEAR -> DateRange(today.withDayOfYear(1), today.with(TemporalAdjusters.lastDayOfYear()))
        PREVIOUS_YEAR -> today.minusYears(1).let { DateRange(it.withDayOfYear(1), it.with(TemporalAdjusters.lastDayOfYear())) }
        CUSTOM -> custom ?: DateRange(today, today)
    }
}
