package am.myfinance.data.export

import am.myfinance.core.i18n.tr
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.time.DateRange
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.RecurringStatus
import am.myfinance.data.db.TransactionRow
import am.myfinance.data.repo.BudgetRepository
import am.myfinance.data.repo.SortOrder
import am.myfinance.data.repo.StatsRepository
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import kotlinx.coroutines.flow.first
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds one Markdown document with the user's finances for a period, meant to be pasted or shared into an AI chat
 * (Claude, ChatGPT, Gemini…) for analysis. Everything is computed by the app; the AI only reads it.
 * Card numbers, notification texts and bank app names are never included.
 */
@Singleton
class AiExportBuilder @Inject constructor(
    private val db: AppDatabase,
    private val stats: StatsRepository,
    private val budgets: BudgetRepository,
    private val query: TransactionQueryRepository,
) {
    suspend fun build(range: DateRange, includeTransactions: Boolean = true, includeNotes: Boolean = true): String {
        val rs = stats.regional()
        val cur = rs.primaryCurrency
        val today = stats.today(rs)
        val df = rs.dateFormatter
        fun money(minor: Long) = fmt(Money(minor, cur).decimal) + " " + cur.code
        fun pct(part: Long, whole: Long) = if (whole <= 0) "—" else BigDecimal(part * 100).divide(BigDecimal(whole), 1, RoundingMode.HALF_UP).toPlainString() + "%"

        val t = stats.totals(range)
        val prevRange = previousOf(range)
        val prev = stats.totals(prevRange)
        val cats = stats.byCategory(range).sortedByDescending { it.amountMinor }
        val groups = stats.byGroup(range).sortedByDescending { it.amountMinor }
        val merchants = stats.byMerchant(range, 20)
        val monthly = if (range.days > 45) stats.monthly(range) else emptyList()
        val rows = if (includeTransactions) query.list(TransactionFilter(fromMillis = range.startMillis(rs), toMillisExclusive = range.endMillisExclusive(rs), sort = SortOrder.DATE_ASC)) else emptyList()

        return buildString {
            appendLine("# " + tr("My finances: %1\$s – %2\$s", df.format(range.start), df.format(range.endInclusive)))
            appendLine()
            appendLine("> " + tr("Exported from MyFinance (personal finance app, Armenia). All totals below were computed by the app from my transactions. Please analyse my spending: where the money goes, what is unusual or growing, how I am doing against my budgets, and give 3–5 concrete, realistic ways to save. Ask me if something is unclear."))
            appendLine()

            appendLine("## " + tr("Summary"))
            appendLine("- " + tr("Currency: %1\$s", cur.code))
            if (t.trackedDays < range.days) appendLine("- " + tr("Days tracked in this period: %1\$s of %2\$s (tracking started during the period or the period is not over yet)", t.trackedDays, range.days))
            else appendLine("- " + tr("Days in period: %1\$s", range.days))
            appendLine("- " + tr("Expenses (net of refunds): %1\$s", money(t.expenseMinor)))
            if (t.refundsMinor != 0L) appendLine("- " + tr("Refunds: %1\$s", money(t.refundsMinor)))
            appendLine("- " + tr("Income: %1\$s", money(t.incomeMinor)))
            appendLine("- " + tr("Net cash flow: %1\$s", money(t.netCashFlowMinor)))
            appendLine("- " + tr("Average spending per tracked day: %1\$s", money(t.averageDailyMinor)))
            appendLine("- " + tr("Transactions: %1\$s", t.transactionCount))
            if (t.unconvertedCount > 0) appendLine("- " + tr("Foreign-currency transactions without an exchange rate (not in totals): %1\$s", t.unconvertedCount))
            if (prev.transactionCount > 0) {
                appendLine("- " + tr("Previous period (%1\$s – %2\$s): expenses %3\$s, income %4\$s", df.format(prevRange.start), df.format(prevRange.endInclusive), money(prev.expenseMinor), money(prev.incomeMinor)))
                if (prev.trackedDays < prevRange.days) appendLine("  - " + tr("Only %1\$s of %2\$s days of the previous period were tracked, so it is not a fair comparison.", prev.trackedDays, prevRange.days))
            }
            appendLine()

            // Budgets describe the current month; show them when the period includes today.
            if (today in range) {
                val st = budgets.all(today)
                if (st.isNotEmpty()) {
                    appendLine("## " + tr("Budgets (current period)"))
                    appendLine("| " + tr("Budget") + " | " + tr("Limit") + " | " + tr("Spent") + " | " + tr("Used") + " |")
                    appendLine("|---|---:|---:|---:|")
                    st.sortedByDescending { it.limitMinor }.forEach { b ->
                        appendLine("| ${cell(b.budget.name.ifBlank { b.label })} | ${money(b.limitMinor)} | ${money(b.spentMinor)} | ${b.progress.percentUsed}% |")
                    }
                    appendLine()
                }
            }

            if (cats.isNotEmpty()) {
                appendLine("## " + tr("Spending by category"))
                appendLine("| " + tr("Category") + " | " + tr("Amount") + " | " + tr("Share") + " | " + tr("Count") + " |")
                appendLine("|---|---:|---:|---:|")
                cats.forEach { appendLine("| ${cell(it.label)} | ${money(it.amountMinor)} | ${pct(it.amountMinor, t.expenseMinor)} | ${it.count} |") }
                appendLine()
            }
            if (groups.size > 1) {
                appendLine("## " + tr("Spending by expense group"))
                appendLine("| " + tr("Group") + " | " + tr("Amount") + " | " + tr("Share") + " |")
                appendLine("|---|---:|---:|")
                groups.forEach { appendLine("| ${cell(it.label)} | ${money(it.amountMinor)} | ${pct(it.amountMinor, t.expenseMinor)} |") }
                appendLine()
            }
            if (merchants.isNotEmpty()) {
                appendLine("## " + tr("Top merchants"))
                appendLine("| " + tr("Merchant") + " | " + tr("Amount") + " | " + tr("Count") + " |")
                appendLine("|---|---:|---:|")
                merchants.forEach { appendLine("| ${cell(it.label)} | ${money(it.amountMinor)} | ${it.count} |") }
                appendLine()
            }
            if (monthly.isNotEmpty()) {
                appendLine("## " + tr("By month"))
                appendLine("| " + tr("Month") + " | " + tr("Expenses") + " | " + tr("Income") + " |")
                appendLine("|---|---:|---:|")
                monthly.forEach { appendLine("| ${it.month} | ${money(it.expenseMinor)} | ${money(it.incomeMinor)} |") }
                appendLine()
            }
            val recurring = db.recurring().observeVisible().first().filter { it.status == RecurringStatus.CONFIRMED }
            if (recurring.isNotEmpty()) {
                appendLine("## " + tr("Recurring payments"))
                recurring.forEach { r ->
                    val amount = fmt(Money(r.expectedAmountMinor, CurrencyCode.of(r.currency)).decimal) + " " + r.currency
                    appendLine("- ${r.displayName}: $amount (${r.cadence.lowercase()}${if (r.amountVaries) ", " + tr("amount varies") else ""})")
                }
                appendLine()
            }

            if (rows.isNotEmpty()) {
                appendLine("## " + tr("Transactions"))
                appendLine("| " + tr("Date") + " | " + tr("Merchant") + " | " + tr("Category") + " | " + tr("Amount") + " | " + tr("Type") + " | " + tr("Counted as") + (if (includeNotes) " | " + tr("Note") else "") + " |")
                appendLine("|---|---|---|---:|---|---|" + (if (includeNotes) "---|" else ""))
                rows.forEach { r -> appendLine(row(r, rs.formatDate(r.occurredAt) + " " + rs.formatTime(r.occurredAt), includeNotes)) }
                appendLine()
            }
            appendLine("_" + tr("Generated %1\$s. Amounts in %2\$s unless stated. Duplicates under review and excluded transactions are marked and not counted.", df.format(LocalDate.now(rs.zoneId)), cur.code) + "_")
        }
    }

    /** Whole calendar month → previous month; whole year → previous year; otherwise the same number of days before. */
    private fun previousOf(range: DateRange): DateRange {
        val s = range.start; val e = range.endInclusive
        return when {
            s.dayOfMonth == 1 && e == s.withDayOfMonth(s.lengthOfMonth()) -> s.minusMonths(1).let { DateRange(it, it.withDayOfMonth(it.lengthOfMonth())) }
            s.dayOfYear == 1 && e == s.withDayOfYear(s.lengthOfYear()) -> DateRange(s.minusYears(1), e.minusYears(1).let { it.withDayOfYear(it.lengthOfYear()) })
            else -> range.previous()
        }
    }

    private fun row(r: TransactionRow, time: String, notes: Boolean): String {
        val amount = (if (r.direction == "DEBIT") "-" else "+") + fmt(Money(r.amountMinor, CurrencyCode.of(r.currency)).decimal) + " " + r.currency
        val counted = when {
            r.excluded -> "excluded"
            r.dedupStatus == "POSSIBLE_DUPLICATE" -> "possible duplicate (not counted)"
            else -> r.accountingKind.lowercase()
        }
        return "| $time | ${cell(r.merchantDisplay ?: r.merchantRaw ?: "—")} | ${cell(r.categoryName ?: "Uncategorized")} | $amount | ${r.type.lowercase()} | $counted" +
            (if (notes) " | ${cell(r.notes.orEmpty())}" else "") + " |"
    }

    private fun cell(s: String) = s.replace("|", "/").replace("\n", " ").trim()

    private fun fmt(v: BigDecimal): String {
        val f = DecimalFormat(if (v.stripTrailingZeros().scale() > 0) "#,##0.00" else "#,##0", DecimalFormatSymbols(Locale.US))
        return f.format(v)
    }
}
