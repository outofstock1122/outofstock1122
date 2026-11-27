package am.myfinance.data.repo

import am.myfinance.categorization.CorrectionPlan
import am.myfinance.categorization.CorrectionPlanner
import am.myfinance.categorization.CorrectionScope
import am.myfinance.categorization.TxnRef
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.text.MerchantNormalizer
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.CategorizationRuleEntity
import am.myfinance.data.db.LinkedTransferEntity
import am.myfinance.data.db.TransactionEntity
import am.myfinance.data.ingest.IngestionService
import am.myfinance.domain.accounting.AccountingRules
import am.myfinance.domain.model.CategorizationRule
import am.myfinance.domain.model.CategorySource
import am.myfinance.domain.model.ChangeActor
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.TimeSource
import am.myfinance.domain.model.TransactionOrigin
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import androidx.room.withTransaction
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

/** Thrown when an operation would violate financial integrity; the message is shown to the user. */
class ValidationException(message: String) : Exception(message)

data class ManualTransaction(
    val amount: BigDecimal,
    val currency: String,
    val merchant: String?,
    val occurredAt: Long,
    val type: TransactionType,
    val direction: Direction = AccountingRules.defaultDirection(type),
    val status: TransactionStatus = TransactionStatus.CONFIRMED,
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val groupId: Long? = null,
    val cardId: Long? = null,
    val notes: String? = null,
)

data class CategoryChangePreview(val plan: CorrectionPlan, val affected: List<TransactionEntity>)

@Singleton
class TransactionService @Inject constructor(
    private val db: AppDatabase,
    private val writer: TransactionWriter,
    private val ingestion: IngestionService,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    private suspend fun require(id: Long) = db.transactions().get(id) ?: throw ValidationException("Transaction #$id no longer exists")

    suspend fun addManual(m: ManualTransaction): Long = db.withTransaction {
        if (m.amount.signum() <= 0) throw ValidationException("Amount must be positive")
        val cur = CurrencyCode.ofOrNull(m.currency) ?: throw ValidationException("Invalid currency")
        val money = Money.of(m.amount, cur)
        val card = m.cardId?.let { id -> db.cards().all().firstOrNull { it.id == id } }
        var e = TransactionEntity(
            amountMinor = money.minor, currency = cur.code, primaryAmountMinor = null, conversionRate = null, merchantId = null,
            merchantRaw = m.merchant?.trim()?.ifBlank { null }, merchantKey = "", description = null, occurredAt = m.occurredAt,
            timeSource = TimeSource.MANUAL, postedAt = null, settledAt = null, createdAt = clock.now(), updatedAt = clock.now(),
            categoryId = m.categoryId, subcategoryId = m.subcategoryId, categorySource = if (m.categoryId != null) CategorySource.MANUAL else CategorySource.NONE,
            categoryRuleId = null, categoryConfidence = if (m.categoryId != null) 100 else 0, suggestedCategoryId = null, expenseGroupId = m.groupId,
            cardId = m.cardId, cardSuffix = card?.lastFour, type = m.type, direction = m.direction, status = m.status, notes = m.notes,
            excluded = false, dedupStatus = DedupStatus.UNIQUE, duplicateOfId = null, origin = TransactionOrigin.MANUAL, refundOfId = null,
            reversalOfId = null, transferPeerId = null, recurringId = null, incomplete = false, accountingKind = am.myfinance.domain.model.AccountingKind.NONE,
        )
        if (m.categoryId == null) e = ingestion.applyCategorization(e, settings.current())
        if (e.expenseGroupId == null) e = e.copy(expenseGroupId = db.groups().bySystemKey(settings.current().defaultGroupKey)?.id)
        writer.insert(e, ChangeActor.MANUAL, "Added manually")
    }

    /** Generic manual edit of non-structural fields (amount/date/merchant/notes/type/status/group/card/category). */
    suspend fun edit(id: Long, reason: String? = null, change: (TransactionEntity) -> TransactionEntity) = db.withTransaction {
        val old = require(id)
        var new = change(old)
        if (new.amountMinor <= 0) throw ValidationException("Amount must be positive")
        if (new.categoryId != old.categoryId) new = new.copy(categorySource = CategorySource.MANUAL, categoryRuleId = null, categoryConfidence = 100)
        if (new.merchantRaw != old.merchantRaw) new = new.copy(merchantId = null, incomplete = new.merchantRaw.isNullOrBlank() && new.type == TransactionType.EXPENSE)
        if (new.cardId != old.cardId) new = new.copy(cardSuffix = new.cardId?.let { cid -> db.cards().all().firstOrNull { it.id == cid }?.lastFour } ?: new.cardSuffix)
        writer.update(old, new, "EDITED", ChangeActor.MANUAL, reason)
        if (old.refundOfId != null) ingestion.applyRefundStatus(old.refundOfId, "Refund edited")
    }

    // ---------------------------------------------------------------- categories

    suspend fun previewCategoryChange(id: Long, newCategoryId: Long, scope: CorrectionScope): CategoryChangePreview {
        val t = require(id)
        val history = if (t.merchantKey.isNotEmpty()) db.transactions().byMerchantKey(t.merchantKey) else emptyList()
        val plan = CorrectionPlanner.plan(scope, ref(t), newCategoryId, history.map { ref(it) })
        val affected = db.transactions().getMany(plan.updateIds.filter { it != id })
        return CategoryChangePreview(plan, affected)
    }

    private fun ref(t: TransactionEntity) = TxnRef(t.id, t.merchantRaw, t.categoryId, t.categorySource)

    /** Applies a previewed correction; the UI must have shown [previewCategoryChange] and obtained confirmation. */
    suspend fun applyCategoryChange(
        id: Long, newCategoryId: Long, subcategoryId: Long?, scope: CorrectionScope,
        actor: ChangeActor = ChangeActor.MANUAL, reason: String = "Category corrected",
    ): CorrectionPlan = db.withTransaction {
        val preview = previewCategoryChange(id, newCategoryId, scope)
        val category = db.categories().get(newCategoryId) ?: throw ValidationException("Category not found")
        var ruleId: Long? = null
        if (preview.plan.createRule) {
            val existing = db.rules().all().firstOrNull { it.createdFromCorrection && MerchantNormalizer.normalize(it.merchantPattern) == preview.plan.ruleMerchantPattern && it.matchMode == CategorizationRule.MatchMode.EQUALS }
            ruleId = if (existing != null) {
                db.rules().update(existing.copy(categoryId = newCategoryId, subcategoryId = subcategoryId, active = true)); existing.id
            } else {
                db.rules().insert(
                    CategorizationRuleEntity(
                        0, "${require(id).merchantRaw ?: preview.plan.ruleMerchantPattern} → ${category.name}", preview.plan.ruleMerchantPattern,
                        CategorizationRule.MatchMode.EQUALS, null, null, null, null, null, null, newCategoryId, subcategoryId, null, 100, true, true, clock.now(),
                    ),
                )
            }
        }
        for (txId in preview.plan.updateIds) {
            val old = db.transactions().get(txId) ?: continue
            val isEdited = txId == id
            val groupId = old.expenseGroupId ?: category.defaultGroupId
            writer.update(
                old,
                old.copy(
                    categoryId = newCategoryId, subcategoryId = if (isEdited) subcategoryId else old.subcategoryId.takeIf { old.categoryId == newCategoryId },
                    categorySource = if (isEdited || ruleId == null) CategorySource.MANUAL else CategorySource.RULE, categoryRuleId = ruleId,
                    categoryConfidence = 100, expenseGroupId = groupId,
                ),
                if (isEdited) "CATEGORY_CHANGED" else "CATEGORY_BULK_CHANGED", actor,
                if (isEdited) reason else "$reason (scope ${scope.name} from #$id)",
            )
        }
        preview.plan
    }

    // ---------------------------------------------------------------- lifecycle

    suspend fun setExcluded(id: Long, excluded: Boolean) = edit(id, if (excluded) "Excluded from calculations" else "Included in calculations") { it.copy(excluded = excluded) }

    /** Deletes a transaction. Its notifications stay (unlinked) so the same notification can't recreate it. */
    suspend fun delete(id: Long, reason: String = "Deleted by user") = db.withTransaction {
        val t = require(id)
        db.transactions().refundsOf(id).forEach { r -> writer.update(r, r.copy(refundOfId = null), "REFUND_UNLINKED", ChangeActor.MANUAL, "Original deleted") }
        t.transferPeerId?.let { peerId -> db.transactions().get(peerId)?.let { p -> writer.update(p, p.copy(transferPeerId = null, type = TransactionType.EXTERNAL_TRANSFER), "TRANSFER_UNLINKED", ChangeActor.MANUAL, "Peer deleted") } }
        db.transfers().unlink(id)
        writer.delete(t, ChangeActor.MANUAL, reason)
        t.refundOfId?.let { ingestion.applyRefundStatus(it, "Refund deleted") }
    }

    /** Merges [otherId] into [keepId]: one purchase reported twice. Amount and currency must match. */
    suspend fun merge(keepId: Long, otherId: Long, actor: ChangeActor = ChangeActor.MANUAL, reason: String = "Merged manually") = db.withTransaction {
        if (keepId == otherId) throw ValidationException("Cannot merge a transaction with itself")
        val keep = require(keepId); val other = require(otherId)
        if (keep.currency != other.currency || keep.amountMinor != other.amountMinor) throw ValidationException("Only transactions with the same amount and currency can be merged")
        if (keep.direction != other.direction) throw ValidationException("Cannot merge a debit with a credit")
        db.notifications().relink(otherId, keepId)
        db.transactions().refundsOf(otherId).forEach { r -> writer.update(r, r.copy(refundOfId = keepId), "REFUND_RELINKED", actor, "Original merged") }
        writer.update(
            keep,
            keep.copy(
                dedupStatus = DedupStatus.MERGED, merchantRaw = keep.merchantRaw ?: other.merchantRaw, cardId = keep.cardId ?: other.cardId,
                cardSuffix = keep.cardSuffix ?: other.cardSuffix, categoryId = keep.categoryId ?: other.categoryId,
                notes = listOfNotNull(keep.notes, other.notes).distinct().joinToString("\n").ifBlank { null },
            ),
            "MERGED", actor, "$reason (absorbed #$otherId)",
        )
        writer.delete(other, actor, "$reason into #$keepId")
    }

    /** Splits one notification off a merged transaction into its own transaction (wrongly merged). */
    suspend fun separate(txId: Long, rawNotificationId: Long): Long = db.withTransaction {
        val t = require(txId)
        val raws = db.notifications().forTransaction(txId)
        if (raws.size < 2) throw ValidationException("A transaction with a single notification cannot be separated")
        val raw = raws.firstOrNull { it.id == rawNotificationId } ?: throw ValidationException("Notification does not belong to this transaction")
        val amount = raw.parsedAmount?.let { BigDecimal(it) } ?: throw ValidationException("Notification has no parsed amount")
        val money = Money.of(amount, CurrencyCode.of(raw.parsedCurrency ?: t.currency))
        val copy = t.copy(
            id = 0, amountMinor = money.minor, currency = money.currency.code, merchantRaw = raw.parsedMerchant ?: t.merchantRaw, merchantId = null,
            cardSuffix = raw.parsedCard ?: t.cardSuffix, occurredAt = raw.parsedTime ?: raw.postedAt, postedAt = raw.postedAt,
            dedupStatus = DedupStatus.CONFIRMED_DISTINCT, duplicateOfId = null, notes = null, refundOfId = null, transferPeerId = null,
            createdAt = clock.now(),
        )
        val newId = writer.insert(copy, ChangeActor.MANUAL, "Separated from #$txId")
        db.notifications().link(rawNotificationId, newId)
        val remaining = raws.size - 1
        writer.update(t, t.copy(dedupStatus = if (remaining > 1) DedupStatus.MERGED else DedupStatus.CONFIRMED_DISTINCT), "SEPARATED", ChangeActor.MANUAL, "Notification moved to #$newId")
        newId
    }

    /** Review queue decision for a POSSIBLE_DUPLICATE transaction. */
    suspend fun resolveDuplicate(id: Long, isDuplicate: Boolean) = db.withTransaction {
        val t = require(id)
        if (t.dedupStatus != DedupStatus.POSSIBLE_DUPLICATE) throw ValidationException("Transaction is not awaiting duplicate review")
        if (isDuplicate) {
            val target = t.duplicateOfId?.let { db.transactions().get(it) } ?: throw ValidationException("Original transaction no longer exists")
            merge(target.id, t.id, ChangeActor.MANUAL, "Duplicate confirmed")
        } else {
            writer.update(t, t.copy(dedupStatus = DedupStatus.CONFIRMED_DISTINCT), "DUPLICATE_REJECTED", ChangeActor.MANUAL, "Confirmed as a separate purchase")
        }
    }

    suspend fun linkRefund(refundId: Long, originalId: Long) = db.withTransaction {
        val r = require(refundId); val o = require(originalId)
        if (r.type != TransactionType.REFUND) throw ValidationException("Selected transaction is not a refund")
        if (o.direction != Direction.DEBIT) throw ValidationException("Refunds can only be linked to payments")
        if (r.currency != o.currency) throw ValidationException("Refund and purchase currencies differ")
        val already = db.transactions().refundedSum(originalId) - (if (r.refundOfId == originalId) r.amountMinor else 0)
        if (already + r.amountMinor > o.amountMinor) throw ValidationException("Refunds would exceed the original amount")
        val prev = r.refundOfId
        writer.update(r, r.copy(refundOfId = originalId, categoryId = o.categoryId, expenseGroupId = o.expenseGroupId, categorySource = CategorySource.INHERITED), "REFUND_LINKED", ChangeActor.MANUAL, "Linked to #$originalId")
        ingestion.applyRefundStatus(originalId, "Refund #$refundId linked")
        prev?.takeIf { it != originalId }?.let { ingestion.applyRefundStatus(it, "Refund #$refundId moved") }
    }

    suspend fun unlinkRefund(refundId: Long) = db.withTransaction {
        val r = require(refundId)
        val prev = r.refundOfId ?: return@withTransaction
        writer.update(r, r.copy(refundOfId = null), "REFUND_UNLINKED", ChangeActor.MANUAL, null)
        ingestion.applyRefundStatus(prev, "Refund #$refundId unlinked")
    }

    /** Applies an unresolved reversal/cancellation record to the payment it cancels. */
    suspend fun resolveReversal(reversalId: Long, originalId: Long, cancelled: Boolean = false) = db.withTransaction {
        val rv = require(reversalId); val o = require(originalId)
        if (rv.type != TransactionType.REVERSAL) throw ValidationException("Not a reversal record")
        if (rv.currency != o.currency || rv.amountMinor != o.amountMinor) throw ValidationException("Reversal amount must equal the original payment")
        writer.update(o, o.copy(status = if (cancelled) TransactionStatus.CANCELLED else TransactionStatus.REVERSED), "STATUS_CHANGED", ChangeActor.MANUAL, "Reversal #$reversalId applied")
        writer.update(rv, rv.copy(reversalOfId = originalId), "REVERSAL_LINKED", ChangeActor.MANUAL, null)
    }

    suspend fun linkTransfer(aId: Long, bId: Long) = db.withTransaction {
        val a = require(aId); val b = require(bId)
        if (a.direction == b.direction) throw ValidationException("A transfer needs one outgoing and one incoming side")
        if (a.currency != b.currency) throw ValidationException("Cross-currency transfers must be linked as two transactions with an explicit rate")
        if (a.transferPeerId != null || b.transferPeerId != null) throw ValidationException("One side is already linked")
        val (out, inc) = if (a.direction == Direction.DEBIT) a to b else b to a
        db.transfers().insert(LinkedTransferEntity(0, out.id, inc.id, clock.now(), manual = true))
        writer.update(out, out.copy(type = TransactionType.INTERNAL_TRANSFER, transferPeerId = inc.id), "TRANSFER_LINKED", ChangeActor.MANUAL, null)
        writer.update(inc, inc.copy(type = TransactionType.INTERNAL_TRANSFER, transferPeerId = out.id), "TRANSFER_LINKED", ChangeActor.MANUAL, null)
    }

    /** Marks a single transaction as an internal transfer without a visible counterpart (e.g. to own account at another bank). */
    suspend fun markInternalTransfer(id: Long) = edit(id, "Marked as internal transfer") { it.copy(type = TransactionType.INTERNAL_TRANSFER) }

    suspend fun unlinkTransfer(id: Long) = db.withTransaction {
        val t = require(id)
        val peer = t.transferPeerId?.let { db.transactions().get(it) }
        db.transfers().unlink(id)
        writer.update(t, t.copy(transferPeerId = null, type = TransactionType.EXTERNAL_TRANSFER), "TRANSFER_UNLINKED", ChangeActor.MANUAL, null)
        peer?.let { writer.update(it, it.copy(transferPeerId = null, type = TransactionType.EXTERNAL_TRANSFER), "TRANSFER_UNLINKED", ChangeActor.MANUAL, null) }
    }

    /** Re-applies accounting + conversion to all rows (after policy, primary currency or rate changes). Never alters amounts. */
    suspend fun recomputeAll(reason: String) {
        var offset = 0
        while (true) {
            val page = db.transactions().page(500, offset)
            if (page.isEmpty()) break
            db.withTransaction {
                page.forEach { old ->
                    val prepared = writer.prepare(old)
                    if (prepared.accountingKind != old.accountingKind || prepared.primaryAmountMinor != old.primaryAmountMinor) {
                        db.transactions().update(prepared)
                        writer.log(old.id, "RECOMPUTED", "primaryAmount/accounting", "${old.primaryAmountMinor}/${old.accountingKind}", "${prepared.primaryAmountMinor}/${prepared.accountingKind}", ChangeActor.AUTOMATIC, reason)
                    }
                }
            }
            offset += page.size
        }
    }
}
