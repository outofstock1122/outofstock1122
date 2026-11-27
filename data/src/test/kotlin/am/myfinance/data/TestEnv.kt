package am.myfinance.data

import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.NotificationSourceEntity
import am.myfinance.data.db.PaymentCardEntity
import am.myfinance.data.ingest.IngestionEvents
import am.myfinance.data.ingest.IngestionResult
import am.myfinance.data.ingest.IngestionService
import am.myfinance.data.repo.BudgetRepository
import am.myfinance.data.repo.Clock
import am.myfinance.data.repo.DatabaseSeeder
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.StatsRepository
import am.myfinance.data.repo.TransactionService
import am.myfinance.data.repo.TransactionWriter
import am.myfinance.notifications.parser.NotificationInput
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.ZoneId
import java.time.ZonedDateTime

class RecordingEvents : IngestionEvents {
    val reviews = mutableListOf<String>()
    override fun needsReview(transactionId: Long?, title: String, message: String) { reviews += title }
}

class TestClock(var t: Long = 0) : Clock { override fun now() = t }

/** Wires the data layer by hand (no Hilt) over an in-memory or file database. */
class TestEnv(val db: AppDatabase) {
    val clock = TestClock(at(12, 0))
    val events = RecordingEvents()
    val settings = SettingsRepository(db)
    val writer = TransactionWriter(db, settings, clock)
    val ingestion = IngestionService(db, settings, writer, clock, events)
    val service = TransactionService(db, writer, ingestion, settings, clock)
    val budgets = BudgetRepository(db, settings)
    val stats = StatsRepository(db, settings)

    suspend fun setup() {
        DatabaseSeeder(db, settings, clock).seedIfNeeded()
        db.sources().upsert(NotificationSourceEntity(BANK, "Example Bank", true, false, "", 0, null))
        db.sources().upsert(NotificationSourceEntity(SMS, "Messages", true, true, "EXAMPLEBANK", 0, null))
    }

    suspend fun addCard(suffix: String, name: String = "Card $suffix") =
        db.cards().insert(PaymentCardEntity(0, name, "Example", suffix, "AMD", "DEBIT", "", true))

    private var key = 0
    suspend fun notify(pkg: String, title: String?, text: String, postedAt: Long, notifKey: String = "k${key++}"): IngestionResult {
        clock.t = postedAt
        return ingestion.process(NotificationInput(pkg, title, text, postedAt = postedAt, zoneId = ZONE), notifKey)
    }

    companion object {
        const val WALLET = "com.google.android.apps.walletnfcrel"
        const val BANK = "am.examplebank.mobile"
        const val SMS = "com.samsung.android.messaging"
        val ZONE: ZoneId = ZoneId.of("Asia/Yerevan")
        fun at(h: Int, m: Int, day: Int = 15, month: Int = 11) = ZonedDateTime.of(2026, month, day, h, m, 0, 0, ZONE).toInstant().toEpochMilli()

        fun inMemory(): TestEnv {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            return TestEnv(Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build())
        }
    }
}
