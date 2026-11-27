package am.myfinance.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        TransactionEntity::class, RawNotificationEntity::class, NotificationSourceEntity::class, CategoryEntity::class,
        SubcategoryEntity::class, MerchantEntity::class, PaymentCardEntity::class, ExpenseGroupEntity::class,
        BudgetEntity::class, RecurringPaymentEntity::class, CategorizationRuleEntity::class, AppSettingEntity::class,
        TransactionAuditLogEntity::class, CurrencyRateEntity::class, LinkedTransferEntity::class, ParserTemplateEntity::class,
        AiFindingEntity::class, AiAuditRunEntity::class, AiAuditStateEntity::class, AiCacheEntity::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactions(): TransactionDao
    abstract fun notifications(): RawNotificationDao
    abstract fun sources(): NotificationSourceDao
    abstract fun categories(): CategoryDao
    abstract fun merchants(): MerchantDao
    abstract fun cards(): CardDao
    abstract fun groups(): GroupDao
    abstract fun budgets(): BudgetDao
    abstract fun recurring(): RecurringDao
    abstract fun rules(): RuleDao
    abstract fun settings(): SettingsDao
    abstract fun auditLog(): AuditLogDao
    abstract fun rates(): RateDao
    abstract fun transfers(): TransferDao
    abstract fun parserTemplates(): ParserTemplateDao
    abstract fun ai(): AiDao
    abstract fun changes(): ChangeDao

    companion object {
        const val VERSION = 1
        const val NAME = "myfinance.db"

        /**
         * Explicit migrations only. Destructive fallback is deliberately NOT enabled: a missing migration
         * must fail loudly rather than wipe years of financial history. Add `Migration(n, n+1)` here for each
         * schema change and cover it in MigrationTest using the exported schemas in data/schemas.
         */
        val MIGRATIONS: Array<Migration> = arrayOf()
    }
}
