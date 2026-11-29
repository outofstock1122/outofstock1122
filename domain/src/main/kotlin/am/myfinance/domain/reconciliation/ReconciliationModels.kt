package am.myfinance.domain.reconciliation

import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.Transaction
import am.myfinance.domain.model.TransactionStatus

/** Tunable matching parameters (exposed in Settings → Deduplication). */
data class ReconciliationConfig(
    /** Notifications within this window of each other are considered "simultaneous". */
    val sameTimeWindowMs: Long = 5 * MINUTE,
    /** Short-delay window (typical bank push latency). */
    val shortDelayWindowMs: Long = 30 * MINUTE,
    /** Maximum delay between two notifications of the same purchase (delayed bank notifications). */
    val maxDelayMs: Long = 6 * HOUR,
    /** Score at or above which two notifications are merged automatically. */
    val autoMergeThreshold: Int = 80,
    /** Score at or above which the user is asked to review; below → treated as a separate purchase. */
    val reviewThreshold: Int = 50,
    /** Required lead of the best candidate over the runner-up for an automatic decision. */
    val ambiguityMargin: Int = 15,
    val refundLookbackMs: Long = 180 * DAY,
    val reversalLookbackMs: Long = 45 * DAY,
    /** Same app + same notification key + same text within this window = the same notification re-posted. */
    val repostWindowMs: Long = 3 * MINUTE,
    /**
     * Some apps post the same notification twice within seconds under different notification keys.
     * Same app + same text within this window = a copy; same app + same format + same amount/merchant within it
     * = possible duplicate for review (not counted), since a real second purchase that fast is very rare.
     */
    val twinWindowMs: Long = MINUTE,
) {
    companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}

/** A notification already linked to a candidate transaction. */
data class LinkedSource(
    val sourcePackage: String,
    val notificationKey: String?,
    val contentHash: String,
    val postedAt: Long,
    val kind: ParsedKind?,
    /** Parser that read it — distinguishes different notification formats of the same app. */
    val parserId: String? = null,
)

data class Candidate(
    val transaction: Transaction,
    val sources: List<LinkedSource>,
    /** Sum of refunds already linked to this transaction (minor units, same currency). */
    val refundedMinor: Long = 0,
)

/** One scored comparison — kept for diagnostics and the review UI. */
data class MatchScore(
    val candidateId: Long,
    val score: Int,
    val reasons: List<String>,
    val disqualified: String? = null,
)

sealed interface PaymentDecision {
    val scores: List<MatchScore>

    /** The same notification delivered again (restart, update, re-post). Store nothing new. */
    data class ExactRepeat(val transactionId: Long, override val scores: List<MatchScore>) : PaymentDecision

    /** Confidently the same purchase; attach the notification and optionally update status. */
    data class Merge(
        val transactionId: Long,
        val score: Int,
        val newStatus: TransactionStatus?,
        override val scores: List<MatchScore>,
    ) : PaymentDecision

    /** Unsure; create a new transaction flagged POSSIBLE_DUPLICATE of [candidateId], excluded from totals until reviewed. */
    data class PossibleDuplicate(val candidateId: Long, val score: Int, override val scores: List<MatchScore>) : PaymentDecision

    /** A separate transaction. */
    data class New(override val scores: List<MatchScore>) : PaymentDecision
}

sealed interface LinkDecision {
    val scores: List<MatchScore>
    data class Link(val transactionId: Long, val score: Int, override val scores: List<MatchScore>) : LinkDecision
    /** Could not be identified reliably → goes to Data Quality for manual linking. */
    data class Unmatched(val reason: String, override val scores: List<MatchScore>) : LinkDecision
}
