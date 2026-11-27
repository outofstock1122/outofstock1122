package am.myfinance.data.ingest

import am.myfinance.categorization.CategorizationEngine
import am.myfinance.categorization.CategorizationInput
import am.myfinance.categorization.CategorizationResult
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.text.MerchantNormalizer
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.LinkedTransferEntity
import am.myfinance.data.db.ParseStatus
import am.myfinance.data.db.RawNotificationEntity
import am.myfinance.data.db.TransactionEntity
import am.myfinance.data.repo.Clock
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.TransactionWriter
import am.myfinance.data.repo.toDomain
import am.myfinance.domain.accounting.AccountingRules
import am.myfinance.domain.model.CategorySource
import am.myfinance.domain.model.ChangeActor
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.IncomingNotification
import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.TimeSource
import am.myfinance.domain.model.TransactionOrigin
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import am.myfinance.domain.reconciliation.Candidate
import am.myfinance.domain.reconciliation.LinkDecision
import am.myfinance.domain.reconciliation.LinkedSource
import am.myfinance.domain.reconciliation.MatchScore
import am.myfinance.domain.reconciliation.PaymentDecision
import am.myfinance.domain.reconciliation.ReconciliationEngine
import am.myfinance.notifications.MessagingSources
import am.myfinance.notifications.parser.NotificationInput
import am.myfinance.notifications.parser.ParseOutcome
import am.myfinance.notifications.parser.ParserRegistry
import am.myfinance.notifications.parser.ParserTemplate
import am.myfinance.notifications.parser.SensitiveContentFilter
import androidx.room.withTransaction
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Raised to the app layer so it can show "needs review" notifications / budget alerts. */
interface IngestionEvents {
    fun needsReview(transactionId: Long?, title: String, message: String) {}
    fun transactionRecorded(transactionId: Long) {}
}

sealed interface IngestionResult {
    data object NotMonitored : IngestionResult
    data object SenderNotAllowed : IngestionResult
    data object Sensitive : IngestionResult
    data class NotFinancial(val reason: String) : IngestionResult
    data object Duplicate : IngestionResult
    data class Failed(val rawId: Long, val reason: String) : IngestionResult
    data class Recorded(val transactionId: Long, val rawId: Long, val summary: String) : IngestionResult
}

/**
 * Notification → transaction pipeline. Each notification is processed inside ONE database transaction:
 * either everything (raw record, transaction, links, audit log) is written, or nothing is — so a crash or
 * process kill can't leave half-processed data. Re-delivery after restart is idempotent (unique index).
 */
@Singleton
class IngestionService @Inject constructor(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val writer: TransactionWriter,
    private val clock: Clock,
    private val events: IngestionEvents,
) {
    private val registry = ParserRegistry()

    suspend fun process(input: NotificationInput, notificationKey: String, requireMonitored: Boolean = true): IngestionResult {
        val source = db.sources().get(input.packageName)
        if (requireMonitored && (source == null || !source.enabled)) return IngestionResult.NotMonitored
        if (source != null && (source.isMessaging || MessagingSources.isMessagingApp(input.packageName))) {
            val senders = source.allowedSenders.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (!MessagingSources.senderAllowed(input.title, senders)) return IngestionResult.SenderNotAllowed
        }
        db.sources().touch(input.packageName, clock.now())

        val prefs = settings.current()
        val templates = db.parserTemplates().active().map { ParserTemplate(it.id, it.name, it.packageName, it.pattern, it.kind, it.defaultCurrency, it.active) }
        val result = registry.parse(input.copy(zoneId = prefs.regional.zoneId), templates)
        when (val out = result.outcome) {
            is ParseOutcome.Sensitive -> { bump(SettingsRepository.K.SENSITIVE_COUNT); return IngestionResult.Sensitive }
            is ParseOutcome.NotFinancial -> { bump(SettingsRepository.K.IGNORED_COUNT); return IngestionResult.NotFinancial(out.reason) }
            else -> Unit
        }
        val hash = contentHash(input)
        val base = RawNotificationEntity(
            sourcePackage = input.packageName, notificationKey = notificationKey, postedAt = input.postedAt, receivedAt = clock.now(),
            title = input.title?.take(200), text = SensitiveContentFilter.redact(input.body).take(1000), contentHash = hash,
            parseStatus = ParseStatus.FAILED, parserId = result.parserId, parseError = null, parsedKind = null, parsedAmount = null,
            parsedCurrency = null, parsedMerchant = null, parsedCard = null, parsedTime = null, parserConfidence = null,
            transactionId = null, decisionLog = result.attempts.joinToString("\n") { "${it.first}: ${it.second}" }, matchScore = null,
        )

        val outcome = db.withTransaction {
            val existing = db.notifications().findExact(input.packageName, notificationKey, input.postedAt, hash)
            if (existing != null) {
                // A notification that failed with an older parser version gets another chance.
                if (existing.parseStatus == ParseStatus.FAILED && result.outcome is ParseOutcome.Parsed) db.notifications().delete(existing.id)
                else return@withTransaction IngestionResult.Duplicate
            }
            when (val out = result.outcome) {
                is ParseOutcome.Failed -> {
                    val id = db.notifications().insert(base.copy(parseError = out.reason))
                    if (id <= 0) IngestionResult.Duplicate else IngestionResult.Failed(id, out.reason)
                }
                is ParseOutcome.Parsed -> {
                    val p = out.transaction
                    val rawId = db.notifications().insert(
                        base.copy(
                            parseStatus = ParseStatus.PARSED, parsedKind = p.kind, parsedAmount = p.amount.toPlainString(), parsedCurrency = p.currency,
                            parsedMerchant = p.merchant, parsedCard = p.cardSuffix, parsedTime = p.statedTime, parserConfidence = p.parserConfidence,
                        ),
                    )
                    if (rawId <= 0) return@withTransaction IngestionResult.Duplicate
                    if (CurrencyCode.ofOrNull(p.currency) == null) {
                        markRaw(rawId) { it.copy(parseStatus = ParseStatus.FAILED, parseError = "Unknown currency '${p.currency}'") }
                        return@withTransaction IngestionResult.Failed(rawId, "Unknown currency")
                    }
                    val incoming = IncomingNotification(rawId, input.packageName, input.postedAt, hash, notificationKey, p)
                    reconcile(incoming, prefs)
                }
                else -> IngestionResult.NotFinancial("unexpected")
            }
        }
        when (outcome) {
            is IngestionResult.Failed -> if (prefs.reviewNotifications) events.needsReview(null, "Notification not understood", outcome.reason)
            is IngestionResult.Recorded -> events.transactionRecorded(outcome.transactionId)
            else -> Unit
        }
        return outcome
    }

    /**
     * Re-runs stored FAILED notifications through the current parsers (after an app update adds a parser).
     * Returns how many became transactions.
     */
    suspend fun reprocessFailed(): Int {
        val failed = db.notifications().failedList()
        var n = 0
        for (r in failed) {
            val res = process(NotificationInput(r.sourcePackage, r.title, r.text, postedAt = r.postedAt), r.notificationKey, requireMonitored = false)
            if (res is IngestionResult.Recorded || res is IngestionResult.NotFinancial || res is IngestionResult.Duplicate) {
                db.notifications().get(r.id)?.takeIf { it.parseStatus == ParseStatus.FAILED }?.let { db.notifications().delete(it.id) }
            }
            if (res is IngestionResult.Recorded) n++
        }
        return n
    }

    private suspend fun bump(key: String) = settings.put(key, (settings.get(key)?.toLongOrNull() ?: 0) + 1)

    private suspend fun markRaw(id: Long, f: (RawNotificationEntity) -> RawNotificationEntity) {
        db.notifications().get(id)?.let { db.notifications().update(f(it)) }
    }

    private suspend fun candidates(entities: List<TransactionEntity>, excludeRawId: Long): List<Candidate> {
        if (entities.isEmpty()) return emptyList()
        val raws = db.notifications().forTransactions(entities.map { it.id }).filter { it.id != excludeRawId }.groupBy { it.transactionId }
        return entities.map { e ->
            Candidate(
                e.toDomain(),
                raws[e.id].orEmpty().map { LinkedSource(it.sourcePackage, it.notificationKey, it.contentHash, it.postedAt, it.parsedKind, it.parserId) },
                if (e.type == TransactionType.EXPENSE) db.transactions().refundedSum(e.id) else 0,
            )
        }
    }

    private fun log(scores: List<MatchScore>, decision: String): String = buildString {
        appendLine(decision)
        scores.forEach { s ->
            append("  #${s.candidateId}: ")
            appendLine(s.disqualified?.let { "excluded – $it" } ?: "score ${s.score} (${s.reasons.joinToString("; ")})")
        }
    }.trim()

    private suspend fun reconcile(n: IncomingNotification, prefs: am.myfinance.data.repo.AppPreferences): IngestionResult {
        val engine = ReconciliationEngine(prefs.reconciliation)
        val cfg = prefs.reconciliation
        val money = engine.incomingMoney(n)!!
        val t = engine.effectiveTime(n)
        val p = n.parsed

        when (p.kind) {
            ParsedKind.REVERSAL, ParsedKind.CANCELLATION -> {
                val ents = db.transactions().sameAmountBetween(money.minor, money.currency.code, t - cfg.reversalLookbackMs, t + cfg.sameTimeWindowMs)
                    .filter { it.direction == Direction.DEBIT }
                when (val d = engine.matchReversal(n, candidates(ents, n.rawNotificationId))) {
                    is LinkDecision.Link -> {
                        val orig = db.transactions().get(d.transactionId)!!
                        val newStatus = if (p.kind == ParsedKind.REVERSAL) TransactionStatus.REVERSED else TransactionStatus.CANCELLED
                        writer.update(orig, orig.copy(status = newStatus, settledAt = n.postedAt), "STATUS_FROM_NOTIFICATION", ChangeActor.AUTOMATIC, "${p.kind} notification matched (score ${d.score})")
                        db.notifications().link(n.rawNotificationId, orig.id)
                        markRaw(n.rawNotificationId) { it.copy(decisionLog = log(d.scores, "Applied ${p.kind} to #${orig.id}"), matchScore = d.score) }
                        return IngestionResult.Recorded(orig.id, n.rawNotificationId, "Marked #${orig.id} as $newStatus")
                    }
                    is LinkDecision.Unmatched -> {
                        val id = createTransaction(n, prefs, TransactionType.REVERSAL, Direction.CREDIT, TransactionStatus.CONFIRMED, DedupStatus.UNIQUE, null)
                        markRaw(n.rawNotificationId) { it.copy(decisionLog = log(d.scores, "Unresolved ${p.kind}: ${d.reason}")) }
                        if (prefs.reviewNotifications) events.needsReview(id, "Unresolved cancellation", "${money} – choose the original payment")
                        return IngestionResult.Recorded(id, n.rawNotificationId, "Unresolved reversal")
                    }
                }
            }
            ParsedKind.REFUND -> {
                // Same refund reported by two apps?
                val same = db.transactions().sameAmountBetween(money.minor, money.currency.code, t - cfg.maxDelayMs, t + cfg.maxDelayMs).filter { it.type == TransactionType.REFUND }
                val dup = engine.matchPayment(n, candidates(same, n.rawNotificationId))
                if (dup is PaymentDecision.ExactRepeat || dup is PaymentDecision.Merge) {
                    val target = if (dup is PaymentDecision.Merge) dup.transactionId else (dup as PaymentDecision.ExactRepeat).transactionId
                    return attach(n, target, dup.scores, "Same refund from another source", null, dup is PaymentDecision.ExactRepeat)
                }
                val ents = db.transactions().refundCandidates(money.currency.code, money.minor, t - cfg.refundLookbackMs, t)
                val d = engine.matchRefund(n, candidates(ents, n.rawNotificationId))
                val original = (d as? LinkDecision.Link)?.let { db.transactions().get(it.transactionId) }
                val id = createTransaction(n, prefs, TransactionType.REFUND, Direction.CREDIT, TransactionStatus.CONFIRMED, DedupStatus.UNIQUE, null, refundOf = original)
                if (original != null) {
                    applyRefundStatus(original.id, "Refund #$id linked automatically")
                    markRaw(n.rawNotificationId) { it.copy(decisionLog = log(d.scores, "Refund linked to #${original.id}"), matchScore = (d as LinkDecision.Link).score) }
                } else {
                    markRaw(n.rawNotificationId) { it.copy(decisionLog = log(d.scores, "Unmatched refund: ${(d as LinkDecision.Unmatched).reason}")) }
                    if (prefs.reviewNotifications) events.needsReview(id, "Refund needs linking", "$money from ${p.merchant ?: "unknown merchant"}")
                }
                return IngestionResult.Recorded(id, n.rawNotificationId, "Refund $money")
            }
            else -> Unit
        }

        val ents = db.transactions().sameAmountBetween(money.minor, money.currency.code, t - cfg.maxDelayMs, t + cfg.maxDelayMs)
        val decision = engine.matchPayment(n, candidates(ents, n.rawNotificationId))
        val (type, dir, status) = mapKind(p.kind)
        return when (decision) {
            is PaymentDecision.ExactRepeat -> attach(n, decision.transactionId, decision.scores, "Repeated notification", null, repeat = true)
            is PaymentDecision.Merge -> attach(n, decision.transactionId, decision.scores, "Merged (score ${decision.score})", decision.newStatus, repeat = false, score = decision.score)
            is PaymentDecision.PossibleDuplicate -> {
                val id = createTransaction(n, prefs, type, dir, status, DedupStatus.POSSIBLE_DUPLICATE, decision.candidateId)
                markRaw(n.rawNotificationId) { it.copy(decisionLog = log(decision.scores, "Possible duplicate of #${decision.candidateId} (score ${decision.score}) – not counted until reviewed"), matchScore = decision.score) }
                if (prefs.reviewNotifications) events.needsReview(id, "Possible duplicate payment", "$money ${p.merchant.orEmpty()} – please confirm")
                IngestionResult.Recorded(id, n.rawNotificationId, "Possible duplicate")
            }
            is PaymentDecision.New -> {
                val id = createTransaction(n, prefs, type, dir, status, DedupStatus.UNIQUE, null)
                markRaw(n.rawNotificationId) { it.copy(decisionLog = log(decision.scores, "New transaction #$id")) }
                if (p.kind == ParsedKind.TRANSFER_IN || p.kind == ParsedKind.TRANSFER_OUT) tryLinkInternalTransfer(id)
                IngestionResult.Recorded(id, n.rawNotificationId, "New $money")
            }
        }
    }

    private suspend fun attach(n: IncomingNotification, txId: Long, scores: List<MatchScore>, what: String, newStatus: TransactionStatus?, repeat: Boolean, score: Int? = null): IngestionResult {
        val old = db.transactions().get(txId)!!
        db.notifications().link(n.rawNotificationId, txId)
        markRaw(n.rawNotificationId) { it.copy(parseStatus = if (repeat) ParseStatus.REPEAT else ParseStatus.PARSED, decisionLog = log(scores, "$what → #$txId"), matchScore = score) }
        if (!repeat) {
            val p = n.parsed
            var upd = old.copy(
                status = newStatus ?: old.status,
                dedupStatus = if (old.dedupStatus == DedupStatus.UNIQUE) DedupStatus.MERGED else old.dedupStatus,
                merchantRaw = old.merchantRaw ?: p.merchant,
                cardSuffix = old.cardSuffix ?: p.cardSuffix,
                settledAt = if (newStatus == TransactionStatus.CONFIRMED) n.postedAt else old.settledAt,
            )
            if (old.timeSource == TimeSource.NOTIFICATION_POSTED && p.statedTime != null) upd = upd.copy(occurredAt = p.statedTime!!, timeSource = TimeSource.PARSED_FROM_TEXT)
            if (upd.cardId == null && upd.cardSuffix != null) upd = upd.copy(cardId = resolveCard(upd.cardSuffix, n.sourcePackage))
            upd = upd.copy(incomplete = upd.merchantRaw.isNullOrBlank() && upd.type == TransactionType.EXPENSE)
            writer.update(old, upd, "MERGED_NOTIFICATION", ChangeActor.AUTOMATIC, "$what from ${n.sourcePackage}")
        }
        return IngestionResult.Recorded(txId, n.rawNotificationId, what)
    }

    private fun mapKind(k: ParsedKind): Triple<TransactionType, Direction, TransactionStatus> = when (k) {
        ParsedKind.PURCHASE -> Triple(TransactionType.EXPENSE, Direction.DEBIT, TransactionStatus.CONFIRMED)
        ParsedKind.PENDING_HOLD -> Triple(TransactionType.EXPENSE, Direction.DEBIT, TransactionStatus.PENDING)
        ParsedKind.DECLINED -> Triple(TransactionType.EXPENSE, Direction.DEBIT, TransactionStatus.DECLINED)
        ParsedKind.REFUND -> Triple(TransactionType.REFUND, Direction.CREDIT, TransactionStatus.CONFIRMED)
        ParsedKind.REVERSAL, ParsedKind.CANCELLATION -> Triple(TransactionType.REVERSAL, Direction.CREDIT, TransactionStatus.CONFIRMED)
        ParsedKind.INCOME -> Triple(TransactionType.INCOME, Direction.CREDIT, TransactionStatus.CONFIRMED)
        ParsedKind.TRANSFER_OUT -> Triple(TransactionType.EXTERNAL_TRANSFER, Direction.DEBIT, TransactionStatus.CONFIRMED)
        ParsedKind.TRANSFER_IN -> Triple(TransactionType.EXTERNAL_TRANSFER, Direction.CREDIT, TransactionStatus.CONFIRMED)
        ParsedKind.CASH_WITHDRAWAL -> Triple(TransactionType.CASH_WITHDRAWAL, Direction.DEBIT, TransactionStatus.CONFIRMED)
        ParsedKind.COMMISSION -> Triple(TransactionType.BANK_COMMISSION, Direction.DEBIT, TransactionStatus.CONFIRMED)
        ParsedKind.LOAN_REPAYMENT -> Triple(TransactionType.LOAN_REPAYMENT, Direction.DEBIT, TransactionStatus.CONFIRMED)
        ParsedKind.CARD_REPAYMENT -> Triple(TransactionType.CREDIT_CARD_REPAYMENT, Direction.DEBIT, TransactionStatus.CONFIRMED)
    }

    private suspend fun resolveCard(suffix: String?, pkg: String): Long? {
        if (suffix.isNullOrBlank()) return null
        val cards = db.cards().bySuffix(suffix.takeLast(4))
        if (cards.size == 1) return cards.first().id
        return cards.filter { c -> c.sourcePackages.split(',').any { it.trim() == pkg } }.singleOrNull()?.id
    }

    private suspend fun createTransaction(
        n: IncomingNotification, prefs: am.myfinance.data.repo.AppPreferences, type: TransactionType, dir: Direction,
        status: TransactionStatus, dedup: DedupStatus, duplicateOf: Long?, refundOf: TransactionEntity? = null,
    ): Long {
        val p = n.parsed
        val money = Money.of(p.amount, CurrencyCode.of(p.currency))
        val cardId = resolveCard(p.cardSuffix, n.sourcePackage)
        var entity = TransactionEntity(
            amountMinor = money.minor, currency = money.currency.code, primaryAmountMinor = null, conversionRate = null,
            merchantId = null, merchantRaw = p.merchant, merchantKey = "", description = p.description,
            occurredAt = p.statedTime ?: n.postedAt, timeSource = if (p.statedTime != null) TimeSource.PARSED_FROM_TEXT else TimeSource.NOTIFICATION_POSTED,
            postedAt = n.postedAt, settledAt = null, createdAt = clock.now(), updatedAt = clock.now(),
            categoryId = null, subcategoryId = null, categorySource = CategorySource.NONE, categoryRuleId = null, categoryConfidence = 0,
            suggestedCategoryId = null, expenseGroupId = null, cardId = cardId, cardSuffix = p.cardSuffix, type = type, direction = dir,
            status = status, notes = null, excluded = false, dedupStatus = dedup, duplicateOfId = duplicateOf, origin = TransactionOrigin.NOTIFICATION,
            refundOfId = refundOf?.id, reversalOfId = null, transferPeerId = null, recurringId = null,
            incomplete = p.merchant.isNullOrBlank() && type in setOf(TransactionType.EXPENSE, TransactionType.REFUND),
            accountingKind = AccountingRules.classify(
                am.myfinance.domain.model.Transaction(amount = money, primaryAmountMinor = null, occurredAt = 0, timeSource = TimeSource.MANUAL, createdAt = 0, updatedAt = 0, type = type, direction = dir, status = status, origin = TransactionOrigin.NOTIFICATION),
            ),
        )
        entity = if (refundOf != null) {
            entity.copy(categoryId = refundOf.categoryId, subcategoryId = refundOf.subcategoryId, expenseGroupId = refundOf.expenseGroupId, categorySource = CategorySource.INHERITED, categoryConfidence = 100)
        } else {
            applyCategorization(entity, prefs)
        }
        val id = writer.insert(entity, ChangeActor.AUTOMATIC, "From ${n.sourcePackage} via ${p.parserId}")
        db.notifications().link(n.rawNotificationId, id)
        return id
    }

    /** Runs the categorization engine and assigns group. Exposed for manual entry & re-categorization. */
    suspend fun applyCategorization(e: TransactionEntity, prefs: am.myfinance.data.repo.AppPreferences): TransactionEntity {
        val idsByKey = db.categories().all().filter { it.systemKey != null }.associate { it.systemKey!! to it.id }
        val engine = CategorizationEngine(idsByKey, prefs.autoAssignThreshold)
        val key = MerchantNormalizer.normalize(e.merchantRaw)
        val merchant = if (key.isNotEmpty()) db.merchants().byKey(key) else null
        val history = if (key.isNotEmpty()) db.transactions().manualHistory(key).associate { it.key!! to it.cnt } else emptyMap()
        val r: CategorizationResult = engine.categorize(
            CategorizationInput(e.merchantRaw, e.description, e.amountMinor, e.currency, e.type, e.cardId, merchant?.defaultCategoryId, history),
            db.rules().active().map { it.toDomain() },
        )
        val groupId = r.expenseGroupId
            ?: r.categoryId?.let { db.categories().get(it)?.defaultGroupId }
            ?: db.groups().bySystemKey(prefs.defaultGroupKey)?.id
        return e.copy(
            categoryId = r.categoryId, subcategoryId = r.subcategoryId, categorySource = r.source, categoryRuleId = r.ruleId,
            categoryConfidence = r.confidence, suggestedCategoryId = r.suggestionCategoryId, expenseGroupId = e.expenseGroupId ?: groupId,
        )
    }

    suspend fun applyRefundStatus(originalId: Long, reason: String) {
        val orig = db.transactions().get(originalId) ?: return
        val refunded = db.transactions().refundedSum(originalId)
        val st = AccountingRules.refundStatus(orig.amountMinor, refunded, orig.status)
        if (st != orig.status) writer.update(orig, orig.copy(status = st), "REFUND_STATUS", ChangeActor.AUTOMATIC, reason)
    }

    /**
     * Auto-links two sides of a transfer between the user's OWN registered cards (same amount/currency,
     * opposite direction, different cards, within 30 minutes). Anything less certain is left as a
     * "potential internal transfer" in Data Quality.
     */
    suspend fun tryLinkInternalTransfer(id: Long) {
        val t = db.transactions().get(id) ?: return
        if (t.cardId == null || t.transferPeerId != null) return
        val own = db.cards().all().filter { it.isOwn }.map { it.id }.toSet()
        if (t.cardId !in own) return
        val window = 30 * 60_000L
        val peers = db.transactions().sameAmountBetween(t.amountMinor, t.currency, t.occurredAt - window, t.occurredAt + window).filter {
            it.id != t.id && it.type == TransactionType.EXTERNAL_TRANSFER && it.direction != t.direction &&
                it.transferPeerId == null && it.cardId != null && it.cardId in own && it.cardId != t.cardId
        }
        val peer = peers.singleOrNull() ?: return
        val (out, inc) = if (t.direction == Direction.DEBIT) t to peer else peer to t
        db.transfers().insert(LinkedTransferEntity(0, out.id, inc.id, clock.now(), manual = false))
        writer.update(out, out.copy(type = TransactionType.INTERNAL_TRANSFER, transferPeerId = inc.id), "TRANSFER_LINKED", ChangeActor.AUTOMATIC, "Both sides are your own cards")
        writer.update(inc, inc.copy(type = TransactionType.INTERNAL_TRANSFER, transferPeerId = out.id), "TRANSFER_LINKED", ChangeActor.AUTOMATIC, "Both sides are your own cards")
    }

    companion object {
        fun contentHash(input: NotificationInput): String {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(input.packageName.toByteArray()); md.update(0)
            md.update(input.title.orEmpty().toByteArray()); md.update(0)
            md.update(input.body.toByteArray())
            return md.digest().take(16).joinToString("") { "%02x".format(it) }
        }
    }
}
