package am.myfinance.categorization

import am.myfinance.core.text.MerchantNormalizer
import am.myfinance.domain.model.CategorySource

/** How far a manual category correction should reach. */
enum class CorrectionScope {
    /** Only the edited transaction. */
    CURRENT_ONLY,
    /** Also past transactions of the same merchant that were auto-categorized or uncategorized (manual choices are kept). */
    SIMILAR_HISTORICAL,
    /** Edited transaction + a rule for future transactions. History untouched. */
    FUTURE,
    /** Rule for the future + every past transaction of the same merchant, including manually categorized ones. */
    ALL_MATCHING,
}

data class TxnRef(val id: Long, val merchantRaw: String?, val categoryId: Long?, val categorySource: CategorySource)

data class CorrectionPlan(
    val updateIds: List<Long>,
    val createRule: Boolean,
    val ruleMerchantPattern: String?,
)

/**
 * Computes exactly which transactions a correction will touch. The UI shows this list (count + preview)
 * and asks for confirmation before anything historical changes — nothing is modified silently.
 */
object CorrectionPlanner {
    fun plan(scope: CorrectionScope, edited: TxnRef, newCategoryId: Long, sameMerchantHistory: List<TxnRef>): CorrectionPlan {
        val key = MerchantNormalizer.normalize(edited.merchantRaw)
        val others = if (key.isEmpty()) emptyList() else sameMerchantHistory.filter {
            it.id != edited.id && MerchantNormalizer.normalize(it.merchantRaw) == key && it.categoryId != newCategoryId
        }
        val historical = when (scope) {
            CorrectionScope.CURRENT_ONLY, CorrectionScope.FUTURE -> emptyList()
            CorrectionScope.SIMILAR_HISTORICAL -> others.filter { it.categorySource != CategorySource.MANUAL }
            CorrectionScope.ALL_MATCHING -> others
        }
        val rule = (scope == CorrectionScope.FUTURE || scope == CorrectionScope.ALL_MATCHING) && key.isNotEmpty()
        return CorrectionPlan(listOf(edited.id) + historical.map { it.id }, rule, if (rule) key else null)
    }
}
