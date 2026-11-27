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

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).setMinimumLoggingLevel(android.util.Log.WARN).build()

    override fun onCreate() {
        super.onCreate()
        am.myfinance.app.service.CrashLog.install(this)
        notifier.createChannels()
        appScope.launch {
            seeder.seedIfNeeded()
            scheduler.scheduleAll()
            runCatching { ingestion.reprocessFailed() }
            // Give the system a few seconds to bind the listener; if it still isn't bound, ask for a rebind.
            // No component toggle here: doing that automatically on every start could restart the app on One UI.
            kotlinx.coroutines.delay(5_000)
            if (am.myfinance.app.service.PaymentNotificationListener.isBroken(this@MyFinanceApp)) {
                am.myfinance.app.service.PaymentNotificationListener.requestReconnect(this@MyFinanceApp, toggleComponent = false)
            }
        }
    }
}
