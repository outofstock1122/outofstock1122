package am.myfinance.domain.reconciliation

import am.myfinance.core.money.AmountParser
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.text.MerchantNormalizer
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.IncomingNotification
import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import kotlin.math.abs

/**
 * Decides how an incoming parsed notification relates to existing transactions.
 *
 * Pure and deterministic: the data layer fetches candidates (same currency & amount, nearby time) and applies
 * the decision inside a single database transaction.
 *
 * Core principles:
 *  1. Never merge on amount alone — time proximity is required and merchant/card must not conflict.
 *  2. A transaction that already has a notification from the same app cannot absorb another *distinct*
 *     notification from that app (two identical purchases stay two), except a pending → final status update.
 *  3. When unsure, ask the user (PossibleDuplicate) rather than guess; the suspected duplicate is not counted.
 */
class ReconciliationEngine(private val config: ReconciliationConfig = ReconciliationConfig()) {

    fun incomingMoney(n: IncomingNotification): Money? {
        val code = CurrencyCode.ofOrNull(n.parsed.currency) ?: return null
        return Money.of(n.parsed.amount, code)
    }

    /** Best known time of the event described by the notification. */
    fun effectiveTime(n: IncomingNotification): Long = n.parsed.statedTime ?: n.postedAt

    fun directionOf(kind: ParsedKind): Direction = when (kind) {
        ParsedKind.REFUND, ParsedKind.INCOME, ParsedKind.TRANSFER_IN -> Direction.CREDIT
        else -> Direction.DEBIT
    }

    // ---------------------------------------------------------------- payments

    fun matchPayment(incoming: IncomingNotification, candidates: List<Candidate>): PaymentDecision {
        // 0. Exact re-delivery of an already stored notification.
        for (c in candidates) {
            val repeat = c.sources.any {
                val dt = abs(it.postedAt - incoming.postedAt)
                it.sourcePackage == incoming.sourcePackage &&
                    it.contentHash == incoming.contentHash &&
                    (
                        ((it.notificationKey == null || it.notificationKey == incoming.notificationKeyOrNull()) && dt <= config.repostWindowMs) ||
                            dt <= config.twinWindowMs // identical text re-posted under another key
                        )
            }
            if (repeat) return PaymentDecision.ExactRepeat(c.transaction.id, emptyList())
        }

        val scores = candidates.map { scorePayment(incoming, it) }
        val valid = scores.filter { it.disqualified == null }.sortedByDescending { it.score }
        val best = valid.firstOrNull() ?: return PaymentDecision.New(scores)
        val second = valid.getOrNull(1)
        val ambiguous = second != null && best.score - second.score < config.ambiguityMargin && second.score >= config.reviewThreshold

        return when {
            best.score >= config.autoMergeThreshold && !ambiguous -> {
                val cand = candidates.first { it.transaction.id == best.candidateId }
                PaymentDecision.Merge(best.candidateId, best.score, mergedStatus(cand, incoming), scores)
            }
            best.score >= config.reviewThreshold -> PaymentDecision.PossibleDuplicate(best.candidateId, best.score, scores)
            else -> PaymentDecision.New(scores)
        }
    }

    private fun IncomingNotification.notificationKeyOrNull(): String? = notificationKey

    internal fun scorePayment(incoming: IncomingNotification, cand: Candidate): MatchScore {
        val t = cand.transaction
        val reasons = mutableListOf<String>()
        fun dq(why: String) = MatchScore(t.id, 0, reasons, why)

        val money = incomingMoney(incoming) ?: return dq("unknown currency")
        if (t.amount != money) return dq("amount/currency differ")
        if (t.dedupStatus == DedupStatus.POSSIBLE_DUPLICATE) return dq("candidate is itself awaiting duplicate review")
        if (t.status.isVoid) return dq("candidate is ${t.status}")
        if (t.direction != directionOf(incoming.parsed.kind)) return dq("opposite direction")
        if (!kindCompatible(t.type, incoming.parsed.kind)) return dq("incompatible types ${t.type} vs ${incoming.parsed.kind}")
        reasons += "same amount and currency (+30)"
        var score = 30

        // Card
        val inCard = incoming.parsed.cardSuffix
        if (!inCard.isNullOrBlank() && !t.cardSuffix.isNullOrBlank()) {
            if (inCard.takeLast(4) != t.cardSuffix.takeLast(4)) return dq("different card (*$inCard vs *${t.cardSuffix})")
            score += 15; reasons += "same card *${t.cardSuffix} (+15)"
        }

        // Merchant
        val sim = MerchantNormalizer.similarity(incoming.parsed.merchant, t.merchantRaw)
        when {
            sim == null -> reasons += "merchant unknown on one side (+0)"
            sim >= 0.85 -> { score += 25; reasons += "merchant matches (+25)" }
            sim >= 0.5 -> { score += 10; reasons += "merchant partially matches (+10)" }
            else -> return dq("different merchant ('${incoming.parsed.merchant}' vs '${t.merchantRaw}')")
        }

        // Same app rule
        val samePackage = cand.sources.filter { it.sourcePackage == incoming.sourcePackage }
        if (samePackage.isNotEmpty()) {
            val isStatusProgression = t.status == TransactionStatus.PENDING &&
                incoming.parsed.kind in setOf(ParsedKind.PURCHASE, ParsedKind.DECLINED) &&
                samePackage.all { it.kind == ParsedKind.PENDING_HOLD }
            // Some banks post two notifications per operation in different formats (e.g. a status message plus a
            // card-network line). A different format from the same app may describe the same event.
            val companionFormat = samePackage.all { it.parserId != null && it.parserId != incoming.parsed.parserId }
            when {
                isStatusProgression -> reasons += "same app: pending → ${incoming.parsed.kind} update"
                companionFormat -> {
                    score += 5; reasons += "same app, different notification format (+5)"
                    if (samePackage.all { it.kind == incoming.parsed.kind }) { score += 10; reasons += "same operation kind (+10)" }
                }
                samePackage.any { abs(it.postedAt - incoming.postedAt) <= config.twinWindowMs } -> {
                    // Same app, same format, seconds apart: almost always a re-post. Ask instead of double counting.
                    reasons += "same app posted a matching notification within ${config.twinWindowMs / 1000} s — possible duplicate"
                    return MatchScore(t.id, config.reviewThreshold, reasons)
                }
                else -> return dq("already has a notification from the same app — treated as a separate purchase")
            }
        } else if (cand.sources.isNotEmpty()) {
            score += 5; reasons += "different source app (+5)"
        } else {
            reasons += "candidate entered manually"
        }

        // Time
        val delta = abs(effectiveTime(incoming) - t.occurredAt)
        val postedDelta = abs(incoming.postedAt - (t.postedAt ?: t.occurredAt))
        val d = minOf(delta, postedDelta)
        when {
            d <= config.sameTimeWindowMs -> { score += 40; reasons += "within ${config.sameTimeWindowMs / 60000} min (+40)" }
            d <= config.shortDelayWindowMs -> { score += 25; reasons += "within ${config.shortDelayWindowMs / 60000} min (+25)" }
            d <= config.maxDelayMs -> { score += 10; reasons += "delayed ${d / 60000} min (+10)" }
            else -> return dq("too far apart in time (${d / 60000} min)")
        }

        return MatchScore(t.id, score.coerceAtMost(100), reasons)
    }

    private fun kindCompatible(type: TransactionType, kind: ParsedKind): Boolean = when (kind) {
        ParsedKind.PURCHASE, ParsedKind.PENDING_HOLD, ParsedKind.DECLINED ->
            type in setOf(TransactionType.EXPENSE, TransactionType.BANK_COMMISSION, TransactionType.LOAN_REPAYMENT, TransactionType.CREDIT_CARD_REPAYMENT, TransactionType.EXTERNAL_TRANSFER, TransactionType.INTERNAL_TRANSFER)
        ParsedKind.TRANSFER_OUT, ParsedKind.TRANSFER_IN ->
            type in setOf(TransactionType.EXTERNAL_TRANSFER, TransactionType.INTERNAL_TRANSFER, TransactionType.INCOME, TransactionType.EXPENSE)
        ParsedKind.INCOME -> type in setOf(TransactionType.INCOME, TransactionType.EXTERNAL_TRANSFER, TransactionType.INTERNAL_TRANSFER)
        ParsedKind.CASH_WITHDRAWAL -> type == TransactionType.CASH_WITHDRAWAL || type == TransactionType.EXPENSE
        ParsedKind.COMMISSION -> type == TransactionType.BANK_COMMISSION
        ParsedKind.LOAN_REPAYMENT -> type == TransactionType.LOAN_REPAYMENT || type == TransactionType.EXPENSE
        ParsedKind.CARD_REPAYMENT -> type == TransactionType.CREDIT_CARD_REPAYMENT || type == TransactionType.INTERNAL_TRANSFER
        ParsedKind.REFUND -> type == TransactionType.REFUND
        ParsedKind.REVERSAL, ParsedKind.CANCELLATION -> false
    }

    /** Resulting status when [incoming] is merged into [cand]. Null = unchanged. */
    private fun mergedStatus(cand: Candidate, incoming: IncomingNotification): TransactionStatus? {
        val current = cand.transaction.status
        return when (incoming.parsed.kind) {
            ParsedKind.DECLINED -> TransactionStatus.DECLINED
            ParsedKind.PENDING_HOLD -> null // a hold never downgrades a confirmed transaction
            else -> if (current == TransactionStatus.PENDING) TransactionStatus.CONFIRMED else null
        }
    }

    // ---------------------------------------------------------------- reversals / cancellations

    /**
     * Finds the original purchase that a reversal/cancellation notification refers to.
     * Candidates: debit, non-void transactions with the same amount & currency within the lookback window.
     */
    fun matchReversal(incoming: IncomingNotification, candidates: List<Candidate>): LinkDecision {
        val money = incomingMoney(incoming) ?: return LinkDecision.Unmatched("unknown currency", emptyList())
        val now = effectiveTime(incoming)
        val scores = candidates.map { c ->
            val t = c.transaction
            val reasons = mutableListOf<String>()
            when {
                t.amount != money -> MatchScore(t.id, 0, reasons, "amount differs")
                t.status.isVoid -> MatchScore(t.id, 0, reasons, "already ${t.status}")
                t.direction != Direction.DEBIT -> MatchScore(t.id, 0, reasons, "not a debit")
                t.occurredAt > now + config.sameTimeWindowMs -> MatchScore(t.id, 0, reasons, "after the reversal")
                now - t.occurredAt > config.reversalLookbackMs -> MatchScore(t.id, 0, reasons, "too old")
                else -> {
                    var s = 30; reasons += "same amount (+30)"
                    var dqWhy: String? = null
                    val sim = MerchantNormalizer.similarity(incoming.parsed.merchant, t.merchantRaw)
                    when {
                        sim == null -> reasons += "merchant unknown"
                        sim >= 0.85 -> { s += 35; reasons += "merchant matches (+35)" }
                        sim >= 0.5 -> { s += 10; reasons += "merchant partially matches (+10)" }
                        else -> dqWhy = "different merchant"
                    }
                    val inCard = incoming.parsed.cardSuffix
                    if (!inCard.isNullOrBlank() && !t.cardSuffix.isNullOrBlank()) {
                        if (inCard.takeLast(4) == t.cardSuffix.takeLast(4)) { s += 20; reasons += "same card (+20)" } else dqWhy = "different card"
                    }
                    val age = now - t.occurredAt
                    if (age <= 3 * ReconciliationConfig.DAY) { s += 15; reasons += "within 3 days (+15)" } else if (age <= 30 * ReconciliationConfig.DAY) { s += 5; reasons += "within 30 days (+5)" }
                    MatchScore(t.id, s, reasons, dqWhy)
                }
            }
        }
        return pickLink(scores, threshold = 70, soleCandidateThreshold = 60)
    }

    // ---------------------------------------------------------------- refunds

    /**
     * Finds the purchase a refund belongs to. Requires a known merchant: refunds without a merchant are
     * never auto-linked (too risky) and go to manual review.
     */
    fun matchRefund(incoming: IncomingNotification, candidates: List<Candidate>): LinkDecision {
        val money = incomingMoney(incoming) ?: return LinkDecision.Unmatched("unknown currency", emptyList())
        if (incoming.parsed.merchant.isNullOrBlank()) return LinkDecision.Unmatched("refund notification has no merchant", emptyList())
        val now = effectiveTime(incoming)
        val scores = candidates.map { c ->
            val t = c.transaction
            val reasons = mutableListOf<String>()
            val remaining = t.amount.minor - c.refundedMinor
            val sim = MerchantNormalizer.similarity(incoming.parsed.merchant, t.merchantRaw)
            when {
                t.currency != money.currency -> MatchScore(t.id, 0, reasons, "currency differs")
                t.direction != Direction.DEBIT || t.type != TransactionType.EXPENSE -> MatchScore(t.id, 0, reasons, "not a purchase")
                t.status.isVoid -> MatchScore(t.id, 0, reasons, "already ${t.status}")
                remaining < money.minor -> MatchScore(t.id, 0, reasons, "refund exceeds remaining amount")
                t.occurredAt > now -> MatchScore(t.id, 0, reasons, "after the refund")
                now - t.occurredAt > config.refundLookbackMs -> MatchScore(t.id, 0, reasons, "too old")
                sim == null || sim < 0.85 -> MatchScore(t.id, 0, reasons, "merchant differs")
                else -> {
                    var s = 60; reasons += "same merchant (+60)"
                    if (remaining == money.minor) { s += 25; reasons += "exact remaining amount (+25)" }
                    val inCard = incoming.parsed.cardSuffix
                    if (!inCard.isNullOrBlank() && !t.cardSuffix.isNullOrBlank()) {
                        if (inCard.takeLast(4) == t.cardSuffix.takeLast(4)) { s += 15; reasons += "same card (+15)" }
                        else return@map MatchScore(t.id, 0, reasons, "different card")
                    }
                    MatchScore(t.id, s.coerceAtMost(100), reasons)
                }
            }
        }
        return pickLink(scores, threshold = 85, soleCandidateThreshold = 60)
    }

    private fun pickLink(scores: List<MatchScore>, threshold: Int, soleCandidateThreshold: Int): LinkDecision {
        val valid = scores.filter { it.disqualified == null }.sortedByDescending { it.score }
        val best = valid.firstOrNull() ?: return LinkDecision.Unmatched("no matching original transaction found", scores)
        val second = valid.getOrNull(1)
        if (second == null && best.score >= soleCandidateThreshold) return LinkDecision.Link(best.candidateId, best.score, scores)
        if (best.score >= threshold && (second == null || best.score - second.score >= config.ambiguityMargin)) {
            return LinkDecision.Link(best.candidateId, best.score, scores)
        }
        return LinkDecision.Unmatched(
            if (second != null) "several possible originals — choose manually" else "match confidence too low (${best.score})",
            scores,
        )
    }

    companion object {
        /** Helper for tests and manual entry. */
        fun parseAmount(s: String) = AmountParser.parse(s)
    }
}
