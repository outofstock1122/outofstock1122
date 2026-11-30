package am.myfinance.app

import am.myfinance.app.service.Notifier
import am.myfinance.app.work.WorkScheduler
import am.myfinance.data.repo.DatabaseSeeder
import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class MyFinanceApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var seeder: DatabaseSeeder
    @Inject lateinit var scheduler: WorkScheduler
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var ingestion: am.myfinance.data.ingest.IngestionService
    @Inject lateinit var settings: am.myfinance.data.repo.SettingsRepository

    // A failure in background start-up work must never take the whole app down; it is logged for the diagnostic report.
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.e("MyFinanceApp", "Background task failed", e)
        am.myfinance.app.service.CrashLog.log("app task error ${e.javaClass.name}: ${e.message?.take(300)}\n${e.stackTraceToString().take(3000)}")
    })

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).setMinimumLoggingLevel(android.util.Log.WARN).build()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) am.myfinance.app.service.CrashLog.log("trim memory level=$level")
    }

    override fun onCreate() {
        // Installed before Hilt injection (super.onCreate) so even a start-up crash is recorded.
        am.myfinance.app.service.CrashLog.install(this)
        super.onCreate()
        notifier.createChannels()
        appScope.launch {
            runCatching { seeder.seedIfNeeded() }.onFailure { am.myfinance.app.service.CrashLog.log("seed error ${it.javaClass.simpleName}: ${it.message?.take(300)}\n${it.stackTraceToString().take(3000)}") }
            // Remember the install day once: daily averages count days from here, not from the start of the month.
            runCatching {
                if (settings.get(am.myfinance.data.repo.SettingsRepository.K.TRACKING_START) == null) {
                    val installed = packageManager.getPackageInfo(packageName, 0).firstInstallTime
                    val day = java.time.Instant.ofEpochMilli(installed).atZone(settings.current().regional.zoneId).toLocalDate().toEpochDay()
                    settings.put(am.myfinance.data.repo.SettingsRepository.K.TRACKING_START, day)
                }
            }
            runCatching { scheduler.scheduleAll() }.onFailure { am.myfinance.app.service.CrashLog.log("schedule error ${it.javaClass.simpleName}: ${it.message?.take(300)}") }
            runCatching { ingestion.reprocessFailed() }.onFailure { am.myfinance.app.service.CrashLog.log("reprocessFailed error ${it.javaClass.simpleName}: ${it.message?.take(200)}") }
            // Give the system a few seconds to bind the listener; if it still isn't bound, ask for a rebind.
            // No component toggle here: doing that automatically on every start could restart the app on One UI.
            kotlinx.coroutines.delay(5_000)
            if (am.myfinance.app.service.PaymentNotificationListener.isBroken(this@MyFinanceApp)) {
                am.myfinance.app.service.PaymentNotificationListener.requestReconnect(this@MyFinanceApp, toggleComponent = false)
            }
        }
    }
}
