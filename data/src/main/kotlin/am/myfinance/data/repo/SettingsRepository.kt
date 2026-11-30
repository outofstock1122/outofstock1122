package am.myfinance.data.repo

import am.myfinance.ai.AiSettings
import am.myfinance.ai.AuditFrequency
import am.myfinance.ai.UsageState
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.time.RegionalSettings
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.AppSettingEntity
import am.myfinance.domain.accounting.AccountingPolicy
import am.myfinance.domain.reconciliation.ReconciliationConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

enum class BackupFrequency { OFF, DAILY, WEEKLY, MONTHLY }
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** All user preferences, materialized from the key/value `app_settings` table. */
data class AppPreferences(
    val regional: RegionalSettings = RegionalSettings(),
    val accounting: AccountingPolicy = AccountingPolicy(),
    val reconciliation: ReconciliationConfig = ReconciliationConfig(),
    val autoAssignThreshold: Int = 60,
    val defaultGroupKey: String = "personal",
    val biometricLock: Boolean = false,
    val lockTimeoutSeconds: Int = 60,
    val backupFrequency: BackupFrequency = BackupFrequency.WEEKLY,
    val backupEncrypted: Boolean = true,
    val backupKeep: Int = 10,
    val onboardingDone: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val reviewNotifications: Boolean = true,
    val budgetNotifications: Boolean = true,
    val diagnosticsRetentionDays: Int = 90,
    val ai: AiSettings = AiSettings(),
)

@Singleton
class SettingsRepository @Inject constructor(private val db: AppDatabase) {
    private val dao get() = db.settings()

    val preferences: Flow<AppPreferences> = dao.observeAll().map { rows -> build(rows.associate { it.key to it.value }) }

    suspend fun current(): AppPreferences = build(dao.all().associate { it.key to it.value })

    suspend fun put(key: String, value: Any?) {
        if (value == null) dao.remove(key) else dao.put(AppSettingEntity(key, value.toString()))
    }

    suspend fun get(key: String): String? = dao.get(key)

    suspend fun putAi(s: AiSettings) {
        put(K.AI_ENABLED, s.enabled); put(K.AI_CLOUD, s.cloudEnabled); put(K.AI_ON_DEVICE, s.onDeviceEnabled)
        put(K.AI_CONSENT, s.dataSharingConsent); put(K.AI_PAID, s.paidTierConfirmed); put(K.AI_MANUAL, s.manualRequestsEnabled)
        put(K.AI_FREQ, s.autoAuditFrequency.name); put(K.AI_MODEL, s.model); put(K.AI_PROXY, s.proxyBaseUrl)
        put(K.AI_BUDGET, s.monthlyBudgetMicroUsd); put(K.AI_DAILY, s.dailyRequestLimit)
        put(K.AI_PRICE_IN, s.inputPricePerMillionMicroUsd); put(K.AI_PRICE_OUT, s.outputPricePerMillionMicroUsd)
        put(K.AI_DISABLED_BUDGET, s.disabledByBudget)
    }

    suspend fun usage(): UsageState? = dao.get(K.AI_USAGE)?.split('|')?.takeIf { it.size == 6 }?.let {
        UsageState(it[0], it[1].toInt(), it[2], it[3].toLong(), it[4].toLong(), it[5].toLong())
    }

    suspend fun saveUsage(u: UsageState) = put(K.AI_USAGE, listOf(u.monthKey, u.requestsToday, u.dayKey, u.inputTokens, u.outputTokens, u.costMicroUsd).joinToString("|"))

    private fun build(m: Map<String, String>): AppPreferences {
        fun b(k: String, d: Boolean) = m[k]?.toBooleanStrictOrNull() ?: d
        fun i(k: String, d: Int) = m[k]?.toIntOrNull() ?: d
        fun l(k: String, d: Long) = m[k]?.toLongOrNull() ?: d
        val def = AppPreferences()
        val rc = def.reconciliation
        return AppPreferences(
            regional = RegionalSettings(
                primaryCurrency = CurrencyCode.ofOrNull(m[K.CURRENCY]) ?: CurrencyCode.AMD,
                zoneId = m[K.ZONE]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("Asia/Yerevan"),
                datePattern = m[K.DATE_PATTERN] ?: "dd.MM.yyyy",
                firstDayOfWeek = m[K.FIRST_DOW]?.let { runCatching { DayOfWeek.valueOf(it) }.getOrNull() } ?: DayOfWeek.MONDAY,
            ),
            accounting = AccountingPolicy(b(K.COUNT_PENDING, true), b(K.COUNT_CASH, true)),
            reconciliation = rc.copy(
                sameTimeWindowMs = l(K.DEDUP_SAME_MIN, rc.sameTimeWindowMs / 60_000) * 60_000,
                shortDelayWindowMs = l(K.DEDUP_SHORT_MIN, rc.shortDelayWindowMs / 60_000) * 60_000,
                maxDelayMs = l(K.DEDUP_MAX_MIN, rc.maxDelayMs / 60_000) * 60_000,
                autoMergeThreshold = i(K.DEDUP_AUTO, rc.autoMergeThreshold),
                reviewThreshold = i(K.DEDUP_REVIEW, rc.reviewThreshold),
            ),
            autoAssignThreshold = i(K.CAT_THRESHOLD, 60),
            defaultGroupKey = m[K.DEFAULT_GROUP] ?: "personal",
            biometricLock = b(K.BIOMETRIC, false),
            lockTimeoutSeconds = i(K.LOCK_TIMEOUT, 60),
            backupFrequency = m[K.BACKUP_FREQ]?.let { runCatching { BackupFrequency.valueOf(it) }.getOrNull() } ?: BackupFrequency.WEEKLY,
            backupEncrypted = b(K.BACKUP_ENC, true),
            backupKeep = i(K.BACKUP_KEEP, 10),
            onboardingDone = b(K.ONBOARDING, false),
            themeMode = m[K.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            dynamicColor = b(K.DYNAMIC_COLOR, false),
            reviewNotifications = b(K.NOTIFY_REVIEW, true),
            budgetNotifications = b(K.NOTIFY_BUDGET, true),
            diagnosticsRetentionDays = i(K.DIAG_RETENTION, 90),
            ai = AiSettings(
                enabled = b(K.AI_ENABLED, false), cloudEnabled = b(K.AI_CLOUD, false), onDeviceEnabled = b(K.AI_ON_DEVICE, false),
                dataSharingConsent = b(K.AI_CONSENT, false), paidTierConfirmed = b(K.AI_PAID, false),
                manualRequestsEnabled = b(K.AI_MANUAL, true),
                autoAuditFrequency = m[K.AI_FREQ]?.let { runCatching { AuditFrequency.valueOf(it) }.getOrNull() } ?: AuditFrequency.MANUAL_ONLY,
                model = m[K.AI_MODEL] ?: "gemini-2.5-flash", proxyBaseUrl = m[K.AI_PROXY] ?: "",
                monthlyBudgetMicroUsd = l(K.AI_BUDGET, 2_000_000), dailyRequestLimit = i(K.AI_DAILY, 50),
                inputPricePerMillionMicroUsd = l(K.AI_PRICE_IN, 300_000), outputPricePerMillionMicroUsd = l(K.AI_PRICE_OUT, 2_500_000),
                disabledByBudget = b(K.AI_DISABLED_BUDGET, false),
            ),
        )
    }

    suspend fun regional(): RegionalSettings = preferences.first().regional

    object K {
        const val CURRENCY = "regional.currency"; const val ZONE = "regional.zone"; const val DATE_PATTERN = "regional.datePattern"
        const val FIRST_DOW = "regional.firstDayOfWeek"
        const val COUNT_PENDING = "accounting.countPending"; const val COUNT_CASH = "accounting.countCash"
        const val DEDUP_SAME_MIN = "dedup.sameMinutes"; const val DEDUP_SHORT_MIN = "dedup.shortMinutes"; const val DEDUP_MAX_MIN = "dedup.maxDelayMinutes"
        const val DEDUP_AUTO = "dedup.autoMerge"; const val DEDUP_REVIEW = "dedup.review"
        const val CAT_THRESHOLD = "categorization.threshold"; const val DEFAULT_GROUP = "groups.default"
        const val BIOMETRIC = "security.biometric"; const val LOCK_TIMEOUT = "security.lockTimeout"
        const val BACKUP_FREQ = "backup.frequency"; const val BACKUP_ENC = "backup.encrypted"; const val BACKUP_KEEP = "backup.keep"
        const val BACKUP_LAST = "backup.lastAt"; const val BACKUP_URI = "backup.treeUri"
        const val ONBOARDING = "app.onboardingDone"; const val THEME = "ui.theme"; const val DYNAMIC_COLOR = "ui.dynamicColor"
        const val NOTIFY_REVIEW = "notify.review"; const val NOTIFY_BUDGET = "notify.budget"; const val DIAG_RETENTION = "diag.retentionDays"
        const val TRACKING_START = "stats.trackingStartDay"
        const val SEEDED = "db.seeded"; const val LISTENER_LAST_CONNECTED = "listener.lastConnected"; const val LISTENER_LAST_EVENT = "listener.lastEvent"
        const val IGNORED_COUNT = "diag.ignoredCount"; const val SENSITIVE_COUNT = "diag.sensitiveCount"
        const val AI_ENABLED = "ai.enabled"; const val AI_CLOUD = "ai.cloud"; const val AI_ON_DEVICE = "ai.onDevice"; const val AI_CONSENT = "ai.consent"
        const val AI_PAID = "ai.paidTier"; const val AI_MANUAL = "ai.manual"; const val AI_FREQ = "ai.frequency"; const val AI_MODEL = "ai.model"
        const val AI_PROXY = "ai.proxy"; const val AI_BUDGET = "ai.budgetMicroUsd"; const val AI_DAILY = "ai.dailyLimit"
        const val AI_PRICE_IN = "ai.priceIn"; const val AI_PRICE_OUT = "ai.priceOut"; const val AI_DISABLED_BUDGET = "ai.disabledByBudget"
        const val AI_USAGE = "ai.usage"; const val AI_LAST_AUDIT = "ai.lastAuditAt"
    }
}
