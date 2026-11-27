package am.myfinance.app.di

import am.myfinance.ai.AiGateway
import am.myfinance.ai.FinanceTools
import am.myfinance.ai.GeminiCloudClient
import am.myfinance.ai.LlmClient
import am.myfinance.app.service.AppIngestionEvents
import am.myfinance.app.service.OnDeviceGeminiClient
import am.myfinance.data.ai.FinanceToolsImpl
import am.myfinance.data.ai.RoomAiStore
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.ingest.IngestionEvents
import am.myfinance.data.repo.Clock
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.SystemClock
import am.myfinance.security.SecretStore
import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun database(@ApplicationContext ctx: Context): AppDatabase =
        Room.databaseBuilder(ctx, AppDatabase::class.java, AppDatabase.NAME)
            .addMigrations(*AppDatabase.MIGRATIONS)
            // WAL: readers never block the notification writer; each write is atomic and crash-safe.
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()

    @Provides @Singleton
    fun cloudClient(settings: SettingsRepository, secrets: SecretStore): GeminiCloudClient = GeminiCloudClient(
        settings = { runBlocking { settings.current().ai } },
        apiKeyProvider = { secrets.get(SecretStore.GEMINI_API_KEY) },
    )

    @Provides @Singleton
    fun gateway(store: RoomAiStore, cloud: GeminiCloudClient, onDevice: OnDeviceGeminiClient): AiGateway {
        return AiGateway(store, am.myfinance.app.service.LoggingLlmClient(cloud), am.myfinance.app.service.LoggingLlmClient(onDevice), zone = ZoneId.of("Asia/Yerevan"))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun clock(c: SystemClock): Clock
    @Binds abstract fun events(e: AppIngestionEvents): IngestionEvents
    @Binds abstract fun tools(t: FinanceToolsImpl): FinanceTools
}
