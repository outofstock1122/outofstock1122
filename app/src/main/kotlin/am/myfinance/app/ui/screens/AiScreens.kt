package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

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
    private val cloud: am.myfinance.ai.GeminiCloudClient,
) : BaseViewModel() {
    val cloudCheck = MutableStateFlow<String?>(null)
    val cloudModels = MutableStateFlow<List<String>>(emptyList())

    /** Lists the models this key can use and sends one tiny test request (no financial data). */
    fun checkCloud() = viewModelScope.launch {
        busy.value = true
        val s = ai_.value
        val sb = StringBuilder()
        try {
            if (!hasKey.value && s.proxyBaseUrl.isBlank()) { sb.append(tr("✖ No API key saved")); return@launch }
            val models = runCatching { cloud.listModels() }
            models.onSuccess { list ->
                cloudModels.value = list.filter { it.startsWith("gemini") }.sorted()
                sb.append(tr("✔ Key accepted by Google. Models available: %1\$s", list.count { it.startsWith("gemini") }))
                if (s.model !in list) sb.append('\n').append(tr("✖ Model “%1\$s” is not available for this key — pick one below", s.model))
                else sb.append('\n').append(tr("✔ Model “%1\$s” is available", s.model))
            }.onFailure { sb.append(tr("✖ Key check failed: %1\$s", it.message ?: it.javaClass.simpleName)) }
            if (!s.cloudAllowed) {
                sb.append('\n').append(tr("✖ Cloud AI is blocked until: AI enabled, cloud enabled, consent given and paid tier confirmed."))
            } else if (models.isSuccess) {
                val t0 = System.currentTimeMillis()
                runCatching { cloud.generate(am.myfinance.ai.LlmRequest("Reply with JSON {\"ok\":true}", "ping", jsonOutput = true, maxOutputTokens = 20)) }
                    .onSuccess { sb.append('\n').append(tr("✔ Test request answered in %1\$s ms", System.currentTimeMillis() - t0)) }
                    .onFailure { sb.append('\n').append(tr("✖ Test request failed: %1\$s", it.message ?: it.javaClass.simpleName)) }
            }
        } finally {
            cloudCheck.value = sb.toString()
            am.myfinance.app.service.CrashLog.log("cloud check: ${sb.toString().replace("\n", " | ")}")
            busy.value = false
        }
    }

    fun useCloudOnly() = act { settings.putAi(ai_.value.copy(enabled = true, onDeviceEnabled = false, cloudEnabled = true)); scheduler.scheduleAll() }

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
    val engine = MutableStateFlow("")
    fun refreshEngine() = viewModelScope.launch {
        val kind = runCatching { gateway.selectClient()?.kind }.getOrNull()
        am.myfinance.app.service.CrashLog.log("ai engine selected: ${kind ?: "none"} settings=${ai_.value.let { "enabled=${it.enabled} onDevice=${it.onDeviceAllowed} cloud=${it.cloudEnabled} consent=${it.dataSharingConsent} paid=${it.paidTierConfirmed} budgetPause=${it.disabledByBudget}" }} key=${hasKey.value}")
        engine.value = when (kind) {
            am.myfinance.ai.LlmClient.Kind.ON_DEVICE -> tr("AI: on-device Gemini Nano")
            am.myfinance.ai.LlmClient.Kind.CLOUD -> tr("AI: cloud Gemini")
            null -> tr("AI is off — answers come from built-in queries")
        }
    }

    fun refreshOnDevice() = viewModelScope.launch {
        onDeviceStatus.value = when (onDevice.status()) {
            FeatureStatus.AVAILABLE -> tr("Available on this device")
            FeatureStatus.DOWNLOADABLE -> tr("Supported — model needs download")
            FeatureStatus.DOWNLOADING -> tr("Downloading…")
            else -> tr("Not available on this device") + (onDevice.lastStatusError?.let { " ($it)" } ?: "")
        }
    }

    fun downloadModel() = act { onDevice.download { onDeviceStatus.value = tr("Download: %1\$s", it) }; refreshOnDevice() }

    fun update(f: (AiSettings) -> AiSettings) = act { settings.putAi(f(ai_.value)); scheduler.scheduleAll() }

    fun saveKey(k: String) = act(tr("API key saved (encrypted with Android Keystore)")) { secrets.put(SecretStore.GEMINI_API_KEY, k.trim()); hasKey.value = secrets.has(SecretStore.GEMINI_API_KEY) }
    fun clearKey() = act(tr("API key removed")) { secrets.put(SecretStore.GEMINI_API_KEY, null); hasKey.value = false }

    fun audit() = act { busy.value = true; try { val r = ai.runAudit("MANUAL"); say(r.error?.let { tr("Audit finished with AI error: %1\$s (local checks ran)", it) } ?: tr("Audit done: %1\$s analysed by AI, %2\$s new finding(s), %3\$s invalid suggestion(s) discarded", r.analyzed, r.findings, r.rejected)) } finally { busy.value = false } }
    fun auditRange(days: Int) = act { busy.value = true; try { val now = System.currentTimeMillis(); val r = ai.runAudit("RANGE", now - days * 86_400_000L, now, force = true); say(r.error ?: tr("Re-checked: %1\$s new finding(s)", r.findings)) } finally { busy.value = false } }
    fun suggestCategories() = act { busy.value = true; try { say(tr("%1\$s category suggestion(s) to review", ai.suggestCategories())) } finally { busy.value = false } }
    fun accept(id: Long, edited: String?, scope: CorrectionScope) = act(tr("Applied")) { ai.accept(id, edited, scope) }
    fun reject(id: Long) = act(tr("Rejected")) { ai.reject(id) }
    fun deleteHistory() = act(tr("AI history deleted")) { ai.deleteHistory() }

    fun ask(q: String) {
        if (q.isBlank()) return
        chat += q to null
        val idx = chat.lastIndex
        viewModelScope.launch {
            busy.value = true
            val a = runCatching { assistant.ask(q) }.getOrElse {
                am.myfinance.app.service.CrashLog.log("assistant error ${it.javaClass.name}: ${it.message?.take(300)}")
                AssistantAnswer(tr("Sorry — %1\$s", it.message ?: it.javaClass.simpleName), emptyList(), false)
            }
            a.warning?.let { w -> am.myfinance.app.service.CrashLog.log("assistant fallback: ${w.take(300)}") }
            am.myfinance.app.service.CrashLog.log("assistant answered aiWorded=${a.aiWorded}")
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

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("AI settings"), { nav.popBackStack() }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(title = tr("What AI does here")) {
                Text(tr("AI is an optional advisor. It can suggest categories, spot possible duplicates or odd charges, and word answers in the Assistant. ") +
                    tr("It NEVER changes amounts, deletes, merges or edits anything by itself: every suggestion waits for your approval and goes through the app's normal validation. ") +
                    tr("All totals are always computed by the app from your database. The app works fully without AI."), style = MaterialTheme.typography.bodySmall)
            }
            SectionCard {
                Sw(tr("Enable AI features"), s.enabled) { vm.update { a -> a.copy(enabled = it) } }
                Sw(tr("Manual AI requests (Assistant, re-check)"), s.manualRequestsEnabled, enabled = s.enabled) { vm.update { a -> a.copy(manualRequestsEnabled = it) } }
            }
            SectionCard(title = tr("On-device AI (Gemini Nano)")) {
                Text(tr("Runs on the phone via Android AICore — nothing leaves the device. Status: %1\$s", od), style = MaterialTheme.typography.bodySmall)
                Sw(tr("Use on-device AI when available (preferred)"), s.onDeviceEnabled, enabled = s.enabled) { vm.update { a -> a.copy(onDeviceEnabled = it) } }
                if (od.startsWith("Supported")) OutlinedButton(onClick = { vm.downloadModel() }) { Text(tr("Download on-device model")) }
            }
            SectionCard(title = tr("Cloud AI (Google Gemini API)")) {
                Sw(tr("Use cloud Gemini"), s.cloudEnabled, enabled = s.enabled) { on -> if (on && !s.dataSharingConsent) consentDialog = true else vm.update { a -> a.copy(cloudEnabled = on) } }
                Sw(tr("Data sharing consent"), s.dataSharingConsent, tr("Tap to review exactly what is sent")) { if (it) consentDialog = true else vm.update { a -> a.copy(dataSharingConsent = false) } }
                Sw(tr("My API key is on a PAID (billing-enabled) project"), s.paidTierConfirmed,
                    tr("Required. Under Google's terms, free/unpaid Gemini API usage may be used to improve Google's products and may be reviewed by humans; paid usage is not. MyFinance cannot verify billing — you confirm it.")) { vm.update { a -> a.copy(paidTierConfirmed = it) } }
                Text(if (hasKey) tr("API key: saved (encrypted)") else tr("API key: not set"), style = MaterialTheme.typography.bodyMedium, color = if (hasKey) FinanceTheme.colors.income else FinanceTheme.colors.warning)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(key, { key = it }, Modifier.weight(1f), label = { Text(tr("Gemini API key")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    TextButton(onClick = { vm.saveKey(key); key = "" }) { Text(tr("Save")) }
                }
                if (hasKey) TextButton(onClick = { vm.clearKey() }) { Text(tr("Remove key")) }
                Text(tr("The key is never part of the app's source or APK; it's stored encrypted with Android Keystore. Alternatively, point MyFinance at your own proxy server that holds the key:"), style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(proxy, { proxy = it }, Modifier.fillMaxWidth(), label = { Text(tr("Proxy base URL (optional)")) }, singleLine = true)
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text(tr("Model")) }, singleLine = true)
                TextButton(onClick = { vm.update { a -> a.copy(proxyBaseUrl = proxy.trim(), model = model.trim().ifBlank { "gemini-2.5-flash" }) } }) { Text(tr("Save endpoint")) }
                val check by vm.cloudCheck.collectAsStateWithLifecycle()
                val models by vm.cloudModels.collectAsStateWithLifecycle()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.checkCloud() }, enabled = !busy) { Text(tr("Check connection")) }
                    if (s.onDeviceEnabled || !s.cloudEnabled || !s.enabled) OutlinedButton(onClick = { if (!s.dataSharingConsent) consentDialog = true; vm.useCloudOnly() }) { Text(tr("Use cloud only")) }
                }
                check?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (models.isNotEmpty()) {
                    Text(tr("Tap a model to use it:"), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        models.forEach { m -> FilterChip(s.model == m, { model = m; vm.update { a -> a.copy(model = m) } }, { Text(m) }) }
                    }
                }
                Text(if (s.cloudAllowed) tr("✔ Cloud AI is allowed") else tr("Cloud AI is blocked until: AI enabled, cloud enabled, consent given and paid tier confirmed."), style = MaterialTheme.typography.labelMedium, color = if (s.cloudAllowed) FinanceTheme.colors.income else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SectionCard(title = tr("Costs & limits")) {
                val u = usage
                Text(tr("This month: %1\$s input + %2\$s output tokens · estimated $%3\$s · %4\$s request(s) today", u?.inputTokens ?: 0, u?.outputTokens ?: 0, "%.4f".format((u?.costMicroUsd ?: 0) / 1_000_000.0), u?.requestsToday ?: 0), style = MaterialTheme.typography.bodySmall)
                Text(tr("Estimate uses \$%1\$s/M input and \$%2\$s/M output tokens — verify current Gemini pricing.", s.inputPricePerMillionMicroUsd / 1e6, s.outputPricePerMillionMicroUsd / 1e6), style = MaterialTheme.typography.labelSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(budget, { budget = it }, Modifier.weight(1f), label = { Text(tr("Monthly limit (USD)")) }, singleLine = true)
                    TextButton(onClick = { budget.toDoubleOrNull()?.let { b -> vm.update { a -> a.copy(monthlyBudgetMicroUsd = (b * 1_000_000).toLong(), disabledByBudget = false) } } }) { Text(tr("Save")) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(10, 50, 200).forEach { n -> FilterChip(s.dailyRequestLimit == n, { vm.update { a -> a.copy(dailyRequestLimit = n) } }, { Text(tr("%1\$s requests/day", n)) }) } }
                if (s.disabledByBudget) Text(tr("AI paused: monthly limit reached. It resumes next month or when you raise the limit."), color = FinanceTheme.colors.danger, style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = tr("Automatic audits")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { AuditFrequency.entries.forEach { f -> FilterChip(s.autoAuditFrequency == f, { vm.update { a -> a.copy(autoAuditFrequency = f) } }, { Text(tr(f.name.lowercase().replace('_', ' '))) }) } }
                Text(tr("Audits examine only new, changed or unresolved transactions (unchanged ones are skipped), in batches of 40, on Wi-Fi while not low on battery."), style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.audit() }, enabled = !busy) { Text(tr("Run audit now")) }
                    OutlinedButton(onClick = { vm.suggestCategories() }, enabled = !busy && s.enabled) { Text(tr("Suggest categories")) }
                }
                OutlinedButton(onClick = { vm.auditRange(30) }, enabled = !busy) { Text(tr("Re-check last 30 days")) }
                TextButton(onClick = { nav.navigate("findings") }) { Text(tr("Review findings →")) }
            }
            SectionCard(title = tr("AI history")) {
                Text(tr("Findings, audit runs and cached responses are stored only on this phone."), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { confirmDelete = true }) { Text(tr("Delete AI history"), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (consentDialog) AlertDialog(
        onDismissRequest = { consentDialog = false },
        title = { Text(tr("Share data with Google Gemini?")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr("When you use cloud AI, MyFinance sends to Google's Gemini API (or your proxy):\n\n") +
                    tr("SENT: transaction date (day only), amount, currency, merchant name (with long numbers, emails and phone numbers removed), category name, type and status, ") +
                    tr("using anonymous references like “T1” instead of database IDs. For the Assistant: your question and aggregated totals computed by the app.\n\n") +
                    tr("NEVER SENT: card numbers or last digits, bank names, which app sent a notification, notification text, notes, passwords or codes, your full history (only the batch being analysed).\n\n") +
                    tr("Google processes this under the Gemini API terms for your key. Use a paid (billing-enabled) key: free-tier data may be used to improve Google's products. You can withdraw consent any time."),
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { vm.update { it.copy(dataSharingConsent = true, cloudEnabled = true) }; consentDialog = false }) { Text(tr("I agree")) } },
        dismissButton = { TextButton(onClick = { consentDialog = false }) { Text(tr("Cancel")) } },
    )
    if (confirmDelete) am.myfinance.ui.components.ConfirmDialog(tr("Delete AI history?"), tr("Removes all findings, audit runs and cached AI responses. Your transactions are not affected; accepted changes remain in the transaction history."), tr("Delete"), { vm.deleteHistory() }, { confirmDelete = false }, destructive = true)
}

@Composable
fun AssistantScreen(nav: NavHostController, vm: AiViewModel = hiltViewModel()) {
    var input by remember { mutableStateOf("") }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    LaunchedEffect(vm.chat.size, busy) { if (vm.chat.isNotEmpty()) list.animateScrollToItem(vm.chat.size) }
    val engine by vm.engine.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshEngine() }
    val suggestions = listOf(tr("How much did I spend on groceries this month?"), tr("Compare this month with last month"), tr("Why did my expenses increase?"), tr("Find suspicious transactions"),
        tr("How much do I spend on my car annually?"), tr("What are my most expensive recurring payments?"), tr("Which categories are increasing?"), tr("Where can I reduce expenses?"), tr("How much do I spend on my child?"), tr("Show my family spending trends"))
    Scaffold(topBar = { BackTopBar(tr("Assistant"), { nav.popBackStack() }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text(engine, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                item {
                    Text(tr("Answers are computed from your database. With AI enabled, Gemini only words the answer — any number not found in your data is rejected. Without AI, built-in queries answer common questions offline."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(vm.chat.size) { i ->
                    val (q, a) = vm.chat[i]
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.align(Alignment.End).widthIn(max = 320.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.medium).padding(12.dp)) { Text(q) }
                        if (a == null) Text(tr("Thinking…"), style = MaterialTheme.typography.bodySmall) else SectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Verified, null, tint = FinanceTheme.colors.income)
                                Text(if (a.aiWorded) tr("  AI wording · numbers verified against your data") else tr("  Computed on device from your data"), style = MaterialTheme.typography.labelSmall)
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
                OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text(tr("Ask about your finances…")) }, maxLines = 3, shape = MaterialTheme.shapes.extraLarge)
                IconButton(onClick = { vm.ask(input); input = "" }, enabled = !busy && input.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, tr("Send")) }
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
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Findings & suggestions"), { nav.popBackStack() }) { TextButton(onClick = { vm.audit() }, enabled = !busy) { Text(tr("Audit now")) } } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(tab) { listOf(tr("Open (%1\$s)", open.size), tr("History"), tr("Runs")).forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (tab) {
                    0 -> {
                        if (open.isEmpty()) item { EmptyState(Icons.Filled.Lightbulb, tr("No open findings"), tr("Run an audit. Local checks (duplicate charges, unusual amounts) work without AI.")) }
                        items(open, key = { it.id }) { f -> FindingCard(f, nav, onAccept = { accepting = f }, onReject = { vm.reject(f.id) }) }
                    }
                    1 -> items(all.filter { it.status != FindingStatus.OPEN }, key = { it.id }) { f ->
                        Text("${rs.formatDateTime(f.resolvedAt ?: f.createdAt)} · ${f.status} · #${f.transactionId} · ${f.issue}${f.suggestedValue?.let { " → ${it}" } ?: ""}${f.resolutionNote?.let { " (${it})" } ?: ""}", style = MaterialTheme.typography.bodySmall)
                    }
                    else -> items(runs, key = { it.id }) { r ->
                        Text(tr("%1\$s · %2\$s · %3\$s · analysed %4\$s · findings %5\$s · discarded %6\$s%7\$s", rs.formatDateTime(r.startedAt), r.trigger, r.status, r.analyzed, r.findings, r.rejectedByValidation, r.error?.let { " · ${it}" } ?: ""), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    accepting?.let { f ->
        val cats by vm.categories.collectAsStateWithLifecycle()
        var value by remember { mutableStateOf(f.suggestedValue ?: "") }
        var scope by remember { mutableStateOf(CorrectionScope.CURRENT_ONLY) }
        AlertDialog(onDismissRequest = { accepting = null }, title = { Text(tr("Apply suggestion")) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(f.explanation, style = MaterialTheme.typography.bodySmall)
                if (f.field == "CATEGORY") {
                    Text(tr("Category (edit if needed)"), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { cats.filter { it.systemKey != "uncategorized" }.forEach { c -> FilterChip(value == c.name, { value = c.name }, { Text(c.name) }) } }
                    listOf(CorrectionScope.CURRENT_ONLY to tr("This transaction only"), CorrectionScope.SIMILAR_HISTORICAL to tr("Also similar past transactions"), CorrectionScope.FUTURE to tr("Create a permanent rule"), CorrectionScope.ALL_MATCHING to tr("Rule + all matching")).forEach { (sc, l) ->
                        Row(Modifier.clickable { scope = sc }, verticalAlignment = Alignment.CenterVertically) { RadioButton(scope == sc, { scope = sc }); Text(l, style = MaterialTheme.typography.bodySmall) }
                    }
                } else if (f.field == "MERCHANT_DISPLAY_NAME") {
                    OutlinedTextField(value, { value = it }, label = { Text(tr("Merchant display name")) })
                } else if (f.issue == "POSSIBLE_DUPLICATE") {
                    Text(tr("Accepting merges #%1\$s into #%2\$s. The app checks amounts, currency and direction match first.", f.transactionId, f.relatedTransactionId), style = MaterialTheme.typography.bodySmall)
                } else Text(tr("Accepting marks this finding as reviewed%1\$s.", if (f.field != "NONE") tr(" and applies: %1\$s → %2\$s", f.field, f.suggestedValue) else ""), style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(onClick = { vm.accept(f.id, value.takeIf { it != f.suggestedValue && it.isNotBlank() }, scope); accepting = null }) { Text(tr("Apply")) } },
            dismissButton = { TextButton(onClick = { accepting = null }) { Text(tr("Cancel")) } })
    }
}

@Composable
private fun FindingCard(f: AiFindingEntity, nav: NavHostController, onAccept: () -> Unit, onReject: () -> Unit) {
    val color = when (f.severity) { "HIGH" -> FinanceTheme.colors.danger; "MEDIUM" -> FinanceTheme.colors.warning; else -> MaterialTheme.colorScheme.primary }
    SectionCard {
        Text("${f.issue.lowercase().replace('_', ' ')} · ${f.severity.lowercase()} · ${f.confidence}% · ${if (f.engine == "LOCAL") tr("local check") else "AI"}", style = MaterialTheme.typography.labelMedium, color = color)
        Text(f.explanation, style = MaterialTheme.typography.bodyMedium)
        if (f.suggestedValue != null) Text(tr("Suggestion: %1\$s → %2\$s", f.field.lowercase(), f.suggestedValue), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        Text(tr("Recommended: %1\$s", f.action.lowercase().replace('_', ' ')), style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAccept) { Text(if (f.field == "NONE" && f.issue != "POSSIBLE_DUPLICATE") tr("Mark reviewed") else tr("Accept…")) }
            OutlinedButton(onClick = onReject) { Text(tr("Reject")) }
            TextButton(onClick = { nav.navigate("transaction/${f.transactionId}") }) { Text(tr("Open")) }
        }
    }
}
