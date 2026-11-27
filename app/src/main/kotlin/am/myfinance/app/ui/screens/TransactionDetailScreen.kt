package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.categoryLabel
import am.myfinance.app.ui.common.groupLabel
import am.myfinance.app.ui.common.statusLabel
import am.myfinance.app.ui.common.typeLabel
import am.myfinance.categorization.CorrectionScope
import am.myfinance.core.money.CurrencyCode
import am.myfinance.data.ai.AiRepository
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.db.RawNotificationEntity
import am.myfinance.data.db.TransactionAuditLogEntity
import am.myfinance.data.db.TransactionEntity
import am.myfinance.data.repo.CategoryChangePreview
import am.myfinance.data.repo.RecurringRepository
import am.myfinance.data.repo.ReferenceRepository
import am.myfinance.data.repo.TransactionService
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.TransactionType
import am.myfinance.ui.components.CategoryIcons
import am.myfinance.ui.components.ConfirmDialog
import am.myfinance.ui.components.IconBadge
import am.myfinance.ui.components.MoneyText
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.components.formatMinor
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TransactionDetailViewModel @Inject constructor(
    handle: SavedStateHandle, private val db: AppDatabase, val service: TransactionService, ref: ReferenceRepository,
    private val recurring: RecurringRepository, private val ai: AiRepository,
) : BaseViewModel() {
    val id: Long = handle["id"]!!
    val tx: StateFlow<TransactionEntity?> = db.transactions().observe(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val sources: StateFlow<List<RawNotificationEntity>> = db.notifications().observeForTransaction(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history: StateFlow<List<TransactionAuditLogEntity>> = db.auditLog().observeFor(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val categories = ref.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val groups = ref.groups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val cards = ref.cards.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    suspend fun preview(catId: Long, scope: CorrectionScope): CategoryChangePreview = service.previewCategoryChange(id, catId, scope)
    fun applyCategory(catId: Long, scope: CorrectionScope) = act(tr("Category updated")) { service.applyCategoryChange(id, catId, null, scope) }
    fun setGroup(groupId: Long?) = act { service.edit(id, tr("Expense group changed")) { it.copy(expenseGroupId = groupId) } }
    fun setExcluded(v: Boolean) = act(if (v) tr("Excluded from totals") else tr("Included in totals")) { service.setExcluded(id, v) }
    fun delete(onDone: () -> Unit) = act(tr("Deleted")) { service.delete(id); onDone() }
    fun separate(rawId: Long) = act(tr("Separated into a new transaction")) { service.separate(id, rawId) }
    fun resolveDuplicate(dup: Boolean) = act(if (dup) tr("Merged as duplicate") else tr("Kept as separate purchase")) { service.resolveDuplicate(id, dup) }
    fun merge(otherId: Long) = act(tr("Merged")) { service.merge(id, otherId) }
    fun linkRefund(originalId: Long) = act(tr("Refund linked")) { service.linkRefund(id, originalId) }
    fun unlinkRefund() = act(tr("Refund unlinked")) { service.unlinkRefund(id) }
    fun resolveReversal(originalId: Long) = act(tr("Original payment marked reversed")) { service.resolveReversal(id, originalId) }
    fun linkTransfer(otherId: Long) = act(tr("Linked as internal transfer")) { service.linkTransfer(id, otherId) }
    fun markInternal() = act(tr("Marked as internal transfer")) { service.markInternalTransfer(id) }
    fun unlinkTransfer() = act(tr("Transfer unlinked")) { service.unlinkTransfer(id) }
    fun markRecurring() = act(tr("Marked as recurring")) { recurring.markRecurring(id) }
    fun note(text: String) = act(tr("Note saved")) { service.edit(id, tr("Note edited")) { it.copy(notes = text.ifBlank { null }) } }
    fun recheck() = act { val r = ai.recheck(id); say(r.error?.let { tr("Re-check: %1\$s", it) } ?: tr("Re-check done: %1\$s finding(s)", r.findings)) }

    /** Candidates for linking: same currency within a window, excluding self. */
    suspend fun candidates(window: Long, filter: (TransactionEntity) -> Boolean): List<TransactionEntity> {
        val t = tx.value ?: return emptyList()
        return db.transactions().between(t.occurredAt - window, t.occurredAt + window).filter { it.id != id && it.currency == t.currency && filter(it) }.sortedBy { kotlin.math.abs(it.occurredAt - t.occurredAt) }.take(50)
    }
}

private enum class LinkMode { MERGE, REFUND, REVERSAL, TRANSFER }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionDetailScreen(nav: NavHostController, id: Long, vm: TransactionDetailViewModel = hiltViewModel()) {
    val t by vm.tx.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val rs = LocalRegional.current
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    var pickCategory by remember { mutableStateOf(false) }
    var pickGroup by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf<LinkMode?>(null) }
    var noteEdit by remember { mutableStateOf<String?>(null) }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            BackTopBar(tr("Transaction #%1\$s", id), { nav.popBackStack() }) {
                IconButton(onClick = { nav.navigate("edit?id=${id}") }) { Icon(Icons.Filled.Edit, tr("Edit")) }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, tr("Delete")) }
            }
        },
    ) { padding ->
        val tx = t
        if (tx == null) { Text(tr("This transaction no longer exists."), Modifier.padding(padding).padding(16.dp)); return@Scaffold }
        val cur = CurrencyCode.of(tx.currency)
        val cat = cats.firstOrNull { it.id == tx.categoryId }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(CategoryIcons.of(cat?.iconKey), cat?.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.outline, size = 52)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tx.merchantRaw ?: typeLabel(tx.type.name), style = MaterialTheme.typography.titleLarge)
                            Text("${rs.formatDateTime(tx.occurredAt)} · ${typeLabel(tx.type.name)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.padding(6.dp))
                    MoneyText(if (tx.direction == Direction.CREDIT) tx.amountMinor else -tx.amountMinor, cur, style = MaterialTheme.typography.displaySmall, signed = tx.direction == Direction.CREDIT, positiveIsIncome = true)
                    if (tx.currency != rs.primaryCurrency.code) {
                        Text(tx.primaryAmountMinor?.let { tr("≈ %1\$s at rate %2\$s", formatMinor(it, rs.primaryCurrency), tx.conversionRate) } ?: tr("Not converted — no exchange rate configured for %1\$s", tx.currency),
                            style = MaterialTheme.typography.bodySmall, color = if (tx.primaryAmountMinor == null) FinanceTheme.colors.warning else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        when (tx.accountingKind.name) { "EXPENSE" -> tr("Counted as expense"); "INCOME" -> tr("Counted as income"); "EXPENSE_REDUCTION" -> tr("Reduces expenses (refund)"); else -> tr("Not counted in totals") } +
                            if (tx.excluded) tr(" (excluded by you)") else if (tx.dedupStatus == DedupStatus.POSSIBLE_DUPLICATE) tr(" (awaiting duplicate review)") else "",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (tx.dedupStatus == DedupStatus.POSSIBLE_DUPLICATE) item {
                SectionCard(title = tr("Possible duplicate")) {
                    Text(tr("This looks like the same purchase as transaction #%1\$s. It is not counted until you decide.", tx.duplicateOfId), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(onClick = { vm.resolveDuplicate(true) }) { Text(tr("Same purchase — merge")) }
                        OutlinedButton(onClick = { vm.resolveDuplicate(false) }) { Text(tr("Different purchase")) }
                    }
                    TextButton(onClick = { nav.navigate("transaction/${tx.duplicateOfId}") }) { Text(tr("Open #%1\$s", tx.duplicateOfId)) }
                }
            }
            item {
                SectionCard(title = tr("Details")) {
                    DetailRow(tr("Category"), categoryLabel(cat) + (if (tx.categorySource.name != "NONE") " · ${tr(tx.categorySource.name.lowercase().replace('_', ' '))}${if (tx.categoryConfidence in 1..99) " ${tx.categoryConfidence}%" else ""}" else "")) { pickCategory = true }
                    if (tx.categoryRuleId != null) DetailRow(tr("Rule"), tr("Applied by rule #%1\$s", tx.categoryRuleId)) { nav.navigate("rules") }
                    if (tx.categoryId == null && tx.suggestedCategoryId != null) DetailRow(tr("Suggestion"), categoryLabel(cats.firstOrNull { it.id == tx.suggestedCategoryId }) + tr(" (low confidence, not applied)")) { pickCategory = true }
                    DetailRow(tr("Expense group"), groupLabel(groups.firstOrNull { it.id == tx.expenseGroupId })) { pickGroup = true }
                    DetailRow(tr("Status"), statusLabel(tx.status.name))
                    DetailRow(tr("Card"), tx.cardSuffix?.let { "•${it}" } ?: "—") { nav.navigate("cards") }
                    DetailRow(tr("Merchant"), tx.merchantRaw ?: tr("Unknown")) { tx.merchantId?.let { nav.navigate("merchant/${it}") } }
                    DetailRow(tr("Time source"), tr(tx.timeSource.name.lowercase().replace('_', ' ')) + (tx.postedAt?.let { tr(" · notified %1\$s", rs.formatDateTime(it)) } ?: "") + (tx.settledAt?.let { tr(" · settled %1\$s", rs.formatDateTime(it)) } ?: ""))
                    DetailRow(tr("Deduplication"), tr(tx.dedupStatus.name.lowercase().replace('_', ' ')))
                    DetailRow(tr("Origin"), tr(tx.origin.name.lowercase()))
                    if (tx.refundOfId != null) DetailRow(tr("Refund of"), "#${tx.refundOfId}") { nav.navigate("transaction/${tx.refundOfId}") }
                    if (tx.reversalOfId != null) DetailRow(tr("Reverses"), "#${tx.reversalOfId}") { nav.navigate("transaction/${tx.reversalOfId}") }
                    if (tx.transferPeerId != null) DetailRow(tr("Transfer peer"), "#${tx.transferPeerId}") { nav.navigate("transaction/${tx.transferPeerId}") }
                    if (tx.incomplete) Text(tr("Incomplete: the notification did not include a merchant name."), style = MaterialTheme.typography.bodySmall, color = FinanceTheme.colors.warning)
                    DetailRow(tr("Notes"), tx.notes ?: tr("Add a note")) { noteEdit = tx.notes ?: "" }
                }
            }
            item {
                SectionCard(title = tr("Actions")) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip({ vm.setExcluded(!tx.excluded) }, { Text(if (tx.excluded) tr("Include in totals") else tr("Exclude from totals")) })
                        AssistChip({ link = LinkMode.MERGE }, { Text(tr("Merge with…")) })
                        if (tx.type == TransactionType.REFUND) {
                            if (tx.refundOfId == null) AssistChip({ link = LinkMode.REFUND }, { Text(tr("Link to purchase…")) }) else AssistChip({ vm.unlinkRefund() }, { Text(tr("Unlink refund")) })
                        }
                        if (tx.type == TransactionType.REVERSAL && tx.reversalOfId == null) AssistChip({ link = LinkMode.REVERSAL }, { Text(tr("Choose cancelled payment…")) })
                        if (tx.transferPeerId == null) {
                            AssistChip({ link = LinkMode.TRANSFER }, { Text(tr("Link transfer pair…")) })
                            if (tx.type != TransactionType.INTERNAL_TRANSFER) AssistChip({ vm.markInternal() }, { Text(tr("Mark internal transfer")) })
                        } else AssistChip({ vm.unlinkTransfer() }, { Text(tr("Unlink transfer")) })
                        if (tx.recurringId == null) AssistChip({ vm.markRecurring() }, { Text(tr("Mark recurring")) })
                        AssistChip({ vm.recheck() }, { Text(tr("AI / local re-check")) })
                    }
                }
            }
            item { Text(tr("Notification sources (%1\$s)", sources.size), style = MaterialTheme.typography.titleMedium) }
            if (sources.isEmpty()) item { Text(if (tx.origin.name == "MANUAL") tr("Entered manually.") else tr("No linked notifications."), style = MaterialTheme.typography.bodySmall) }
            items(sources, key = { "src-${it.id}" }) { s ->
                SectionCard {
                    Text("${s.sourcePackage} · ${rs.formatDateTime(s.postedAt)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    s.title?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    s.text?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text(tr("Parser %1\$s (%2\$s%%) · %3\$s %4\$s %5\$s", s.parserId, s.parserConfidence ?: "–", s.parsedKind ?: "", s.parsedAmount ?: "", s.parsedCurrency ?: ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    s.decisionLog?.let { Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (sources.size > 1) TextButton(onClick = { vm.separate(s.id) }) { Text(tr("Separate into its own transaction")) }
                }
            }
            item { Text(tr("History"), style = MaterialTheme.typography.titleMedium) }
            items(history, key = { "hist-${it.id}" }) { h ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("${rs.formatDateTime(h.timestamp)} · ${h.changeType} · ${tr(h.actor.name.lowercase())}", style = MaterialTheme.typography.labelMedium)
                    if (h.field != null) Text("${h.field}: ${h.oldValue ?: "∅"} → ${h.newValue ?: "∅"}", style = MaterialTheme.typography.bodySmall)
                    else if (h.newValue != null || h.oldValue != null) Text(h.newValue ?: h.oldValue!!, style = MaterialTheme.typography.bodySmall)
                    h.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                }
            }
        }

        if (pickCategory) CategoryCorrectionDialog(vm, cats, tx) { pickCategory = false }
        if (pickGroup) AlertDialog(onDismissRequest = { pickGroup = false }, confirmButton = {}, title = { Text(tr("Expense group")) }, text = {
            Column { (listOf(null) + groups).forEach { g -> Text(groupLabel(g), Modifier.fillMaxWidth().clickable { vm.setGroup(g?.id); pickGroup = false }.padding(12.dp)) } }
        })
        if (confirmDelete) ConfirmDialog(tr("Delete transaction?"), tr("It will be removed from all statistics. Its original notifications are kept (and won't recreate it). The deletion is recorded in the audit log."), tr("Delete"), { vm.delete { nav.popBackStack() } }, { confirmDelete = false }, destructive = true)
        noteEdit?.let { n ->
            var text by remember { mutableStateOf(n) }
            AlertDialog(onDismissRequest = { noteEdit = null }, title = { Text(tr("Note")) }, text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth()) },
                confirmButton = { TextButton(onClick = { vm.note(text); noteEdit = null }) { Text(tr("Save")) } }, dismissButton = { TextButton(onClick = { noteEdit = null }) { Text(tr("Cancel")) } })
        }
        link?.let { mode -> LinkDialog(vm, tx, mode) { link = null } }
    }
}

@Composable
private fun DetailRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 8.dp)) {
        Text(label, Modifier.weight(0.42f).padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.58f), style = MaterialTheme.typography.bodyMedium, color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

/** Category correction with explicit scope + preview of affected historical transactions. */
@Composable
fun CategoryCorrectionDialog(vm: TransactionDetailViewModel, cats: List<CategoryEntity>, tx: TransactionEntity, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf<CategoryEntity?>(null) }
    var scope by remember { mutableStateOf(CorrectionScope.CURRENT_ONLY) }
    var preview by remember { mutableStateOf<CategoryChangePreview?>(null) }
    val scopeScope = rememberCoroutineScope()
    fun refresh() { chosen?.let { c -> scopeScope.launch { preview = runCatching { vm.preview(c.id, scope) }.getOrNull() } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (chosen == null) tr("Choose category") else tr("Apply “%1\$s” to…", categoryLabel(chosen))) },
        text = {
            if (chosen == null) {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(cats.filter { it.systemKey != "uncategorized" }, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { chosen = c; refresh() }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(CategoryIcons.of(c.iconKey), Color(c.colorArgb), size = 32); Spacer(Modifier.width(12.dp)); Text(categoryLabel(c))
                        }
                    }
                }
            } else Column {
                val merchant = tx.merchantRaw ?: tr("this merchant")
                listOf(
                    CorrectionScope.CURRENT_ONLY to tr("This transaction only"),
                    CorrectionScope.FUTURE to tr("This + future %1\$s transactions (creates a rule)", merchant),
                    CorrectionScope.SIMILAR_HISTORICAL to tr("This + past %1\$s transactions not set manually", merchant),
                    CorrectionScope.ALL_MATCHING to tr("Rule + ALL %1\$s transactions (incl. manual)", merchant),
                ).forEach { (s, label) ->
                    Row(Modifier.fillMaxWidth().clickable { scope = s; refresh() }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(scope == s, { scope = s; refresh() }); Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                preview?.let { p ->
                    Text(
                        tr("Will change %1\$s transaction(s)", p.plan.updateIds.size) + (if (p.affected.isNotEmpty()) tr(", including %1\$s older one(s)", p.affected.size) else "") + (if (p.plan.createRule) tr(" and create a rule for the future.") else "."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = { if (chosen != null) TextButton(onClick = { vm.applyCategory(chosen!!.id, scope); onDismiss() }) { Text(tr("Apply")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun LinkDialog(vm: TransactionDetailViewModel, tx: TransactionEntity, mode: LinkMode, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf<List<TransactionEntity>?>(null) }
    val rs = LocalRegional.current
    androidx.compose.runtime.LaunchedEffect(mode) {
        list = when (mode) {
            LinkMode.MERGE -> vm.candidates(2 * 86_400_000L) { it.amountMinor == tx.amountMinor && it.direction == tx.direction }
            LinkMode.REFUND -> vm.candidates(180 * 86_400_000L) { it.direction == Direction.DEBIT && it.type == TransactionType.EXPENSE && it.amountMinor >= tx.amountMinor && it.occurredAt <= tx.occurredAt }
            LinkMode.REVERSAL -> vm.candidates(45 * 86_400_000L) { it.direction == Direction.DEBIT && it.amountMinor == tx.amountMinor && !it.status.isVoid }
            LinkMode.TRANSFER -> vm.candidates(3 * 86_400_000L) { it.direction != tx.direction && it.amountMinor == tx.amountMinor && it.transferPeerId == null }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
        title = { Text(when (mode) { LinkMode.MERGE -> tr("Merge with (same amount)"); LinkMode.REFUND -> tr("Original purchase"); LinkMode.REVERSAL -> tr("Payment that was cancelled"); LinkMode.TRANSFER -> tr("Other side of the transfer") }) },
        text = {
            val l = list
            if (l == null) Text(tr("Loading…")) else if (l.isEmpty()) Text(tr("No matching transactions found.")) else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(l, key = { it.id }) { c ->
                    Column(Modifier.fillMaxWidth().clickable {
                        when (mode) { LinkMode.MERGE -> vm.merge(c.id); LinkMode.REFUND -> vm.linkRefund(c.id); LinkMode.REVERSAL -> vm.resolveReversal(c.id); LinkMode.TRANSFER -> vm.linkTransfer(c.id) }
                        onDismiss()
                    }.padding(vertical = 10.dp)) {
                        Text("#${c.id} · ${c.merchantRaw ?: typeLabel(c.type.name)}", style = MaterialTheme.typography.bodyMedium)
                        Text("${rs.formatDateTime(c.occurredAt)} · ${formatMinor(c.amountMinor, CurrencyCode.of(c.currency))} · ${statusLabel(c.status.name)}${c.cardSuffix?.let { " · •${it}" } ?: ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
    )
}
