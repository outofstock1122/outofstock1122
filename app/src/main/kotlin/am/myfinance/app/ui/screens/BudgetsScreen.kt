package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.analytics.BudgetState
import am.myfinance.app.R
import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.RootTopBar
import am.myfinance.app.ui.common.categoryLabel
import am.myfinance.app.ui.common.currency
import am.myfinance.app.ui.common.groupLabel
import am.myfinance.core.money.AmountParser
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.data.db.BudgetEntity
import am.myfinance.data.db.BudgetPeriod
import am.myfinance.data.db.RecurringPaymentEntity
import am.myfinance.data.db.RecurringStatus
import am.myfinance.data.repo.BudgetRepository
import am.myfinance.data.repo.BudgetStatus
import am.myfinance.data.repo.RecurringRepository
import am.myfinance.data.repo.ReferenceRepository
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.StatsRepository
import am.myfinance.ui.components.BudgetBar
import am.myfinance.ui.components.ConfirmDialog
import am.myfinance.ui.components.EmptyState
import am.myfinance.ui.components.MoneyText
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.components.formatMinor
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BudgetsViewModel @Inject constructor(
    private val budgets: BudgetRepository, private val stats: StatsRepository, private val settings: SettingsRepository, ref: ReferenceRepository,
    private val recurring: RecurringRepository, db: am.myfinance.data.db.AppDatabase,
    private val importer: am.myfinance.data.importer.BudgetImporter,
    @dagger.hilt.android.qualifiers.ApplicationContext private val ctx: android.content.Context,
) : BaseViewModel() {
    val importPlan = kotlinx.coroutines.flow.MutableStateFlow<am.myfinance.data.importer.ImportPlan?>(null)
    fun loadImport(uri: android.net.Uri) = act {
        val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Can't open the file")
        }
        val plan = try { importer.plan(bytes) } catch (e: IllegalArgumentException) { throw am.myfinance.data.repo.ValidationException(tr("No budget table found: the sheet needs a “Category” column and a “Plan” column")) }
        if (plan.budgets.isEmpty()) throw am.myfinance.data.repo.ValidationException(tr("The table has no amounts to import"))
        importPlan.value = plan
    }
    fun applyImport(includeOverall: Boolean) = act {
        val plan = importPlan.value ?: return@act
        val r = importer.apply(plan, includeOverall, "")
        importPlan.value = null
        say(tr("Budget imported: %1\$s new, %2\$s updated, %3\$s new categories", r.created, r.updated, r.newCategories))
    }

    val statuses = combine(stats.changes, db.budgets().observeAll()) { _, _ -> }.mapLatest { budgets.all(LocalDate.now(settings.current().regional.zoneId)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val categories = ref.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val groups = ref.groups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val recurringList = recurring.visible.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun save(b: BudgetEntity, reserve: Boolean = false) = act(tr("Budget saved")) {
        val id = budgets.save(b)
        budgets.setReserve(id, reserve && b.period == BudgetPeriod.MONTHLY, LocalDate.now(settings.current().regional.zoneId))
    }

    /** This month's plan: income, planned spending (budgets), spending outside any budget, and what should remain. */
    data class MonthPlan(
        val incomeMinor: Long, val plannedMinor: Long, val spentMinor: Long,
        val unbudgeted: List<am.myfinance.data.repo.Slice>,
    ) {
        val unbudgetedMinor get() = unbudgeted.sumOf { it.amountMinor }
        val expectedLeftMinor get() = incomeMinor - plannedMinor - unbudgetedMinor
    }
    val monthPlan = combine(stats.changes, db.budgets().observeAll()) { _, all -> all }.mapLatest { all ->
        val rs = settings.current().regional
        val today = LocalDate.now(rs.zoneId)
        val month = am.myfinance.core.time.PeriodPreset.CURRENT_MONTH.resolve(today)
        val monthly = all.filter { it.active && it.period == BudgetPeriod.MONTHLY }
        val budgeted = monthly.mapNotNull { it.categoryId }.toSet()
        val hasGroupBudgets = monthly.any { it.expenseGroupId != null }
        val overall = monthly.firstOrNull { it.categoryId == null && it.expenseGroupId == null }
        // Category budgets are the plan; the overall budget is only used when there are none (it is a cap, not extra spending).
        val categorySum = monthly.filter { it.categoryId != null }.sumOf { it.limitMinor }
        val planned = if (categorySum > 0) categorySum else overall?.limitMinor ?: 0
        val totals = stats.totals(month)
        val unbudgeted = if (budgeted.isEmpty() || hasGroupBudgets) emptyList() else stats.byCategory(month).filter { it.amountMinor > 0 && it.id !in budgeted }
        MonthPlan(totals.incomeMinor, planned, totals.expenseMinor, unbudgeted)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun delete(id: Long) = act(tr("Budget deleted")) { budgets.delete(id) }
    fun detect() = act { say(tr("Found %1\$s recurring payment pattern(s)", recurring.detect())) }
    fun setRecurring(id: Long, s: RecurringStatus) = act { recurring.setStatus(id, s) }
}

@Composable
fun BudgetsScreen(nav: NavHostController, vm: BudgetsViewModel = hiltViewModel()) {
    val list by vm.statuses.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<BudgetEntity?>(null) }
    val reserveOf = remember { mutableStateOf(false) }
    val cur = currency()
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.loadImport(it) } }
    val plan by vm.importPlan.collectAsStateWithLifecycle()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection), snackbarHost = { SnackbarHost(snack) },
        topBar = { RootTopBar(stringResource(R.string.nav_budgets), scroll) {
            IconButton(onClick = { pickFile.launch(importMimeTypes) }) { Icon(Icons.Filled.UploadFile, tr("Import budget from Excel")) }
            IconButton(onClick = { nav.navigate("recurring") }) { Icon(Icons.Filled.Repeat, tr("Recurring")) }
        } },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { reserveOf.value = false; editing = BudgetEntity(0, "", null, null, 0, cur.code, BudgetPeriod.MONTHLY, null, null, 80, true, null) }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text(tr("New budget")) })
        },
    ) { padding ->
        val mp by vm.monthPlan.collectAsStateWithLifecycle()
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            mp?.takeIf { it.incomeMinor > 0 && it.plannedMinor > 0 }?.let { p -> item(key = "plan") { MonthPlanCard(p, cur) } }
            if (list.isEmpty()) item {
                EmptyState(Icons.Filled.Savings, tr("No budgets yet"), tr("Create monthly limits for categories (e.g. Groceries 100,000 ֏) or expense groups. You'll be notified at 80% and when exceeded."))
                TextButton(onClick = { pickFile.launch(importMimeTypes) }) { Text(tr("Import budget from Excel")) }
            }
            items(list, key = { it.budget.id }) { s ->
                val cats by vm.categories.collectAsStateWithLifecycle()
                val groups by vm.groups.collectAsStateWithLifecycle()
                val label = when {
                    s.budget.categoryId != null -> cats.firstOrNull { it.id == s.budget.categoryId }?.let { categoryLabel(it) } ?: ""
                    s.budget.expenseGroupId != null -> groups.firstOrNull { it.id == s.budget.expenseGroupId }?.let { groupLabel(it) } ?: ""
                    else -> tr("All expenses")
                }
                BudgetCard(s, label) { reserveOf.value = s.reserveSince != null; editing = s.budget }
            }
            mp?.unbudgeted?.takeIf { it.isNotEmpty() }?.let { list ->
                item(key = "unbudgeted") {
                    val cats by vm.categories.collectAsStateWithLifecycle()
                    SectionCard {
                        Text(tr("Spending without a budget this month"), style = MaterialTheme.typography.titleMedium)
                        Text(tr("Not covered by any budget, so your plan doesn't include it. Tap to create a budget."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        list.forEach { sl ->
                            val c = cats.firstOrNull { it.id == sl.id }
                            Row(Modifier.fillMaxWidth().clickable {
                                val step = Money.of(java.math.BigDecimal(5000), cur).minor
                                val limit = ((sl.amountMinor + step - 1) / step) * step
                                reserveOf.value = false
                                editing = BudgetEntity(0, "", sl.id, null, limit, cur.code, BudgetPeriod.MONTHLY, null, null, 80, true, null)
                            }.padding(vertical = 8.dp)) {
                                Text(c?.let { categoryLabel(it) } ?: sl.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                MoneyText(sl.amountMinor, cur, style = MaterialTheme.typography.bodyMedium)
                                Text("  +", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }
    editing?.let { b -> BudgetEditor(vm, b, reserveOf.value) { editing = null } }
    plan?.let { p -> ImportPreview(p, cur, onConfirm = { vm.applyImport(it) }, onDismiss = { vm.importPlan.value = null }) }
}

private val importMimeTypes = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/csv", "text/comma-separated-values", "text/plain", "application/octet-stream",
)

@Composable
private fun ImportPreview(plan: am.myfinance.data.importer.ImportPlan, cur: CurrencyCode, onConfirm: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var overall by remember { mutableStateOf(true) }
    fun money(v: java.math.BigDecimal) = formatMinor(Money.of(v, cur).minor, cur)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Import budget")) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                plan.income?.let { inc ->
                    Text(tr("Income: %1\$s · planned spending: %2\$s · left: %3\$s", money(inc), money(plan.total), money(inc - plan.total)), style = MaterialTheme.typography.bodyMedium)
                } ?: Text(tr("Planned spending: %1\$s", money(plan.total)), style = MaterialTheme.typography.bodyMedium)
                plan.rows.forEach { r ->
                    Column {
                        Text("${r.row.name} · ${money(r.row.amount)}", style = MaterialTheme.typography.bodyMedium)
                        val (text, color) = when {
                            r.skipReason == "savings" -> tr("skipped: savings / debt payoff, not spending") to MaterialTheme.colorScheme.onSurfaceVariant
                            r.skipReason != null -> tr("skipped: no amount") to MaterialTheme.colorScheme.onSurfaceVariant
                            else -> {
                                val names = r.targets.map { t ->
                                    when (t) {
                                        is am.myfinance.data.importer.ImportTarget.Existing -> categoryLabel(t.systemKey, t.name)
                                        is am.myfinance.data.importer.ImportTarget.New -> tr("new category")
                                    }
                                }
                                ("→ " + names.joinToString(" + ") + if (r.targets.size > 1) " " + tr("(split evenly)") else "") to
                                    (if (r.targets.any { it is am.myfinance.data.importer.ImportTarget.New }) FinanceTheme.colors.warning else MaterialTheme.colorScheme.primary)
                            }
                        }
                        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { overall = !overall }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(overall, { overall = it })
                    Text(tr("Also an overall monthly budget of %1\$s", money(plan.total)), style = MaterialTheme.typography.bodySmall)
                }
                Text(tr("Lines for the same category are added up. Existing monthly budgets of these categories are updated, not duplicated. Amounts can be changed later."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(overall) }) { Text(tr("Import")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun BudgetCard(s: BudgetStatus, label: String, onClick: () -> Unit) {
    val cur = CurrencyCode.of(s.budget.currency)
    val rs = LocalRegional.current
    SectionCard(Modifier.clickable(onClick = onClick)) {
        Row {
            Column(Modifier.weight(1f)) {
                Text(s.budget.name.ifBlank { label }, style = MaterialTheme.typography.titleMedium)
                Text("$label · ${tr(s.budget.period.name.lowercase())} · ${rs.dateFormatter.format(s.range.start)}–${rs.dateFormatter.format(s.range.endInclusive)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.reserveSince != null) Text(tr("Reserve · carried over: %1\$s", formatMinor(s.carryMinor, cur)), style = MaterialTheme.typography.bodySmall, color = if (s.carryMinor < 0) FinanceTheme.colors.danger else FinanceTheme.colors.income)
            }
            Text("${s.progress.percentUsed}%", style = MaterialTheme.typography.titleMedium, color = when (s.progress.state) { BudgetState.EXCEEDED -> FinanceTheme.colors.danger; BudgetState.WARNING -> FinanceTheme.colors.warning; else -> MaterialTheme.colorScheme.primary })
        }
        Spacer(Modifier.height(10.dp))
        BudgetBar(s.spentMinor, s.limitMinor, warnPercent = s.budget.warnPercent)
        Spacer(Modifier.height(8.dp))
        Row {
            Column(Modifier.weight(1f)) { Text(tr("Spent"), style = MaterialTheme.typography.labelSmall); MoneyText(s.spentMinor, cur, style = MaterialTheme.typography.bodyMedium) }
            Column(Modifier.weight(1f)) { Text(tr("Remaining"), style = MaterialTheme.typography.labelSmall); MoneyText(s.progress.remainingMinor, cur, style = MaterialTheme.typography.bodyMedium, color = if (s.progress.remainingMinor < 0) FinanceTheme.colors.danger else null) }
            Column(Modifier.weight(1f)) { Text(tr("Budget"), style = MaterialTheme.typography.labelSmall); MoneyText(s.limitMinor, cur, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun BudgetEditor(vm: BudgetsViewModel, b: BudgetEntity, reserveInitially: Boolean, onDismiss: () -> Unit) {
    var reserve by remember { mutableStateOf(reserveInitially) }
    val cats by vm.categories.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf(b.name) }
    var amount by remember { mutableStateOf(if (b.limitMinor > 0) Money(b.limitMinor, CurrencyCode.of(b.currency)).decimal.stripTrailingZeros().toPlainString() else "") }
    var cat by remember { mutableStateOf(b.categoryId) }
    var group by remember { mutableStateOf(b.expenseGroupId) }
    var period by remember { mutableStateOf(b.period) }
    var warn by remember { mutableStateOf(b.warnPercent.toString()) }
    var startDays by remember { mutableStateOf(b.customStartEpochDay?.toString() ?: "") }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (b.id == 0L) tr("New budget") else tr("Edit budget")) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name (optional)")) }, singleLine = true)
                OutlinedTextField(amount, { amount = it }, label = { Text(tr("Limit (%1\$s)", b.currency)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text(tr("Period"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { BudgetPeriod.entries.forEach { p -> FilterChip(period == p, { period = p }, { Text(tr(p.name.lowercase())) }) } }
                if (period == BudgetPeriod.CUSTOM) Text(tr("Custom periods run from this month's first day for 30 days by default; edit dates later."), style = MaterialTheme.typography.bodySmall)
                Text(tr("Applies to"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(cat == null && group == null, { cat = null; group = null }, { Text(tr("All expenses")) })
                    cats.filter { it.systemKey != "uncategorized" }.forEach { c -> FilterChip(cat == c.id, { cat = c.id; group = null }, { Text(categoryLabel(c)) }) }
                    groups.forEach { g -> FilterChip(group == g.id, { group = g.id; cat = null }, { Text(tr("Group: ") + groupLabel(g)) }) }
                }
                OutlinedTextField(warn, { warn = it.filter(Char::isDigit).take(3) }, label = { Text(tr("Warn at %")) }, singleLine = true)
                if (period == BudgetPeriod.MONTHLY) Row(Modifier.fillMaxWidth().clickable { reserve = !reserve }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Reserve (carry over)"), style = MaterialTheme.typography.bodyLarge)
                        Text(tr("What is not spent stays for next month; overspending is taken from it. For car service, home repairs, gifts."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(reserve, { reserve = it })
                }
                if (b.id != 0L) TextButton(onClick = { confirmDelete = true }) { Text(tr("Delete budget"), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val a = AmountParser.parse(amount)
                if (a == null || a.signum() <= 0) { vm.say(tr("Enter a positive limit")); return@TextButton }
                val today = LocalDate.now()
                vm.save(reserve = reserve, b = b.copy(name = name, limitMinor = Money.of(a, CurrencyCode.of(b.currency)).minor, categoryId = cat, expenseGroupId = group, period = period,
                    warnPercent = warn.toIntOrNull()?.coerceIn(1, 100) ?: 80,
                    customStartEpochDay = if (period == BudgetPeriod.CUSTOM) (b.customStartEpochDay ?: today.withDayOfMonth(1).toEpochDay()) else null,
                    customEndEpochDay = if (period == BudgetPeriod.CUSTOM) (b.customEndEpochDay ?: today.withDayOfMonth(1).plusDays(29).toEpochDay()) else null))
                onDismiss()
            }) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
    if (confirmDelete) ConfirmDialog(tr("Delete budget?"), tr("Transactions are not affected."), tr("Delete"), { vm.delete(b.id); onDismiss() }, { confirmDelete = false }, destructive = true)
}

@Composable
fun RecurringScreen(nav: NavHostController, vm: BudgetsViewModel = hiltViewModel()) {
    val list by vm.recurringList.collectAsStateWithLifecycle()
    val rs = LocalRegional.current
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Recurring payments"), { nav.popBackStack() }) { TextButton(onClick = { vm.detect() }) { Text(tr("Detect")) } } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(tr("Detected from your history. Next dates and amounts are ESTIMATES — no transaction is ever created from a prediction."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (list.isEmpty()) item { EmptyState(Icons.Filled.Repeat, tr("Nothing detected yet"), tr("Needs at least 3 regular occurrences (2 for yearly). Tap Detect, or mark a transaction as recurring.")) }
            items(list, key = { it.id }) { r: RecurringPaymentEntity ->
                val cur = CurrencyCode.of(r.currency)
                SectionCard(Modifier.clickable { nav.navigate("transactions?filter=merchant:${r.merchantKey}") }) {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text(r.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(tr("%1\$s · %2\$s payments · confidence %3\$s%%", r.cadence.lowercase(), r.occurrences, r.confidence) + if (r.status == RecurringStatus.SUGGESTED) tr(" · suggested") else tr(" · confirmed"), style = MaterialTheme.typography.bodySmall)
                            r.nextExpectedEpochDay?.let { Text(tr("Next expected ≈ %1\$s (estimate)", rs.dateFormatter.format(LocalDate.ofEpochDay(it))), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                        }
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                            MoneyText(r.expectedAmountMinor, cur)
                            if (r.amountVaries) Text(tr("varies"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (r.status == RecurringStatus.SUGGESTED) AssistChip({ vm.setRecurring(r.id, RecurringStatus.CONFIRMED) }, { Text(tr("Confirm")) })
                        AssistChip({ vm.setRecurring(r.id, RecurringStatus.DISMISSED) }, { Text(tr("Not recurring")) })
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanLine(label: String, minor: Long, cur: CurrencyCode, color: androidx.compose.ui.graphics.Color? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        MoneyText(minor, cur, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun MonthPlanCard(p: BudgetsViewModel.MonthPlan, cur: CurrencyCode) {
    SectionCard {
        Text(tr("This month's plan"), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        PlanLine(tr("Income"), p.incomeMinor, cur)
        PlanLine(tr("Planned spending (budgets)"), -p.plannedMinor, cur)
        if (p.unbudgetedMinor > 0) PlanLine(tr("Spent outside budgets"), -p.unbudgetedMinor, cur, FinanceTheme.colors.warning)
        PlanLine(tr("Should remain at month end"), p.expectedLeftMinor, cur, if (p.expectedLeftMinor < 0) FinanceTheme.colors.danger else FinanceTheme.colors.income)
        Spacer(Modifier.height(6.dp))
        Text(
            if (p.expectedLeftMinor > 0) tr("Keep it on the card and use it to pay down the credit line or save — this is the money that makes progress every month.")
            else tr("The plan doesn't fit the income: reduce budgets or spending outside budgets."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        PlanLine(tr("Spent so far"), p.spentMinor, cur)
    }
}
