package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.app.service.PaymentNotificationListener
import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.NotificationSourceEntity
import am.myfinance.data.db.ParseStatus
import am.myfinance.data.db.ParserTemplateEntity
import am.myfinance.data.db.RawNotificationEntity
import am.myfinance.data.repo.DataQualityRepository
import am.myfinance.data.repo.ReferenceRepository
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.domain.model.ParsedKind
import am.myfinance.notifications.MessagingSources
import am.myfinance.notifications.parser.NotificationInput
import am.myfinance.notifications.parser.ParseOutcome
import am.myfinance.notifications.parser.ParserRegistry
import am.myfinance.notifications.parser.ParserTemplate
import am.myfinance.ui.components.EmptyState
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.theme.FinanceTheme
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class ParserViewModel @Inject constructor(
    private val quality: DataQualityRepository, private val ref: ReferenceRepository, private val settings: SettingsRepository, private val db: AppDatabase,
    @ApplicationContext private val ctx: android.content.Context,
    private val ingestion: am.myfinance.data.ingest.IngestionService,
) : BaseViewModel() {
    val recent = quality.recentNotifications(300).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val templates = ref.templates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val sources = ref.sources.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val installed = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val stats = MutableStateFlow("")

    fun test(pkg: String, title: String, text: String): String {
        val r = ParserRegistry().parse(NotificationInput(pkg.ifBlank { "test.package" }, title.ifBlank { null }, text, postedAt = System.currentTimeMillis()),
            templates.value.filter { it.active }.map { ParserTemplate(it.id, it.name, it.packageName, it.pattern, it.kind, it.defaultCurrency) })
        val head = when (val o = r.outcome) {
            is ParseOutcome.Parsed -> o.transaction.let { t -> tr("✔ %1\$s %2\$s %3\$s\nmerchant: %4\$s\ncard: %5\$s\ntime: %6\$s\nbalance: %7\$s\nparser: %8\$s (%9\$s%%)\nmissing: %10\$s", t.kind, t.amount.toPlainString(), t.currency, t.merchant ?: "—", t.cardSuffix ?: "—", t.statedTime?.let { java.time.Instant.ofEpochMilli(it) } ?: "—", t.balanceAfter ?: "—", t.parserId, t.parserConfidence, t.missingFields.joinToString().ifBlank { "none" }) }
            is ParseOutcome.Failed -> tr("✖ Failed: %1\$s", o.reason)
            is ParseOutcome.NotFinancial -> tr("– Not financial: %1\$s (would not be stored)", o.reason)
            ParseOutcome.Sensitive -> tr("🔒 Sensitive (OTP/credentials) — would be discarded, never stored")
        }
        return head + tr("\n\nAttempts:\n") + r.attempts.joinToString("\n") { "${it.first}: ${it.second}" }
    }

    val shade = MutableStateFlow<List<PaymentNotificationListener.ShadeItem>?>(null)
    val listenerStatus = MutableStateFlow("")

    val lastError = MutableStateFlow<String?>(null)
    fun refreshStatus() {
        viewModelScope.launch {
            lastError.value = settings.get(PaymentNotificationListener.KEY_LAST_ERROR)?.split('|', limit = 3)?.takeIf { it.size == 3 }?.let {
                tr("Last processing error: %1\$s · %2\$s · %3\$s", settings.current().regional.formatDateTime(it[0].toLongOrNull() ?: 0), it[1], it[2])
            }
        }
        listenerStatus.value = when {
            !PaymentNotificationListener.isEnabled(ctx) -> tr("Notification access is off")
            PaymentNotificationListener.instance == null -> tr("Access is on, but the listener is not connected — tap Reconnect")
            else -> tr("Listener connected and working")
        }
    }

    fun checkShade() = act {
        refreshStatus()
        val svc = PaymentNotificationListener.instance
        if (svc == null) { PaymentNotificationListener.requestReconnect(ctx, toggleComponent = false); throw am.myfinance.data.repo.ValidationException(tr("Listener is not connected. Reconnecting — try again in a few seconds.")) }
        shade.value = svc.inspectShade()
    }

    val crashReport = MutableStateFlow<String?>(null)
    fun loadCrashReport() = viewModelScope.launch { crashReport.value = withContext(Dispatchers.IO) { am.myfinance.app.service.CrashLog.report(ctx) } }
    fun clearCrashReport() = viewModelScope.launch { withContext(Dispatchers.IO) { am.myfinance.app.service.CrashLog.clear(ctx) }; loadCrashReport(); say(tr("Crash log cleared")) }
    fun shareReport() = viewModelScope.launch { runCatching { am.myfinance.app.service.CrashLog.share(ctx, tr("Send diagnostic report")) }.onFailure { say(it.message ?: "error") } }
    fun copyCrashReport() {
        val text = crashReport.value ?: return
        ctx.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("MyFinance crash log", text))
        say(tr("Copied — paste it into the chat"))
    }

    fun retryFailed() = act { say(tr("Re-parsed: %1\$s became transactions", ingestion.reprocessFailed())) }
    fun reconnect() { PaymentNotificationListener.requestReconnect(ctx); say(tr("Reconnect requested")) }
    fun enableAndCheck(pkg: String, label: String) = act {
        val messaging = MessagingSources.isMessagingApp(pkg)
        ref.saveSource(db.sources().get(pkg)?.copy(enabled = true) ?: NotificationSourceEntity(pkg, label, true, messaging, "", System.currentTimeMillis(), null))
        kotlinx.coroutines.delay(500)
        PaymentNotificationListener.instance?.let { shade.value = it.inspectShade() }
    }

    fun dismiss(id: Long) = act(tr("Hidden — content erased from the phone")) { quality.dismissFailed(id) }
    fun dismissAll() = act(tr("All failures hidden")) { quality.dismissAllFailed() }

    fun saveTemplate(t: ParserTemplateEntity) = act(tr("Parser saved")) { ref.saveTemplate(t) }
    fun deleteTemplate(id: Long) = act(tr("Parser deleted")) { ref.deleteTemplate(id) }
    fun toggle(pkg: String, label: String, on: Boolean, messaging: Boolean) = act {
        val existing = db.sources().get(pkg)
        ref.saveSource(existing?.copy(enabled = on) ?: NotificationSourceEntity(pkg, label, on, messaging || MessagingSources.isMessagingApp(pkg), "", System.currentTimeMillis(), null))
    }
    fun senders(pkg: String, senders: String) = act(tr("Senders saved")) { db.sources().get(pkg)?.let { ref.saveSource(it.copy(allowedSenders = senders)) } }

    fun loadInstalled() = viewModelScope.launch {
        installed.value = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }.filter { it.first != ctx.packageName }.sortedBy { it.second.lowercase() }
        }
        val p = settings.current()
        stats.value = tr("Ignored non-financial: %1\$s · Sensitive dropped: %2\$s", settings.get(SettingsRepository.K.IGNORED_COUNT) ?: 0, settings.get(SettingsRepository.K.SENSITIVE_COUNT) ?: 0) +
            (settings.get(SettingsRepository.K.LISTENER_LAST_CONNECTED)?.toLongOrNull()?.let { tr(" · Listener connected %1\$s", p.regional.formatDateTime(it)) } ?: "") +
            (settings.get(SettingsRepository.K.LISTENER_LAST_EVENT)?.toLongOrNull()?.let { tr(" · Last event %1\$s", p.regional.formatDateTime(it)) } ?: "")
    }
}

@Composable
fun ParserDiagnosticsScreen(nav: NavHostController, vm: ParserViewModel = hiltViewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    LaunchedEffect(Unit) { vm.loadInstalled() }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Parser diagnostics"), { nav.popBackStack() }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            androidx.compose.material3.ScrollableTabRow(tab, edgePadding = 8.dp) {
                listOf(tr("Check"), tr("Log"), tr("Failures"), tr("Test"), tr("Custom parsers")).forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
            }
            when (tab) {
                0 -> ShadeCheck(vm, nav)
                1, 2 -> NotificationLog(vm, tab == 2, nav)
                3 -> TestParser(vm)
                else -> TemplateList(vm)
            }
        }
    }
}

@Composable
private fun ShadeCheck(vm: ParserViewModel, nav: NavHostController) {
    val items by vm.shade.collectAsStateWithLifecycle()
    val status by vm.listenerStatus.collectAsStateWithLifecycle()
    val rs = LocalRegional.current
    LaunchedEffect(Unit) { vm.refreshStatus() }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard {
                Text(status, style = MaterialTheme.typography.titleSmall)
                val err by vm.lastError.collectAsStateWithLifecycle()
                err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = FinanceTheme.colors.danger) }
                Text(tr("Leave your bank notifications in the notification shade and tap the button: you will see exactly what MyFinance does with each one. Payments found are recorded."), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.checkShade() }) { Text(tr("Check notifications in the shade")) }
                    androidx.compose.material3.OutlinedButton(onClick = { vm.retryFailed() }) { Text(tr("Re-parse failures")) }
                    TextButton(onClick = { vm.reconnect() }) { Text(tr("Reconnect")) }
                }
            }
        }
        item {
            val report by vm.crashReport.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { vm.loadCrashReport() }
            SectionCard {
                Text(tr("If the app closes by itself"), style = MaterialTheme.typography.titleSmall)
                Text(tr("Android's record of why MyFinance was closed and the last error. Nothing is sent automatically: tap Send to share the full report (app log, freezes, crashes; no transaction texts) with the developer."), style = MaterialTheme.typography.bodySmall)
                report?.let { androidx.compose.foundation.text.selection.SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), maxLines = 40, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.shareReport() }) { Text(tr("Send diagnostic report")) }
                    androidx.compose.material3.OutlinedButton(onClick = { vm.copyCrashReport() }) { Text(tr("Copy")) }
                    TextButton(onClick = { vm.clearCrashReport() }) { Text(tr("Clear")) }
                }
            }
        }
        val list = items
        if (list != null && list.isEmpty()) item { Text(tr("The notification shade is empty."), style = MaterialTheme.typography.bodyMedium) }
        itemsIndexed(list.orEmpty(), key = { i, it -> "shade-$i-${it.packageName}-${it.postedAt}" }) { _, it ->
            SectionCard {
                Text("${it.label} · ${rs.formatDateTime(it.postedAt)}", style = MaterialTheme.typography.titleSmall)
                Text(it.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!it.monitored) {
                    Text(tr("Not monitored — ignored without reading"), style = MaterialTheme.typography.bodySmall, color = FinanceTheme.colors.warning)
                    TextButton(onClick = { vm.enableAndCheck(it.packageName, it.label) }) { Text(tr("Monitor this app")) }
                } else {
                    it.title?.let { t -> Text(t, style = MaterialTheme.typography.bodySmall) }
                    val (text, ok) = when (val r = it.result) {
                        is am.myfinance.data.ingest.IngestionResult.Recorded -> tr("Recorded: %1\$s", r.summary) to true
                        is am.myfinance.data.ingest.IngestionResult.Duplicate -> tr("Already recorded earlier") to true
                        is am.myfinance.data.ingest.IngestionResult.Failed -> tr("Not understood: %1\$s", r.reason) to false
                        is am.myfinance.data.ingest.IngestionResult.NotFinancial -> tr("Not a payment: %1\$s", r.reason) to true
                        is am.myfinance.data.ingest.IngestionResult.SenderNotAllowed -> tr("Sender is not in the allowed list for this app") to false
                        is am.myfinance.data.ingest.IngestionResult.Sensitive -> tr("Security code — skipped, not stored") to true
                        else -> tr("Not processed") to false
                    }
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (ok) FinanceTheme.colors.income else FinanceTheme.colors.danger)
                    if (it.result is am.myfinance.data.ingest.IngestionResult.Recorded) TextButton(onClick = { nav.navigate("transaction/${(it.result as am.myfinance.data.ingest.IngestionResult.Recorded).transactionId}") }) { Text(tr("Open")) }
                }
            }
        }
    }
}

@Composable
private fun NotificationLog(vm: ParserViewModel, onlyFailed: Boolean, nav: NavHostController) {
    val all by vm.recent.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val list = if (onlyFailed) all.filter { it.parseStatus == ParseStatus.FAILED } else all
    val rs = LocalRegional.current
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text(stats, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (onlyFailed && list.isNotEmpty()) item {
            Text(tr("If a message here is not a payment (newsletter, promo, chat), hide it. If it IS a payment, add a custom parser for it."), style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.OutlinedButton(onClick = { vm.dismissAll() }) { Text(tr("Hide all — none of these are payments")) }
        }
        if (list.isEmpty()) item { EmptyState(Icons.Filled.CheckCircle, if (onlyFailed) tr("No failures") else tr("No notifications yet"), tr("Only financial-looking notifications from monitored apps are stored. OTP codes are never stored.")) }
        items(list, key = { it.id }) { n: RawNotificationEntity ->
            SectionCard(Modifier.clickable(enabled = n.transactionId != null) { nav.navigate("transaction/${n.transactionId}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (n.parseStatus == ParseStatus.FAILED) Icons.Filled.Error else Icons.Filled.CheckCircle, null, tint = if (n.parseStatus == ParseStatus.FAILED) FinanceTheme.colors.danger else FinanceTheme.colors.income)
                    Spacer(Modifier.width(8.dp))
                    Text("${n.parseStatus} · ${n.sourcePackage}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    Text(rs.formatDateTime(n.postedAt), style = MaterialTheme.typography.labelSmall)
                }
                n.title?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                n.text?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                n.parseError?.let { Text(tr("Reason: %1\$s", it), style = MaterialTheme.typography.bodySmall, color = FinanceTheme.colors.danger) }
                if (n.parsedAmount != null) Text(tr("→ %1\$s %2\$s %3\$s · %4\$s · •%5\$s · tx #%6\$s", n.parsedKind, n.parsedAmount, n.parsedCurrency, n.parsedMerchant ?: tr("no merchant"), n.parsedCard ?: "?", n.transactionId ?: "–"), style = MaterialTheme.typography.labelSmall)
                n.decisionLog?.let { Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (n.parseStatus == ParseStatus.FAILED) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.Button(onClick = { vm.dismiss(n.id) }) { Text(tr("Not a payment — hide")) }
                    TextButton(onClick = { nav.navigate("sources") }) { Text(tr("Filter senders")) }
                }
            }
        }
    }
}

@Composable
private fun TestParser(vm: ParserViewModel) {
    var pkg by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("Paste a notification to see how MyFinance reads it. Nothing is saved."), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(pkg, { pkg = it }, Modifier.fillMaxWidth(), label = { Text(tr("App package (optional)")) }, singleLine = true)
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(tr("Title")) }, singleLine = true)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(tr("Text")) }, minLines = 3)
        Button(onClick = { result = vm.test(pkg, title, text) }) { Text(tr("Parse")) }
        if (result.isNotEmpty()) SectionCard { Text(result, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) }
    }
}

@Composable
private fun TemplateList(vm: ParserViewModel) {
    val list by vm.templates.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ParserTemplateEntity?>(null) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(tr("If your bank's format isn't recognized, add a regular expression with named groups: amount (required), currency, merchant, card. It runs before the built-in parsers for that app."), style = MaterialTheme.typography.bodySmall)
            Button(onClick = { editing = ParserTemplateEntity(0, "", "", "", ParsedKind.PURCHASE, "AMD", true) }, Modifier.padding(top = 8.dp)) { Text(tr("Add custom parser")) }
        }
        items(list, key = { it.id }) { t ->
            SectionCard(Modifier.clickable { editing = t }) {
                Text(t.name, style = MaterialTheme.typography.titleSmall); Text("${t.packageName} · ${t.kind} · ${if (t.active) "active" else "off"}", style = MaterialTheme.typography.bodySmall)
                Text(t.pattern, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
    editing?.let { t ->
        var name by remember { mutableStateOf(t.name) }; var pkg by remember { mutableStateOf(t.packageName) }; var pattern by remember { mutableStateOf(t.pattern) }
        var kind by remember { mutableStateOf(t.kind) }; var cur by remember { mutableStateOf(t.defaultCurrency ?: "") }; var active by remember { mutableStateOf(t.active) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(tr("Custom parser")) },
            text = {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true)
                    OutlinedTextField(pkg, { pkg = it }, label = { Text(tr("App package")) }, singleLine = true)
                    OutlinedTextField(pattern, { pattern = it }, label = { Text(tr("Pattern")) }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    Text(tr("Example: Purchase (?<amount>[\\d,.]+) (?<currency>[A-Z]{3}) at (?<merchant>[^,]+), card \\*(?<card>\\d{4})"), style = MaterialTheme.typography.labelSmall)
                    OutlinedTextField(cur, { cur = it.uppercase().take(3) }, label = { Text(tr("Default currency")) }, singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { ParsedKind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(tr(k.name.lowercase())) }) } }
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(active, { active = it }); Text(tr("  Active")) }
                    if (t.id != 0L) TextButton(onClick = { vm.deleteTemplate(t.id); editing = null }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = { vm.saveTemplate(t.copy(name = name, packageName = pkg.trim(), pattern = pattern, kind = kind, defaultCurrency = cur.ifBlank { null }, active = active)); editing = null }) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(tr("Cancel")) } },
        )
    }
}

private val bankHints = listOf("bank", "банк", "բանկ", "wallet", "pay", "card", "idram", "telcell", "ameria", "acba", "ardshin", "ineco", "evoca", "converse", "unibank", "ararat", "vtb", "fast", "byblos", "armswiss", "mellat", "artsakh", "hsbc", "messag")

@Composable
fun MonitoredAppsScreen(nav: NavHostController, vm: ParserViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(PaymentNotificationListener.isEnabled(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = PaymentNotificationListener.isEnabled(ctx) }
    LaunchedEffect(Unit) { vm.loadInstalled() }
    val installed by vm.installed.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var sendersFor by remember { mutableStateOf<NotificationSourceEntity?>(null) }
    val snack = remember { SnackbarHostState() }
    CollectMessages(vm, snack)
    val byPkg = sources.associateBy { it.packageName }
    val shown = installed.filter { (p, l) -> query.isBlank() || l.contains(query, true) || p.contains(query, true) }
        .sortedWith(compareByDescending<Pair<String, String>> { byPkg[it.first]?.enabled == true }.thenByDescending { (p, l) -> bankHints.any { h -> l.contains(h, true) || p.contains(h, true) } }.thenBy { it.second.lowercase() })

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Monitored apps"), { nav.popBackStack() }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                SectionCard(Modifier.padding(16.dp), title = if (enabled) tr("Notification access: ON") else tr("Notification access: OFF")) {
                    Text(
                        tr("MyFinance needs Android's notification access to read payment notifications. Android grants this access for ALL notifications; ") +
                            tr("MyFinance ignores every app you don't enable below without reading its content, never stores OTP/security codes, and sends nothing off the device (unless you enable cloud AI)."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (!enabled) Button(onClick = {
                        runCatching { ctx.startActivity(PaymentNotificationListener.settingsIntent(ctx)) }.onFailure { ctx.startActivity(PaymentNotificationListener.fallbackSettingsIntent()) }
                    }, Modifier.padding(top = 8.dp)) { Text(tr("Open notification access settings")) }
                    if (!enabled) Text(tr("On Samsung: if the switch is greyed out, open App info → ⋮ → Allow restricted settings, then try again (required for apps installed from an APK)."), style = MaterialTheme.typography.labelSmall, color = FinanceTheme.colors.warning)
                }
            }
            item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text(tr("Search apps")) }, singleLine = true) }
            item { Text(tr("Enable your banking apps, Google/Samsung Wallet and payment apps. For SMS apps, add the bank sender names (e.g. the SMS sender shown as the conversation title)."), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
            if (installed.isEmpty()) item { EmptyState(Icons.Filled.Apps, tr("Loading apps…"), "") }
            items(shown, key = { it.first }) { (pkg, label) ->
                val src = byPkg[pkg]
                val messaging = MessagingSources.isMessagingApp(pkg)
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                        Text(pkg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (messaging && src?.enabled == true) Text(if (src.allowedSenders.isBlank()) tr("⚠ No bank senders set — nothing will be read") else tr("Senders: %1\$s", src.allowedSenders), style = MaterialTheme.typography.labelSmall, color = if (src.allowedSenders.isBlank()) FinanceTheme.colors.warning else MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { sendersFor = src })
                        src?.lastSeenAt?.let { Text(tr("Last payment notification: %1\$s", LocalRegional.current.formatDateTime(it)), style = MaterialTheme.typography.labelSmall) }
                    }
                    Switch(src?.enabled == true, { on -> vm.toggle(pkg, label, on, messaging); if (on && messaging) sendersFor = src ?: NotificationSourceEntity(pkg, label, true, true, "", 0, null) })
                }
            }
        }
    }
    sendersFor?.let { s ->
        var text by remember { mutableStateOf(s.allowedSenders) }
        AlertDialog(
            onDismissRequest = { sendersFor = null }, title = { Text(tr("Bank SMS senders")) },
            text = { Column { Text(tr("Only messages whose sender contains one of these names are read. Separate with commas."), style = MaterialTheme.typography.bodySmall); OutlinedTextField(text, { text = it }, placeholder = { Text(tr("e.g. AMERIABANK, ACBA, 1234")) }) } },
            confirmButton = { TextButton(onClick = { vm.senders(s.packageName, text); sendersFor = null }) { Text(tr("Save")) } },
        )
    }
}
