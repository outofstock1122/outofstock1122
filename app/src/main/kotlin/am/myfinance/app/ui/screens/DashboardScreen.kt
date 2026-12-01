package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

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
import am.myfinance.ui.components.ListGroup
import am.myfinance.ui.components.RowDivider
import am.myfinance.ui.theme.HeroGradient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.StrokeCap
import am.myfinance.ui.components.BudgetBar
import am.myfinance.ui.components.MoneyText
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.components.StatTile
import am.myfinance.ui.components.formatMinor
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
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
import androidx.compose.material.icons.filled.Sms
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
import kotlinx.coroutines.launch

data class PeriodView(val totals: PeriodTotals, val daily: List<DayPoint>, val categories: List<Slice>)

@HiltViewModel
class BadgeViewModel @Inject constructor(quality: DataQualityRepository) : BaseViewModel() {
    val uncategorized: StateFlow<Int> = quality.uncategorizedCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val stats: StatsRepository, budgets: BudgetRepository, quality: DataQualityRepository, query: TransactionQueryRepository,
    private val settings: am.myfinance.data.repo.SettingsRepository, private val ref: am.myfinance.data.repo.ReferenceRepository,
    private val db: am.myfinance.data.db.AppDatabase,
) : BaseViewModel() {
    /** Banking apps that post notifications but aren't monitored (package|label). */
    val unmonitoredBanks: StateFlow<List<Pair<String, String>>> = settings.preferences.mapLatest {
        settings.get(PaymentNotificationListener.KEY_UNMONITORED_BANKS).orEmpty().split('\n').filter { it.contains('|') }.map { it.substringBefore('|') to it.substringAfter('|') }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** (package, app label, sender) of bank-like senders whose messages are currently ignored. */
    val blockedSenders: StateFlow<List<Triple<String, String, String>>> = settings.preferences.mapLatest {
        settings.get(PaymentNotificationListener.KEY_BLOCKED_SENDERS).orEmpty().split('\n').mapNotNull { l ->
            l.split('|').takeIf { it.size >= 3 }?.let { Triple(it[0], it[1], it.drop(2).joinToString("|")) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun allowSender(pkg: String, label: String, sender: String) = act {
        val src = db.sources().get(pkg)
        val senders = (src?.allowedSenders.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() } + sender).distinctBy { it.lowercase() }.joinToString(", ")
        ref.saveSource(src?.copy(enabled = true, allowedSenders = senders)
            ?: am.myfinance.data.db.NotificationSourceEntity(pkg, label, true, true, senders, System.currentTimeMillis(), null))
        settings.put(PaymentNotificationListener.KEY_BLOCKED_SENDERS, blockedSenders.value.filterNot { it.first == pkg && it.third == sender }.joinToString("\n") { "${it.first}|${it.second}|${it.third}" })
        // Messages still in the notification shade are processed right away.
        kotlinx.coroutines.delay(300)
        val found = PaymentNotificationListener.instance?.inspectShade()?.count { it.result is am.myfinance.data.ingest.IngestionResult.Recorded } ?: 0
        say(tr("Messages from %1\$s are now read. Payments recorded from the notification shade: %2\$s", sender, found))
    }

    fun enableBank(pkg: String, label: String) = act(tr("%1\$s is now monitored", label)) {
        ref.saveSource(am.myfinance.data.db.NotificationSourceEntity(pkg, label, true, am.myfinance.notifications.MessagingSources.isMessagingApp(pkg), "", System.currentTimeMillis(), null))
        val rest = unmonitoredBanks.value.filter { it.first != pkg }.joinToString("\n") { "${it.first}|${it.second}" }
        settings.put(PaymentNotificationListener.KEY_UNMONITORED_BANKS, rest)
    }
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
    val listenerBroken = MutableStateFlow(false)
    val crashed = MutableStateFlow(false)
    fun checkListener(ctx: android.content.Context) = viewModelScope.launch {
        listenerEnabled.value = PaymentNotificationListener.isEnabled(ctx)
        crashed.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { am.myfinance.app.service.CrashLog.hasUnseenProblem(ctx) }
        kotlinx.coroutines.delay(3_000)
        listenerBroken.value = PaymentNotificationListener.isBroken(ctx)
    }
    fun fixListener(ctx: android.content.Context) = viewModelScope.launch {
        PaymentNotificationListener.requestReconnect(ctx)
        kotlinx.coroutines.delay(3_000)
        listenerBroken.value = PaymentNotificationListener.isBroken(ctx)
        say(if (listenerBroken.value) tr("Still not connected: open notification access, turn MyFinance off and on again") else tr("Payment detection is working again"))
    }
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
    val banks by vm.unmonitoredBanks.collectAsStateWithLifecycle()
    val blocked by vm.blockedSenders.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.checkListener(ctx) }
    val broken by vm.listenerBroken.collectAsStateWithLifecycle()
    val crashed by vm.crashed.collectAsStateWithLifecycle()
    val shareScope = androidx.compose.runtime.rememberCoroutineScope()
    val cur = currency()
    val rs = LocalRegional.current
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val today = java.time.LocalDate.now(rs.zoneId)
    val monthTitle = today.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, java.util.Locale.getDefault()).replaceFirstChar { it.uppercase() } + " " + today.year

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            RootTopBar(stringResource(R.string.nav_dashboard), scroll, subtitle = monthTitle) {
                IconButton(onClick = { nav.navigate("calendar") }) { Icon(Icons.Filled.CalendarMonth, stringResource(R.string.calendar)) }
                IconButton(onClick = { nav.navigate("assistant") }) { Icon(Icons.Filled.AutoAwesome, stringResource(R.string.assistant)) }
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { HeroCard(d, cur) }

            // Everything that needs the user's attention, in one compact group.
            val qc = q
            item {
                val dupColor = FinanceTheme.colors.warning; val dangerColor = FinanceTheme.colors.danger; val primary = MaterialTheme.colorScheme.primary
                val rows = buildList {
                    if (!listener) add(Triple(Icons.Filled.NotificationsOff, tr("Notification access is off"), dangerColor to "sources"))
                    if (qc != null && qc.possibleDuplicates > 0) add(Triple(Icons.Filled.ContentCopy, tr("%1\$s: %2\$s · not counted", stringResource(R.string.possible_duplicates), qc.possibleDuplicates), dupColor to "duplicates"))
                    if (qc != null && qc.uncategorized > 0) add(Triple(Icons.Filled.HelpOutline, "${stringResource(R.string.uncategorized)}: ${qc.uncategorized}", primary to "transactions?filter=uncategorized"))
                    val other = if (qc == null) 0 else qc.total - qc.uncategorized - qc.possibleDuplicates
                    if (other > 0) add(Triple(Icons.Filled.ReportProblem, "${stringResource(R.string.data_quality)}: ${other}", dupColor to "quality"))
                }
                if (crashed) ListGroup(Modifier.padding(bottom = 12.dp)) {
                    AlertRow(Icons.Filled.ReportProblem, tr("MyFinance closed unexpectedly — tap to send a diagnostic report"), FinanceTheme.colors.danger) {
                        shareScope.launch { runCatching { am.myfinance.app.service.CrashLog.share(ctx, tr("Send diagnostic report")) }; vm.crashed.value = false }
                    }
                }
                if (broken) ListGroup(Modifier.padding(bottom = 12.dp)) {
                    AlertRow(Icons.Filled.NotificationsOff, tr("Payment detection is not working (Android disconnected it after the update) — tap to fix"), FinanceTheme.colors.danger) { vm.fixListener(ctx) }
                }
                if (blocked.isNotEmpty()) ListGroup(Modifier.padding(bottom = 12.dp), title = tr("Bank messages ignored")) {
                    blocked.forEachIndexed { i, (pkg, label, sender) ->
                        if (i > 0) RowDivider(56)
                        AlertRow(Icons.Filled.Sms, tr("%1\$s: messages from “%2\$s” are ignored — tap to read payments from this sender", label, sender), FinanceTheme.colors.danger) { vm.allowSender(pkg, label, sender) }
                    }
                }
                if (banks.isNotEmpty()) ListGroup(Modifier.padding(bottom = 12.dp), title = tr("Banking apps found")) {
                    banks.forEachIndexed { i, (pkg, label) ->
                        if (i > 0) RowDivider(56)
                        AlertRow(Icons.Filled.AccountBalance, tr("%1\$s sends notifications but is not monitored — tap to enable", label), FinanceTheme.colors.danger) { vm.enableBank(pkg, label) }
                    }
                }
                if (rows.isNotEmpty()) ListGroup(title = tr("Needs attention")) {
                    rows.forEachIndexed { i, (icon, text, target) ->
                        if (i > 0) RowDivider(56)
                        AlertRow(icon, text, target.first) { nav.navigate(target.second) }
                    }
                }
            }
            item {
                val dd = d
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile(stringResource(R.string.income), dd?.month?.incomeMinor ?: 0, cur, Modifier.weight(1f), sub = stringResource(R.string.this_month), income = true, icon = Icons.Filled.TrendingUp)
                        StatTile(stringResource(R.string.net_cash_flow), dd?.month?.netCashFlowMinor ?: 0, cur, Modifier.weight(1f), sub = stringResource(R.string.this_month), icon = Icons.Filled.AccountBalance)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile(stringResource(R.string.avg_daily), dd?.month?.averageDailyMinor ?: 0, cur, Modifier.weight(1f), sub = "${dd?.month?.transactionCount ?: 0} ${stringResource(R.string.transactions_count).lowercase()} · " + tr("%1\$s days", dd?.month?.trackedDays ?: 0), icon = Icons.Filled.Today)
                        StatTile(stringResource(R.string.annual_expenses), dd?.year?.expenseMinor ?: 0, cur, Modifier.weight(1f), sub = stringResource(R.string.this_year), onClick = { nav.navigate("analytics") }, icon = Icons.Filled.DateRange)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PeriodSelector(preset, custom, { p, c -> vm.preset.value = p; vm.custom.value = c }, sidePadding = 0.dp)
                    val p = pv
                    SectionCard(contentPadding = PaddingValues(14.dp)) {
                        if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
                            Row {
                                Column(Modifier.weight(1f)) { Text(stringResource(R.string.expenses), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); MoneyText(p.totals.expenseMinor, cur, style = MaterialTheme.typography.titleLarge) }
                                Column(Modifier.weight(1f)) { Text(stringResource(R.string.income), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); MoneyText(p.totals.incomeMinor, cur, style = MaterialTheme.typography.titleLarge, color = FinanceTheme.colors.income) }
                            }
                            if (p.totals.refundsMinor > 0) Text(tr("Includes −%1\$s refunds", formatMinor(p.totals.refundsMinor, cur)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (p.daily.size > 1) {
                                Spacer(Modifier.height(8.dp))
                                val days = if (p.daily.size > 62) p.daily.groupBy { it.date.withDayOfMonth(1) }.map { (m, l) -> DayPoint(m, l.sumOf { it.expenseMinor }, l.sumOf { it.incomeMinor }, l.sumOf { it.count }) } else p.daily
                                BarChart(
                                    days.map { it.expenseMinor }, days.map { if (p.daily.size > 62) it.date.month.name.take(3) else it.date.dayOfMonth.toString() },
                                    valueText = { formatMinor(it, cur) }, height = 130,
                                )
                            }
                        }
                    }
                }
            }
            item {
                val p = pv
                if (p != null && p.categories.isNotEmpty()) {
                    SectionCard(title = tr("By category"), action = stringResource(R.string.nav_analytics), onAction = { nav.navigate("analytics") }, contentPadding = PaddingValues(14.dp)) {
                        val palette = FinanceTheme.colors.chart
                        val slices = p.categories.mapIndexed { i, s -> ChartSlice(categoryLabel(s.key, s.label), s.amountMinor, s.colorArgb?.let { Color(it) } ?: palette[i % palette.size], formatMinor(s.amountMinor, cur)) }
                        DonutChart(slices, stringResource(R.string.expenses), formatMinor(p.totals.expenseMinor, cur), maxLegend = 6)
                    }
                }
            }
            item {
                ListGroup(title = stringResource(R.string.nav_transactions), action = tr("All"), onAction = { nav.openTransactions() }) {
                    if (recent.isEmpty()) Text(tr("No transactions yet. Enable notification access and choose your banking apps in Settings → Monitored apps."), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    recent.forEachIndexed { i, t ->
                        if (i > 0) RowDivider()
                        TransactionListItem(t) { nav.navigate("transaction/${t.id}") }
                    }
                }
            }
        }
    }
}

/** Gradient summary: month spending, budget progress and today / yesterday / 7 days. */
@Composable
private fun HeroCard(d: Dashboard?, cur: am.myfinance.core.money.CurrencyCode) {
    val onHero = Color.White
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(HeroGradient)).padding(18.dp),
    ) {
        Text(stringResource(R.string.monthly_expenses), style = MaterialTheme.typography.labelLarge, color = onHero.copy(alpha = 0.8f))
        if (d == null) Text("—", style = MaterialTheme.typography.displaySmall, color = onHero)
        else MoneyText(d.month.expenseMinor, cur, style = MaterialTheme.typography.displaySmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = onHero)
        val limit = d?.budgetLimitMinor
        if (d != null && limit != null) {
            val spent = limit - (d.budgetRemainingMinor ?: 0)
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (spent.toFloat() / limit).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = if (spent > limit) Color(0xFFFF8A80) else onHero, trackColor = onHero.copy(alpha = 0.25f), strokeCap = StrokeCap.Round, drawStopIndicator = {},
            )
            Spacer(Modifier.height(6.dp))
            Text(tr("Budgets: %1\$s of %2\$s · left %3\$s", formatMinor(spent, cur), formatMinor(limit, cur), formatMinor(limit - spent, cur)), style = MaterialTheme.typography.labelMedium, color = onHero.copy(alpha = 0.85f))
        }
        if ((d?.month?.unconvertedCount ?: 0) > 0) Text(tr("%1\$s foreign-currency transaction(s) not included — add an exchange rate", d!!.month.unconvertedCount), style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFE0B2))
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(onHero.copy(alpha = 0.12f)).padding(vertical = 10.dp)) {
            listOf(stringResource(R.string.today) to (d?.today ?: 0), stringResource(R.string.yesterday) to (d?.yesterday ?: 0), stringResource(R.string.last_7_days) to (d?.last7 ?: 0)).forEachIndexed { i, (label, v) ->
                if (i > 0) Box(Modifier.width(1.dp).height(34.dp).background(onHero.copy(alpha = 0.25f)))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = onHero.copy(alpha = 0.75f), maxLines = 1)
                    if (d == null) Text("—", color = onHero) else MoneyText(v, cur, style = MaterialTheme.typography.titleSmall, color = onHero)
                }
            }
        }
    }
}
