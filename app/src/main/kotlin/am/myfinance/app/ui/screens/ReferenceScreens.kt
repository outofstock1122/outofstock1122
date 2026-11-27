package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.TransactionListItem
import am.myfinance.app.ui.common.categoryLabel
import am.myfinance.app.ui.common.groupLabel
import am.myfinance.app.ui.common.typeLabel
import am.myfinance.core.money.AmountParser
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.CategorizationRuleEntity
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.db.ExpenseGroupEntity
import am.myfinance.data.db.MerchantEntity
import am.myfinance.data.db.PaymentCardEntity
import am.myfinance.data.db.SubcategoryEntity
import am.myfinance.data.repo.ReferenceRepository
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import am.myfinance.domain.model.CategorizationRule
import am.myfinance.domain.model.TransactionType
import am.myfinance.ui.components.CategoryIcons
import am.myfinance.ui.components.ConfirmDialog
import am.myfinance.ui.components.EmptyState
import am.myfinance.ui.components.IconBadge
import am.myfinance.ui.components.SectionCard
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class ReferenceViewModel @Inject constructor(val ref: ReferenceRepository, private val db: AppDatabase) : BaseViewModel() {
    val categories = ref.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val subcategories = ref.subcategories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val groups = ref.groups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val cards = ref.cards.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val rules = ref.rules.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val merchants = ref.merchants.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val rates = ref.rates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val sources = ref.sources.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun saveCategory(c: CategoryEntity) = act(tr("Saved")) { ref.saveCategory(c) }
    fun archiveCategory(id: Long) = act(tr("Category archived (history kept)")) { ref.archiveCategory(id) }
    fun saveSub(s: SubcategoryEntity) = act(tr("Saved")) { ref.saveSubcategory(s) }
    fun saveGroup(g: ExpenseGroupEntity) = act(tr("Saved")) { ref.saveGroup(g) }
    fun saveCard(c: PaymentCardEntity) = act(tr("Card saved")) { ref.saveCard(c) }
    fun deleteCard(id: Long) = act(tr("Card removed")) { ref.deleteCard(id) }
    fun saveRule(r: CategorizationRuleEntity) = act(tr("Rule saved — applies to new transactions")) { ref.saveRule(r) }
    fun deleteRule(id: Long) = act(tr("Rule deleted")) { ref.deleteRule(id) }
    fun saveMerchant(m: MerchantEntity) = act(tr("Merchant saved")) { ref.saveMerchant(m) }
    fun saveRate(cur: String, rate: String, from: LocalDate) = act(tr("Rate saved — transactions re-converted")) { ref.saveRate(cur, rate, from.toEpochDay()) }
    fun deleteRate(id: Long) = act(tr("Rate removed")) { ref.deleteRate(id) }
}

private val palette = listOf(0xFF43A047, 0xFFFB8C00, 0xFF1E88E5, 0xFF6D4C41, 0xFFD81B60, 0xFF3949AB, 0xFF8E24AA, 0xFFE53935, 0xFFFFB300, 0xFF00897B, 0xFF7CB342, 0xFF546E7A)

@Composable
private fun Fab(onClick: () -> Unit) = FloatingActionButton(onClick = onClick) { Icon(Icons.Filled.Add, tr("Add")) }

@Composable
fun CardsScreen(nav: NavHostController, vm: ReferenceViewModel = hiltViewModel()) {
    val cards by vm.cards.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<PaymentCardEntity?>(null) }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Payment cards"), { nav.popBackStack() }) },
        floatingActionButton = { Fab { edit = PaymentCardEntity(0, "", null, "", "AMD", "DEBIT", "", true) } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text(tr("Only the last 4 digits are stored — never the full number or CVV. Cards let MyFinance match notifications from different apps and auto-link transfers between your own cards."), style = MaterialTheme.typography.bodySmall) }
            if (cards.isEmpty()) item { EmptyState(Icons.Filled.CreditCard, tr("No cards"), tr("Add your cards to improve matching.")) }
            items(cards, key = { it.id }) { c ->
                SectionCard(Modifier.clickable { edit = c }) {
                    Text("${c.name} •${c.lastFour}", style = MaterialTheme.typography.titleMedium)
                    Text(listOfNotNull(c.bankName, c.cardType.lowercase(), c.currency, if (c.active) null else "inactive", if (c.isOwn) "own" else null).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { nav.navigate("transactions?filter=card:${c.id}") }) { Text(tr("Transactions")) }
                }
            }
        }
    }
    edit?.let { c ->
        val sources by vm.sources.collectAsStateWithLifecycle()
        var name by remember { mutableStateOf(c.name) }; var bank by remember { mutableStateOf(c.bankName ?: "") }; var last by remember { mutableStateOf(c.lastFour) }
        var cur by remember { mutableStateOf(c.currency) }; var type by remember { mutableStateOf(c.cardType) }; var active by remember { mutableStateOf(c.active) }
        var pkgs by remember { mutableStateOf(c.sourcePackages.split(',').filter { it.isNotBlank() }.toSet()) }
        var del by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(if (c.id == 0L) tr("Add card") else tr("Edit card")) }, text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true)
                OutlinedTextField(bank, { bank = it }, label = { Text(tr("Bank")) }, singleLine = true)
                OutlinedTextField(last, { last = it.filter(Char::isDigit).take(4) }, label = { Text(tr("Last 4 digits")) }, singleLine = true)
                OutlinedTextField(cur, { cur = it.uppercase().take(3) }, label = { Text(tr("Currency")) }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("DEBIT", "CREDIT", "PREPAID", "VIRTUAL").forEach { t -> FilterChip(type == t, { type = t }, { Text(tr(t.lowercase())) }) } }
                Text(tr("Notifications from these apps belong to this card:"), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { sources.forEach { s -> FilterChip(s.packageName in pkgs, { pkgs = if (s.packageName in pkgs) pkgs - s.packageName else pkgs + s.packageName }, { Text(s.label) }) } }
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(active, { active = it }); Text(tr("  Active")) }
                if (c.id != 0L) TextButton(onClick = { del = true }) { Text(tr("Remove card"), color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(onClick = { vm.saveCard(c.copy(name = name, bankName = bank.ifBlank { null }, lastFour = last, currency = cur, cardType = type, active = active, sourcePackages = pkgs.joinToString(","))); edit = null }) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text(tr("Cancel")) } })
        if (del) ConfirmDialog(tr("Remove card?"), tr("Transactions keep their card digits but lose the link."), tr("Remove"), { vm.deleteCard(c.id); edit = null }, { del = false }, destructive = true)
    }
}

@Composable
fun CategoriesScreen(nav: NavHostController, vm: ReferenceViewModel = hiltViewModel()) {
    val cats by vm.categories.collectAsStateWithLifecycle()
    val subs by vm.subcategories.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<CategoryEntity?>(null) }
    var addSubTo by remember { mutableStateOf<CategoryEntity?>(null) }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Categories"), { nav.popBackStack() }) },
        floatingActionButton = { Fab { edit = CategoryEntity(0, "", null, "category", palette.random(), false, false, false, 1000, null) } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 88.dp)) {
            items(cats, key = { it.id }) { c ->
                Column(Modifier.fillMaxWidth().clickable { edit = c }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(CategoryIcons.of(c.iconKey), Color(c.colorArgb), size = 38); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(categoryLabel(c)); Text(listOfNotNull(if (c.essential) "essential" else "discretionary", groups.firstOrNull { it.id == c.defaultGroupId }?.let { "→ " + it.name }).joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = { addSubTo = c }) { Text(tr("+ sub")) }
                    }
                    subs.filter { it.categoryId == c.id }.forEach { s -> Text("   • ${s.name}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 50.dp)) }
                }
            }
        }
    }
    edit?.let { c ->
        var name by remember { mutableStateOf(if (c.id == 0L) "" else c.name) }; var icon by remember { mutableStateOf(c.iconKey) }; var color by remember { mutableStateOf(c.colorArgb) }
        var essential by remember { mutableStateOf(c.essential) }; var group by remember { mutableStateOf(c.defaultGroupId) }; var archive by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(if (c.id == 0L) tr("New category") else tr("Edit category")) }, text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { CategoryIcons.keys.forEach { k -> Column(Modifier.clickable { icon = k }.padding(2.dp)) { IconBadge(CategoryIcons.of(k), if (k == icon) Color(color) else MaterialTheme.colorScheme.outline, size = 34) } } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { palette.forEach { p -> Column(Modifier.clickable { color = p }.padding(2.dp)) { IconBadge(CategoryIcons.of(icon), Color(p), size = if (p == color) 34 else 26) } } }
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(essential, { essential = it }); Text(tr("  Essential (needs)")) }
                Text(tr("Default expense group"), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { FilterChip(group == null, { group = null }, { Text(tr("None")) }); groups.forEach { g -> FilterChip(group == g.id, { group = g.id }, { Text(groupLabel(g)) }) } }
                if (c.id != 0L && c.systemKey != "uncategorized") TextButton(onClick = { archive = true }) { Text(tr("Archive category"), color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(onClick = { vm.saveCategory(c.copy(name = name.ifBlank { c.name }, iconKey = icon, colorArgb = color, essential = essential, defaultGroupId = group)); edit = null }) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text(tr("Cancel")) } })
        if (archive) ConfirmDialog(tr("Archive category?"), tr("It disappears from pickers. Existing transactions keep it."), tr("Archive"), { vm.archiveCategory(c.id); edit = null }, { archive = false })
    }
    addSubTo?.let { c ->
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { addSubTo = null }, title = { Text(tr("Subcategory of %1\$s", c.name)) }, text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.saveSub(SubcategoryEntity(0, c.id, name)); addSubTo = null }) { Text(tr("Add")) } })
    }
}

@Composable
fun GroupsScreen(nav: NavHostController, vm: ReferenceViewModel = hiltViewModel()) {
    val groups by vm.groups.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<ExpenseGroupEntity?>(null) }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Expense groups"), { nav.popBackStack() }) }, floatingActionButton = { Fab { edit = ExpenseGroupEntity(0, "", null, palette.random(), false) } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(tr("Each transaction belongs to one group. Analytics shows separate and combined totals; budgets can target a group."), style = MaterialTheme.typography.bodySmall) }
            items(groups, key = { it.id }) { g ->
                SectionCard(Modifier.clickable { edit = g }) { Text(groupLabel(g), style = MaterialTheme.typography.titleMedium); TextButton(onClick = { nav.navigate("transactions?filter=group:${g.id}") }) { Text(tr("Transactions")) } }
            }
        }
    }
    edit?.let { g ->
        var name by remember { mutableStateOf(g.name) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(if (g.id == 0L) tr("New group") else tr("Rename group")) }, text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.saveGroup(g.copy(name = name)); edit = null }) { Text(tr("Save")) } },
            dismissButton = { if (g.id != 0L) TextButton(onClick = { vm.saveGroup(g.copy(archived = true)); edit = null }) { Text(tr("Archive")) } })
    }
}

@Composable
fun RulesScreen(nav: NavHostController, vm: ReferenceViewModel = hiltViewModel()) {
    val rules by vm.rules.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<CategorizationRuleEntity?>(null) }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Categorization rules"), { nav.popBackStack() }) },
        floatingActionButton = { Fab { edit = CategorizationRuleEntity(0, "", "", CategorizationRule.MatchMode.CONTAINS, null, null, null, null, null, null, cats.firstOrNull()?.id ?: 0, null, null, 100, true, false, 0) } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(tr("Rules run first (highest priority wins) and only affect NEW transactions. To re-categorize history, correct a transaction and choose a scope."), style = MaterialTheme.typography.bodySmall) }
            if (rules.isEmpty()) item { EmptyState(Icons.Filled.Rule, tr("No rules"), tr("Rules are created when you correct categories, or add them here.")) }
            items(rules, key = { it.id }) { r ->
                SectionCard(Modifier.clickable { edit = r }) {
                    Text(r.name.ifBlank { tr("Rule #%1\$s", r.id) }, style = MaterialTheme.typography.titleSmall)
                    Text(listOfNotNull(r.merchantPattern?.let { tr("merchant %1\$s “%2\$s”", r.matchMode.name.lowercase(), it) }, r.descriptionContains?.let { tr("text contains “%1\$s”", it) },
                        r.minAmountMinor?.let { "≥ ${it / 100}" }, r.maxAmountMinor?.let { "≤ ${it / 100}" }, r.currency, r.transactionType?.let { typeLabel(it.name) }).joinToString(" · ") +
                        " → ${categoryLabel(cats.firstOrNull { it.id == r.categoryId })}" + (r.expenseGroupId?.let { gid -> " / " + (groups.firstOrNull { it.id == gid }?.name ?: "") } ?: ""), style = MaterialTheme.typography.bodySmall)
                    Text(tr("priority %1\$s · %2\$s%3\$s", r.priority, if (r.active) "active" else "inactive", if (r.createdFromCorrection) tr(" · learned from your correction") else ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    edit?.let { r ->
        var name by remember { mutableStateOf(r.name) }; var pattern by remember { mutableStateOf(r.merchantPattern ?: "") }; var mode by remember { mutableStateOf(r.matchMode) }
        var desc by remember { mutableStateOf(r.descriptionContains ?: "") }; var min by remember { mutableStateOf(r.minAmountMinor?.let { (it / 100).toString() } ?: "") }
        var max by remember { mutableStateOf(r.maxAmountMinor?.let { (it / 100).toString() } ?: "") }; var type by remember { mutableStateOf(r.transactionType) }
        var cat by remember { mutableStateOf(r.categoryId) }; var group by remember { mutableStateOf(r.expenseGroupId) }; var prio by remember { mutableStateOf(r.priority.toString()) }; var active by remember { mutableStateOf(r.active) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(if (r.id == 0L) tr("New rule") else tr("Edit rule")) }, text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true)
                OutlinedTextField(pattern, { pattern = it }, label = { Text(tr("Merchant")) }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { CategorizationRule.MatchMode.entries.forEach { m -> FilterChip(mode == m, { mode = m }, { Text(tr(m.name.lowercase().replace('_', ' '))) }) } }
                OutlinedTextField(desc, { desc = it }, label = { Text(tr("Description contains")) }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(min, { min = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text(tr("Min amount")) }, singleLine = true)
                    OutlinedTextField(max, { max = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text(tr("Max amount")) }, singleLine = true)
                }
                Text(tr("Transaction type"), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { FilterChip(type == null, { type = null }, { Text(tr("Any")) }); TransactionType.entries.forEach { t -> FilterChip(type == t, { type = t }, { Text(typeLabel(t.name)) }) } }
                Text(tr("Category"), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { cats.forEach { c -> FilterChip(cat == c.id, { cat = c.id }, { Text(categoryLabel(c)) }) } }
                Text(tr("Expense group (optional)"), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { FilterChip(group == null, { group = null }, { Text(tr("Default")) }); groups.forEach { g -> FilterChip(group == g.id, { group = g.id }, { Text(groupLabel(g)) }) } }
                OutlinedTextField(prio, { prio = it.filter(Char::isDigit).take(4) }, label = { Text(tr("Priority (higher first)")) }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(active, { active = it }); Text(tr("  Active")) }
                if (r.id != 0L) TextButton(onClick = { vm.deleteRule(r.id); edit = null }) { Text(tr("Delete rule"), color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                vm.saveRule(r.copy(name = name, merchantPattern = pattern.ifBlank { null }, matchMode = mode, descriptionContains = desc.ifBlank { null },
                    minAmountMinor = min.toLongOrNull()?.times(100), maxAmountMinor = max.toLongOrNull()?.times(100), transactionType = type, categoryId = cat, expenseGroupId = group,
                    priority = prio.toIntOrNull() ?: 100, active = active))
                edit = null
            }) { Text(tr("Save")) }
        }, dismissButton = { TextButton(onClick = { edit = null }) { Text(tr("Cancel")) } })
    }
}

@Composable
fun MerchantsScreen(nav: NavHostController, vm: ReferenceViewModel = hiltViewModel()) {
    val merchants by vm.merchants.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    Scaffold(topBar = { BackTopBar(tr("Merchants"), { nav.popBackStack() }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(16.dp), placeholder = { Text(tr("Search merchants")) }, singleLine = true) }
            if (merchants.isEmpty()) item { EmptyState(Icons.Filled.Store, tr("No merchants yet"), tr("Merchants are created automatically from transactions.")) }
            items(merchants.filter { q.isBlank() || it.shown.contains(q, true) || it.normalizedName.contains(q, true) }, key = { it.id }) { m ->
                Column(Modifier.fillMaxWidth().clickable { nav.navigate("merchant/${m.id}") }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(m.shown); Text(tr("original: %1\$s · key: %2\$s", m.originalName, m.normalizedName), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val MerchantEntity.shown get() = displayName?.takeIf { it.isNotBlank() } ?: originalName

@HiltViewModel
class MerchantDetailViewModel @Inject constructor(handle: SavedStateHandle, db: AppDatabase, query: TransactionQueryRepository, private val ref: ReferenceRepository) : BaseViewModel() {
    val id: Long = handle["id"]!!
    val merchant = db.merchants().observe(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val transactions = merchant.flatMapLatest { m -> if (m == null) flowOf(emptyList()) else query.observe(TransactionFilter(merchantKey = m.normalizedName), 300) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val categories = ref.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun save(m: MerchantEntity) = act(tr("Saved")) { ref.saveMerchant(m) }
}

@Composable
fun MerchantDetailScreen(nav: NavHostController, id: Long, vm: MerchantDetailViewModel = hiltViewModel()) {
    val m by vm.merchant.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(m?.shown ?: tr("Merchant"), { nav.popBackStack() }) }) { padding ->
        val merchant = m ?: return@Scaffold
        var display by remember(merchant.id) { mutableStateOf(merchant.displayName ?: "") }
        var notes by remember(merchant.id) { mutableStateOf(merchant.notes ?: "") }
        var cat by remember(merchant.id) { mutableStateOf(merchant.defaultCategoryId) }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                SectionCard(Modifier.padding(16.dp)) {
                    Text(tr("Original: %1\$s", merchant.originalName), style = MaterialTheme.typography.bodySmall); Text(tr("Normalized: %1\$s", merchant.normalizedName), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(display, { display = it }, Modifier.fillMaxWidth(), label = { Text(tr("Display name")) }, singleLine = true)
                    OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text(tr("Notes")) })
                    Text(tr("Default category (new transactions)"), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { FilterChip(cat == null, { cat = null }, { Text(tr("None")) }); cats.forEach { c -> FilterChip(cat == c.id, { cat = c.id }, { Text(categoryLabel(c)) }) } }
                    TextButton(onClick = { vm.save(merchant.copy(displayName = display.ifBlank { null }, notes = notes.ifBlank { null }, defaultCategoryId = cat)) }) { Text(tr("Save")) }
                    Text(tr("Different spellings are NOT merged automatically — rename or add a rule if two names are the same business."), style = MaterialTheme.typography.labelSmall)
                }
            }
            item { Text(tr("History (%1\$s)", txs.size), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium) }
            items(txs, key = { it.id }) { t -> TransactionListItem(t) { nav.navigate("transaction/${t.id}") } }
        }
    }
}

@Composable
fun RatesScreen(nav: NavHostController, vm: ReferenceViewModel = hiltViewModel()) {
    val rates by vm.rates.collectAsStateWithLifecycle()
    val rs = LocalRegional.current
    var adding by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Exchange rates"), { nav.popBackStack() }) }, floatingActionButton = { Fab { adding = true } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(tr("Primary currency: %1\$s. Original amounts are always kept. Foreign transactions are converted ONLY with rates you enter here ", rs.primaryCurrency) +
                    tr("(the latest rate effective on or before the transaction date; rounding half-even to minor units). Without a rate, they're shown separately and excluded from totals."), style = MaterialTheme.typography.bodySmall)
            }
            items(rates, key = { it.id }) { r ->
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("1 ${r.currency} = ${r.rateToPrimary} ${rs.primaryCurrency}", style = MaterialTheme.typography.titleSmall); Text(tr("from %1\$s", rs.dateFormatter.format(LocalDate.ofEpochDay(r.effectiveFromEpochDay))), style = MaterialTheme.typography.bodySmall) }
                        TextButton(onClick = { vm.deleteRate(r.id) }) { Text(tr("Remove")) }
                    }
                }
            }
        }
    }
    if (adding) {
        var cur by remember { mutableStateOf("USD") }; var rate by remember { mutableStateOf("") }; var from by remember { mutableStateOf(LocalDate.of(2000, 1, 1)) }
        var pick by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { adding = false }, title = { Text(tr("Add exchange rate")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(cur, { cur = it.uppercase().take(3) }, label = { Text(tr("Currency")) }, singleLine = true)
                OutlinedTextField(rate, { rate = it }, label = { Text("1 ${cur} = ? ${rs.primaryCurrency}") }, singleLine = true)
                TextButton(onClick = { pick = true }) { Text(tr("Effective from %1\$s", rs.dateFormatter.format(from))) }
            }
        }, confirmButton = { TextButton(onClick = { vm.saveRate(cur, rate, from); adding = false }) { Text(tr("Save")) } }, dismissButton = { TextButton(onClick = { adding = false }) { Text(tr("Cancel")) } })
        if (pick) am.myfinance.app.ui.common.DatePickerButtonDialog(from, { from = it }, { pick = false })
    }
}
