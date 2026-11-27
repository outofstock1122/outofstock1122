package am.myfinance.data.ai

import am.myfinance.ai.AiException
import am.myfinance.ai.AiFinding
import am.myfinance.ai.AiGateway
import am.myfinance.ai.AiSettings
import am.myfinance.ai.AiStore
import am.myfinance.ai.AiTransaction
import am.myfinance.ai.AuditItem
import am.myfinance.ai.AuditPlanner
import am.myfinance.ai.IssueType
import am.myfinance.ai.LlmRequest
import am.myfinance.ai.Prompts
import am.myfinance.ai.RecommendedAction
import am.myfinance.ai.RefMap
import am.myfinance.ai.ResponseValidator
import am.myfinance.ai.Sanitizer
import am.myfinance.ai.Severity
import am.myfinance.ai.SuggestionField
import am.myfinance.ai.UsageState
import am.myfinance.analytics.AnomalyDetector
import am.myfinance.categorization.CorrectionScope
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.data.db.AiAuditRunEntity
import am.myfinance.data.db.AiAuditStateEntity
import am.myfinance.data.db.AiCacheEntity
import am.myfinance.data.db.AiFindingEntity
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.FindingStatus
import am.myfinance.data.db.TransactionEntity
import am.myfinance.data.repo.Clock
import am.myfinance.data.repo.RecurringRepository
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.TransactionService
import am.myfinance.data.repo.TransactionWriter
import am.myfinance.data.repo.ValidationException
import am.myfinance.domain.model.AccountingKind
import am.myfinance.domain.model.ChangeActor
import am.myfinance.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Room-backed [AiStore]. */
@Singleton
class RoomAiStore @Inject constructor(private val db: AppDatabase, private val settings: SettingsRepository, private val clock: Clock) : AiStore {
    override suspend fun settings(): AiSettings = settings.current().ai
    override suspend fun setDisabledByBudget(disabled: Boolean) = settings.put(SettingsRepository.K.AI_DISABLED_BUDGET, disabled)
    override suspend fun usage(): UsageState? = settings.usage()
    override suspend fun saveUsage(state: UsageState) = settings.saveUsage(state)
    override suspend fun cached(key: String): String? = db.ai().cached(key)
    override suspend fun putCache(key: String, value: String) = db.ai().putCache(AiCacheEntity(key, value, clock.now()))
}

data class AuditOutcome(val runId: Long, val analyzed: Int, val findings: Int, val rejected: Int, val error: String?)

/**
 * AI auditing and suggestion workflow. The AI only *proposes*; every accepted change runs through
 * [TransactionService] (validation + audit log) and is attributed to the user's approval.
 */
@Singleton
class AiRepository @Inject constructor(
    private val db: AppDatabase,
    private val gateway: AiGateway,
    private val settings: SettingsRepository,
    private val service: TransactionService,
    private val recurring: RecurringRepository,
    private val writer: TransactionWriter,
    private val clock: Clock,
) {
    val openFindings: Flow<List<AiFindingEntity>> = db.ai().observeOpen()
    val allFindings: Flow<List<AiFindingEntity>> = db.ai().observeAll()
    val runs: Flow<List<AiAuditRunEntity>> = db.ai().observeRuns()
    val decisions = db.auditLog().observeAiDecisions()

    private suspend fun anonymize(txs: List<TransactionEntity>, refs: RefMap): List<AiTransaction> {
        val zone = settings.current().regional.zoneId
        val cats = db.categories().all().associateBy { it.id }
        return txs.map { t ->
            val merchant = t.merchantId?.let { db.merchants().get(it) }?.let { it.displayName ?: it.originalName } ?: t.merchantRaw
            AiTransaction(
                ref = refs.refFor(t.id),
                date = Instant.ofEpochMilli(t.occurredAt).atZone(zone).toLocalDate().toString(),
                amount = Money(t.amountMinor, CurrencyCode.of(t.currency)).decimal.toPlainString(),
                currency = t.currency,
                merchant = Sanitizer.clean(merchant),
                category = t.categoryId?.let { cats[it]?.name },
                type = t.type.name,
                status = t.status.name,
            )
        }
    }

    private fun fingerprint(t: TransactionEntity) = AuditPlanner.fingerprint(t.amountMinor, t.currency, t.merchantRaw, t.categoryId, t.type, t.status, t.occurredAt / 86_400_000)

    /**
     * Audits new/changed/unresolved transactions (or a forced date range). Deterministic local checks always run;
     * the AI part runs only when AI is enabled and permitted.
     */
    suspend fun runAudit(trigger: String, fromMillis: Long? = null, toMillis: Long? = null, force: Boolean = false): AuditOutcome {
        val runId = db.ai().insertRun(AiAuditRunEntity(0, clock.now(), null, trigger, 0, 0, 0, "RUNNING", null))
        var findings = 0; var rejected = 0; var analyzed = 0; var error: String? = null
        try {
            val txs = if (fromMillis != null && toMillis != null) db.transactions().between(fromMillis, toMillis)
            else db.transactions().changedSince(settings.get(SettingsRepository.K.AI_LAST_AUDIT)?.toLongOrNull() ?: 0, db.ai().unresolvedTransactionIds(), 2000)
            val relevant = txs.filter { !it.excluded }
            findings += localChecks(relevant, runId)

            if (gateway.canUseAi()) {
                val last = db.ai().states().associate { it.transactionId to it.fingerprint }
                val selected = AuditPlanner.select(relevant.map { AuditItem(it.id, fingerprint(it)) }, last, db.ai().unresolvedTransactionIds().toSet(), force)
                val byId = relevant.associateBy { it.id }
                val catNames = db.categories().all().filter { !it.archived }.map { it.name }
                for (batch in AuditPlanner.batches(selected)) {
                    val refs = RefMap()
                    val payload = anonymize(batch.mapNotNull { byId[it] }, refs)
                    val resp = gateway.request(LlmRequest(Prompts.AUDIT_SYSTEM, Prompts.audit(payload, catNames, TransactionType.entries.map { it.name })))
                    val report = ResponseValidator(refs, catNames.toSet(), TransactionType.entries.map { it.name }.toSet()).audit(resp.text)
                    rejected += report.rejected.size
                    report.accepted.forEach { if (store(it, runId, "AI")) findings++ }
                    batch.forEach { id -> byId[id]?.let { db.ai().putState(AiAuditStateEntity(id, fingerprint(it), clock.now())) } }
                    analyzed += batch.size
                }
            }
            settings.put(SettingsRepository.K.AI_LAST_AUDIT, clock.now())
        } catch (e: AiException) {
            error = e.message ?: e.javaClass.simpleName
        }
        db.ai().updateRun(AiAuditRunEntity(runId, clock.now() - 1, clock.now(), trigger, analyzed, findings, rejected, if (error == null) "DONE" else "FAILED", error))
        return AuditOutcome(runId, analyzed, findings, rejected, error)
    }

    /** Deterministic checks (no AI): repeated charges and outlier amounts. */
    private suspend fun localChecks(txs: List<TransactionEntity>, runId: Long): Int {
        val expenses = txs.filter { it.accountingKind == AccountingKind.EXPENSE && it.primaryAmountMinor != null }
        if (expenses.isEmpty()) return 0
        val hist = db.transactions().between(expenses.minOf { it.occurredAt } - 365L * 86_400_000, clock.now())
            .filter { it.accountingKind == AccountingKind.EXPENSE && it.primaryAmountMinor != null }
        fun AnomalyDetector.Txn.base() = this
        val toTx = { t: TransactionEntity -> AnomalyDetector.Txn(t.id, t.merchantKey, t.categoryId, t.primaryAmountMinor!!, t.occurredAt, t.recurringId != null) }
        var n = 0
        AnomalyDetector.repeatedCharges(expenses.map(toTx)).forEach { f ->
            if (store(AiFinding(f.transactionIds[1], IssueType.POSSIBLE_DUPLICATE, SuggestionField.NONE, null, f.transactionIds[0], f.explanation, 60, Severity.MEDIUM, RecommendedAction.REVIEW_DUPLICATE), runId, "LOCAL")) n++
        }
        AnomalyDetector.largePurchases(hist.map(toTx), expenses.map(toTx)).forEach { f ->
            if (store(AiFinding(f.transactionIds[0], IssueType.SUSPICIOUS_AMOUNT, SuggestionField.NONE, null, null, f.explanation, 70, if (f.severity > 1) Severity.HIGH else Severity.MEDIUM, RecommendedAction.VERIFY_AMOUNT), runId, "LOCAL")) n++
        }
        return n
    }

    /** Stores a finding unless an equivalent one is already open or was rejected before for the same transaction. */
    private suspend fun store(f: AiFinding, runId: Long, engine: String): Boolean {
        if (db.ai().openFinding(f.transactionId, f.issue.name) != null) return false
        if (db.transactions().get(f.transactionId) == null) return false
        db.ai().insertFinding(
            AiFindingEntity(0, runId, f.transactionId, f.issue.name, f.field.name, f.suggestedValue, f.relatedTransactionId, f.explanation,
                f.confidence, f.severity.name, f.action.name, FindingStatus.OPEN, engine, clock.now(), null, null),
        )
        return true
    }

    /** Asks the AI to suggest categories for uncategorized transactions; results are stored as OPEN suggestions only. */
    suspend fun suggestCategories(limit: Int = 40): Int {
        if (!gateway.canUseAi()) throw AiException.Unavailable("AI is not enabled")
        val txs = db.transactions().rows(am.myfinance.data.repo.TransactionQueryBuilder.build(am.myfinance.data.repo.TransactionFilter(onlyUncategorized = true), limit))
            .mapNotNull { db.transactions().get(it.id) }
        if (txs.isEmpty()) return 0
        val refs = RefMap()
        val cats = db.categories().all().filter { !it.archived && it.systemKey != "uncategorized" }
        val examples = db.rules().active().take(40).mapNotNull { r -> r.merchantPattern?.let { "$it → ${cats.firstOrNull { c -> c.id == r.categoryId }?.name}" } }
        val resp = gateway.request(LlmRequest(Prompts.CATEGORIZE_SYSTEM, Prompts.categorize(anonymize(txs, refs), cats.map { it.name }, examples)))
        val report = ResponseValidator(refs, cats.map { it.name }.toSet(), emptySet()).categories(resp.text)
        var n = 0
        for ((txId, cat, meta) in report.accepted) {
            if (store(AiFinding(txId, IssueType.INCORRECT_CATEGORY, SuggestionField.CATEGORY, cat, null, meta.second, meta.first, Severity.LOW, RecommendedAction.CHANGE_CATEGORY), 0, "AI")) n++
        }
        return n
    }

    /**
     * User accepts a suggestion (optionally with an edited value). Only allowed fields can change, and every
     * change goes through the normal validated service methods.
     */
    suspend fun accept(findingId: Long, editedValue: String? = null, scope: CorrectionScope = CorrectionScope.CURRENT_ONLY) {
        val f = db.ai().finding(findingId) ?: throw ValidationException("Suggestion not found")
        if (f.status != FindingStatus.OPEN) throw ValidationException("Suggestion already resolved")
        val tx = db.transactions().get(f.transactionId) ?: throw ValidationException("Transaction no longer exists")
        val value = editedValue ?: f.suggestedValue
        val reason = "AI suggestion #$findingId accepted by user" + if (editedValue != null) " (edited)" else ""
        when (SuggestionField.valueOf(f.field)) {
            SuggestionField.CATEGORY -> {
                val cat = db.categories().all().firstOrNull { it.name == value && !it.archived } ?: throw ValidationException("Category '$value' does not exist")
                service.applyCategoryChange(tx.id, cat.id, null, scope, ChangeActor.MANUAL, reason)
            }
            SuggestionField.TYPE -> {
                val type = TransactionType.entries.firstOrNull { it.name == value } ?: throw ValidationException("Invalid type")
                if (type == TransactionType.INTERNAL_TRANSFER) service.markInternalTransfer(tx.id) else service.edit(tx.id, reason) { it.copy(type = type) }
            }
            SuggestionField.MERCHANT_DISPLAY_NAME -> {
                val m = tx.merchantId?.let { db.merchants().get(it) } ?: throw ValidationException("Transaction has no merchant record")
                if (value.isNullOrBlank()) throw ValidationException("Empty name")
                db.merchants().update(m.copy(displayName = value.trim()))
            }
            SuggestionField.RECURRING -> recurring.markRecurring(tx.id)
            SuggestionField.NONE -> when (IssueType.valueOf(f.issue)) {
                // A duplicate is merged only via the validated merge (same amount, currency, direction).
                IssueType.POSSIBLE_DUPLICATE -> f.relatedTransactionId?.let { service.merge(it, tx.id, ChangeActor.MANUAL, reason) }
                IssueType.POSSIBLE_INTERNAL_TRANSFER -> service.markInternalTransfer(tx.id)
                else -> Unit // acknowledgement only
            }
        }
        db.ai().updateFinding(f.copy(status = FindingStatus.ACCEPTED, resolvedAt = clock.now(), resolutionNote = editedValue?.let { "edited: $it" }))
        if (db.transactions().get(f.transactionId) != null) writer.log(f.transactionId, "AI_ACCEPTED", f.field, null, value, ChangeActor.MANUAL, "${f.issue}: ${f.explanation.take(200)}")
    }

    suspend fun reject(findingId: Long, note: String? = null) {
        val f = db.ai().finding(findingId) ?: return
        db.ai().updateFinding(f.copy(status = FindingStatus.REJECTED, resolvedAt = clock.now(), resolutionNote = note))
        writer.log(f.transactionId, "AI_REJECTED", f.field, null, f.suggestedValue, ChangeActor.MANUAL, "${f.issue}: ${f.explanation.take(200)}")
    }

    /** Re-check: clears audit fingerprints so the next audit re-analyses the transaction(s). */
    suspend fun recheck(transactionId: Long): AuditOutcome {
        val t = db.transactions().get(transactionId) ?: throw ValidationException("Not found")
        return runAudit("RECHECK", t.occurredAt, t.occurredAt + 1, force = true)
    }

    suspend fun deleteHistory() {
        db.ai().clearFindings(); db.ai().clearRuns(); db.ai().clearState(); db.ai().clearCache()
    }
}
