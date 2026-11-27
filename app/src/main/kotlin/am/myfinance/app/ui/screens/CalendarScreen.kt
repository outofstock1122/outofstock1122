package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.analytics.CalendarStats
import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.TransactionListItem
import am.myfinance.app.ui.common.currency
import am.myfinance.core.time.DateRange
import am.myfinance.data.db.TransactionRow
import am.myfinance.data.repo.DayPoint
import am.myfinance.data.repo.StatsRepository
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import am.myfinance.ui.components.MoneyText
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.components.formatMinor
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CalendarMonth(val month: YearMonth, val days: Map<LocalDate, DayPoint>, val high: Set<LocalDate>)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CalendarViewModel @Inject constructor(private val stats: StatsRepository, private val query: TransactionQueryRepository) : BaseViewModel() {
    val month = MutableStateFlow(YearMonth.now())
    val selected = MutableStateFlow<LocalDate?>(null)

    init {
        // "Today" is defined by the configured time zone (Asia/Yerevan by default), not the device zone.
        viewModelScope.launch { val today = LocalDate.now(stats.regional().zoneId); month.value = YearMonth.from(today); selected.value = today }
    }
    val data = combine(stats.changes, month) { _, m -> m }.mapLatest { m ->
        val days = stats.daily(DateRange(m.atDay(1), m.atEndOfMonth()))
        // High-spend detection uses the last 90 days as baseline, so a single month doesn't hide outliers.
        val baseline = stats.daily(DateRange(m.atEndOfMonth().minusDays(89), m.atEndOfMonth()))
        CalendarMonth(m, days.associateBy { it.date }, CalendarStats.highSpendDays(baseline.associate { it.date to it.expenseMinor }))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val dayTransactions = selected.flatMapLatest { d ->
        val rs = stats.regional()
        query.observe(if (d == null) TransactionFilter(fromMillis = 0, toMillisExclusive = 0) else TransactionFilter(fromMillis = rs.startOfDay(d), toMillisExclusive = rs.endOfDay(d)), 500)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList<TransactionRow>())
}

@Composable
fun CalendarScreen(nav: NavHostController, vm: CalendarViewModel = hiltViewModel()) {
    val data by vm.data.collectAsStateWithLifecycle()
    val month by vm.month.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val txs by vm.dayTransactions.collectAsStateWithLifecycle()
    val cur = currency()
    val rs = LocalRegional.current
    Scaffold(topBar = { BackTopBar(tr("Financial calendar"), { nav.popBackStack() }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.month.value = month.minusMonths(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, tr("Previous month")) }
                    Text("${month.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()).replaceFirstChar { it.uppercase() }} ${month.year}", Modifier.weight(1f).clickable { vm.month.value = YearMonth.now(rs.zoneId) }, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { vm.month.value = month.plusMonths(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, tr("Next month")) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    val first = rs.firstDayOfWeek
                    (0..6).map { first.plus(it.toLong()) }.forEach { d ->
                        Text(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                val d = data
                val first = month.atDay(1)
                val offset = ((first.dayOfWeek.value - rs.firstDayOfWeek.value) + 7) % 7
                val cells = (0 until offset).map { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
                Column(Modifier.padding(horizontal = 8.dp)) {
                    cells.chunked(7).forEach { week ->
                        Row(Modifier.fillMaxWidth()) {
                            week.forEach { day -> DayCell(day, d?.days?.get(day), day != null && d?.high?.contains(day) == true, day == selected, LocalDate.now(rs.zoneId), Modifier.weight(1f)) { vm.selected.value = day } }
                            repeat(7 - week.size) { Box(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            item {
                val d = data
                if (d != null) {
                    val exp = d.days.values.sumOf { it.expenseMinor }; val inc = d.days.values.sumOf { it.incomeMinor }
                    SectionCard(Modifier.padding(16.dp)) {
                        Row {
                            Column(Modifier.weight(1f)) { Text(tr("Month expenses"), style = MaterialTheme.typography.labelSmall); MoneyText(exp, cur) }
                            Column(Modifier.weight(1f)) { Text(tr("Month income"), style = MaterialTheme.typography.labelSmall); MoneyText(inc, cur, color = FinanceTheme.colors.income) }
                            Column(Modifier.weight(1f)) { Text(tr("Balance"), style = MaterialTheme.typography.labelSmall); MoneyText(inc - exp, cur) }
                        }
                        Text(tr("Red days: unusually high spending compared to your last 90 days."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            selected?.let { day ->
                item {
                    val p = data?.days?.get(day)
                    Text(tr("%1\$s · expenses %2\$s · income %3\$s · %4\$s transactions · balance %5\$s", rs.dateFormatter.format(day), formatMinor(p?.expenseMinor ?: 0, cur), formatMinor(p?.incomeMinor ?: 0, cur), txs.size, formatMinor((p?.incomeMinor ?: 0) - (p?.expenseMinor ?: 0), cur)),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                }
                items(txs, key = { it.id }) { t -> TransactionListItem(t) { nav.navigate("transaction/${t.id}") } }
            }
        }
    }
}

@Composable
private fun DayCell(day: LocalDate?, p: DayPoint?, high: Boolean, selected: Boolean, today: LocalDate, modifier: Modifier, onClick: () -> Unit) {
    if (day == null) { Box(modifier.aspectRatio(0.8f)); return }
    val bg = when { high -> FinanceTheme.colors.danger.copy(alpha = 0.15f); (p?.expenseMinor ?: 0) > 0 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.07f); else -> MaterialTheme.colorScheme.surface }
    Column(
        modifier.aspectRatio(0.8f).padding(2.dp).background(bg, MaterialTheme.shapes.small)
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small) else Modifier)
            .clickable(onClick = onClick).padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.labelMedium, color = if (day == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        if (p != null && p.expenseMinor != 0L) Text(compact(p.expenseMinor), fontSize = 9.sp, color = if (high) FinanceTheme.colors.danger else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        if (p != null && p.incomeMinor > 0) Text("+" + compact(p.incomeMinor), fontSize = 9.sp, color = FinanceTheme.colors.income, maxLines = 1)
        if (p != null && p.count > 0) Text("${p.count}×", fontSize = 8.sp, color = MaterialTheme.colorScheme.outline)
    }
}

/** Compact display only (e.g. 12.5k). Never used for calculations. */
private fun compact(minor: Long): String {
    val major = minor / 100
    return when {
        kotlin.math.abs(major) >= 1_000_000 -> "${major / 100_000 / 10.0}M"
        kotlin.math.abs(major) >= 100_000 -> "${major / 1000}k"
        kotlin.math.abs(major) >= 1_000 -> "${major / 100 / 10.0}k"
        else -> major.toString()
    }
}
