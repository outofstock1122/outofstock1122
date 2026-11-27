package am.myfinance.data.repo

import am.myfinance.core.money.AmountParser
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.ROW_SELECT
import am.myfinance.data.db.TransactionRow
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

enum class SortOrder { DATE_DESC, DATE_ASC, AMOUNT_DESC, AMOUNT_ASC }

data class TransactionFilter(
    val text: String = "",
    val fromMillis: Long? = null,
    val toMillisExclusive: Long? = null,
    val minAmountMinor: Long? = null,
    val maxAmountMinor: Long? = null,
    val categoryIds: Set<Long> = emptySet(),
    val subcategoryIds: Set<Long> = emptySet(),
    val cardIds: Set<Long> = emptySet(),
    val groupIds: Set<Long> = emptySet(),
    val currencies: Set<String> = emptySet(),
    val types: Set<TransactionType> = emptySet(),
    val statuses: Set<TransactionStatus> = emptySet(),
    val merchantKey: String? = null,
    val onlyUncategorized: Boolean = false,
    val onlyPossibleDuplicates: Boolean = false,
    val onlyUnmatchedRefunds: Boolean = false,
    val onlyUnresolvedReversals: Boolean = false,
    val onlyIncomplete: Boolean = false,
    val includeExcluded: Boolean = true,
    val sort: SortOrder = SortOrder.DATE_DESC,
) {
    val isDefault get() = this == TransactionFilter()
}

/** Builds parameterized SQL (never string-concatenated user input) for search/filter/sort. */
object TransactionQueryBuilder {
    fun build(f: TransactionFilter, limit: Int? = null): SimpleSQLiteQuery {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any>()
        fun inClause(col: String, values: Collection<Any>) {
            if (values.isEmpty()) return
            where += "$col IN (${values.joinToString(",") { "?" }})"; args.addAll(values)
        }
        val text = f.text.trim()
        if (text.isNotEmpty()) {
            val like = "%${text.replace("%", "").replace("_", "")}%"
            val amount = AmountParser.parse(text)
            val parts = mutableListOf("t.merchantRaw LIKE ?", "m.displayName LIKE ?", "t.notes LIKE ?", "t.description LIKE ?", "c.name LIKE ?")
            repeat(5) { args += like }
            val key = am.myfinance.core.text.MerchantNormalizer.normalize(text)
            if (key.isNotEmpty()) { parts += "t.merchantKey LIKE ?"; args += "%$key%" }
            if (amount != null) {
                parts += "t.amountMinor = ?"
                args += Money.of(amount, CurrencyCode.AMD).minor // all common currencies have exponent 2
            }
            where += "(${parts.joinToString(" OR ")})"
        }
        f.fromMillis?.let { where += "t.occurredAt >= ?"; args += it }
        f.toMillisExclusive?.let { where += "t.occurredAt < ?"; args += it }
        f.minAmountMinor?.let { where += "t.amountMinor >= ?"; args += it }
        f.maxAmountMinor?.let { where += "t.amountMinor <= ?"; args += it }
        inClause("t.categoryId", f.categoryIds)
        inClause("t.subcategoryId", f.subcategoryIds)
        inClause("t.cardId", f.cardIds)
        inClause("t.expenseGroupId", f.groupIds)
        inClause("t.currency", f.currencies)
        inClause("t.type", f.types.map { it.name })
        inClause("t.status", f.statuses.map { it.name })
        f.merchantKey?.let { where += "t.merchantKey = ?"; args += it }
        if (f.onlyUncategorized) where += "t.categoryId IS NULL AND t.accountingKind = 'EXPENSE' AND t.excluded = 0"
        if (f.onlyPossibleDuplicates) where += "t.dedupStatus = 'POSSIBLE_DUPLICATE'"
        if (f.onlyUnmatchedRefunds) where += "t.type = 'REFUND' AND t.refundOfId IS NULL AND t.excluded = 0"
        if (f.onlyUnresolvedReversals) where += "t.type = 'REVERSAL' AND t.reversalOfId IS NULL AND t.excluded = 0"
        if (f.onlyIncomplete) where += "t.incomplete = 1 AND t.excluded = 0"
        if (!f.includeExcluded) where += "t.excluded = 0"
        val order = when (f.sort) {
            SortOrder.DATE_DESC -> "t.occurredAt DESC, t.id DESC"
            SortOrder.DATE_ASC -> "t.occurredAt ASC, t.id ASC"
            SortOrder.AMOUNT_DESC -> "COALESCE(t.primaryAmountMinor, t.amountMinor) DESC"
            SortOrder.AMOUNT_ASC -> "COALESCE(t.primaryAmountMinor, t.amountMinor) ASC"
        }
        val sql = ROW_SELECT + (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) + " ORDER BY $order" + (limit?.let { " LIMIT $it" } ?: "")
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }
}

@Singleton
class TransactionQueryRepository @Inject constructor(private val db: AppDatabase) {
    fun paged(filter: TransactionFilter): Flow<PagingData<TransactionRow>> =
        Pager(PagingConfig(pageSize = 50, prefetchDistance = 50, enablePlaceholders = false, maxSize = 500)) {
            db.transactions().paging(TransactionQueryBuilder.build(filter))
        }.flow

    fun observe(filter: TransactionFilter, limit: Int): Flow<List<TransactionRow>> = db.transactions().observeRows(TransactionQueryBuilder.build(filter, limit))

    suspend fun list(filter: TransactionFilter, limit: Int? = null): List<TransactionRow> = db.transactions().rows(TransactionQueryBuilder.build(filter, limit))
}
