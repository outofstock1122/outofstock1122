package am.myfinance.analytics

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

enum class Cadence(val days: Int, val tolerance: Int) { WEEKLY(7, 2), MONTHLY(30, 4), QUARTERLY(91, 7), YEARLY(365, 12) }

data class Occurrence(val transactionId: Long, val date: LocalDate, val amountMinor: Long)

data class RecurringCandidate(
    val merchantKey: String,
    val cadence: Cadence,
    val occurrences: List<Occurrence>,
    /** Estimate — clearly labelled as such in the UI. Never turned into a transaction automatically. */
    val nextExpectedDate: LocalDate,
    val expectedAmountMinor: Long,
    val amountVaries: Boolean,
    val confidence: Int,
)

/**
 * Detects potential recurring payments from a merchant's history using interval regularity.
 * Requires at least 3 occurrences (2 for yearly) with consistent intervals and similar amounts (±15%).
 */
object RecurringDetector {
    fun detect(merchantKey: String, history: List<Occurrence>): RecurringCandidate? {
        val occ = history.sortedBy { it.date }.distinctBy { it.date }
        if (occ.size < 2) return null
        val intervals = occ.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date).toInt() }
        val median = intervals.sorted()[intervals.size / 2]
        val cadence = Cadence.entries.firstOrNull { abs(median - it.days) <= it.tolerance } ?: return null
        val minCount = if (cadence == Cadence.YEARLY) 2 else 3
        if (occ.size < minCount) return null
        val regular = intervals.count { abs(it - cadence.days) <= cadence.tolerance }
        val regularity = regular.toDouble() / intervals.size
        if (regularity < 0.75) return null

        val recent = occ.takeLast(6)
        val amounts = recent.map { it.amountMinor }.sorted()
        val medianAmount = amounts[amounts.size / 2]
        if (medianAmount <= 0) return null
        val withinBand = recent.count { abs(it.amountMinor - medianAmount) * 100 <= medianAmount * 15 }
        if (withinBand.toDouble() / recent.size < 0.66) return null
        val varies = amounts.first() != amounts.last()

        val last = occ.last().date
        val next = when (cadence) {
            Cadence.WEEKLY -> last.plusWeeks(1)
            Cadence.MONTHLY -> last.plusMonths(1)
            Cadence.QUARTERLY -> last.plusMonths(3)
            Cadence.YEARLY -> last.plusYears(1)
        }
        val confidence = (50 + 10 * minOf(occ.size, 5) * regularity - if (varies) 10 else 0).toInt().coerceIn(0, 100)
        return RecurringCandidate(merchantKey, cadence, occ, next, medianAmount, varies, confidence)
    }
}
