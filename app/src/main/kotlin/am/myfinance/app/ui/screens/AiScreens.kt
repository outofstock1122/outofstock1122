package am.myfinance.app.ui.screens

import am.myfinance.ai.AiGateway
import am.myfinance.ai.AiSettings
import am.myfinance.ai.Assistant
import am.myfinance.ai.AssistantAnswer
import am.myfinance.ai.AuditFrequency
import am.myfinance.ai.FinanceTools
import am.myfinance.app.service.OnDeviceGeminiClient
import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.work.WorkScheduler
import am.myfinance.categorization.CorrectionScope
import am.myfinance.data.ai.AiRepository
import am.myfinance.data.db.AiFindingEntity
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.FindingStatus
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.security.SecretStore
import am.myfinance.ui.components.EmptyState
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import com.google.mlkit.genai.common.FeatureStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AiViewModel @Inject constructor(
    private val settings: SettingsRepository, private val secrets: SecretStore, val ai: AiRepository, private val gateway: AiGateway,
    tools: FinanceTools, private val onDevice: OnDeviceGeminiClient, private val scheduler: WorkScheduler, private val db: AppDatabase,
) : BaseViewModel() {
    val ai_ = settings.preferences.map { it.ai }.stateIn(viewModelScope, SharingStarted.Eagerly, AiSettings())
    val usage = settings.preferences.map { settings.usage() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val open = ai.openFindings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val all = ai.allFindings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val runs = ai.runs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val categories = db.categories().observeActive().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val onDeviceStatus = MutableStateFlow("checking…")
    val hasKey = MutableStateFlow(secrets.has(SecretStore.GEMINI_API_KEY))
    private val assistant = Assistant(tools, gateway)
    val chat = mutableStateListOf<Pair<String, AssistantAnswer?>>()
    val busy = MutableStateFlow(false)

    fun refreshOnDevice() = viewModelScope.launch {
        onDeviceStatus.value = when (onDevice.status()) {
            FeatureStatus.AVAILABLE -> "Available on this device"
            FeatureStatus.DOWNLOADABLE -> "Supported — model needs download"
            FeatureStatus.DOWNLOADING -> "Downloading…"
            else -> "Not available on this device"
        }
    }

    fun downloadModel() = act { onDevice.download { onDeviceStatus.value = "Download: $it" }; refreshOnDevice() }

    fun update(f: (AiSettings) -> AiSettings) = act { settings.putAi(f(ai_.value)); scheduler.scheduleAll() }

    fun saveKey(k: String) = act("API key saved (encrypted with Android Keystore)") { secrets.put(SecretStore.GEMINI_API_KEY, k.trim()); hasKey.value = secrets.has(SecretStore.GEMINI_API_KEY) }
    fun clearKey() = act("API key removed") { secrets.put(SecretStore.GEMINI_API_KEY, null); hasKey.value = false }

    fun audit() = act { busy.value = true; try { val r = ai.runAudit("MANUAL"); say(r.error?.let { "Audit finished with AI error: $it (local checks ran)" } ?: "Audit done: ${r.analyzed} analysed by AI, ${r.findings} new finding(s), ${r.rejected} invalid suggestion(s) discarded") } finally { busy.value = false } }
    fun auditRange(days: Int) = act { busy.value = true; try { val now = System.currentTimeMillis(); val r = ai.runAudit("RANGE", now - days * 86_400_000L, now, force = true); say(r.error ?: "Re-checked: ${r.findings} new finding(s)") } finally { busy.value = false } }
    fun suggestCategories() = act { busy.value = true; try { say("${ai.suggestCategories()} category suggestion(s) to review") } finally { busy.value = false } }
    fun accept(id: Long, edited: String?, scope: CorrectionScope) = act("Applied") { ai.accept(id, edited, scope) }
    fun reject(id: Long) = act("Rejected") { ai.reject(id) }
    fun deleteHistory() = act("AI history deleted") { ai.deleteHistory() }

    fun ask(q: String) {
        if (q.isBlank()) return
        chat += q to null
        val idx = chat.lastIndex
        viewModelScope.launch {
            busy.value = true
            val a = runCatching { assistant.ask(q) }.getOrElse { AssistantAnswer("Sorry — ${it.message}", emptyList(), false) }
            chat[idx] = q to a
            busy.value = false
        }
    }
}

@Composable
private fun Sw(title: String, checked: Boolean, sub: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge); sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
fun AiSettingsScreen(nav: NavHostController, vm: AiViewModel = hiltViewModel()) {
    val s by vm.ai_.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val od by vm.onDeviceStatus.collectAsStateWithLifecycle()
    val hasKey by vm.hasKey.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshOnDevice() }
    var consentDialog by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var proxy by remember(s.proxyBaseUrl) { mutableStateOf(s.proxyBaseUrl) }
    var model by remember(s.model) { mutableStateOf(s.model) }
    var budget by remember(s.monthlyBudgetMicroUsd) { mutableStateOf((s.monthlyBudgetMicroUsd / 10_000 / 100.0).toString()) }
    var confirmDelete by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar("AI settings", { nav.popBackStack() }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(title = "What AI does here") {
                Text("AI is an optional advisor. It can suggest categories, spot possible duplicates or odd charges, and word answers in the Assistant. " +
                    "It NEVER changes amounts, deletes, merges or edits anything by itself: every suggestion waits for your approval and goes through the app's normal validation. " +
                    "All totals are always computed by the app from your database. The app works fully without AI.", style = MaterialTheme.typography.bodySmall)
            }
            SectionCard {
                Sw("Enable AI features", s.enabled) { vm.update { a -> a.copy(enabled = it) } }
                Sw("Manual AI requests (Assistant, re-check)", s.manualRequestsEnabled, enabled = s.enabled) { vm.update { a -> a.copy(manualRequestsEnabled = it) } }
            }
            SectionCard(title = "On-device AI (Gemini Nano)") {
                Text("Runs on the phone via Android AICore — nothing leaves the device. Status: $od", style = MaterialTheme.typography.bodySmall)
                Sw("Use on-device AI when available (preferred)", s.onDeviceEnabled, enabled = s.enabled) { vm.update { a -> a.copy(onDeviceEnabled = it) } }
                if (od.startsWith("Supported")) OutlinedButton(onClick = { vm.downloadModel() }) { Text("Download on-device model") }
            }
            SectionCard(title = "Cloud AI (Google Gemini API)") {
                Sw("Use cloud Gemini", s.cloudEnabled, enabled = s.enabled) { on -> if (on && !s.dataSharingConsent) consentDialog = true else vm.update { a -> a.copy(cloudEnabled = on) } }
                Sw("Data sharing consent", s.dataSharingConsent, "Tap to review exactly what is sent") { if (it) consentDialog = true else vm.update { a -> a.copy(dataSharingConsent = false) } }
                Sw("My API key is on a PAID (billing-enabled) project", s.paidTierConfirmed,
                    "Required. Under Google's terms, free/unpaid Gemini API usage may be used to improve Google's products and may be reviewed by humans; paid usage is not. MyFinance cannot verify billing — you confirm it.") { vm.update { a -> a.copy(paidTierConfirmed = it) } }
                Text(if (hasKey) "API key: saved (encrypted)" else "API key: not set", style = MaterialTheme.typography.bodyMedium, color = if (hasKey) FinanceTheme.colors.income else FinanceTheme.colors.warning)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(key, { key = it }, Modifier.weight(1f), label = { Text("Gemini API key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    TextButton(onClick = { vm.saveKey(key); key = "" }) { Text("Save") }
                }
                if (hasKey) TextButton(onClick = { vm.clearKey() }) { Text("Remove key") }
                Text("The key is never part of the app's source or APK; it's stored encrypted with Android Keystore. Alternatively, point MyFinance at your own proxy server that holds the key:", style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(proxy, { proxy = it }, Modifier.fillMaxWidth(), label = { Text("Proxy base URL (optional)") }, singleLine = true)
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                TextButton(onClick = { vm.update { a -> a.copy(proxyBaseUrl = proxy.trim(), model = model.trim().ifBlank { "gemini-2.5-flash" }) } }) { Text("Save endpoint") }
                Text(if (s.cloudAllowed) "✔ Cloud AI is allowed" else "Cloud AI is blocked until: AI enabled, cloud enabled, consent given and paid tier confirmed.", style = MaterialTheme.typography.labelMedium, color = if (s.cloudAllowed) FinanceTheme.colors.income else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SectionCard(title = "Costs & limits") {
                val u = usage
                Text("This month: ${u?.inputTokens ?: 0} input + ${u?.outputTokens ?: 0} output tokens · estimated $${"%.4f".format((u?.costMicroUsd ?: 0) / 1_000_000.0)} · ${u?.requestsToday ?: 0} request(s) today", style = MaterialTheme.typography.bodySmall)
                Text("Estimate uses \$${s.inputPricePerMillionMicroUsd / 1e6}/M input and \$${s.outputPricePerMillionMicroUsd / 1e6}/M output tokens — verify current Gemini pricing.", style = MaterialTheme.typography.labelSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(budget, { budget = it }, Modifier.weight(1f), label = { Text("Monthly limit (USD)") }, singleLine = true)
                    TextButton(onClick = { budget.toDoubleOrNull()?.let { b -> vm.update { a -> a.copy(monthlyBudgetMicroUsd = (b * 1_000_000).toLong(), disabledByBudget = false) } } }) { Text("Save") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(10, 50, 200).forEach { n -> FilterChip(s.dailyRequestLimit == n, { vm.update { a -> a.copy(dailyRequestLimit = n) } }, { Text("$n requests/day") }) } }
                if (s.disabledByBudget) Text("AI paused: monthly limit reached. It resumes next month or when you raise the limit.", color = FinanceTheme.colors.danger, style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = "Automatic audits") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { AuditFrequency.entries.forEach { f -> FilterChip(s.autoAuditFrequency == f, { vm.update { a -> a.copy(autoAuditFrequency = f) } }, { Text(f.name.lowercase().replace('_', ' ')) }) } }
                Text("Audits examine only new, changed or unresolved transactions (unchanged ones are skipped), in batches of 40, on Wi-Fi while not low on battery.", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.audit() }, enabled = !busy) { Text("Run audit now") }
                    OutlinedButton(onClick = { vm.suggestCategories() }, enabled = !busy && s.enabled) { Text("Suggest categories") }
                }
                OutlinedButton(onClick = { vm.auditRange(30) }, enabled = !busy) { Text("Re-check last 30 days") }
                TextButton(onClick = { nav.navigate("findings") }) { Text("Review findings →") }
            }
            SectionCard(title = "AI history") {
                Text("Findings, audit runs and cached responses are stored only on this phone.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { confirmDelete = true }) { Text("Delete AI history", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (consentDialog) AlertDialog(
        onDismissRequest = { consentDialog = false },
        title = { Text("Share data with Google Gemini?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("When you use cloud AI, MyFinance sends to Google's Gemini API (or your proxy):\n\n" +
                    "SENT: transaction date (day only), amount, currency, merchant name (with long numbers, emails and phone numbers removed), category name, type and status, " +
                    "using anonymous references like “T1” instead of database IDs. For the Assistant: your question and aggregated totals computed by the app.\n\n" +
                    "NEVER SENT: card numbers or last digits, bank names, which app sent a notification, notification text, notes, passwords or codes, your full history (only the batch being analysed).\n\n" +
                    "Google processes this under the Gemini API terms for your key. Use a paid (billing-enabled) key: free-tier data may be used to improve Google's products. You can withdraw consent any time.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { vm.update { it.copy(dataSharingConsent = true, cloudEnabled = true) }; consentDialog = false }) { Text("I agree") } },
        dismissButton = { TextButton(onClick = { consentDialog = false }) { Text("Cancel") } },
    )
    if (confirmDelete) am.myfinance.ui.components.ConfirmDialog("Delete AI history?", "Removes all findings, audit runs and cached AI responses. Your transactions are not affected; accepted changes remain in the transaction history.", "Delete", { vm.deleteHistory() }, { confirmDelete = false }, destructive = true)
}

@Composable
fun AssistantScreen(nav: NavHostController, vm: AiViewModel = hiltViewModel()) {
    var input by remember { mutableStateOf("") }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    LaunchedEffect(vm.chat.size, busy) { if (vm.chat.isNotEmpty()) list.animateScrollToItem(vm.chat.size) }
    val suggestions = listOf("How much did I spend on groceries this month?", "Compare this month with last month", "Why did my expenses increase?", "Find suspicious transactions",
        "How much do I spend on my car annually?", "What are my most expensive recurring payments?", "Which categories are increasing?", "Where can I reduce expenses?", "How much do I spend on my child?", "Show my family spending trends")
    Scaffold(topBar = { BackTopBar("Assistant", { nav.popBackStack() }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("Answers are computed from your database. With AI enabled, Gemini only words the answer — any number not found in your data is rejected. Without AI, built-in queries answer common questions offline.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(vm.chat.size) { i ->
                    val (q, a) = vm.chat[i]
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.align(Alignment.End).widthIn(max = 320.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.medium).padding(12.dp)) { Text(q) }
                        if (a == null) Text("Thinking…", style = MaterialTheme.typography.bodySmall) else SectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Verified, null, tint = FinanceTheme.colors.income)
                                Text(if (a.aiWorded) "  AI wording · numbers verified against your data" else "  Computed on device from your data", style = MaterialTheme.typography.labelSmall)
                            }
                            Text(a.text, style = MaterialTheme.typography.bodyMedium)
                            a.warning?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = FinanceTheme.colors.warning) }
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                suggestions.forEach { s -> AssistChip({ vm.ask(s) }, { Text(s) }) }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Ask about your finances…") }, maxLines = 3, shape = MaterialTheme.shapes.extraLarge)
                IconButton(onClick = { vm.ask(input); input = "" }, enabled = !busy && input.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
            }
        }
    }
}

@Composable
fun AiFindingsScreen(nav: NavHostController, vm: AiViewModel = hiltViewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    val open by vm.open.collectAsStateWithLifecycle()
    val all by vm.all.collectAsStateWithLifecycle()
    val runs by vm.runs.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rs = LocalRegional.current
    var accepting by remember { mutableStateOf<AiFindingEntity?>(null) }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar("Findings & suggestions", { nav.popBackStack() }) { TextButton(onClick = { vm.audit() }, enabled = !busy) { Text("Audit now") } } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(tab) { listOf("Open (${open.size})", "History", "Runs").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (tab) {
                    0 -> {
                        if (open.isEmpty()) item { EmptyState(Icons.Filled.Lightbulb, "No open findings", "Run an audit. Local checks (duplicate charges, unusual amounts) work without AI.") }
                        items(open, key = { it.id }) { f -> FindingCard(f, nav, onAccept = { accepting = f }, onReject = { vm.reject(f.id) }) }
                    }
                    1 -> items(all.filter { it.status != FindingStatus.OPEN }, key = { it.id }) { f ->
                        Text("${rs.formatDateTime(f.resolvedAt ?: f.createdAt)} · ${f.status} · #${f.transactionId} · ${f.issue}${f.suggestedValue?.let { " → $it" } ?: ""}${f.resolutionNote?.let { " ($it)" } ?: ""}", style = MaterialTheme.typography.bodySmall)
                    }
                    else -> items(runs, key = { it.id }) { r ->
                        Text("${rs.formatDateTime(r.startedAt)} · ${r.trigger} · ${r.status} · analysed ${r.analyzed} · findings ${r.findings} · discarded ${r.rejectedByValidation}${r.error?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    accepting?.let { f ->
        val cats by vm.categories.collectAsStateWithLifecycle()
        var value by remember { mutableStateOf(f.suggestedValue ?: "") }
        var scope by remember { mutableStateOf(CorrectionScope.CURRENT_ONLY) }
        AlertDialog(onDismissRequest = { accepting = null }, title = { Text("Apply suggestion") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(f.explanation, style = MaterialTheme.typography.bodySmall)
                if (f.field == "CATEGORY") {
                    Text("Category (edit if needed)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { cats.filter { it.systemKey != "uncategorized" }.forEach { c -> FilterChip(value == c.name, { value = c.name }, { Text(c.name) }) } }
                    listOf(CorrectionScope.CURRENT_ONLY to "This transaction only", CorrectionScope.SIMILAR_HISTORICAL to "Also similar past transactions", CorrectionScope.FUTURE to "Create a permanent rule", CorrectionScope.ALL_MATCHING to "Rule + all matching").forEach { (sc, l) ->
                        Row(Modifier.clickable { scope = sc }, verticalAlignment = Alignment.CenterVertically) { RadioButton(scope == sc, { scope = sc }); Text(l, style = MaterialTheme.typography.bodySmall) }
                    }
                } else if (f.field == "MERCHANT_DISPLAY_NAME") {
                    OutlinedTextField(value, { value = it }, label = { Text("Merchant display name") })
                } else if (f.issue == "POSSIBLE_DUPLICATE") {
                    Text("Accepting merges #${f.transactionId} into #${f.relatedTransactionId}. The app checks amounts, currency and direction match first.", style = MaterialTheme.typography.bodySmall)
                } else Text("Accepting marks this finding as reviewed${if (f.field != "NONE") " and applies: ${f.field} → ${f.suggestedValue}" else ""}.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(onClick = { vm.accept(f.id, value.takeIf { it != f.suggestedValue && it.isNotBlank() }, scope); accepting = null }) { Text("Apply") } },
            dismissButton = { TextButton(onClick = { accepting = null }) { Text("Cancel") } })
    }
}

@Composable
private fun FindingCard(f: AiFindingEntity, nav: NavHostController, onAccept: () -> Unit, onReject: () -> Unit) {
    val color = when (f.severity) { "HIGH" -> FinanceTheme.colors.danger; "MEDIUM" -> FinanceTheme.colors.warning; else -> MaterialTheme.colorScheme.primary }
    SectionCard {
        Text("${f.issue.lowercase().replace('_', ' ')} · ${f.severity.lowercase()} · ${f.confidence}% · ${if (f.engine == "LOCAL") "local check" else "AI"}", style = MaterialTheme.typography.labelMedium, color = color)
        Text(f.explanation, style = MaterialTheme.typography.bodyMedium)
        if (f.suggestedValue != null) Text("Suggestion: ${f.field.lowercase()} → ${f.suggestedValue}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        Text("Recommended: ${f.action.lowercase().replace('_', ' ')}", style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAccept) { Text(if (f.field == "NONE" && f.issue != "POSSIBLE_DUPLICATE") "Mark reviewed" else "Accept…") }
            OutlinedButton(onClick = onReject) { Text("Reject") }
            TextButton(onClick = { nav.navigate("transaction/${f.transactionId}") }) { Text("Open") }
        }
    }
}
