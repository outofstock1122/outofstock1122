package am.myfinance.domain.model

import am.myfinance.core.money.CurrencyCode

data class Category(
    val id: Long = 0,
    val name: String,
    val parentId: Long? = null,
    val iconKey: String = "category",
    val colorArgb: Long = 0xFF607D8B,
    val isSystem: Boolean = false,
    /** Essential (needs) vs discretionary (wants) — used in reports. */
    val essential: Boolean = false,
    val systemKey: String? = null,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
)

data class Merchant(
    val id: Long = 0,
    val originalName: String,
    val normalizedName: String,
    val displayName: String? = null,
    val defaultCategoryId: Long? = null,
    val notes: String? = null,
) {
    val shownName: String get() = displayName?.takeIf { it.isNotBlank() } ?: originalName
}

data class PaymentCard(
    val id: Long = 0,
    val name: String,
    val bankName: String? = null,
    val lastFour: String,
    val currency: CurrencyCode,
    val cardType: String = "DEBIT",
    val sourcePackages: List<String> = emptyList(),
    val active: Boolean = true,
)

data class ExpenseGroup(
    val id: Long = 0,
    val name: String,
    val systemKey: String? = null,
    val colorArgb: Long = 0xFF3F51B5,
    val archived: Boolean = false,
)

/** Condition fields are ANDed; null = "don't care". */
data class CategorizationRule(
    val id: Long = 0,
    val name: String,
    val merchantPattern: String? = null,
    val matchMode: MatchMode = MatchMode.EQUALS,
    val descriptionContains: String? = null,
    val minAmountMinor: Long? = null,
    val maxAmountMinor: Long? = null,
    val currency: String? = null,
    val transactionType: TransactionType? = null,
    val cardId: Long? = null,
    val categoryId: Long,
    val subcategoryId: Long? = null,
    val expenseGroupId: Long? = null,
    val priority: Int = 100,
    val active: Boolean = true,
    val createdFromCorrection: Boolean = false,
    val createdAt: Long = 0,
) {
    enum class MatchMode { EQUALS, CONTAINS, STARTS_WITH }
}
