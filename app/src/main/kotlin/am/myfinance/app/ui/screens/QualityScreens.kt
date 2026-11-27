package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.typeLabel
import am.myfinance.core.money.CurrencyCode
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.TransactionEntity
import am.myfinance.data.repo.DataQualityRepository
import am.myfinance.data.repo.QualityCounts
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import am.myfinance.data.repo.TransactionService
import am.myfinance.data.repo.TransferSuggestion
import am.myfinance.ui.components.EmptyState
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.components.SettingsRow
import am.myfinance.ui.components.formatMinor
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class QualityViewModel @Inject constructor(
    private val quality: DataQualityRepository, private val service: TransactionService, private val db: AppDatabase, query: TransactionQueryRepository,
) : BaseViewModel() {
    val counts = quality.counts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val duplicates = query.observe(TransactionFilter(onlyPossibleDuplicates = true), 200).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    suspend fun transfers(): List<TransferSuggestion> = quality.potentialInternalTransfers()
    suspend fun inconsistencies() = quality.inconsistencies()
    suspend fun get(id: Long) = db.transactions().get(id)
    fun linkTransfer(a: Long, b: Long) = act(tr("Linked as internal transfer")) { service.linkTransfer(a, b) }
    fun resolve(id: Long, dup: Boolean) = act(if (dup) tr("Merged") else tr("Kept separate")) { service.resolveDuplicate(id, dup) }
}

@Composable
fun DataQualityScreen(nav: NavHostController, vm: QualityViewModel = hiltViewModel()) {
    val c by vm.counts.collectAsStateWithLifecycle()
    var transfers by remember { mutableStateOf<List<TransferSuggestion>>(emptyList()) }
    var issues by remember { mutableStateOf<List<Pair<TransactionEntity, String>>>(emptyList()) }
    LaunchedEffect(c) { transfers = vm.transfers(); issues = vm.inconsistencies() }
    val rs = LocalRegional.current
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Data quality"), { nav.popBackStack() }) }) { padding ->
        val counts = c ?: QualityCounts(0, 0, 0, 0, 0, 0, 0)
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                SettingsRow(Icons.Filled.HelpOutline, tr("Uncategorized transactions"), tr("Assign categories"), counts.uncategorized, { nav.navigate("transactions?filter=uncategorized") })
                SettingsRow(Icons.Filled.ContentCopy, tr("Possible duplicates"), tr("Not counted until reviewed"), counts.possibleDuplicates, { nav.navigate("duplicates") })
                SettingsRow(Icons.Filled.Undo, tr("Unmatched refunds"), tr("Link refunds to their purchases"), counts.unmatchedRefunds, { nav.navigate("transactions?filter=refunds") })
                SettingsRow(Icons.Filled.Block, tr("Unresolved reversals/cancellations"), tr("Choose the cancelled payment"), counts.unresolvedReversals, { nav.navigate("transactions?filter=reversals") })
                SettingsRow(Icons.Filled.BugReport, tr("Failed notification parses"), tr("Notifications that looked financial but couldn't be read"), counts.failedParses, { nav.navigate("parsers") })
                SettingsRow(Icons.Filled.ReportGmailerrorred, tr("Incomplete transactions"), tr("e.g. missing merchant"), counts.incomplete, { nav.navigate("transactions?filter=incomplete") })
                SettingsRow(Icons.Filled.Lightbulb, tr("Audit findings"), tr("Local checks and optional AI suggestions"), counts.openAiFindings, { nav.navigate("findings") })
            }
            item { Text(tr("Potential internal transfers (%1\$s)", transfers.size), Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium) }
            if (transfers.isEmpty()) item { Text(tr("None found. Transfers between your own registered cards are linked automatically."), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall) }
            items(transfers, key = { "transfer-${it.outgoing.id}-${it.incoming.id}" }) { s ->
                SectionCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(tr("%1\$s out on %2\$s (•%3\$s)", formatMinor(s.outgoing.amountMinor, CurrencyCode.of(s.outgoing.currency)), rs.formatDateTime(s.outgoing.occurredAt), s.outgoing.cardSuffix ?: "?"))
                    Text(tr("→ in on %1\$s (•%2\$s)", rs.formatDateTime(s.incoming.occurredAt), s.incoming.cardSuffix ?: "?"), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.linkTransfer(s.outgoing.id, s.incoming.id) }) { Text(tr("My own transfer")) }
                        TextButton(onClick = { nav.navigate("transaction/${s.outgoing.id}") }) { Text(tr("Open")) }
                    }
                }
            }
            item { Text(tr("Inconsistencies (%1\$s)", issues.size), Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium) }
            items(issues, key = { "issue-${it.first.id}-${it.second}" }) { (t, why) ->
                Text("#${t.id} ${t.merchantRaw ?: typeLabel(t.type.name)}: ${why}", Modifier.fillMaxWidth().clickable { nav.navigate("transaction/${t.id}") }.padding(horizontal = 16.dp, vertical = 8.dp), color = FinanceTheme.colors.warning)
            }
        }
    }
}

@Composable
fun DuplicateReviewScreen(nav: NavHostController, vm: QualityViewModel = hiltViewModel()) {
    val list by vm.duplicates.collectAsStateWithLifecycle()
    val rs = LocalRegional.current
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Duplicate review"), { nav.popBackStack() }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (list.isEmpty()) item { EmptyState(Icons.Filled.DoneAll, tr("Nothing to review"), tr("Uncertain matches appear here. Confident matches are merged automatically and shown with all their sources.")) }
            items(list, key = { it.id }) { d ->
                var original by remember(d.id) { mutableStateOf<TransactionEntity?>(null) }
                LaunchedEffect(d.id) { val e = vm.get(d.id); original = e?.duplicateOfId?.let { vm.get(it) } }
                SectionCard {
                    Text(tr("Is this the same purchase?"), style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("New"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(formatMinor(d.amountMinor, CurrencyCode.of(d.currency)), style = MaterialTheme.typography.titleMedium)
                            Text(d.merchantRaw ?: tr("(no merchant)")); Text(rs.formatDateTime(d.occurredAt), style = MaterialTheme.typography.bodySmall)
                            Text(d.cardSuffix?.let { "•${it}" } ?: tr("card unknown"), style = MaterialTheme.typography.bodySmall)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(tr("Existing #%1\$s", original?.id ?: "?"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            original?.let { o ->
                                Text(formatMinor(o.amountMinor, CurrencyCode.of(o.currency)), style = MaterialTheme.typography.titleMedium)
                                Text(o.merchantRaw ?: tr("(no merchant)")); Text(rs.formatDateTime(o.occurredAt), style = MaterialTheme.typography.bodySmall)
                                Text(o.cardSuffix?.let { "•${it}" } ?: tr("card unknown"), style = MaterialTheme.typography.bodySmall)
                            } ?: Text(tr("Original was deleted"))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.resolve(d.id, true) }, enabled = original != null) { Text(tr("Same — merge")) }
                        OutlinedButton(onClick = { vm.resolve(d.id, false) }) { Text(tr("Different")) }
                    }
                    TextButton(onClick = { nav.navigate("transaction/${d.id}") }) { Text(tr("Details & notification text")) }
                }
            }
        }
    }
}
