package am.myfinance.app.work

import am.myfinance.core.i18n.tr

import am.myfinance.ai.AuditFrequency
import am.myfinance.analytics.BudgetState
import am.myfinance.app.R
import am.myfinance.app.service.Notifier
import am.myfinance.app.service.PaymentNotificationListener
import am.myfinance.backup.BackupManager
import am.myfinance.data.ai.AiRepository
import am.myfinance.data.repo.BackupFrequency
import am.myfinance.data.repo.BudgetRepository
import am.myfinance.data.repo.DataQualityRepository
import am.myfinance.data.repo.RecurringRepository
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.db.AppDatabase
import am.myfinance.security.SecretStore
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkScheduler @Inject constructor(@ApplicationContext private val ctx: Context, private val settings: SettingsRepository) {
    private val wm get() = WorkManager.getInstance(ctx)

    suspend fun scheduleAll() {
        val p = settings.current()
        wm.enqueueUniquePeriodicWork("daily-maintenance", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS).build())
        wm.enqueueUniquePeriodicWork("budget-check", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<BudgetWorker>(6, TimeUnit.HOURS).build())
        when (p.backupFrequency) {
            BackupFrequency.OFF -> wm.cancelUniqueWork("auto-backup")
            else -> {
                val days = when (p.backupFrequency) { BackupFrequency.DAILY -> 1L; BackupFrequency.WEEKLY -> 7L; else -> 30L }
                wm.enqueueUniquePeriodicWork("auto-backup", ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<BackupWorker>(days, TimeUnit.DAYS).setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build()).build())
            }
        }
        when (p.ai.autoAuditFrequency) {
            AuditFrequency.MANUAL_ONLY -> wm.cancelUniqueWork("ai-audit")
            else -> {
                val days = when (p.ai.autoAuditFrequency) { AuditFrequency.DAILY -> 1L; AuditFrequency.WEEKLY -> 7L; else -> 30L }
                wm.enqueueUniquePeriodicWork("ai-audit", ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<AiAuditWorker>(days, TimeUnit.DAYS).setConstraints(Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()).build())
            }
        }
    }

    fun checkBudgetsSoon() {
        wm.enqueueUniqueWork("budget-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<BudgetWorker>().setInitialDelay(20, TimeUnit.SECONDS).build())
    }

    fun backupNow() = wm.enqueueUniqueWork("backup-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackupWorker>().build())
}

/** Budget threshold alerts — one notification per budget, period and state (no repeats). */
@HiltWorker
class BudgetWorker @AssistedInject constructor(
    @Assisted ctx: Context, @Assisted params: WorkerParameters,
    private val budgets: BudgetRepository, private val settings: SettingsRepository, private val db: AppDatabase, private val notifier: Notifier,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val p = settings.current()
        if (!p.budgetNotifications) return Result.success()
        val today = LocalDate.now(p.regional.zoneId)
        for (s in budgets.all(today)) {
            val state = s.progress.state
            if (state == BudgetState.OK) continue
            val key = "${s.range.start}:${state.name}"
            if (s.budget.lastAlert == key) continue
            val text = if (state == BudgetState.EXCEEDED) applicationContext.getString(R.string.budget_exceeded, s.label)
            else applicationContext.getString(R.string.budget_warning, s.label, s.progress.percentUsed)
            notifier.post(Notifier.BUDGET, 10_000 + s.budget.id.toInt(), text, "", "budgets")
            db.budgets().update(s.budget.copy(lastAlert = key))
        }
        return Result.success()
    }
}

/** Automatic backup to the user-selected folder (SAF) or app storage; keeps the newest N. */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted ctx: Context, @Assisted params: WorkerParameters,
    private val backup: BackupManager, private val settings: SettingsRepository, private val secrets: SecretStore, private val notifier: Notifier,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        val p = settings.current()
        val password = if (p.backupEncrypted) secrets.get(SecretStore.BACKUP_PASSWORD)?.toCharArray() else null
        if (p.backupEncrypted && password == null) {
            notifier.post(Notifier.SYSTEM, 9001, tr("Automatic backup skipped"), tr("Set a backup password in Backup settings, or disable encryption."), "backup")
            Result.success()
        } else {
            val name = tr("MyFinance-") + DateTimeFormatter.ofPattern(tr("yyyyMMdd-HHmm")).format(java.time.LocalDateTime.now()) + ".mfbak"
            val local = File(applicationContext.getExternalFilesDir(null) ?: applicationContext.filesDir, "backups").apply { mkdirs() }
            val file = File(local, name)
            backup.writeFile(file, password, am.myfinance.app.BuildConfig.VERSION_NAME)
            settings.get(SettingsRepository.K.BACKUP_URI)?.let { uri ->
                DocumentFile.fromTreeUri(applicationContext, Uri.parse(uri))?.let { dir ->
                    val doc = dir.createFile("application/octet-stream", name) ?: throw IllegalStateException(tr("Cannot write to backup folder"))
                    applicationContext.contentResolver.openOutputStream(doc.uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    dir.listFiles().filter { it.name?.startsWith("MyFinance-") == true }.sortedByDescending { it.name }.drop(p.backupKeep).forEach { it.delete() }
                }
            }
            local.listFiles { f -> f.name.endsWith(".mfbak") }.orEmpty().sortedByDescending { it.name }.drop(p.backupKeep).forEach { it.delete() }
            settings.put(SettingsRepository.K.BACKUP_LAST, System.currentTimeMillis())
            Result.success()
        }
    } catch (e: Exception) {
        notifier.post(Notifier.SYSTEM, 9002, tr("Automatic backup failed"), e.message ?: e.javaClass.simpleName, "backup")
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }
}

/** Optional scheduled AI audit (only runs when AI is enabled and permitted; otherwise local checks only). */
@HiltWorker
class AiAuditWorker @AssistedInject constructor(
    @Assisted ctx: Context, @Assisted params: WorkerParameters, private val ai: AiRepository,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result { ai.runAudit("SCHEDULED"); return Result.success() }
}

/** Daily: recurring detection, diagnostics pruning, AI cache pruning, notification-access health check. */
@HiltWorker
class MaintenanceWorker @AssistedInject constructor(
    @Assisted ctx: Context, @Assisted params: WorkerParameters,
    private val recurring: RecurringRepository, private val quality: DataQualityRepository, private val settings: SettingsRepository,
    private val db: AppDatabase, private val notifier: Notifier,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        recurring.detect()
        quality.pruneDiagnostics(settings.current().diagnosticsRetentionDays)
        db.ai().pruneCache(System.currentTimeMillis() - 30L * 86_400_000)
        if (!PaymentNotificationListener.isEnabled(applicationContext) && settings.current().onboardingDone) {
            notifier.post(Notifier.SYSTEM, 9100, applicationContext.getString(R.string.access_revoked), applicationContext.getString(R.string.access_revoked_body), "sources")
        }
        return Result.success()
    }
}
