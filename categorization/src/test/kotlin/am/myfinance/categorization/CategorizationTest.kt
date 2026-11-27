package am.myfinance.categorization

import am.myfinance.domain.model.CategorizationRule
import am.myfinance.domain.model.CategorySource
import am.myfinance.domain.model.TransactionType
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CategorizationTest {
    private val ids = DefaultCategories.ALL.mapIndexed { i, c -> c.key to (i + 1).toLong() }.toMap()
    private val engine = CategorizationEngine(ids)
    private fun input(m: String?, type: TransactionType = TransactionType.EXPENSE, hist: Map<Long, Int> = emptyMap(), amount: Long = 550000) =
        CategorizationInput(m, null, amount, "AMD", type, null, null, hist)

    @Test fun `known merchants are categorized offline`() {
        assertThat(engine.categorize(input("SAS SUPERMARKET LLC"), emptyList()).categoryId).isEqualTo(ids["groceries"])
        assertThat(engine.categorize(input("ՍԱՍ"), emptyList()).categoryId).isEqualTo(ids["groceries"])
        assertThat(engine.categorize(input("Natali Pharm"), emptyList()).categoryId).isEqualTo(ids["pharmacy"])
        assertThat(engine.categorize(input("АПТЕКА 36.6"), emptyList()).categoryId).isEqualTo(ids["pharmacy"])
        assertThat(engine.categorize(input("NETFLIX.COM"), emptyList()).categoryId).isEqualTo(ids["subscriptions"])
        assertThat(engine.categorize(input("Yerevan City"), emptyList()).categoryId).isEqualTo(ids["groceries"])
    }

    @Test fun `unknown merchant stays uncategorized`() {
        val r = engine.categorize(input("ABC Trading 77"), emptyList())
        assertThat(r.categoryId).isNull()
        assertThat(r.source).isEqualTo(CategorySource.NONE)
    }

    @Test fun `conflicting generic keywords are only a suggestion`() {
        val r = engine.categorize(input("Kids Cafe"), emptyList())
        assertThat(r.categoryId).isNull()
        assertThat(r.suggestionCategoryId).isNotNull()
    }

    @Test fun `user rule wins and is explained`() {
        val rule = CategorizationRule(7, "SAS is family", merchantPattern = "SAS", categoryId = ids["family"]!!)
        val r = engine.categorize(input("SAS Supermarket"), listOf(rule))
        assertThat(r.categoryId).isEqualTo(ids["groceries"]) // EQUALS on "sas" ≠ "sas supermarket"
        val contains = rule.copy(matchMode = CategorizationRule.MatchMode.CONTAINS)
        val r2 = engine.categorize(input("SAS Supermarket"), listOf(contains))
        assertThat(r2.categoryId).isEqualTo(ids["family"])
        assertThat(r2.ruleId).isEqualTo(7)
        assertThat(r2.explanation).contains("SAS is family")
    }

    @Test fun `amount and type rules`() {
        val big = CategorizationRule(1, "big", minAmountMinor = 100_000_00, transactionType = TransactionType.EXPENSE, categoryId = ids["home"]!!)
        assertThat(engine.categorize(input("ABC", amount = 150_000_00), listOf(big)).categoryId).isEqualTo(ids["home"])
        assertThat(engine.categorize(input("ABC", amount = 50_000_00), listOf(big)).categoryId).isNull()
        assertThat(engine.categorize(input("ABC", amount = 150_000_00), listOf(big.copy(active = false))).categoryId).isNull()
    }

    @Test fun `types map to transfer cash and loan categories`() {
        assertThat(engine.categorize(input(null, TransactionType.INTERNAL_TRANSFER), emptyList()).categoryId).isEqualTo(ids["transfers"])
        assertThat(engine.categorize(input(null, TransactionType.CASH_WITHDRAWAL), emptyList()).categoryId).isEqualTo(ids["cash_withdrawals"])
        assertThat(engine.categorize(input(null, TransactionType.LOAN_REPAYMENT), emptyList()).categoryId).isEqualTo(ids["loans_financial"])
    }

    @Test fun `learns from repeated manual corrections`() {
        val r = engine.categorize(input("ABC Trading", hist = mapOf(ids["children"]!! to 3)), emptyList())
        assertThat(r.categoryId).isEqualTo(ids["children"])
        assertThat(r.source).isEqualTo(CategorySource.HISTORY)
    }

    @Test fun `acceptance 8 and 9 - correction scopes never touch unrelated transactions`() {
        val g = ids["groceries"]!!; val o = ids["other"]!!
        val edited = TxnRef(1, "SAS", null, CategorySource.NONE)
        val history = listOf(
            TxnRef(2, "SAS SUPERMARKET", o, CategorySource.KEYWORD).copy(merchantRaw = "SAS"),
            TxnRef(3, "SAS", o, CategorySource.MANUAL),
            TxnRef(4, "Zara", o, CategorySource.KEYWORD),
            TxnRef(5, "SAS", g, CategorySource.KEYWORD),
        )
        assertThat(CorrectionPlanner.plan(CorrectionScope.CURRENT_ONLY, edited, g, history)).isEqualTo(CorrectionPlan(listOf(1), false, null))
        assertThat(CorrectionPlanner.plan(CorrectionScope.FUTURE, edited, g, history)).isEqualTo(CorrectionPlan(listOf(1), true, "sas"))
        assertThat(CorrectionPlanner.plan(CorrectionScope.SIMILAR_HISTORICAL, edited, g, history).updateIds).containsExactly(1L, 2L)
        assertThat(CorrectionPlanner.plan(CorrectionScope.ALL_MATCHING, edited, g, history).updateIds).containsExactly(1L, 2L, 3L)
    }
}
