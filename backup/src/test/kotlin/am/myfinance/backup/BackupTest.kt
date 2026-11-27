package am.myfinance.backup

import am.myfinance.categorization.CorrectionScope
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.BudgetEntity
import am.myfinance.data.db.BudgetPeriod
import am.myfinance.data.db.NotificationSourceEntity
import am.myfinance.data.ingest.IngestionEvents
import am.myfinance.data.ingest.IngestionService
import am.myfinance.data.repo.Clock
import am.myfinance.data.repo.DatabaseSeeder
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.TransactionService
import am.myfinance.data.repo.TransactionWriter
import am.myfinance.notifications.parser.NotificationInput
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val clock = object : Clock { override fun now() = 1_794_700_000_000L }
    private fun db() = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()

    private suspend fun populated(): AppDatabase {
        val db = db(); val s = SettingsRepository(db); val w = TransactionWriter(db, s, clock)
        val ing = IngestionService(db, s, w, clock, object : IngestionEvents {})
        DatabaseSeeder(db, s, clock).seedIfNeeded()
        db.sources().upsert(NotificationSourceEntity("bank", "Bank", true, false, "", 0, null))
        ing.process(NotificationInput("bank", null, "Purchase 5,500 AMD, ACME, card *1234", postedAt = clock.now()), "k1")
        val t = db.transactions().all().single()
        TransactionService(db, w, ing, s, clock).applyCategoryChange(t.id, db.categories().bySystemKey("family")!!.id, null, CorrectionScope.FUTURE)
        db.budgets().insert(BudgetEntity(0, "Groceries", db.categories().bySystemKey("groceries")!!.id, null, 100_000_00, "AMD", BudgetPeriod.MONTHLY, null, null, 80, true, null))
        return db
    }

    @Test fun `12 backup and restore preserve records rules and history`() = runTest {
        val src = populated()
        val mgr = BackupManager(src, clock)
        val bytes = ByteArrayOutputStream().also { mgr.write(it, "secret-pass".toCharArray(), "test") }.toByteArray()
        assertThat(String(bytes)).doesNotContain("ACME") // encrypted

        val dst = db()
        val restoreMgr = BackupManager(dst, clock)
        val summary = restoreMgr.read(ByteArrayInputStream(bytes), "secret-pass".toCharArray())
        assertThat(summary.header.transactionCount).isEqualTo(1)
        restoreMgr.restoreReplacingAll(summary.payload)
        assertThat(dst.transactions().all()).isEqualTo(src.transactions().all())
        assertThat(dst.rules().all()).isEqualTo(src.rules().all())
        assertThat(dst.auditLog().all().size).isEqualTo(src.auditLog().all().size)
        assertThat(dst.notifications().all()).isEqualTo(src.notifications().all())
        assertThat(dst.budgets().all()).isEqualTo(src.budgets().all())
        assertThat(dst.categories().all()).isEqualTo(src.categories().all())
    }

    @Test fun `wrong password truncated and foreign files are rejected`() = runTest {
        val mgr = BackupManager(populated(), clock)
        val bytes = ByteArrayOutputStream().also { mgr.write(it, "secret-pass".toCharArray(), "test") }.toByteArray()
        assertThrows(BackupException::class.java) { mgr.read(ByteArrayInputStream(bytes), "bad-password".toCharArray()) }
        assertThrows(BackupException::class.java) { mgr.read(ByteArrayInputStream(bytes.copyOf(bytes.size - 10)), "secret-pass".toCharArray()) }
        assertThrows(BackupException::class.java) { mgr.read(ByteArrayInputStream("hello".toByteArray()), null) }
        val plain = ByteArrayOutputStream().also { mgr.write(it, null, "test") }.toByteArray()
        assertThat(mgr.read(ByteArrayInputStream(plain), null).payload.transactions).hasSize(1)
    }

    @Test fun `failed restore leaves existing data intact`() = runTest {
        val db = populated()
        val before = db.transactions().all()
        val bad = BackupManager(db, clock).snapshot().let { it.copy(transactions = it.transactions + it.transactions) } // duplicate PKs
        assertThrows(Exception::class.java) { kotlinx.coroutines.runBlocking { BackupManager(db, clock).restoreReplacingAll(bad) } }
        assertThat(db.transactions().all()).isEqualTo(before)
    }

    @Test fun `xlsx and csv exports`() = runTest {
        val db = populated()
        val rows = am.myfinance.data.repo.TransactionQueryRepository(db).list(am.myfinance.data.repo.TransactionFilter())
        val rs = am.myfinance.core.time.RegionalSettings()
        val csv = ByteArrayOutputStream().also { ReportExporter.csv(rows, rs, it) }.toString("UTF-8")
        assertThat(csv).contains("ACME"); assertThat(csv).contains("5500.00")
        val xlsx = ByteArrayOutputStream().also { ReportExporter.xlsx(rows, rs, it) }.toByteArray()
        val names = mutableListOf<String>(); ZipInputStream(ByteArrayInputStream(xlsx)).use { z -> while (true) { names += (z.nextEntry ?: break).name } }
        assertThat(names).containsAtLeast("[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet1.xml")
    }
}
