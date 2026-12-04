package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.analytics.ReportMath
import am.myfinance.app.R
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.PeriodSelector
import am.myfinance.app.ui.common.RootTopBar
import am.myfinance.app.ui.common.categoryLabel
import am.myfinance.app.ui.common.currency
import am.myfinance.backup.ReportExporter
import am.myfinance.core.time.DateRange
import am.myfinance.core.time.PeriodPreset
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.TransactionEntity
import am.myfinance.data.repo.DayPoint
import am.myfinance.data.repo.MonthPoint
import am.myfinance.data.repo.PeriodTotals
import am.myfinance.data.repo.Slice
import am.myfinance.data.repo.StatsRepository
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import am.myfinance.ui.charts.BarChart
import am.myfinance.ui.charts.ChartSlice
import am.myfinance.ui.charts.DonutChart
import am.myfinance.ui.charts.LineChart
import am.myfinance.ui.charts.RankedBars
import am.myfinance.ui.components.MoneyText
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.components.StatTile
import am.myfinance.ui.components.formatMinor
import am.myfinance.ui.theme.FinanceTheme
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

data class Report(
    val range: DateRange, val totals: PeriodTotals, val previous: PeriodTotals?,
    val categories: List<Slice>, val previousCategories: List<Slice>, val merchants: List<Slice>, val cards: List<Slice>, val groups: List<Slice>,
    val daily: List<DayPoint>, val previousDaily: List<DayPoint>, val monthly: List<MonthPoint>,
    val largest: List<TransactionEntity>, val essentialMinor: Long, val discretionaryMinor: Long,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnalyticsViewModel @Inject constructor(
    private val stats: StatsRepository, private val db: AppDatabase, private val query: TransactionQueryRepository,
    @ApplicationContext private val ctx: android.content.Context,
    private val aiExport: am.myfinance.data.export.AiExportBuilder,
) : BaseViewModel() {
    /** Builds the AI-ready Markdown for the selected period and either shares it as a file or copies it. */
    fun exportForAi(activity: android.content.Context, share: Boolean, transactions: Boolean, notes: Boolean) = act {
        val range = report.value?.range ?: return@act
        val text = aiExport.build(range, transactions, notes)
        if (!share) {
            ctx.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("MyFinance", text))
            say(tr("Copied — paste it into the AI chat"))
            return@act
        }
        val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = java.io.File(ctx.cacheDir, "reports").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            java.io.File(dir, "MyFinance-${range.start}_${range.endInclusive}.md").apply { writeText(text) }
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, file.name)
            putExtra(android.content.Intent.EXTRA_TEXT, tr("Analyse my finances from the attached file."))
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(android.content.Intent.createChooser(send, tr("Send to AI")))
    }

    val preset = MutableStateFlow(PeriodPreset.CURRENT_MONTH)
    val custom = MutableStateFlow<DateRange?>(null)
    val compare = MutableStateFlow(true)

    val report = combine(stats.changes, preset, custom, compare) { _, p, c, cmp -> Triple(p, c, cmp) }.mapLatest { (p, c, cmp) ->
        val rs = stats.regional()
        val range = p.resolve(LocalDate.now(rs.zoneId), c)
        val prevRange = when (p) {
            PeriodPreset.CURRENT_MONTH -> PeriodPreset.PREVIOUS_MONTH.resolve(LocalDate.now(rs.zoneId))
            PeriodPreset.CURRENT_YEAR -> PeriodPreset.PREVIOUS_YEAR.resolve(LocalDate.now(rs.zoneId))
            PeriodPreset.PREVIOUS_MONTH -> range.start.minusMonths(1).let { DateRange(it.withDayOfMonth(1), it.withDayOfMonth(it.lengthOfMonth())) }
            PeriodPreset.PREVIOUS_YEAR -> DateRange(range.start.minusYears(1), range.endInclusive.minusYears(1))
            else -> range.previous()
        }
        val cats = stats.byCategory(range)
        val categoryEntities = db.categories().all().associateBy { it.id }
        val essential = cats.filter { s -> s.id?.let { categoryEntities[it]?.essential } == true }.sumOf { it.amountMinor }
        Report(
            range, stats.totals(range), if (cmp) stats.totals(prevRange) else null,
            cats, if (cmp) stats.byCategory(prevRange) else emptyList(), stats.byMerchant(range, 12), stats.byCard(range), stats.byGroup(range),
            stats.daily(range), if (cmp) stats.daily(prevRange) else emptyList(),
            if (range.days > 62) stats.monthly(range) else emptyList(),
            db.transactions().largestExpenses(range.startMillis(rs), range.endMillisExclusive(rs), 5),
            essential, cats.sumOf { it.amountMinor } - essential,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun export(uri: Uri, xlsx: Boolean) = act(if (xlsx) tr("Excel report exported") else tr("CSV exported")) {
        val r = report.value ?: return@act
        val rs = stats.regional()
        val rows = query.list(TransactionFilter(fromMillis = r.range.startMillis(rs), toMillisExclusive = r.range.endMillisExclusive(rs), sort = am.myfinance.data.repo.SortOrder.DATE_ASC))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                if (xlsx) {
                    val c = rs.primaryCurrency
                    val summary = listOf(
                        tr("Period") to "${rs.dateFormatter.format(r.range.start)} – ${rs.dateFormatter.format(r.range.endInclusive)}",
                        tr("Expenses (net of refunds)") to formatMinor(r.totals.expenseMinor, c), tr("Refunds") to formatMinor(r.totals.refundsMinor, c),
                        tr("Income") to formatMinor(r.totals.incomeMinor, c), tr("Net cash flow") to formatMinor(r.totals.netCashFlowMinor, c),
                        tr("Transactions") to r.totals.transactionCount.toString(), tr("Unconverted foreign transactions (excluded)") to r.totals.unconvertedCount.toString(),
                    ) + r.categories.map { tr("Category: %1\$s", it.label) to formatMinor(it.amountMinor, c) }
                    ReportExporter.xlsx(rows, rs, out, summary)
                } else ReportExporter.csv(rows, rs, out)
            } ?: throw IllegalStateException(tr("Cannot open file"))
        }
    }
}

@Composable
fun AnalyticsScreen(nav: NavHostController, vm: AnalyticsViewModel = hiltViewModel()) {
    val r by vm.report.collectAsStateWithLifecycle()
    val preset by vm.preset.collectAsStateWithLifecycle()
    val custom by vm.custom.collectAsStateWithLifecycle()
    val compare by vm.compare.collectAsStateWithLifecycle()
    val cur = currency()
    val rs = LocalRegional.current
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    var menu by remember { mutableStateOf(false) }
    var aiDialog by remember { mutableStateOf(false) }
    val activityCtx = androidx.compose.ui.platform.LocalContext.current
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { u -> vm.export(u, false) } }
    val xlsxLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { it?.let { u -> vm.export(u, true) } }
    val palette = FinanceTheme.colors.chart

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection), snackbarHost = { SnackbarHost(snack) },
        topBar = {
            RootTopBar(stringResource(R.string.nav_analytics), scroll) {
                IconButton(onClick = { aiDialog = true }) { Icon(Icons.Filled.AutoAwesome, tr("Send to AI for analysis")) }
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.FileDownload, tr("Export")) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(tr("Export Excel (.xlsx)")) }, { menu = false; xlsxLauncher.launch("MyFinance-report.xlsx") })
                    DropdownMenuItem({ Text(tr("Export CSV")) }, { menu = false; csvLauncher.launch("MyFinance-transactions.csv") })
                    DropdownMenuItem({ Text(tr("Send to AI for analysis")) }, { menu = false; aiDialog = true })
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { PeriodSelector(preset, custom, { p, c -> vm.preset.value = p; vm.custom.value = c }) }
            item { Row(Modifier.padding(horizontal = 16.dp)) { FilterChip(compare, { vm.compare.value = !compare }, { Text(tr("Compare with previous period")) }) } }
            val rep = r
            if (rep == null) { item { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }; return@LazyColumn }
            val t = rep.totals
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(stringResource(R.string.expenses), t.expenseMinor, cur, Modifier.weight(1f), sub = rep.previous?.let { delta(t.expenseMinor, it.expenseMinor) }, emphasize = true)
                        StatTile(stringResource(R.string.income), t.incomeMinor, cur, Modifier.weight(1f), sub = rep.previous?.let { delta(t.incomeMinor, it.incomeMinor) }, income = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(stringResource(R.string.net_cash_flow), t.netCashFlowMinor, cur, Modifier.weight(1f))
                        val sr = ReportMath.savingsRateBp(t.incomeMinor, t.expenseMinor)
                        androidx.compose.material3.Card(Modifier.weight(1f), shape = MaterialTheme.shapes.medium, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(tr("Savings rate"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(sr?.let { "${it / 100}.${(kotlin.math.abs(it) % 100).toString().padStart(2, '0')}%" } ?: "—", style = MaterialTheme.typography.titleMedium)
                                Text(if (sr == null) tr("No income data") else tr("of income saved"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(tr("Avg. transaction"), ReportMath.averageMinor(t.grossExpenseMinor, t.transactionCount.toLong()), cur, Modifier.weight(1f))
                        StatTile(tr("Avg. per week"), ReportMath.averageMinor(t.expenseMinor * 7, t.trackedDays), cur, Modifier.weight(1f))
                        StatTile(stringResource(R.string.avg_daily), t.averageDailyMinor, cur, Modifier.weight(1f))
                    }
                    if (t.unconvertedCount > 0) Text(tr("%1\$s foreign-currency transaction(s) without an exchange rate are not included. Add rates in Settings → Exchange rates.", t.unconvertedCount), style = MaterialTheme.typography.bodySmall, color = FinanceTheme.colors.warning)
                    if (t.refundsMinor > 0) Text(tr("Expenses are net of %1\$s in refunds (gross %2\$s).", formatMinor(t.refundsMinor, cur), formatMinor(t.grossExpenseMinor, cur)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = if (rep.monthly.isNotEmpty()) tr("Monthly expenses vs income") else tr("Daily expenses")) {
                    if (rep.monthly.isNotEmpty()) BarChart(rep.monthly.map { it.expenseMinor }, rep.monthly.map { it.month.month.name.take(3) }, valueText = { formatMinor(it, cur) }, secondary = rep.monthly.map { it.incomeMinor }, secondaryColor = FinanceTheme.colors.income)
                    else {
                        val high = am.myfinance.analytics.CalendarStats.highSpendDays(rep.daily.associate { it.date to it.expenseMinor })
                        BarChart(rep.daily.map { it.expenseMinor }, rep.daily.map { it.date.dayOfMonth.toString() }, valueText = { formatMinor(it, cur) }, highlight = rep.daily.indices.filter { rep.daily[it].date in high }.toSet())
                    }
                }
            }
            if (rep.previous != null && rep.daily.size in 2..62 && rep.previousDaily.isNotEmpty()) item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Cumulative: this vs previous period")) {
                    fun cum(l: List<DayPoint>) = l.runningFold(0L) { a, d -> a + d.expenseMinor }.drop(1)
                    LineChart(listOf(cum(rep.daily), cum(rep.previousDaily)), listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.outline))
                    Text(tr("Current %1\$s · previous %2\$s", formatMinor(t.expenseMinor, cur), formatMinor(rep.previous.expenseMinor, cur)), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (rep.categories.isNotEmpty()) item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Spending by category")) {
                    DonutChart(rep.categories.mapIndexed { i, s -> ChartSlice(categoryLabel(s.key, s.label), s.amountMinor, s.colorArgb?.let { Color(it) } ?: palette[i % palette.size], formatMinor(s.amountMinor, cur)) }, stringResource(R.string.expenses), formatMinor(t.expenseMinor, cur))
                    Spacer(Modifier.height(12.dp))
                    val prev = rep.previousCategories.associateBy { it.id }
                    rep.categories.forEach { s ->
                        Row(Modifier.fillMaxWidth().clickable { nav.navigate("transactions?filter=" + (s.id?.let { "category:${it}" } ?: "uncategorized")) }.padding(vertical = 6.dp)) {
                            Text(categoryLabel(s.key, s.label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            prev[s.id]?.let { p -> Text(delta(s.amountMinor, p.amountMinor), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp)) }
                            MoneyText(s.amountMinor, cur, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Essential vs discretionary")) {
                    RankedBars(listOf(
                        ChartSlice(tr("Essential (needs)"), rep.essentialMinor, MaterialTheme.colorScheme.primary, formatMinor(rep.essentialMinor, cur)),
                        ChartSlice(tr("Discretionary (wants)"), rep.discretionaryMinor, MaterialTheme.colorScheme.tertiary, formatMinor(rep.discretionaryMinor, cur)),
                    ))
                    Text(tr("Based on each category's “essential” flag (editable in Categories)."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (rep.groups.isNotEmpty()) item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Personal, family & groups")) {
                    RankedBars(rep.groups.mapIndexed { i, s -> ChartSlice(s.label, s.amountMinor, s.colorArgb?.let { Color(it) } ?: palette[i % palette.size], formatMinor(s.amountMinor, cur)) }) { i ->
                        rep.groups[i].id?.let { nav.navigate("transactions?filter=group:${it}") }
                    }
                }
            }
            if (rep.merchants.isNotEmpty()) item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Top merchants")) {
                    RankedBars(rep.merchants.mapIndexed { i, s -> ChartSlice("${s.label} (${s.count}×)", s.amountMinor, palette[i % palette.size], formatMinor(s.amountMinor, cur)) }) { i ->
                        rep.merchants[i].key?.let { nav.navigate("transactions?filter=merchant:${it}") }
                    }
                }
            }
            if (rep.cards.isNotEmpty()) item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("By payment card")) {
                    RankedBars(rep.cards.mapIndexed { i, s -> ChartSlice(s.label, s.amountMinor, palette[(i + 3) % palette.size], formatMinor(s.amountMinor, cur)) })
                }
            }
            if (rep.largest.isNotEmpty()) item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Largest transactions")) {
                    rep.largest.forEach { e ->
                        Row(Modifier.fillMaxWidth().clickable { nav.navigate("transaction/${e.id}") }.padding(vertical = 6.dp)) {
                            Column(Modifier.weight(1f)) { Text(e.merchantRaw ?: "—"); Text(rs.formatDate(e.occurredAt), style = MaterialTheme.typography.labelSmall) }
                            MoneyText(e.primaryAmountMinor ?: 0, cur)
                        }
                    }
                }
            }
            val topDays = rep.daily.filter { it.expenseMinor > 0 }.sortedByDescending { it.expenseMinor }.take(5)
            if (topDays.isNotEmpty()) item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Highest spending days")) {
                    topDays.forEach { d ->
                        Row(Modifier.fillMaxWidth().clickable { nav.navigate("transactions?filter=day:${d.date.toEpochDay()}") }.padding(vertical = 6.dp)) {
                            Text("${rs.dateFormatter.format(d.date)} · ${d.date.dayOfWeek.name.take(3)}", Modifier.weight(1f)); MoneyText(d.expenseMinor, cur)
                        }
                    }
                }
            }
            item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = tr("Recurring payments"), action = tr("Open"), onAction = { nav.navigate("recurring") }) {
                    Text(tr("Detected subscriptions, loans and bills with expected next dates (estimates)."), style = MaterialTheme.typography.bodySmall)
                }
            }
            item { Text(tr("All figures are computed from your stored transactions. Estimates (recurring predictions) are labelled as such."), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
        }
    }
    if (aiDialog) AiExportDialog(
        period = r?.range?.let { "${rs.dateFormatter.format(it.start)} – ${rs.dateFormatter.format(it.endInclusive)}" } ?: "",
        onShare = { tx, notes -> aiDialog = false; vm.exportForAi(activityCtx, true, tx, notes) },
        onCopy = { tx, notes -> aiDialog = false; vm.exportForAi(activityCtx, false, tx, notes) },
        onDismiss = { aiDialog = false },
    )
}

fun delta(cur: Long, prev: Long): String = when {
    prev == 0L && cur == 0L -> tr("no change")
    prev == 0L -> tr("new")
    else -> { val pct = (cur - prev) * 100 / prev; tr("%1\$s%% vs prev.", (if (pct >= 0) "+" else "") + pct) }
}

@Composable
private fun AiExportDialog(period: String, onShare: (Boolean, Boolean) -> Unit, onCopy: (Boolean, Boolean) -> Unit, onDismiss: () -> Unit) {
    var tx by remember { mutableStateOf(true) }
    var notes by remember { mutableStateOf(true) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Send to AI for analysis")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Period: %1\$s (change it with the period buttons on this screen).", period), style = MaterialTheme.typography.bodyMedium)
                Text(tr("A text file with totals, budgets, categories, top merchants and your transactions, plus a ready request for the AI. Share it to Claude, ChatGPT or Gemini, or copy and paste it into the chat. Card numbers and bank notification texts are never included."), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) { androidx.compose.material3.Checkbox(tx, { tx = it }); Text(tr("Include the list of transactions"), style = MaterialTheme.typography.bodyMedium) }
                Row(verticalAlignment = Alignment.CenterVertically) { androidx.compose.material3.Checkbox(notes && tx, { notes = it }, enabled = tx); Text(tr("Include my notes"), style = MaterialTheme.typography.bodyMedium) }
                Text(tr("The file leaves the phone only when you send it, and then follows the privacy rules of the app you send it to."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onShare(tx, notes && tx) }) { Text(tr("Share file")) } },
        dismissButton = { TextButton(onClick = { onCopy(tx, notes && tx) }) { Text(tr("Copy text")) } },
    )
}
