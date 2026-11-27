package am.myfinance.app.ui.screens

import am.myfinance.app.R
import am.myfinance.app.service.PaymentNotificationListener
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.PeriodSelector
import am.myfinance.app.ui.common.RootTopBar
import am.myfinance.app.ui.common.TransactionListItem
import am.myfinance.app.ui.common.categoryLabel
import am.myfinance.app.ui.common.currency
import am.myfinance.app.ui.openTransactions
import am.myfinance.core.time.DateRange
import am.myfinance.core.time.PeriodPreset
import am.myfinance.data.db.TransactionRow
import am.myfinance.data.repo.BudgetRepository
import am.myfinance.data.repo.Dashboard
import am.myfinance.data.repo.DataQualityRepository
import am.myfinance.data.repo.DayPoint
import am.myfinance.data.repo.PeriodTotals
import am.myfinance.data.repo.QualityCounts
import am.myfinance.data.repo.Slice
import am.myfinance.data.repo.StatsRepository
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import am.myfinance.ui.charts.BarChart
import am.myfinance.ui.charts.ChartSlice
import am.myfinance.ui.charts.DonutChart
import am.myfinance.ui.components.AlertRow
import am.myfinance.ui.components.BudgetBar
import am.myfinance.ui.components.MoneyText
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.components.StatTile
import am.myfinance.ui.components.formatMinor
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

data class PeriodView(val totals: PeriodTotals, val daily: List<DayPoint>, val categories: List<Slice>)

@HiltViewModel
class BadgeViewModel @Inject constructor(quality: DataQualityRepository) : BaseViewModel() {
    val uncategorized: StateFlow<Int> = quality.uncategorizedCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val stats: StatsRepository, budgets: BudgetRepository, quality: DataQualityRepository, query: TransactionQueryRepository,
) : BaseViewModel() {
    val preset = MutableStateFlow(PeriodPreset.CURRENT_MONTH)
    val custom = MutableStateFlow<DateRange?>(null)
    val dashboard: StateFlow<Dashboard?> = stats.dashboard(budgets).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val quality: StateFlow<QualityCounts?> = quality.counts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val recent: StateFlow<List<TransactionRow>> = query.observe(TransactionFilter(), 6).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val period: StateFlow<PeriodView?> = combine(stats.changes, preset, custom) { _, p, c -> p to c }.mapLatest { (p, c) ->
        val range = p.resolve(LocalDate.now(stats.regional().zoneId), c)
        PeriodView(stats.totals(range), stats.daily(range), stats.byCategory(range))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val listenerEnabled = MutableStateFlow(true)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(nav: NavHostController, vm: DashboardViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val d by vm.dashboard.collectAsStateWithLifecycle()
    val q by vm.quality.collectAsStateWithLifecycle()
    val pv by vm.period.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val preset by vm.preset.collectAsStateWithLifecycle()
    val custom by vm.custom.collectAsStateWithLifecycle()
    val listener by vm.listenerEnabled.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.listenerEnabled.value = PaymentNotificationListener.isEnabled(ctx) }
    val cur = currency()
    val rs = LocalRegional.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            RootTopBar(stringResource(R.string.nav_dashboard), scroll) {
                IconButton(onClick = { nav.navigate("calendar") }) { Icon(Icons.Filled.CalendarMonth, stringResource(R.string.calendar)) }
                IconButton(onClick = { nav.navigate("assistant") }) { Icon(Icons.Filled.AutoAwesome, stringResource(R.string.assistant)) }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Alerts
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!listener) AlertRow(Icons.Filled.NotificationsOff, stringResource(R.string.notification_access_off), FinanceTheme.colors.danger) { nav.navigate("sources") }
                    val qc = q
                    if (qc != null && qc.possibleDuplicates > 0) AlertRow(Icons.Filled.ContentCopy, "${qc.possibleDuplicates} possible duplicate(s) need review — not counted until confirmed", FinanceTheme.colors.warning) { nav.navigate("duplicates") }
                    if (qc != null && qc.uncategorized > 0) AlertRow(Icons.Filled.HelpOutline, "${qc.uncategorized} ${stringResource(R.string.uncategorized).lowercase()}", MaterialTheme.colorScheme.primary) { nav.openTransactions("uncategorized") }
                    if (qc != null && qc.total - qc.uncategorized - qc.possibleDuplicates > 0) AlertRow(Icons.Filled.ReportProblem, "${qc.total - qc.uncategorized - qc.possibleDuplicates} data quality issue(s)", FinanceTheme.colors.warning) { nav.navigate("quality") }
                }
            }
            // Hero: this month
            item {
                val dd = d
                SectionCard(Modifier.padding(horizontal = 16.dp)) {
                    Text(stringResource(R.string.monthly_expenses), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    MoneyText(dd?.month?.expenseMinor ?: 0, cur, style = MaterialTheme.typography.displaySmall)
                    val limit = dd?.budgetLimitMinor
                    if (dd != null && limit != null) {
                        Spacer(Modifier.height(10.dp))
                        BudgetBar(limit - (dd.budgetRemainingMinor ?: 0), limit)
                        Spacer(Modifier.height(6.dp))
                        val rem = dd.budgetRemainingMinor ?: 0
                        Text("Budgets: ${formatMinor(limit - rem, cur)} spent of ${formatMinor(limit, cur)} · ${stringResource(R.string.remaining_budget).lowercase()} ${formatMinor(rem, cur)}", style = MaterialTheme.typography.bodySmall,
                            color = if (rem < 0) FinanceTheme.colors.danger else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if ((dd?.month?.unconvertedCount ?: 0) > 0) Text("${dd!!.month.unconvertedCount} foreign-currency transaction(s) not included — add an exchange rate", style = MaterialTheme.typography.bodySmall, color = FinanceTheme.colors.warning)
                }
            }
            item {
                val dd = d
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(stringResource(R.string.today), dd?.today ?: 0, cur, Modifier.weight(1f))
                        StatTile(stringResource(R.string.yesterday), dd?.yesterday ?: 0, cur, Modifier.weight(1f))
                        StatTile(stringResource(R.string.last_7_days), dd?.last7 ?: 0, cur, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(stringResource(R.string.income), dd?.month?.incomeMinor ?: 0, cur, Modifier.weight(1f), sub = stringResource(R.string.this_month), income = true)
                        StatTile(stringResource(R.string.net_cash_flow), dd?.month?.netCashFlowMinor ?: 0, cur, Modifier.weight(1f), sub = stringResource(R.string.this_month))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(stringResource(R.string.avg_daily), dd?.month?.averageDailyMinor ?: 0, cur, Modifier.weight(1f), sub = "${dd?.month?.transactionCount ?: 0} ${stringResource(R.string.transactions_count).lowercase()}")
                        StatTile(stringResource(R.string.annual_expenses), dd?.year?.expenseMinor ?: 0, cur, Modifier.weight(1f), sub = stringResource(R.string.this_year), onClick = { nav.navigate("analytics") })
                    }
                }
            }
            // Period charts
            item { PeriodSelector(preset, custom, { p, c -> vm.preset.value = p; vm.custom.value = c }) }
            item {
                val p = pv
                SectionCard(Modifier.padding(horizontal = 16.dp), title = stringResource(R.string.expenses)) {
                    if (p == null) Text("…") else {
                        Row {
                            Column(Modifier.weight(1f)) { Text(stringResource(R.string.expenses), style = MaterialTheme.typography.labelMedium); MoneyText(p.totals.expenseMinor, cur, style = MaterialTheme.typography.titleLarge) }
                            Column(Modifier.weight(1f)) { Text(stringResource(R.string.income), style = MaterialTheme.typography.labelMedium); MoneyText(p.totals.incomeMinor, cur, style = MaterialTheme.typography.titleLarge, color = FinanceTheme.colors.income) }
                        }
                        if (p.totals.refundsMinor > 0) Text("Includes −${formatMinor(p.totals.refundsMinor, cur)} refunds", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        if (p.daily.size > 1) {
                            val days = if (p.daily.size > 62) p.daily.groupBy { it.date.withDayOfMonth(1) }.map { (m, l) -> DayPoint(m, l.sumOf { it.expenseMinor }, l.sumOf { it.incomeMinor }, l.sumOf { it.count }) } else p.daily
                            BarChart(
                                days.map { it.expenseMinor }, days.map { if (p.daily.size > 62) it.date.month.name.take(3) else it.date.dayOfMonth.toString() },
                                valueText = { formatMinor(it, cur) }, secondary = days.map { it.incomeMinor }, secondaryColor = FinanceTheme.colors.income.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }
            item {
                val p = pv
                if (p != null && p.categories.isNotEmpty()) {
                    SectionCard(Modifier.padding(horizontal = 16.dp), title = "By category", action = "Analytics", onAction = { nav.navigate("analytics") }) {
                        val palette = FinanceTheme.colors.chart
                        val slices = p.categories.mapIndexed { i, s -> ChartSlice(categoryLabel(s.key, s.label), s.amountMinor, s.colorArgb?.let { Color(it) } ?: palette[i % palette.size], formatMinor(s.amountMinor, cur)) }
                        DonutChart(slices, stringResource(R.string.expenses), formatMinor(p.totals.expenseMinor, cur))
                    }
                }
            }
            item {
                SectionCard(Modifier.padding(horizontal = 16.dp), title = stringResource(R.string.nav_transactions), action = "All", onAction = { nav.openTransactions() }, contentPadding = PaddingValues(top = 16.dp, bottom = 16.dp)) {
                    if (recent.isEmpty()) Text("No transactions yet. Enable notification access and choose your banking apps in Settings → Monitored apps.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    recent.forEach { t -> TransactionListItem(t) { nav.navigate("transaction/${t.id}") } }
                }
            }
            item { Text("Today: ${rs.formatDate(System.currentTimeMillis())} · ${rs.zoneId}", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
        }
    }
}
