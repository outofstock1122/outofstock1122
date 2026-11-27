package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.app.R
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.TransactionListItem
import am.myfinance.app.ui.common.categoryLabel
import am.myfinance.app.ui.common.groupLabel
import am.myfinance.app.ui.common.typeLabel
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.db.ExpenseGroupEntity
import am.myfinance.data.db.PaymentCardEntity
import am.myfinance.data.db.TransactionRow
import am.myfinance.data.repo.ReferenceRepository
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.SortOrder
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import am.myfinance.domain.model.TransactionType
import am.myfinance.ui.components.EmptyState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollState as rss
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.insertSeparators
import androidx.paging.map
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

sealed interface TxItem {
    data class Header(val date: LocalDate) : TxItem
    data class Row(val row: TransactionRow) : TxItem
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class TransactionsViewModel @Inject constructor(query: TransactionQueryRepository, ref: ReferenceRepository, settings: SettingsRepository) : BaseViewModel() {
    val filter = MutableStateFlow(TransactionFilter())
    val categories = ref.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val cards = ref.cards.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val groups = ref.groups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val zone = settings.preferences.map { it.regional.zoneId }

    val items: Flow<PagingData<TxItem>> = combine(filter.debounce { f -> if (f.text.isBlank()) 0L else 250L }, zone) { f, z -> f to z }.flatMapLatest { (f, z) ->
        query.paged(f).map { pd ->
            pd.map { TxItem.Row(it) as TxItem }.insertSeparators { before, after ->
                val a = (after as? TxItem.Row)?.row ?: return@insertSeparators null
                val da = Instant.ofEpochMilli(a.occurredAt).atZone(z).toLocalDate()
                val db = (before as? TxItem.Row)?.row?.let { Instant.ofEpochMilli(it.occurredAt).atZone(z).toLocalDate() }
                if (f.sort == SortOrder.DATE_DESC || f.sort == SortOrder.DATE_ASC) { if (db != da) TxItem.Header(da) else null } else null
            }
        }
    }.cachedIn(viewModelScope)

    fun applyArg(arg: String?, zoneId: java.time.ZoneId) {
        if (arg == null) return
        filter.value = when {
            arg == "uncategorized" -> TransactionFilter(onlyUncategorized = true)
            arg == "duplicates" -> TransactionFilter(onlyPossibleDuplicates = true)
            arg == "refunds" -> TransactionFilter(onlyUnmatchedRefunds = true)
            arg == "reversals" -> TransactionFilter(onlyUnresolvedReversals = true)
            arg == "incomplete" -> TransactionFilter(onlyIncomplete = true)
            arg.startsWith("category:") -> TransactionFilter(categoryIds = setOf(arg.substringAfter(':').toLong()))
            arg.startsWith("group:") -> TransactionFilter(groupIds = setOf(arg.substringAfter(':').toLong()))
            arg.startsWith("card:") -> TransactionFilter(cardIds = setOf(arg.substringAfter(':').toLong()))
            arg.startsWith("merchant:") -> TransactionFilter(merchantKey = arg.substringAfter(':'))
            arg.startsWith("day:") -> LocalDate.ofEpochDay(arg.substringAfter(':').toLong()).let { d ->
                TransactionFilter(fromMillis = d.atStartOfDay(zoneId).toInstant().toEpochMilli(), toMillisExclusive = d.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli())
            }
            else -> TransactionFilter()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionsScreen(nav: NavHostController, arg: String?, vm: TransactionsViewModel = hiltViewModel()) {
    val rs = LocalRegional.current
    LaunchedEffect(arg) { vm.applyArg(arg, rs.zoneId) }
    val filter by vm.filter.collectAsStateWithLifecycle()
    val items = vm.items.collectAsLazyPagingItems()
    var sheet by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { nav.navigate("edit") }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text(stringResource(R.string.add)) }) },
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
                Text(stringResource(R.string.nav_transactions), style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 10.dp))
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = filter.text, onValueChange = { vm.filter.value = filter.copy(text = it) }, modifier = Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.search_hint)) }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true,
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest, focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
                        trailingIcon = { if (filter.text.isNotEmpty()) IconButton(onClick = { vm.filter.value = filter.copy(text = "") }) { Icon(Icons.Filled.Close, null) } },
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    IconButton(onClick = { sheet = true }) { Icon(Icons.Filled.FilterList, tr("Filters")) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter.onlyUncategorized, { vm.filter.value = filter.copy(onlyUncategorized = !filter.onlyUncategorized) }, { Text(stringResource(R.string.uncategorized)) })
                    FilterChip(filter.onlyPossibleDuplicates, { vm.filter.value = filter.copy(onlyPossibleDuplicates = !filter.onlyPossibleDuplicates) }, { Text(stringResource(R.string.possible_duplicates)) })
                    FilterChip(filter.types == setOf(TransactionType.INCOME), { vm.filter.value = filter.copy(types = if (filter.types == setOf(TransactionType.INCOME)) emptySet() else setOf(TransactionType.INCOME)) }, { Text(stringResource(R.string.income)) })
                    FilterChip(filter.types == setOf(TransactionType.REFUND), { vm.filter.value = filter.copy(types = if (filter.types == setOf(TransactionType.REFUND)) emptySet() else setOf(TransactionType.REFUND)) }, { Text(tr("Refunds")) })
                    if (!filter.isDefault) TextButton(onClick = { vm.filter.value = TransactionFilter() }) { Text(tr("Clear")) }
                }
            }
        },
    ) { padding ->
        val loading = items.loadState.refresh is androidx.paging.LoadState.Loading
        if (loading && items.itemCount == 0) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(padding))
        else if (items.itemCount == 0) {
            EmptyState(Icons.Filled.ReceiptLong, tr("No transactions"), if (filter.isDefault) tr("Payments from your monitored apps will appear here automatically.") else tr("Nothing matches these filters."), Modifier.padding(padding))
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            items(items.itemCount, key = { i -> when (val it = items.peek(i)) { is TxItem.Header -> "h${it.date}"; is TxItem.Row -> it.row.id; null -> "n${i}" } }) { i ->
                when (val it = items[i]) {
                    is TxItem.Header -> Text(it.date.format(rs.dateFormatter) + " · " + it.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()).replaceFirstChar { c -> c.uppercase() },
                        Modifier.fillMaxWidth().padding(start = 20.dp, top = 14.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    is TxItem.Row -> {
                        // Rows of one day form a rounded white group with hairline dividers.
                        val first = i == 0 || items.peek(i - 1) !is TxItem.Row
                        val last = i == items.itemCount - 1 || items.peek(i + 1) !is TxItem.Row
                        val r = 16.dp
                        val shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = if (first) r else 0.dp, topEnd = if (first) r else 0.dp, bottomStart = if (last) r else 0.dp, bottomEnd = if (last) r else 0.dp)
                        Column(Modifier.padding(horizontal = 12.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
                            if (!first) am.myfinance.ui.components.RowDivider()
                            TransactionListItem(it.row) { nav.navigate("transaction/${it.row.id}") }
                        }
                    }
                    null -> Spacer(Modifier.height(64.dp))
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }

    if (sheet) {
        val cats by vm.categories.collectAsStateWithLifecycle()
        val cards by vm.cards.collectAsStateWithLifecycle()
        val groups by vm.groups.collectAsStateWithLifecycle()
        ModalBottomSheet(onDismissRequest = { sheet = false }) {
            FilterSheet(filter, cats, cards, groups) { vm.filter.value = it }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(f: TransactionFilter, cats: List<CategoryEntity>, cards: List<PaymentCardEntity>, groups: List<ExpenseGroupEntity>, onChange: (TransactionFilter) -> Unit) {
    var min by remember { mutableStateOf(f.minAmountMinor?.let { (it / 100).toString() } ?: "") }
    var max by remember { mutableStateOf(f.maxAmountMinor?.let { (it / 100).toString() } ?: "") }
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp).verticalScroll(rss()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Sort"), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SortOrder.entries.forEach { s -> FilterChip(f.sort == s, { onChange(f.copy(sort = s)) }, { Text(when (s) { SortOrder.DATE_DESC -> tr("Newest"); SortOrder.DATE_ASC -> tr("Oldest"); SortOrder.AMOUNT_DESC -> tr("Largest"); SortOrder.AMOUNT_ASC -> tr("Smallest") }) }) }
        }
        Text(tr("Amount"), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(min, { min = it; onChange(f.copy(minAmountMinor = it.toLongOrNull()?.times(100))) }, Modifier.weight(1f), label = { Text(tr("Min")) }, singleLine = true)
            OutlinedTextField(max, { max = it; onChange(f.copy(maxAmountMinor = it.toLongOrNull()?.times(100))) }, Modifier.weight(1f), label = { Text(tr("Max")) }, singleLine = true)
        }
        Text(tr("Type"), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TransactionType.entries.forEach { t -> FilterChip(t in f.types, { onChange(f.copy(types = if (t in f.types) f.types - t else f.types + t)) }, { Text(typeLabel(t.name)) }) }
        }
        Text(tr("Category"), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cats.forEach { c -> FilterChip(c.id in f.categoryIds, { onChange(f.copy(categoryIds = if (c.id in f.categoryIds) f.categoryIds - c.id else f.categoryIds + c.id)) }, { Text(categoryLabel(c)) }) }
        }
        if (groups.isNotEmpty()) {
            Text(tr("Expense group"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { groups.forEach { g -> FilterChip(g.id in f.groupIds, { onChange(f.copy(groupIds = if (g.id in f.groupIds) f.groupIds - g.id else f.groupIds + g.id)) }, { Text(groupLabel(g)) }) } }
        }
        if (cards.isNotEmpty()) {
            Text(tr("Card"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { cards.forEach { c -> FilterChip(c.id in f.cardIds, { onChange(f.copy(cardIds = if (c.id in f.cardIds) f.cardIds - c.id else f.cardIds + c.id)) }, { Text("${c.name} •${c.lastFour}") }) } }
        }
        Text(tr("Currency"), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("AMD", "USD", "EUR", "RUB").forEach { c -> FilterChip(c in f.currencies, { onChange(f.copy(currencies = if (c in f.currencies) f.currencies - c else f.currencies + c)) }, { Text(c) }) }
        }
        HorizontalDivider()
        FilterChip(!f.includeExcluded, { onChange(f.copy(includeExcluded = !f.includeExcluded)) }, { Text(tr("Hide excluded")) })
    }
}
