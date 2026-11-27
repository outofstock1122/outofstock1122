package am.myfinance.analytics

import kotlin.math.abs

/**
 * Deterministic anomaly checks. Thresholds are intentionally conservative ("avoid alarming the user
 * without sufficient evidence"); recurring payments are excluded from "unusual amount" findings.
 */
object AnomalyDetector {

    enum class Kind { LARGE_PURCHASE, REPEATED_CHARGE, CATEGORY_INCREASE, NEW_MERCHANT_LARGE }

    data class Finding(val kind: Kind, val transactionIds: List<Long>, val explanation: String, val severity: Int)

    data class Txn(val id: Long, val merchantKey: String, val categoryId: Long?, val amountMinor: Long, val atMillis: Long, val recurring: Boolean)

    /** Median absolute deviation based outlier test within a category. Needs ≥ 8 samples. */
    fun largePurchases(history: List<Txn>, candidates: List<Txn>): List<Finding> {
        val byCat = history.groupBy { it.categoryId }
        return candidates.filter { !it.recurring }.mapNotNull { t ->
            val sample = byCat[t.categoryId].orEmpty().filter { it.id != t.id }.map { it.amountMinor }
            if (sample.size < 8) return@mapNotNull null
            val sorted = sample.sorted()
            val med = sorted[sorted.size / 2]
            val mad = sorted.map { abs(it - med) }.sorted()[sorted.size / 2].coerceAtLeast(1)
            val robustZ = (t.amountMinor - med).toDouble() / (1.4826 * mad)
            if (robustZ > 6 && t.amountMinor > med * 3) {
                Finding(Kind.LARGE_PURCHASE, listOf(t.id), "Amount is ${t.amountMinor / med.coerceAtLeast(1)}× the typical amount in this category", if (robustZ > 12) 2 else 1)
            } else null
        }
    }

    /** Same merchant & amount charged more than once within [windowMs] — both counted. */
    fun repeatedCharges(txns: List<Txn>, windowMs: Long = 24 * 3_600_000L): List<Finding> =
        txns.filter { it.merchantKey.isNotBlank() }
            .groupBy { it.merchantKey to it.amountMinor }
            .values.flatMap { group ->
                val s = group.sortedBy { it.atMillis }
                s.zipWithNext().filter { (a, b) -> b.atMillis - a.atMillis <= windowMs && !a.recurring }
                    .map { (a, b) -> Finding(Kind.REPEATED_CHARGE, listOf(a.id, b.id), "Same merchant and amount charged twice within 24 h — verify it is not a double charge", 1) }
            }

    /**
     * Category spending increase: current period vs the average of previous periods.
     * Flags only increases ≥ 50% AND ≥ [minAbsoluteMinor] to avoid noise on small categories.
     */
    fun categoryIncreases(current: Map<Long, Long>, previousAverage: Map<Long, Long>, minAbsoluteMinor: Long = 20_000_00): List<Pair<Long, Long>> =
        current.mapNotNull { (cat, cur) ->
            val prev = previousAverage[cat] ?: 0
            if (prev > 0 && cur - prev >= minAbsoluteMinor && cur * 100 >= prev * 150) cat to (cur - prev) else null
        }.sortedByDescending { it.second }
}
