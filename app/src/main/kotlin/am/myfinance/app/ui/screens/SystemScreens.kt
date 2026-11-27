package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.ai.AuditFrequency
import am.myfinance.app.BuildConfig
import am.myfinance.app.R
import am.myfinance.app.service.PaymentNotificationListener
import am.myfinance.app.ui.common.BackTopBar
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.app.ui.common.groupLabel
import am.myfinance.app.work.WorkScheduler
import am.myfinance.backup.BackupException
import am.myfinance.backup.BackupManager
import am.myfinance.backup.BackupSummary
import am.myfinance.core.money.CurrencyCode
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.repo.AppPreferences
import am.myfinance.data.repo.BackupFrequency
import am.myfinance.data.repo.DatabaseSeeder
import am.myfinance.data.repo.ReferenceRepository
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.SettingsRepository.K
import am.myfinance.data.repo.ThemeMode
import am.myfinance.data.repo.TransactionService
import am.myfinance.security.SecretStore
import am.myfinance.ui.components.ConfirmDialog
import am.myfinance.ui.components.SectionCard
import am.myfinance.ui.theme.FinanceTheme
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import java.io.File
import java.time.ZoneId
import javax.inject.Inject

@HiltViewModel
class SystemViewModel @Inject constructor(
    val settings: SettingsRepository, private val backup: BackupManager, private val secrets: SecretStore, private val scheduler: WorkScheduler,
    private val service: TransactionService, private val db: AppDatabase, private val seeder: DatabaseSeeder, ref: ReferenceRepository,
    @ApplicationContext private val ctx: android.content.Context,
) : BaseViewModel() {
    val prefs = settings.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val groups = ref.groups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val lastBackup = settings.preferences.map { settings.get(K.BACKUP_LAST)?.toLongOrNull() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun hasBackupPassword() = secrets.has(SecretStore.BACKUP_PASSWORD)

    fun put(key: String, value: Any?, recompute: Boolean = false, reschedule: Boolean = false) = act {
        settings.put(key, value)
        if (recompute) { service.recomputeAll(tr("Setting %1\$s changed", key)); say(tr("Totals recalculated")) }
        if (reschedule) scheduler.scheduleAll()
    }

    fun setBackupPassword(p: String) = act(tr("Backup password saved (encrypted with Android Keystore)")) {
        if (p.length < 8) throw am.myfinance.data.repo.ValidationException(tr("Use at least 8 characters"))
        secrets.put(SecretStore.BACKUP_PASSWORD, p)
    }

    fun exportTo(uri: Uri, password: String?) = act(tr("Backup saved. Keep the password safe — it cannot be recovered.")) {
        withContext(Dispatchers.IO) {
            ctx.contentResolver.openOutputStream(uri)?.use { backup.write(it, password?.ifBlank { null }?.toCharArray(), BuildConfig.VERSION_NAME) } ?: throw IllegalStateException(tr("Cannot open file"))
        }
        settings.put(K.BACKUP_LAST, System.currentTimeMillis())
    }

    suspend fun inspect(uri: Uri, password: String?): Result<BackupSummary> = runCatching {
        withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { backup.read(it, password?.ifBlank { null }?.toCharArray()) } }
    }

    fun isEncrypted(uri: Uri): Boolean = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { backup.readHeader(it).encrypted } }.getOrDefault(false)

    fun restore(summary: BackupSummary) = act(tr("Restore complete: %1\$s transactions", summary.payload.transactions.size)) {
        // Safety copy of current data first — an accidental restore can be undone.
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "backups").apply { mkdirs() }
        backup.writeFile(File(dir, "pre-restore-${System.currentTimeMillis()}.mfbak"), secrets.get(SecretStore.BACKUP_PASSWORD)?.toCharArray(), BuildConfig.VERSION_NAME)
        backup.restoreReplacingAll(summary.payload)
        scheduler.scheduleAll()
    }

    fun setFolder(uri: Uri) = act(tr("Automatic backups will also be copied to this folder")) {
        ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        settings.put(K.BACKUP_URI, uri.toString())
    }

    fun backupNow() { scheduler.backupNow(); say(tr("Backup started")) }

    fun deleteAll(onDone: () -> Unit) = act(tr("All data deleted")) {
        withContext(Dispatchers.IO) { db.clearAllTables() }
        secrets.put(SecretStore.GEMINI_API_KEY, null); secrets.put(SecretStore.BACKUP_PASSWORD, null)
        seeder.seedIfNeeded()
        onDone()
    }
}

@Composable
private fun Toggle(title: String, checked: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge); sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        Switch(checked, onChange)
    }
}

@Composable
fun BackupScreen(nav: NavHostController, vm: SystemViewModel = hiltViewModel()) {
    val p by vm.prefs.collectAsStateWithLifecycle()
    val rs = LocalRegional.current
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    var exportPassword by remember { mutableStateOf("") }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    var restorePassword by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf<BackupSummary?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pw by remember { mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let { u -> vm.exportTo(u, exportPassword) } }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { pendingRestore = u; restorePassword = ""; error = null; if (!vm.isEncrypted(u)) scope.launchInspect(vm, u, null) { s, e -> summary = s; error = e } }
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setFolder) }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Backup & restore"), { nav.popBackStack() }) }) { padding ->
        val prefs = p ?: return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(title = tr("Manual backup")) {
                Text(tr("Creates one file with ALL data: transactions, original notifications, categories, merchants, rules, budgets, cards, groups, history and preferences."), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(exportPassword, { exportPassword = it }, Modifier.fillMaxWidth(), label = { Text(tr("Password (recommended, min 8 chars)")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Text(tr("Encrypted with AES-256-GCM (PBKDF2 key). Without the password the backup cannot be opened — not even by MyFinance."), style = MaterialTheme.typography.labelSmall)
                Button(onClick = { exportLauncher.launch("MyFinance-${java.time.LocalDate.now()}.mfbak") }, Modifier.padding(top = 8.dp)) { Text(tr("Save backup file…")) }
            }
            SectionCard(title = tr("Restore / move to a new phone")) {
                Text(tr("1. On the old phone: Save backup file… (to Google Drive, USB or Samsung Smart Switch-transferred storage).\n2. On the new phone: install MyFinance, then Restore. Existing data is replaced only after you confirm, and a safety copy is saved first."), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("*/*")) }, Modifier.padding(top = 8.dp)) { Text(tr("Restore from file…")) }
            }
            SectionCard(title = tr("Automatic backups")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { BackupFrequency.entries.forEach { f -> FilterChip(prefs.backupFrequency == f, { vm.put(K.BACKUP_FREQ, f.name, reschedule = true) }, { Text(tr(f.name.lowercase())) }) } }
                Toggle(tr("Encrypt automatic backups"), prefs.backupEncrypted, if (vm.hasBackupPassword()) tr("Password is set") else tr("Set a password below")) { vm.put(K.BACKUP_ENC, it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(pw, { pw = it }, Modifier.weight(1f), label = { Text(tr("Automatic backup password")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    TextButton(onClick = { vm.setBackupPassword(pw); pw = "" }) { Text(tr("Set")) }
                }
                OutlinedButton(onClick = { folderLauncher.launch(null) }) { Text(tr("Choose a folder (e.g. Google Drive or SD card)…")) }
                Text(tr("Backups are kept in the app folder and, if chosen, copied to your folder. Newest %1\$s are kept.", prefs.backupKeep), style = MaterialTheme.typography.labelSmall)
                val last by vm.lastBackup.collectAsStateWithLifecycle()
                Text(tr("Last backup: ") + (last?.let { rs.formatDateTime(it) } ?: "never"), style = MaterialTheme.typography.bodySmall)
                Button(onClick = { vm.backupNow() }) { Text(tr("Back up now")) }
            }
        }
    }

    pendingRestore?.let { uri ->
        if (summary == null) {
            AlertDialog(onDismissRequest = { pendingRestore = null }, title = { Text(tr("Open backup")) }, text = {
                Column {
                    Text(tr("This backup is encrypted. Enter its password."))
                    OutlinedTextField(restorePassword, { restorePassword = it }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }, confirmButton = { TextButton(onClick = { scope.launchInspect(vm, uri, restorePassword) { s, e -> summary = s; error = e } }) { Text(tr("Open")) } },
                dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text(tr("Cancel")) } })
        } else {
            val s = summary!!
            ConfirmDialog(
                tr("Replace all data?"),
                tr("Backup from %1\$s (app %2\$s) with %3\$s transactions, %4\$s rules, %5\$s budgets.\n\n", rs.formatDateTime(s.header.createdAt), s.header.appVersion, s.payload.transactions.size, s.payload.rules.size, s.payload.budgets.size) +
                    tr("ALL current data on this phone will be replaced. A safety backup of the current data is saved first."),
                tr("Replace & restore"), { vm.restore(s); summary = null; pendingRestore = null }, { summary = null; pendingRestore = null }, destructive = true,
            )
        }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchInspect(vm: SystemViewModel, uri: Uri, password: String?, done: (BackupSummary?, String?) -> Unit) {
    launch {
        vm.inspect(uri, password).fold({ done(it, null) }, { done(null, (it as? BackupException)?.message ?: it.message ?: tr("Cannot read backup")) })
    }
}

@Composable
fun SecurityScreen(nav: NavHostController, vm: SystemViewModel = hiltViewModel()) {
    val p by vm.prefs.collectAsStateWithLifecycle()
    var step by remember { mutableIntStateOf(0) }
    var typed by remember { mutableStateOf("") }
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Security & privacy"), { nav.popBackStack() }) }) { padding ->
        val prefs = p ?: return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(title = tr("App lock")) {
                Toggle(tr("Require fingerprint / face / PIN"), prefs.biometricLock, tr("Uses Android BiometricPrompt")) { vm.put(K.BIOMETRIC, it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(0, 60, 300, 900).forEach { s -> FilterChip(prefs.lockTimeoutSeconds == s, { vm.put(K.LOCK_TIMEOUT, s) }, { Text(if (s == 0) tr("Immediately") else tr("%1\$s min", s / 60)) }) } }
            }
            SectionCard(title = tr("Where your data lives")) {
                Text(
                    tr("• All financial data is stored only in this app's private database on the phone. No account, no cloud, no analytics.\n") +
                        tr("• Android cloud backup and device-to-device transfer of MyFinance data are disabled; use MyFinance's own (optionally encrypted) backups.\n") +
                        tr("• Notification access lets MyFinance see notifications from all apps. It reads only apps you enabled, ignores others immediately, and drops OTP/password messages before storing anything.\n") +
                        tr("• Only the last 4 digits of cards are stored. Never full card numbers, CVV, PINs or passwords.\n") +
                        tr("• The internet permission is used only if you enable cloud AI (off by default). Secrets (API key, backup password) are encrypted with the Android Keystore.\n") +
                        tr("• Notifications posted by MyFinance hide amounts on the lock screen."),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            SectionCard(title = tr("Your data")) {
                OutlinedButton(onClick = { nav.navigate("backup") }) { Text(tr("Export / back up everything")) }
                Button(onClick = { step = 1 }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(tr("Delete all data")) }
            }
        }
    }
    if (step == 1) ConfirmDialog(tr("Delete everything?"), tr("All transactions, notifications, rules, budgets and settings will be permanently erased from this phone. Make a backup first if you may need them."), tr("Continue"), { step = 2 }, { step = 0 }, destructive = true)
    if (step == 2) AlertDialog(onDismissRequest = { step = 0 }, title = { Text(tr("Type DELETE to confirm")) }, text = { OutlinedTextField(typed, { typed = it }, singleLine = true) },
        confirmButton = { TextButton(enabled = typed == "DELETE", onClick = { vm.deleteAll { nav.navigate("dashboard") { popUpTo(0) } }; step = 0 }) { Text(tr("Delete permanently"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { step = 0 }) { Text(tr("Cancel")) } })
}

@Composable
fun PreferencesScreen(nav: NavHostController, vm: SystemViewModel = hiltViewModel()) {
    val p by vm.prefs.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }; CollectMessages(vm, snack)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = { BackTopBar(tr("Preferences"), { nav.popBackStack() }) }) { padding ->
        val prefs: AppPreferences = p ?: return@Scaffold
        var cur by remember { mutableStateOf(prefs.regional.primaryCurrency.code) }
        var zone by remember { mutableStateOf(prefs.regional.zoneId.id) }
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(title = stringResource(R.string.language)) {
                val ctx = LocalContext.current
                var current by remember { mutableStateOf(AppLanguage.current(ctx)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("" to tr("System"), "en" to tr("English"), "ru" to "Русский", "hy" to "Հայերեն").forEach { (tag, name) ->
                        FilterChip(current == tag, { AppLanguage.set(ctx, tag); current = tag }, { Text(name) })
                    }
                }
                Text(tr("Also available in Android Settings → Apps → MyFinance → Language."), style = MaterialTheme.typography.labelSmall)
            }
            SectionCard(title = tr("Regional")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(cur, { cur = it.uppercase().take(3) }, Modifier.weight(1f), label = { Text(tr("Primary currency")) }, singleLine = true)
                    TextButton(onClick = { if (CurrencyCode.ofOrNull(cur) != null) vm.put(K.CURRENCY, cur, recompute = true) else vm.say(tr("Invalid currency")) }) { Text(tr("Apply")) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(zone, { zone = it }, Modifier.weight(1f), label = { Text(tr("Time zone")) }, singleLine = true)
                    TextButton(onClick = { if (runCatching { ZoneId.of(zone) }.isSuccess) vm.put(K.ZONE, zone) else vm.say(tr("Unknown time zone")) }) { Text(tr("Apply")) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(tr("dd.MM.yyyy"), tr("dd/MM/yyyy"), tr("yyyy-MM-dd"), tr("MM/dd/yyyy")).forEach { f -> FilterChip(prefs.regional.datePattern == f, { vm.put(K.DATE_PATTERN, f) }, { Text(f) }) } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("MONDAY", "SUNDAY", "SATURDAY").forEach { d -> FilterChip(prefs.regional.firstDayOfWeek.name == d, { vm.put(K.FIRST_DOW, d) }, { Text(tr("Week starts %1\$s", d.lowercase())) }) } }
            }
            SectionCard(title = tr("Appearance")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { ThemeMode.entries.forEach { m -> FilterChip(prefs.themeMode == m, { vm.put(K.THEME, m.name) }, { Text(tr(m.name.lowercase())) }) } }
                if (Build.VERSION.SDK_INT >= 31) Toggle(tr("Dynamic colors (Material You)"), prefs.dynamicColor) { vm.put(K.DYNAMIC_COLOR, it) }
            }
            SectionCard(title = tr("Accounting rules")) {
                Toggle(tr("Count pending payments as spent"), prefs.accounting.countPending, tr("Money on hold is unavailable; turn off to count only confirmed payments")) { vm.put(K.COUNT_PENDING, it, recompute = true) }
                Toggle(tr("Count cash withdrawals as expenses"), prefs.accounting.countCashWithdrawals, tr("Cash spending isn't otherwise tracked")) { vm.put(K.COUNT_CASH, it, recompute = true) }
                Text(tr("Always: declined/cancelled/reversed and excluded payments are not counted; refunds reduce expenses; internal transfers and card repayments are neutral; possible duplicates wait for review."), style = MaterialTheme.typography.labelSmall)
            }
            SectionCard(title = tr("Duplicate detection")) {
                Text(tr("Same-time window: %1\$s min · max delay: %2\$s h · auto-merge ≥ %3\$s · review ≥ %4\$s", prefs.reconciliation.sameTimeWindowMs / 60000, prefs.reconciliation.maxDelayMs / 3600000, prefs.reconciliation.autoMergeThreshold, prefs.reconciliation.reviewThreshold), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(2L, 5L, 10L).forEach { m -> FilterChip(prefs.reconciliation.sameTimeWindowMs / 60000 == m, { vm.put(K.DEDUP_SAME_MIN, m) }, { Text(tr("%1\$s min", m)) }) } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(120L, 360L, 720L, 1440L).forEach { m -> FilterChip(prefs.reconciliation.maxDelayMs / 60000 == m, { vm.put(K.DEDUP_MAX_MIN, m) }, { Text(tr("max %1\$s h", m / 60)) }) } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(70, 80, 90).forEach { t -> FilterChip(prefs.reconciliation.autoMergeThreshold == t, { vm.put(K.DEDUP_AUTO, t) }, { Text(tr("auto-merge ≥%1\$s", t)) }) } }
            }
            SectionCard(title = tr("Categorization")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(50, 60, 70, 80).forEach { t -> FilterChip(prefs.autoAssignThreshold == t, { vm.put(K.CAT_THRESHOLD, t) }, { Text(tr("auto ≥%1\$s%%", t)) }) } }
                Text(tr("Default expense group for new transactions"), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { groups.filter { it.systemKey != null }.forEach { g -> FilterChip(prefs.defaultGroupKey == g.systemKey, { vm.put(K.DEFAULT_GROUP, g.systemKey) }, { Text(groupLabel(g)) }) } }
            }
            SectionCard(title = tr("Notifications & diagnostics")) {
                Toggle(tr("Notify when review is needed"), prefs.reviewNotifications) { vm.put(K.NOTIFY_REVIEW, it) }
                Toggle(tr("Budget alerts"), prefs.budgetNotifications) { vm.put(K.NOTIFY_BUDGET, it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(30, 90, 365).forEach { d -> FilterChip(prefs.diagnosticsRetentionDays == d, { vm.put(K.DIAG_RETENTION, d) }, { Text(tr("Keep failed parses %1\$s d", d)) }) } }
            }
        }
    }
}

@Composable
fun BatteryGuideScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    var ignoring by remember { mutableStateOf(false) }
    var listener by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        ignoring = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
        listener = PaymentNotificationListener.isEnabled(ctx)
    }
    Scaffold(topBar = { BackTopBar(tr("Background reliability"), { nav.popBackStack() }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(title = tr("Status")) {
                Text((if (listener) "✔" else "✖") + tr(" Notification access"), color = if (listener) FinanceTheme.colors.income else FinanceTheme.colors.danger)
                Text((if (ignoring) "✔" else "•") + tr(" Battery: ") + if (ignoring) "unrestricted" else tr("optimized (may delay detection)"), color = if (ignoring) FinanceTheme.colors.income else FinanceTheme.colors.warning)
            }
            SectionCard(title = tr("How it works")) {
                Text(tr("Android delivers notifications to MyFinance's listener while notification access is on, and re-connects it after a restart, app update or when the system stops the app. ") +
                    tr("Notifications that are still in the notification shade are re-scanned when the listener reconnects. However, Android and One UI can still delay or stop background apps; ") +
                    tr("no app can guarantee 100% background execution. Payments missed while the listener was disconnected (and already dismissed from the shade) cannot be recovered — add them manually."), style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = tr("Samsung One UI steps")) {
                Text(
                    tr("1. Settings → Apps → MyFinance → Battery → select “Unrestricted”.\n") +
                        tr("2. Settings → Battery → Background usage limits → make sure MyFinance is NOT in “Sleeping apps” or “Deep sleeping apps”; add it to “Never sleeping apps”.\n") +
                        tr("3. Turn off “Put unused apps to sleep” or keep MyFinance in Never sleeping apps.\n") +
                        tr("4. Settings → Apps → MyFinance → Notifications: allow (for review and budget alerts).\n") +
                        tr("5. If notification access is greyed out after installing from an APK: Settings → Apps → MyFinance → ⋮ → “Allow restricted settings”.\n") +
                        tr("6. Don't swipe-away clear banking notifications before MyFinance processes them (usually instant)."),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }) { Text(tr("Open MyFinance app settings")) }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }) { Text(tr("Battery optimization list")) }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(PaymentNotificationListener.settingsIntent(ctx)) }.onFailure { ctx.startActivity(PaymentNotificationListener.fallbackSettingsIntent()) } }) { Text(tr("Notification access")) }
            }
        }
    }
}

@Composable
fun AboutScreen(nav: NavHostController) {
    Scaffold(topBar = { BackTopBar(tr("About & user guide"), { nav.popBackStack() }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(title = tr("MyFinance %1\$s", BuildConfig.VERSION_NAME)) { Text(tr("Offline-first personal finance. Your data stays on this phone."), style = MaterialTheme.typography.bodySmall) }
            listOf(
                tr("Getting started") to tr("Enable notification access and pick your banking apps and Google Wallet in Settings → Monitored apps. For bank SMS, enable your Messages app and enter the bank sender names. Add your cards (last 4 digits) to improve matching."),
                tr("Duplicates") to tr("When the same purchase is reported by Wallet and your bank, MyFinance merges them into one transaction and keeps both notifications (see Transaction → Notification sources). Uncertain cases go to Duplicate review and are not counted until you decide."),
                tr("Categories") to tr("Known merchants are categorized automatically. When you correct a category, choose whether it applies to this transaction only, past ones, future ones (creates a rule) or all. Nothing historical changes without your confirmation."),
                tr("Refunds, cancellations, transfers") to tr("Refunds are recorded separately and reduce expenses; the original purchase is kept and marked partially/fully refunded. Cancellations mark the original as cancelled. Transfers between your own cards are neutral."),
                tr("Foreign currency") to tr("Amounts are kept in their original currency. Conversion to your primary currency happens only with exchange rates you enter."),
                tr("If a notification isn't recognized") to tr("Open Parser diagnostics → Failures. Use Test to paste the text, and Custom parsers to add a pattern for your bank."),
                tr("Backups") to tr("Use Backup to save an encrypted file and to move to a new phone. Enable automatic backups to a folder you choose."),
            ).forEach { (t, b) -> SectionCard(title = t) { Text(b, style = MaterialTheme.typography.bodySmall) } }
        }
    }
}

@Composable
fun OnboardingScreen(onDone: () -> Unit, nav: NavHostController, vm: SystemViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    var listener by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { listener = PaymentNotificationListener.isEnabled(ctx) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { page = 3 }
    Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        Icon(Icons.Filled.AccountBalanceWallet, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.height(72.dp))
        when (page) {
            0 -> {
                Text(stringResource(R.string.onboarding_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(stringResource(R.string.onboarding_body), textAlign = TextAlign.Center)
                Button(onClick = { page = 1 }) { Text(stringResource(R.string.get_started)) }
            }
            1 -> {
                Text(tr("Notification access"), style = MaterialTheme.typography.headlineSmall)
                Text(tr("Android will warn that MyFinance can read all notifications. MyFinance only processes the apps you choose, never stores codes or passwords, and never uploads your data."), textAlign = TextAlign.Center)
                if (!listener) Button(onClick = { runCatching { ctx.startActivity(PaymentNotificationListener.settingsIntent(ctx)) }.onFailure { ctx.startActivity(PaymentNotificationListener.fallbackSettingsIntent()) } }) { Text(tr("Grant notification access")) }
                else Text(tr("✔ Access granted"), color = FinanceTheme.colors.income)
                Text(tr("Samsung: if the switch is greyed out, open App info → ⋮ → Allow restricted settings."), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                TextButton(onClick = { page = 2 }) { Text(if (listener) tr("Next") else tr("Skip for now")) }
            }
            2 -> {
                Text(tr("Alerts"), style = MaterialTheme.typography.headlineSmall)
                Text(tr("Allow MyFinance notifications for duplicate reviews and budget alerts."), textAlign = TextAlign.Center)
                Button(onClick = { if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else page = 3 }) { Text(tr("Allow notifications")) }
                TextButton(onClick = { page = 3 }) { Text(tr("Skip")) }
            }
            else -> {
                Text(tr("Choose your apps"), style = MaterialTheme.typography.headlineSmall)
                Text(tr("Next, enable your banking apps and wallets. Then set battery usage to Unrestricted so detection isn't delayed."), textAlign = TextAlign.Center)
                Button(onClick = { vm.put(K.ONBOARDING, true); onDone(); nav.navigate("sources") }) { Text(tr("Choose monitored apps")) }
                TextButton(onClick = { vm.put(K.ONBOARDING, true); onDone() }) { Text(tr("Finish")) }
            }
        }
    }
}

/** Per-app language. Android 13+: system LocaleManager (persists, also shown in system settings); older: AppCompat. */
object AppLanguage {
    fun current(ctx: android.content.Context): String =
        if (Build.VERSION.SDK_INT >= 33) ctx.getSystemService(android.app.LocaleManager::class.java).applicationLocales.toLanguageTags().substringBefore(',').substringBefore('-')
        else AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',').substringBefore('-')

    fun set(ctx: android.content.Context, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.getSystemService(android.app.LocaleManager::class.java).applicationLocales = android.os.LocaleList.forLanguageTags(tag)
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        }
    }
}
