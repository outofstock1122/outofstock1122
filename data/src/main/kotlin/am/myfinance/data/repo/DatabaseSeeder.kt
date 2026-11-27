package am.myfinance.data.repo

import am.myfinance.categorization.DefaultCategories
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.db.ExpenseGroupEntity
import am.myfinance.data.db.NotificationSourceEntity
import androidx.room.withTransaction
import javax.inject.Inject
import javax.inject.Singleton

/** Inserts reference data (categories, groups, Google Wallet source) once. Never inserts transactions. */
@Singleton
class DatabaseSeeder @Inject constructor(private val db: AppDatabase, private val settings: SettingsRepository, private val clock: Clock) {
    suspend fun seedIfNeeded() {
        if (settings.get(SettingsRepository.K.SEEDED) == "true") return
        db.withTransaction {
            val groupIds = DefaultCategories.GROUPS.associate { g ->
                g.key to (db.groups().bySystemKey(g.key)?.id ?: db.groups().insert(ExpenseGroupEntity(0, g.name, g.key, g.color, false)))
            }
            DefaultCategories.ALL.forEachIndexed { i, c ->
                if (db.categories().bySystemKey(c.key) == null) {
                    db.categories().insert(CategoryEntity(0, c.name, c.key, c.icon, c.color, c.essential, true, false, i, c.defaultGroupKey?.let { groupIds[it] }))
                }
            }
            if (db.sources().get(GOOGLE_WALLET) == null) {
                db.sources().upsert(NotificationSourceEntity(GOOGLE_WALLET, "Google Wallet", true, false, "", clock.now(), null))
            }
            settings.put(SettingsRepository.K.SEEDED, true)
        }
    }

    companion object { const val GOOGLE_WALLET = "com.google.android.apps.walletnfcrel" }
}
