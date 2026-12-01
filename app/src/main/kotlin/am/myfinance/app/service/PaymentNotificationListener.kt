package am.myfinance.app.service

import am.myfinance.data.db.AppDatabase
import am.myfinance.data.ingest.IngestionService
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.notifications.parser.NotificationInput
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/**
 * Receives notifications posted by OTHER apps. Only packages the user enabled in "Monitored apps" are read;
 * everything else is dropped immediately without inspecting its content.
 *
 * Lifecycle notes (Android / One UI):
 *  - The system binds this service while notification access is granted, and re-binds it after reboot,
 *    app update or process death — no BOOT_COMPLETED receiver is needed.
 *  - On (re)connect we re-scan currently active notifications; processing is idempotent, so nothing is
 *    double-counted, and payments that arrived while we were not bound but are still in the shade are caught up.
 *  - Work is done on a background dispatcher, serialized by a mutex (ordering matters for deduplication).
 */
@AndroidEntryPoint
class PaymentNotificationListener : NotificationListenerService() {
    @Inject lateinit var ingestion: IngestionService
    @Inject lateinit var db: AppDatabase
    @Inject lateinit var settings: SettingsRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.e(TAG, "Ingestion failed", e); CrashLog.log("listener error ${e.javaClass.simpleName}: ${e.message?.take(200)}") })
    private val mutex = Mutex()
    @Volatile private var monitored: Set<String> = emptySet()
    @Volatile private var connected = false

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            db.sources().observeAll().collectLatest { list ->
                val now = list.filter { it.enabled }.map { it.packageName }.toSet()
                val added = now - monitored
                monitored = now
                // An app was just enabled: payments already sitting in the shade are recorded right away.
                if (connected && added.isNotEmpty()) {
                    runCatching { activeNotifications }.getOrNull().orEmpty().filter { it.packageName in added }.forEach { handle(it) }
                }
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        instance = this
        CrashLog.log("listener connected")
        scope.launch {
            settings.put(SettingsRepository.K.LISTENER_LAST_CONNECTED, System.currentTimeMillis())
            monitored = db.sources().enabledPackages().toSet()
            val active = runCatching { activeNotifications }.getOrNull().orEmpty()
            active.filter { it.packageName in monitored }.forEach { handle(it) }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
        if (instance === this) instance = null
        CrashLog.log("listener disconnected")
        // Ask the system to bind us again (e.g. after the process was trimmed).
        runCatching { requestRebind(ComponentName(this, PaymentNotificationListener::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        if (sbn.packageName !in monitored) {
            // Content is never read; only the app identity is checked to suggest enabling banking apps.
            scope.launch { noteUnmonitored(sbn.packageName) }
            return
        }
        scope.launch {
            try { handle(sbn) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                CrashLog.log("handle error ${sbn.packageName} ${e.javaClass.simpleName}: ${e.message?.take(200)}")
                settings.put(KEY_LAST_ERROR, "${System.currentTimeMillis()}|${sbn.packageName}|${e.javaClass.simpleName}: ${e.message?.take(200)}")
            }
        }
    }

    private val bankHints = listOf("bank", "банк", "բանկ", "ameria", "acba", "ardshin", "ineco", "evoca", "idbank", "converse", "unibank",
        "ararat", "vtb", "fastbank", "byblos", "armswiss", "artsakh", "mellat", "idram", "telcell", "easypay", "wallet", "pay")

    private suspend fun noteUnmonitored(pkg: String) {
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        if (bankHints.none { pkg.contains(it, true) || label.contains(it, true) }) return
        if (db.sources().get(pkg)?.enabled == false && db.sources().get(pkg) != null) return // user explicitly turned it off
        val current = settings.get(KEY_UNMONITORED_BANKS).orEmpty().split('\n').filter { it.isNotBlank() }
        if (current.any { it.startsWith("$pkg|") }) return
        settings.put(KEY_UNMONITORED_BANKS, (current + "$pkg|$label").takeLast(10).joinToString("\n"))
    }

    /**
     * An SMS / e-mail app delivered a message from a sender that isn't allowed. Only the sender name is checked
     * (the message itself is not read); if it looks like a bank, the dashboard offers to allow it.
     */
    private suspend fun noteBlockedSender(pkg: String, sender: String?) {
        val name = sender?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 } ?: return
        if (bankHints.none { name.contains(it, true) }) return
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        val current = settings.get(KEY_BLOCKED_SENDERS).orEmpty().split('\n').filter { it.isNotBlank() }
        if (current.any { it.startsWith("$pkg|") && it.substringAfterLast('|').equals(name, true) }) return
        settings.put(KEY_BLOCKED_SENDERS, (current + "$pkg|$label|$name").takeLast(10).joinToString("\n"))
        CrashLog.log("blocked bank-like sender in $pkg")
    }

    private fun toInput(sbn: StatusBarNotification): NotificationInput? {
        val extras = sbn.notification?.extras ?: return null
        return NotificationInput(
            packageName = sbn.packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            postedAt = sbn.postTime,
        )
    }

    /** User-initiated check of what is currently in the notification shade (content of unmonitored apps is not read). */
    suspend fun inspectShade(): List<ShadeItem> {
        val pm = packageManager
        val enabled = db.sources().enabledPackages().toSet()
        monitored = enabled
        val list = runCatching { activeNotifications }.getOrNull().orEmpty()
            .filter { it.packageName != packageName && (it.notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY == 0 }
        return list.map { sbn ->
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
            if (sbn.packageName !in enabled) ShadeItem(sbn.packageName, label, sbn.postTime, false, null, null)
            else {
                val input = toInput(sbn)
                val r = if (input == null) null else mutex.withLock { ingestion.process(input, sbn.key) }
                ShadeItem(sbn.packageName, label, sbn.postTime, true, input?.title, r)
            }
        }
    }

    private suspend fun handle(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return // group summaries duplicate their children
        val extras = n.extras ?: return
        val input = NotificationInput(
            packageName = sbn.packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            postedAt = sbn.postTime,
        )
        if (input.title.isNullOrBlank() && input.body.isBlank()) return
        mutex.withLock {
            settings.put(SettingsRepository.K.LISTENER_LAST_EVENT, System.currentTimeMillis())
            val r = ingestion.process(input, sbn.key)
            if (r == am.myfinance.data.ingest.IngestionResult.SenderNotAllowed) noteBlockedSender(sbn.packageName, input.title)
            // Result type only — never the notification text.
            CrashLog.log("notification ${sbn.packageName} → " + when (r) {
                is am.myfinance.data.ingest.IngestionResult.Recorded -> "recorded #${r.transactionId}"
                is am.myfinance.data.ingest.IngestionResult.Failed -> "failed raw#${r.rawId}"
                is am.myfinance.data.ingest.IngestionResult.NotFinancial -> "not financial"
                am.myfinance.data.ingest.IngestionResult.Duplicate -> "duplicate"
                am.myfinance.data.ingest.IngestionResult.Sensitive -> "sensitive"
                am.myfinance.data.ingest.IngestionResult.SenderNotAllowed -> "sender not allowed"
                am.myfinance.data.ingest.IngestionResult.NotMonitored -> "not monitored"
            })
        }
    }

    override fun onDestroy() {
        CrashLog.log("listener destroyed")
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }

    data class ShadeItem(val packageName: String, val label: String, val postedAt: Long, val monitored: Boolean, val title: String?, val result: am.myfinance.data.ingest.IngestionResult?)

    companion object {
        @Volatile var instance: PaymentNotificationListener? = null
        const val KEY_UNMONITORED_BANKS = "listener.unmonitoredBanks"
        const val KEY_LAST_ERROR = "listener.lastError"
        const val KEY_BLOCKED_SENDERS = "listener.blockedBankSenders"

        /**
         * Forces the system to bind the listener again. After an APK update Samsung/Android sometimes keeps access
         * "on" but never re-binds; toggling the component state is the standard workaround.
         */
        fun requestReconnect(ctx: Context, toggleComponent: Boolean = true) {
            val cn = ComponentName(ctx, PaymentNotificationListener::class.java)
            CrashLog.event(ctx, if (toggleComponent) "listener reconnect (toggle)" else "listener rebind")
            if (toggleComponent) {
                // Only on an explicit user tap: toggling the component state can make some One UI builds restart the app.
                val pm = ctx.packageManager
                runCatching {
                    pm.setComponentEnabledSetting(cn, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP)
                    pm.setComponentEnabledSetting(cn, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP)
                }
            }
            runCatching { NotificationListenerService.requestRebind(cn) }
        }

        /** Access granted but the service isn't bound → payments are silently missed. */
        fun isBroken(ctx: Context) = isEnabled(ctx) && instance == null

        private const val TAG = "MyFinanceListener"

        fun isEnabled(ctx: Context): Boolean = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

        fun settingsIntent(ctx: Context) = android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
            putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(ctx, PaymentNotificationListener::class.java).flattenToString())
        }

        fun fallbackSettingsIntent() = android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
}
