package am.myfinance.data.ai

import am.myfinance.core.i18n.tr

import am.myfinance.ai.FinanceTools
import am.myfinance.ai.Tool
import am.myfinance.ai.ToolCall
import am.myfinance.ai.ToolResult
import am.myfinance.analytics.AnomalyDetector
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.money.MoneyFormatter
import am.myfinance.core.time.DateRange
import am.myfinance.core.time.PeriodPreset
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.Slice
import am.myfinance.data.repo.StatsRepository
import am.myfinance.domain.model.AccountingKind
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic implementations of the assistant's tools. Every number returned here is computed by SQL over
 * stored transactions and is also listed in [ToolResult.facts] so the AI's wording can be verified.
 */
@Singleton
class FinanceToolsImpl @Inject constructor(
    private val db: AppDatabase,
    private val stats: StatsRepository,
    private val settings: SettingsRepository,
) : FinanceTools {

    private var cur: CurrencyCode = CurrencyCode.AMD
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private val facts = mutableSetOf<String>()

    private fun major(minor: Long): String = Money(minor, cur).decimal.stripTrailingZeros().toPlainString().also { facts += it }
    private fun fmt(minor: Long) = MoneyFormatter.format(Money(minor, cur))
    private fun pct(part: Long, whole: Long): String? =
        if (whole == 0L) null else BigDecimal(part * 100).divide(BigDecimal(whole), 1, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString().also { facts += it }

    fun resolve(period: String?, today: LocalDate): DateRange = when (period) {
        null, "this_month" -> PeriodPreset.CURRENT_MONTH.resolve(today)
        "today" -> PeriodPreset.TODAY.resolve(today)
        "yesterday" -> PeriodPreset.YESTERDAY.resolve(today)
        "last_7_days" -> PeriodPreset.LAST_7_DAYS.resolve(today)
        "last_30_days" -> PeriodPreset.LAST_30_DAYS.resolve(today)
        "last_month" -> PeriodPreset.PREVIOUS_MONTH.resolve(today)
        "this_year" -> PeriodPreset.CURRENT_YEAR.resolve(today)
        "last_year" -> PeriodPreset.PREVIOUS_YEAR.resolve(today)
        "last_12_months" -> DateRange(today.minusMonths(12).plusDays(1), today)
        else -> when {
            period.contains("..") -> period.split("..").let { DateRange(LocalDate.parse(it[0]), LocalDate.parse(it[1])) }
            period.length == 7 -> YearMonth.parse(period).let { DateRange(it.atDay(1), it.atEndOfMonth()) }
            else -> PeriodPreset.CURRENT_MONTH.resolve(today)
        }
    }

    private fun label(r: DateRange, rsFmt: java.time.format.DateTimeFormatter) = "${rsFmt.format(r.start)}–${rsFmt.format(r.endInclusive)}"

    override suspend fun execute(call: ToolCall): ToolResult = mutex.withLock { executeLocked(call) }

    private suspend fun executeLocked(call: ToolCall): ToolResult {
        val prefs = settings.current()
        cur = prefs.regional.primaryCurrency
        facts.clear()
        val today = LocalDate.now(prefs.regional.zoneId)
        val df = prefs.regional.dateFormatter
        val range = resolve(call.args["period"], today)
        val text = StringBuilder()
        val json = buildJsonObject {
            put("period", label(range, df)); put("currency", cur.code)
            when (call.tool) {
                Tool.SPENDING_SUMMARY -> {
                    val t = stats.totals(range)
                    put("expenses", major(t.expenseMinor)); put("income", major(t.incomeMinor)); put("net", major(t.netCashFlowMinor))
                    put("transactions", t.transactionCount.toString().also { facts += it }); put(tr("averagePerDay"), major(t.averageDailyMinor))
                    put(tr("unconvertedForeignTransactions"), t.unconvertedCount)
                    text.append(tr("%1\$s: expenses %2\$s, income %3\$s, net %4\$s (%5\$s transactions, %6\$s/day).", label(range, df), fmt(t.expenseMinor), fmt(t.incomeMinor), fmt(t.netCashFlowMinor), t.transactionCount, fmt(t.averageDailyMinor)))
                    if (t.unconvertedCount > 0) text.append(tr(" %1\$s foreign-currency transactions have no exchange rate and are not included.", t.unconvertedCount))
                }
                Tool.SPENDING_BY_CATEGORY -> {
                    val slices = stats.byCategory(range)
                    val total = slices.sumOf { it.amountMinor }
                    slicesJson(this, "categories", slices, total)
                    text.append(tr("Spending by category, %1\$s (total %2\$s):\n", label(range, df), fmt(total)))
                    slices.take(10).forEach { text.append(tr("• %1\$s: %2\$s (%3\$s%%)\n", it.label, fmt(it.amountMinor), pct(it.amountMinor, total) ?: "–")) }
                }
                Tool.CATEGORY_SPENDING -> {
                    val name = call.args["category"].orEmpty()
                    val cat = db.categories().all().firstOrNull { it.name.equals(name, true) || it.systemKey.equals(name, true) }
                    if (cat == null) { put("error", tr("unknown category")); text.append(tr("No category named “%1\$s”.", name)) } else {
                        val rs = prefs.regional
                        val s = db.transactions().expenseFiltered(range.startMillis(rs), range.endMillisExclusive(rs), cat.id, null)
                        put("category", cat.name); put("expenses", major(s?.total ?: 0)); put("transactions", (s?.cnt ?: 0).toString().also { facts += it })
                        text.append(tr("%1\$s, %2\$s: %3\$s in %4\$s transactions.", cat.name, label(range, df), fmt(s?.total ?: 0), s?.cnt ?: 0))
                    }
                }
                Tool.COMPARE_PERIODS -> {
                    val other = call.args["period2"]?.let { resolve(it, today) } ?: range.previous()
                    val a = stats.totals(range); val b = stats.totals(other)
                    put(tr("periodA"), label(range, df)); put(tr("expensesA"), major(a.expenseMinor)); put(tr("incomeA"), major(a.incomeMinor))
                    put(tr("periodB"), label(other, df)); put(tr("expensesB"), major(b.expenseMinor)); put(tr("incomeB"), major(b.incomeMinor))
                    put("difference", major(a.expenseMinor - b.expenseMinor)); pct(a.expenseMinor - b.expenseMinor, b.expenseMinor)?.let { put(tr("changePercent"), it) }
                    val ca = stats.byCategory(range).associateBy { it.label }; val cb = stats.byCategory(other).associateBy { it.label }
                    val deltas = (ca.keys + cb.keys).map { k -> k to ((ca[k]?.amountMinor ?: 0) - (cb[k]?.amountMinor ?: 0)) }.sortedByDescending { kotlin.math.abs(it.second) }.take(6)
                    putJsonArray(tr("categoryChanges")) { deltas.forEach { (k, d) -> addJsonObject { put("category", k); put("change", major(d)) } } }
                    text.append(tr("%1\$s: %2\$s vs %3\$s: %4\$s (%5\$s%6\$s).\nLargest changes:\n", label(range, df), fmt(a.expenseMinor), label(other, df), fmt(b.expenseMinor), if (a.expenseMinor >= b.expenseMinor) "+" else "", fmt(a.expenseMinor - b.expenseMinor)))
                    deltas.forEach { (k, d) -> text.append(tr("• %1\$s: %2\$s%3\$s\n", k, if (d >= 0) "+" else "", fmt(d))) }
                }
                Tool.GROUP_SPENDING -> {
                    val name = call.args["group"].orEmpty()
                    val g = db.groups().all().firstOrNull { it.name.equals(name, true) || it.systemKey.equals(name, true) }
                    if (g == null) { put("error", tr("unknown group")); text.append(tr("No expense group named “%1\$s”.", name)) } else {
                        val rs = prefs.regional
                        val s = db.transactions().expenseFiltered(range.startMillis(rs), range.endMillisExclusive(rs), null, g.id)
                        put("group", g.name); put("expenses", major(s?.total ?: 0)); put("transactions", (s?.cnt ?: 0).toString().also { facts += it })
                        text.append(tr("%1\$s expenses, %2\$s: %3\$s in %4\$s transactions.", g.name, label(range, df), fmt(s?.total ?: 0), s?.cnt ?: 0))
                        if ((s?.cnt ?: 0) == 0) text.append(tr(" (Assign transactions to the %1\$s group to track this.)", g.name))
                    }
                }
                Tool.TOP_MERCHANTS -> {
                    val slices = stats.byMerchant(range, 10)
                    slicesJson(this, "merchants", slices, slices.sumOf { it.amountMinor })
                    text.append(tr("Top merchants, %1\$s:\n", label(range, df))); slices.forEach { text.append(tr("• %1\$s: %2\$s (%3\$s×)\n", it.label, fmt(it.amountMinor), it.count)) }
                }
                Tool.RECURRING_PAYMENTS -> {
                    val list = db.recurring().all().filter { it.status != am.myfinance.data.db.RecurringStatus.DISMISSED && it.currency == cur.code }.sortedByDescending { it.expectedAmountMinor }
                    putJsonArray("recurring") { list.take(15).forEach { r -> addJsonObject { put("name", r.displayName); put("cadence", r.cadence); put(tr("expectedAmount"), major(r.expectedAmountMinor)); put("estimate", true) } } }
                    if (list.isEmpty()) text.append(tr("No recurring payments detected yet.")) else {
                        text.append(tr("Recurring payments (expected amounts are estimates):\n")); list.take(15).forEach { text.append(tr("• %1\$s: %2\$s %3\$s\n", it.displayName, fmt(it.expectedAmountMinor), it.cadence.lowercase())) }
                    }
                }
                Tool.SUSPICIOUS_TRANSACTIONS -> {
                    val rs = prefs.regional
                    val hist = db.transactions().between(rs.startOfDay(today.minusDays(365)), range.endMillisExclusive(rs)).filter { it.accountingKind == AccountingKind.EXPENSE && it.primaryAmountMinor != null }
                    val asTx = hist.map { AnomalyDetector.Txn(it.id, it.merchantKey, it.categoryId, it.primaryAmountMinor!!, it.occurredAt, it.recurringId != null) }
                    val inRange = asTx.filter { it.atMillis >= range.startMillis(rs) }
                    val findings = AnomalyDetector.largePurchases(asTx, inRange) + AnomalyDetector.repeatedCharges(inRange)
                    val byId = hist.associateBy { it.id }
                    putJsonArray("findings") { findings.forEach { f -> addJsonObject { put("kind", f.kind.name); put("explanation", f.explanation); putJsonArray("amounts") { } } } }
                    if (findings.isEmpty()) text.append(tr("No suspicious transactions found in %1\$s.", label(range, df))) else {
                        text.append(tr("Possible issues (%1\$s):\n", findings.size))
                        findings.forEach { f -> val t = byId[f.transactionIds.first()]; text.append(tr("• %1\$s %2\$s: %3\$s\n", t?.merchantRaw ?: "?", t?.let { fmt(it.primaryAmountMinor ?: 0).also { _ -> major(it.primaryAmountMinor ?: 0) } }, f.explanation)) }
                    }
                }
                Tool.CATEGORY_TRENDS -> {
                    val months = call.args["months"]?.toIntOrNull()?.coerceIn(1, 36) ?: 6
                    val ym = YearMonth.from(today)
                    val series = (months - 1 downTo 0).map { i -> ym.minusMonths(i.toLong()) }.map { m -> m to stats.byCategory(DateRange(m.atDay(1), m.atEndOfMonth())) }
                    putJsonArray("months") { series.forEach { (m, s) -> addJsonObject { put("month", m.toString()); put("total", major(s.sumOf { it.amountMinor })) } } }
                    val first = series.take(months / 2).flatMap { it.second }.groupBy { it.label }.mapValues { e -> e.value.sumOf { it.amountMinor } / maxOf(1, months / 2) }
                    val last = series.takeLast(months - months / 2).flatMap { it.second }.groupBy { it.label }.mapValues { e -> e.value.sumOf { it.amountMinor } / maxOf(1, months - months / 2) }
                    val increasing = last.filter { (k, v) -> v > (first[k] ?: 0) * 12 / 10 && v - (first[k] ?: 0) > 0 }.map { (k, v) -> k to (v - (first[k] ?: 0)) }.sortedByDescending { it.second }
                    putJsonArray(tr("increasingCategories")) { increasing.take(6).forEach { (k, d) -> addJsonObject { put("category", k); put(tr("monthlyIncrease"), major(d)) } } }
                    text.append(tr("Monthly totals:\n")); series.forEach { (m, s) -> text.append(tr("• %1\$s: %2\$s\n", m, fmt(s.sumOf { it.amountMinor }))) }
                    if (increasing.isNotEmpty()) { text.append(tr("Increasing (avg/month):\n")); increasing.take(6).forEach { (k, d) -> text.append(tr("• %1\$s: +%2\$s\n", k, fmt(d))) } }
                }
            }
        }
        return ToolResult(call.tool, json.toString(), facts.toSet(), text.toString().trim())
    }

    private fun slicesJson(b: JsonObjectBuilder, name: String, slices: List<Slice>, total: Long) {
        b.put("total", major(total))
        b.putJsonArray(name) { slices.take(12).forEach { s -> addJsonObject { put("name", s.label); put("amount", major(s.amountMinor)); put("count", s.count); pct(s.amountMinor, total)?.let { put("percent", it) } } } }
    }
}
