package am.myfinance.app.service

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Local-only diagnostics ("log collector"). Nothing is sent anywhere automatically:
 * - an app log (screens, lifecycle, listener state, per-notification result type — never notification text or amounts),
 * - the last uncaught exception,
 * - Android's own record of why the process ended (crash, ANR with its trace, killed by the system…),
 * - this app's own logcat lines.
 * The user builds a report and shares it with the system share sheet (e.g. into the chat with the developer).
 */
object CrashLog {
    private const val CRASH_FILE = "last_crash.txt"
    private const val LOG_FILE = "app.log"
    private const val LOG_MAX = 256 * 1024L
    private const val PREFS = "crash_log"
    private const val K_ACK = "ack"
    private const val K_START = "start"
    @Volatile private var app: Context? = null
    private val lock = Any()

    fun install(application: Application) {
        app = application
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                File(application.filesDir, CRASH_FILE).writeText("${stamp(System.currentTimeMillis())} · ${version(application)} · thread ${thread.name}\n${sw.toString().take(16_000)}")
                log("CRASH ${e.javaClass.name}: ${e.message?.take(200)}")
            }
            previous?.uncaughtException(thread, e)
        }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) = log("${a.javaClass.simpleName} created${if (b != null) " (restored)" else ""}")
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) = log("${a.javaClass.simpleName} resumed")
            override fun onActivityPaused(a: Activity) = log("${a.javaClass.simpleName} paused")
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) = log("${a.javaClass.simpleName} destroyed${if (a.isChangingConfigurations) " (config change)" else ""}")
        })
        application.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(K_START, System.currentTimeMillis()).apply()
        log("process start ${version(application)} pid=${android.os.Process.myPid()}")
    }

    /** Appends one line to the app log. Never pass notification text, amounts or merchant names here. */
    fun log(msg: String) {
        val ctx = app ?: return
        runCatching {
            synchronized(lock) {
                val f = File(ctx.filesDir, LOG_FILE)
                if (f.length() > LOG_MAX) { File(ctx.filesDir, "$LOG_FILE.1").delete(); f.renameTo(File(ctx.filesDir, "$LOG_FILE.1")) }
                f.appendText("${stamp(System.currentTimeMillis())} [${Thread.currentThread().name}] $msg\n")
            }
        }
    }

    /** Kept for older call sites. */
    fun event(@Suppress("UNUSED_PARAMETER") ctx: Context, text: String) = log(text)

    private fun exits(ctx: Context, max: Int = 10): List<ApplicationExitInfo> =
        if (Build.VERSION.SDK_INT < 30) emptyList()
        else runCatching { ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(ctx.packageName, 0, max) }.getOrDefault(emptyList())

    private fun isProblem(x: ApplicationExitInfo) = x.reason in setOf(
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
    )

    /** True when the app crashed / froze since the user last sent or dismissed a report. */
    fun hasUnseenProblem(ctx: Context): Boolean {
        val ack = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(K_ACK, 0)
        val crash = File(ctx.filesDir, CRASH_FILE)
        return (crash.exists() && crash.lastModified() > ack) || exits(ctx).any { isProblem(it) && it.timestamp > ack }
    }

    fun acknowledge(ctx: Context) { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(K_ACK, System.currentTimeMillis()).apply() }

    /** Short summary shown on the diagnostics screen. */
    fun report(ctx: Context): String = buildString {
        append(header(ctx))
        append("\nProcess exits:\n").append(exitsText(ctx, withTraces = false))
        val crash = File(ctx.filesDir, CRASH_FILE)
        append("\nLast crash:\n").append(if (crash.exists()) crash.readText().take(3000) else "—")
    }

    /** Full report written to a file for sharing. */
    fun buildReportFile(ctx: Context): File {
        val text = buildString {
            append("=== MyFinance diagnostic report ===\n").append(header(ctx))
            append("\n=== Process exits (Android) ===\n").append(exitsText(ctx, withTraces = true))
            val crash = File(ctx.filesDir, CRASH_FILE)
            append("\n=== Last uncaught exception ===\n").append(if (crash.exists()) crash.readText() else "—").append('\n')
            append("\n=== App log ===\n")
            synchronized(lock) {
                listOf(File(ctx.filesDir, "$LOG_FILE.1"), File(ctx.filesDir, LOG_FILE)).filter { it.exists() }.forEach { append(it.readText()) }
            }
            append("\n=== logcat (this app only) ===\n").append(logcat())
        }
        val dir = File(ctx.cacheDir, "reports").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val name = "MyFinance-report-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt"
        return File(dir, name).apply { writeText(text) }
    }

    /** Builds the report and opens the system share sheet. */
    suspend fun share(ctx: Context, chooserTitle: String) {
        val file = withContext(Dispatchers.IO) { buildReportFile(ctx) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        acknowledge(ctx)
        log("report shared")
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            File(ctx.filesDir, CRASH_FILE).delete(); File(ctx.filesDir, LOG_FILE).delete(); File(ctx.filesDir, "$LOG_FILE.1").delete()
        }
        acknowledge(ctx)
        log("log cleared")
    }

    private fun header(ctx: Context): String {
        val pm = ctx.packageManager
        val info = runCatching { pm.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val code = if (Build.VERSION.SDK_INT >= 28) info?.longVersionCode else null
        val power = ctx.getSystemService(PowerManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return buildString {
            append("Generated: ${stamp(System.currentTimeMillis())} (${java.util.TimeZone.getDefault().id})\n")
            append("App: ${info?.versionName} ($code)  installed ${info?.lastUpdateTime?.let { stamp(it) }}\n")
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.DISPLAY}\n")
            append("Locale: ${Locale.getDefault()} · RAM avail ${mem.availMem / 1_048_576} MB of ${mem.totalMem / 1_048_576} MB, low=${mem.lowMemory}\n")
            append("Notification access: ${PaymentNotificationListener.isEnabled(ctx)} · listener connected: ${PaymentNotificationListener.instance != null}\n")
            append("Battery optimization ignored: ${runCatching { power.isIgnoringBatteryOptimizations(ctx.packageName) }.getOrNull()}\n")
        }
    }

    private fun exitsText(ctx: Context, withTraces: Boolean): String {
        if (Build.VERSION.SDK_INT < 30) return "(Android < 11: not available)\n"
        val list = exits(ctx)
        if (list.isEmpty()) return "—\n"
        var traces = 0
        return buildString {
            list.forEach { x ->
                append("${stamp(x.timestamp)} ${reasonName(x.reason)} status=${x.status} importance=${x.importance} pss=${x.pss / 1024}MB")
                x.description?.let { append(" · ").append(it.take(300)) }
                append('\n')
                if (withTraces && traces < 2 && isProblem(x) && Build.VERSION.SDK_INT >= 31) {
                    val trace = runCatching { x.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                    if (!trace.isNullOrBlank()) { traces++; append("--- trace ---\n").append(trace.take(60_000)).append("\n--- end trace ---\n") }
                }
            }
        }
    }

    private fun logcat(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", "4000").redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') } } }.apply { start() }
        if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroy()
        reader.join(2000)
        out.toString().takeLast(400_000).ifBlank { "—" }
    }.getOrElse { "logcat unavailable: ${it.message}" }

    private fun reasonName(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        else -> "REASON_$r"
    }

    private fun stamp(t: Long) = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.US).format(Date(t))
    private fun version(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
}
