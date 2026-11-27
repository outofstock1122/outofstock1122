package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.DatePickerButtonDialog
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.categoryLabel
import am.myfinance.app.ui.common.groupLabel
import am.myfinance.app.ui.common.statusLabel
import am.myfinance.app.ui.common.typeLabel
import am.myfinance.core.money.AmountParser
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.repo.ManualTransaction
import am.myfinance.data.repo.ReferenceRepository
import am.myfinance.data.repo.TransactionService
import am.myfinance.domain.accounting.AccountingRules
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.TimeSource
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

data class TxForm(
    val amount: String = "", val currency: String = "AMD", val merchant: String = "", val date: LocalDate = LocalDate.now(), val time: String = LocalTime.now().withSecond(0).withNano(0).toString(),
    val type: TransactionType = TransactionType.EXPENSE, val direction: Direction = Direction.DEBIT, val status: TransactionStatus = TransactionStatus.CONFIRMED,
    val categoryId: Long? = null, val groupId: Long? = null, val cardId: Long? = null, val notes: String = "",
)

@HiltViewModel
class EditTransactionViewModel @Inject constructor(handle: SavedStateHandle, private val db: AppDatabase, private val service: TransactionService, ref: ReferenceRepository) : BaseViewModel() {
    val id: Long = handle["id"] ?: 0L
    val categories = ref.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val groups = ref.groups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val cards = ref.cards.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    suspend fun load(zone: java.time.ZoneId, primary: String): TxForm {
        val t = if (id == 0L) null else db.transactions().get(id) ?: return TxForm(currency = primary)
        if (t == null) return TxForm(currency = primary, date = LocalDate.now(zone), time = java.time.LocalTime.now(zone).withSecond(0).withNano(0).toString())
        val at = Instant.ofEpochMilli(t.occurredAt).atZone(zone)
        return TxForm(
            Money(t.amountMinor, CurrencyCode.of(t.currency)).decimal.stripTrailingZeros().toPlainString(), t.currency, t.merchantRaw.orEmpty(),
            at.toLocalDate(), at.toLocalTime().withSecond(0).withNano(0).toString(), t.type, t.direction, t.status, t.categoryId, t.expenseGroupId, t.cardId, t.notes.orEmpty(),
        )
    }

    fun save(f: TxForm, zone: java.time.ZoneId, onDone: () -> Unit) = act(if (id == 0L) tr("Transaction added") else tr("Saved")) {
        val amount = AmountParser.parse(f.amount) ?: throw am.myfinance.data.repo.ValidationException(tr("Enter a valid amount"))
        val cur = CurrencyCode.ofOrNull(f.currency) ?: throw am.myfinance.data.repo.ValidationException(tr("Invalid currency code"))
        val time = runCatching { LocalTime.parse(f.time) }.getOrElse { throw am.myfinance.data.repo.ValidationException(tr("Time must be HH:mm")) }
        val at = f.date.atTime(time).atZone(zone).toInstant().toEpochMilli()
        if (id == 0L) {
            service.addManual(ManualTransaction(amount, cur.code, f.merchant, at, f.type, f.direction, f.status, f.categoryId, null, f.groupId, f.cardId, f.notes.ifBlank { null }))
        } else {
            val minor = Money.of(amount, cur).minor
            service.edit(id, tr("Edited")) {
                it.copy(amountMinor = minor, currency = cur.code, merchantRaw = f.merchant.ifBlank { null }, occurredAt = at, timeSource = if (at != it.occurredAt) TimeSource.MANUAL else it.timeSource,
                    type = f.type, direction = f.direction, status = f.status, categoryId = f.categoryId, expenseGroupId = f.groupId, cardId = f.cardId, notes = f.notes.ifBlank { null })
            }
        }
        onDone()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditTransactionScreen(nav: NavHostController, id: Long, vm: EditTransactionViewModel = hiltViewModel()) {
    val rs = LocalRegional.current
    var f by remember { mutableStateOf<TxForm?>(null) }
    LaunchedEffect(id) { f = vm.load(rs.zoneId, rs.primaryCurrency.code) }
    val cats by vm.categories.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val cards by vm.cards.collectAsStateWithLifecycle()
    var pickDate by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(if (id == 0L) tr("Add transaction") else tr("Edit transaction"), { nav.popBackStack() }) }) { padding ->
        val form = f ?: return@Scaffold
        fun upd(x: TxForm) { f = x }
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(form.amount, { upd(form.copy(amount = it)) }, Modifier.weight(2f), label = { Text(tr("Amount")) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), textStyle = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(form.currency, { upd(form.copy(currency = it.uppercase().take(3))) }, Modifier.weight(1f), label = { Text(tr("Currency")) }, singleLine = true)
            }
            OutlinedTextField(form.merchant, { upd(form.copy(merchant = it)) }, Modifier.fillMaxWidth(), label = { Text(tr("Merchant / description")) }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickDate = true }, Modifier.weight(1f)) { Text(form.date.format(rs.dateFormatter)) }
                OutlinedTextField(form.time, { upd(form.copy(time = it)) }, Modifier.weight(1f), label = { Text(tr("Time (HH:mm)")) }, singleLine = true)
            }
            Text(tr("Type"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TransactionType.entries.filter { it != TransactionType.REVERSAL }.forEach { t -> FilterChip(form.type == t, { upd(form.copy(type = t, direction = AccountingRules.defaultDirection(t))) }, { Text(typeLabel(t.name)) }) }
            }
            if (form.type in setOf(TransactionType.EXTERNAL_TRANSFER, TransactionType.INTERNAL_TRANSFER)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(form.direction == Direction.DEBIT, { upd(form.copy(direction = Direction.DEBIT)) }, { Text(tr("Outgoing")) })
                    FilterChip(form.direction == Direction.CREDIT, { upd(form.copy(direction = Direction.CREDIT)) }, { Text(tr("Incoming")) })
                }
            }
            Text(tr("Status"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TransactionStatus.entries.forEach { s -> FilterChip(form.status == s, { upd(form.copy(status = s)) }, { Text(statusLabel(s.name)) }) } }
            Text(tr("Category"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(form.categoryId == null, { upd(form.copy(categoryId = null)) }, { Text(if (id == 0L) tr("Auto") else tr("None")) })
                cats.filter { it.systemKey != "uncategorized" }.forEach { c -> FilterChip(form.categoryId == c.id, { upd(form.copy(categoryId = c.id)) }, { Text(categoryLabel(c)) }) }
            }
            Text(tr("Expense group"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { groups.forEach { g -> FilterChip(form.groupId == g.id, { upd(form.copy(groupId = g.id)) }, { Text(groupLabel(g)) }) } }
            if (cards.isNotEmpty()) {
                Text(tr("Card"), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(form.cardId == null, { upd(form.copy(cardId = null)) }, { Text(tr("None")) })
                    cards.forEach { c -> FilterChip(form.cardId == c.id, { upd(form.copy(cardId = c.id)) }, { Text("${c.name} •${c.lastFour}") }) }
                }
            }
            OutlinedTextField(form.notes, { upd(form.copy(notes = it)) }, Modifier.fillMaxWidth(), label = { Text(tr("Notes")) }, minLines = 2)
            Button(onClick = { vm.save(form, rs.zoneId) { nav.popBackStack() } }, Modifier.fillMaxWidth()) { Text(if (id == 0L) tr("Add") else tr("Save")) }
        }
        if (pickDate) DatePickerButtonDialog(form.date, { upd(form.copy(date = it)) }, { pickDate = false })
    }
}
