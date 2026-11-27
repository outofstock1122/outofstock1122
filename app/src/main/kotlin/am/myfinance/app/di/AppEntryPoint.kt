package am.myfinance.app.di

import am.myfinance.data.db.AppDatabase
import am.myfinance.data.ingest.IngestionService
import am.myfinance.data.repo.DatabaseSeeder
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.TransactionService
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Access to singletons from non-Hilt contexts (used by instrumentation/Robolectric smoke tests). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppEntryPoint {
    fun ingestion(): IngestionService
    fun settings(): SettingsRepository
    fun seeder(): DatabaseSeeder
    fun database(): AppDatabase
    fun transactions(): TransactionService
}
