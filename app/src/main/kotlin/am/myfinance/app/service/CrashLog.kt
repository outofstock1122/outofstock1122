package am.myfinance.app.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only crash diagnostics. Nothing leaves the phone: the last uncaught exception is written to a private file
 * and Android's own record of why the process ended (crash, ANR, killed by the system…) is read on demand, so the
 * user can copy it from Parser diagnostics when the app "closes by itself".
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    private const val PREFS = "crash_log"
    private const val K_EVENTS = "events"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                File(app.filesDir, FILE).writeText("${stamp(System.currentTimeMillis())} · ${version(app)} · thread ${thread.name}\n${sw.toString().take(12_000)}")
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Records an app event (e.g. a listener reconnect) so it can be correlated with an exit reason. Synchronous on purpose. */
    fun event(ctx: Context, text: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lines = (p.getString(K_EVENTS, "").orEmpty().lines().filter { it.isNotBlank() } + "${stamp(System.currentTimeMillis())} $text").takeLast(10)
        p.edit().putString(K_EVENTS, lines.joinToString("\n")).commit()
    }

    fun report(ctx: Context): String {
        val sb = StringBuilder("MyFinance ${version(ctx)} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}\n")
        if (Build.VERSION.SDK_INT >= 30) {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val exits = runCatching { am.getHistoricalProcessExitReasons(ctx.packageName, 0, 8) }.getOrDefault(emptyList())
            sb.append("\nProcess exits:\n")
            if (exits.isEmpty()) sb.append("—\n")
            exits.forEach { x ->
                sb.append("${stamp(x.timestamp)} ${reasonName(x.reason)} status=${x.status} importance=${x.importance}")
                x.description?.let { sb.append(" · ").append(it.take(300)) }
                sb.append('\n')
            }
        }
        val events = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_EVENTS, null)
        if (!events.isNullOrBlank()) sb.append("\nEvents:\n").append(events).append('\n')
        val crash = File(ctx.filesDir, FILE)
        sb.append("\nLast crash:\n").append(if (crash.exists()) crash.readText() else "—")
        return sb.toString()
    }

    fun clear(ctx: Context) {
        File(ctx.filesDir, FILE).delete()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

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

    private fun stamp(t: Long) = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US).format(Date(t))
    private fun version(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
}
