package am.myfinance.categorization

import am.myfinance.core.text.MerchantNormalizer
import am.myfinance.domain.model.CategorizationRule
import am.myfinance.domain.model.CategorySource
import am.myfinance.domain.model.TransactionType

/** What the engine knows about a transaction. */
data class CategorizationInput(
    val merchantRaw: String?,
    val description: String?,
    val amountMinor: Long,
    val currency: String,
    val type: TransactionType,
    val cardId: Long?,
    /** Default category configured on the merchant record, if any. */
    val merchantDefaultCategoryId: Long?,
    /** Manual categorizations previously made for the same normalized merchant: categoryId → count. */
    val manualHistory: Map<Long, Int> = emptyMap(),
)

data class CategorizationResult(
    val categoryId: Long?,
    val subcategoryId: Long? = null,
    val expenseGroupId: Long? = null,
    val source: CategorySource,
    val ruleId: Long? = null,
    /** 0..100 */
    val confidence: Int,
    val explanation: String,
    /** Best guess even when below threshold — shown as a hint, never applied automatically. */
    val suggestionCategoryId: Long? = null,
) {
    companion object {
        fun none(reason: String, suggestion: Long? = null, confidence: Int = 0) =
            CategorizationResult(null, source = CategorySource.NONE, confidence = confidence, explanation = reason, suggestionCategoryId = suggestion)
    }
}

/**
 * Offline, deterministic categorization. Order of evidence:
 *  1. user rules (by priority)  2. merchant default  3. type (transfers, cash, loans)
 *  4. user's own past corrections  5. built-in keyword dictionary.
 * Results below [autoAssignThreshold] are not applied: the transaction stays Uncategorized with a suggestion.
 */
class CategorizationEngine(
    /** Category id for each system key (from the database). */
    private val categoryIdByKey: Map<String, Long>,
    private val autoAssignThreshold: Int = 60,
) {
    fun categorize(input: CategorizationInput, rules: List<CategorizationRule>): CategorizationResult {
        val normalized = MerchantNormalizer.normalize(input.merchantRaw)

        // 1. user rules
        rules.filter { it.active }
            .sortedWith(compareByDescending<CategorizationRule> { it.priority }.thenByDescending { specificity(it) })
            .firstOrNull { matches(it, input, normalized) }
            ?.let { r ->
                return CategorizationResult(r.categoryId, r.subcategoryId, r.expenseGroupId, CategorySource.RULE, r.id, 100, "Rule \"${r.name}\"")
            }

        // 2. merchant default
        input.merchantDefaultCategoryId?.let {
            return CategorizationResult(it, source = CategorySource.MERCHANT_DEFAULT, confidence = 95, explanation = "Merchant default category")
        }

        // 3. transaction type
        typeCategory(input.type)?.let { (key, why) ->
            categoryIdByKey[key]?.let { return CategorizationResult(it, source = CategorySource.KEYWORD, confidence = 90, explanation = why) }
        }
        if (input.type == TransactionType.INCOME || input.type == TransactionType.REFUND) {
            return CategorizationResult.none("Income/refunds are not expense-categorized automatically")
        }

        // 4. learned history
        if (input.manualHistory.isNotEmpty()) {
            val total = input.manualHistory.values.sum()
            val (cat, count) = input.manualHistory.maxBy { it.value }
            val share = count.toDouble() / total
            val conf = when {
                share >= 0.8 && count >= 2 -> 85
                share >= 0.8 -> 75
                share >= 0.5 -> 55
                else -> 35
            }
            val res = CategorizationResult(cat, source = CategorySource.HISTORY, confidence = conf, explanation = "You categorized this merchant this way $count of $total times")
            if (conf >= autoAssignThreshold) return res
        }

        // 5. keywords on merchant (then description)
        val kw = keywordMatch(normalized) ?: keywordMatch(MerchantNormalizer.normalize(input.description))?.let { it.copy(second = it.second - 15) }
        if (kw != null) {
            val (entry, conf) = kw
            val id = categoryIdByKey[entry.categoryKey]
            if (id != null) {
                return if (conf >= autoAssignThreshold) {
                    CategorizationResult(id, source = CategorySource.KEYWORD, confidence = conf, explanation = "Keyword \"${entry.keyword}\"")
                } else {
                    CategorizationResult.none("Weak keyword match \"${entry.keyword}\"", id, conf)
                }
            }
        }
        return CategorizationResult.none(if (normalized.isEmpty()) "No merchant information" else "Unknown merchant")
    }

    private fun typeCategory(type: TransactionType): Pair<String, String>? = when (type) {
        TransactionType.INTERNAL_TRANSFER, TransactionType.EXTERNAL_TRANSFER -> DefaultCategories.TRANSFERS to "Transfer"
        TransactionType.CASH_WITHDRAWAL -> DefaultCategories.CASH to "Cash withdrawal"
        TransactionType.LOAN_REPAYMENT, TransactionType.CREDIT_CARD_REPAYMENT, TransactionType.BANK_COMMISSION ->
            DefaultCategories.LOANS to "Loan/financial payment"
        else -> null
    }

    private fun keywordMatch(normalized: String): Pair<KeywordDictionary.Entry, Int>? {
        if (normalized.isBlank()) return null
        val padded = " $normalized "
        val hits = KeywordDictionary.ENTRIES.filter { padded.contains(" ${it.keyword} ") }
        if (hits.isEmpty()) return null
        val best = hits.sortedWith(compareByDescending<KeywordDictionary.Entry> { it.known }.thenByDescending { it.keyword.length }).first()
        val conflicting = hits.map { it.categoryKey }.distinct().size > 1 && hits.none { it.known }
        val conf = when {
            best.known -> 80
            conflicting -> 45
            else -> 65
        }
        return best to conf
    }

    private fun specificity(r: CategorizationRule): Int =
        listOf(r.merchantPattern, r.descriptionContains, r.minAmountMinor, r.maxAmountMinor, r.currency, r.transactionType, r.cardId).count { it != null }

    fun matches(r: CategorizationRule, input: CategorizationInput, normalizedMerchant: String = MerchantNormalizer.normalize(input.merchantRaw)): Boolean {
        if (specificity(r) == 0) return false
        r.merchantPattern?.let { p ->
            val np = MerchantNormalizer.normalize(p)
            if (np.isEmpty() || normalizedMerchant.isEmpty()) return false
            val ok = when (r.matchMode) {
                CategorizationRule.MatchMode.EQUALS -> normalizedMerchant == np
                CategorizationRule.MatchMode.CONTAINS -> " $normalizedMerchant ".contains(" $np ") || normalizedMerchant.contains(np)
                CategorizationRule.MatchMode.STARTS_WITH -> normalizedMerchant.startsWith(np)
            }
            if (!ok) return false
        }
        r.descriptionContains?.let { d ->
            val text = (input.description.orEmpty() + " " + input.merchantRaw.orEmpty()).lowercase()
            if (!text.contains(d.lowercase())) return false
        }
        if (r.currency != null && !r.currency.equals(input.currency, true)) return false
        r.minAmountMinor?.let { if (input.amountMinor < it) return false }
        r.maxAmountMinor?.let { if (input.amountMinor > it) return false }
        if (r.transactionType != null && r.transactionType != input.type) return false
        if (r.cardId != null && r.cardId != input.cardId) return false
        return true
    }
}
