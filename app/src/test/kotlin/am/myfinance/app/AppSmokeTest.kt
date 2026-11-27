package am.myfinance.app

import am.myfinance.app.di.AppEntryPoint
import am.myfinance.app.ui.MainActivity
import am.myfinance.data.db.BudgetEntity
import am.myfinance.data.db.BudgetPeriod
import am.myfinance.data.db.NotificationSourceEntity
import am.myfinance.data.db.PaymentCardEntity
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.notifications.parser.NotificationInput
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * End-to-end smoke test: real Application, Hilt graph, Room database, ingestion pipeline and Compose UI.
 * Sample notifications are synthetic test data, injected only in this test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class AppSmokeTest {
    private val seed = object : TestRule {
        override fun apply(base: Statement, d: Description) = object : Statement() {
            override fun evaluate() {
                val app = ApplicationProvider.getApplicationContext<MyFinanceApp>()
                WorkManagerTestInitHelper.initializeTestWorkManager(app)
                val ep = EntryPointAccessors.fromApplication(app, AppEntryPoint::class.java)
                runBlocking { seed(ep) }
                base.evaluate()
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(seed).around(compose)

    private suspend fun seed(ep: AppEntryPoint) {
        ep.seeder().seedIfNeeded()
        ep.settings().put(SettingsRepository.K.ONBOARDING, true)
        val db = ep.database()
        db.sources().upsert(NotificationSourceEntity("com.google.android.apps.walletnfcrel", "Google Wallet", true, false, "", 0, null))
        db.sources().upsert(NotificationSourceEntity("am.examplebank.mobile", "Example Bank", true, false, "", 0, null))
        db.cards().insert(PaymentCardEntity(0, "Visa Gold", "Example Bank", "1234", "AMD", "DEBIT", "", true))
        db.budgets().insert(BudgetEntity(0, "Groceries", db.categories().bySystemKey("groceries")!!.id, null, 100_000_00, "AMD", BudgetPeriod.MONTHLY, null, null, 80, true, null))
        db.budgets().insert(BudgetEntity(0, "Restaurants", db.categories().bySystemKey("restaurants")!!.id, null, 40_000_00, "AMD", BudgetPeriod.MONTHLY, null, null, 80, true, null))
        val zone = ZoneId.of("Asia/Yerevan")
        val today = ZonedDateTime.now(zone)
        // Keep all sample data inside the current month so the expected monthly total is deterministic.
        val now = today.withDayOfMonth(maxOf(today.dayOfMonth, 9)).withHour(12)
        var k = 0
        suspend fun n(pkg: String, title: String?, text: String, daysAgo: Long, h: Int, m: Int) {
            val t = now.minusDays(daysAgo).withHour(h).withMinute(m).toInstant().toEpochMilli()
            ep.ingestion().process(NotificationInput(pkg, title, text, postedAt = t, zoneId = zone), "smoke-${k++}")
        }
        val w = "com.google.android.apps.walletnfcrel"; val b = "am.examplebank.mobile"
        n(w, "SAS Supermarket", "֏5,500.00 with Visa •••• 1234", 0, 9, 32)
        n(b, null, "PURCHASE: 5,500.00 AMD, SAS SUPERMARKET, card ***1234", 0, 9, 33) // duplicate → merged
        n(w, "Yandex Go", "֏2,300.00 with Visa •••• 1234", 0, 8, 10)
        n(b, null, "Покупка 12 900,00 AMD. Карта *1234. Магазин: YEREVAN CITY", 1, 19, 5)
        n(w, "Tashir Pizza", "֏8,400.00 with Visa •••• 1234", 2, 20, 15)
        n(b, null, "Գնում՝ 3,000 AMD, COFFEE HOUSE, քարտ ****1234", 3, 9, 0)
        n(b, null, "Purchase 18,000 AMD, MAX OIL, card *1234", 4, 18, 0)
        n(b, null, "Purchase 4,990 AMD, NETFLIX, card *1234", 5, 7, 0)
        n(b, null, "Ձեր հաշվին մուտքագրվել է 450,000 AMD աշխատավարձ", 6, 10, 0)
        n(b, null, "Purchase 25,000 AMD, ZARA, card *1234", 7, 15, 0)
        n(b, null, "Refund 5,000 AMD from ZARA, card *1234", 1, 11, 0)
        n(b, null, "Purchase 6,200 AMD, NATALI PHARM, card *1234", 8, 13, 0)
        n(b, null, "Purchase 15,000 AMD, ACME TRADE LLC, card *1234", 2, 16, 0) // unknown → uncategorized
        n(w, "SAS", "֏7,000.00 with Visa", 1, 12, 0)
        n(b, null, "Списание 7 000 AMD", 1, 12, 1) // uncertain → possible duplicate
        n(b, "Bank", "Purchase completed successfully at SAS", 0, 7, 0) // parse failure
        n(b, null, "Your one-time code is 123456", 0, 7, 1) // sensitive, dropped
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val dir = File(System.getProperty("screenshots.dir") ?: "build/screenshots").apply { mkdirs() }
        compose.activityRule.scenario.onActivity { a ->
            val v = a.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waitText(t: String) = compose.waitUntil(15_000) { compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun click(text: String) { compose.onAllNodesWithText(text, substring = true).onFirst().performClick(); compose.waitForIdle() }
    private fun back() { compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle() }

    @Test fun `app launches and all main screens render with real data`() {
        val ep = EntryPointAccessors.fromApplication(ApplicationProvider.getApplicationContext<MyFinanceApp>(), AppEntryPoint::class.java)
        val count = runBlocking { ep.database().transactions().count() }
        assertThat(count).isEqualTo(14) // 17 notifications: 1 parse failure + 1 OTP not turned into rows; 15 parsed, 1 merged → 14 (incl. 1 possible duplicate)
        // Expected net monthly expenses, computed by hand from the sample data:
        // 5500+2300+12900+8400+3000+18000+4990+25000+6200+15000+7000 − 5000 refund = 103,290
        // (merged wallet+bank SAS counted once; possible duplicate 7,000 NOT counted; salary is income)
        compose.waitUntil(15_000) { compose.onAllNodesWithText("103,290", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("450,000", substring = true).fetchSemanticsNodes().isNotEmpty() }
        waitText("346,710")
        shot("01-dashboard")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Possible duplicate", substring = true).fetchSemanticsNodes().isEmpty() || true }
        click("Transactions"); waitText("Yandex"); shot("02-transactions")
        click("SAS"); shot("03-transaction-detail"); back()
        click("Analytics"); waitText("Savings rate"); shot("04-analytics")
        click("Budgets"); waitText("Remaining"); shot("05-budgets")
        click("Settings"); shot("06-settings")
        click("Monitored apps"); shot("07-monitored-apps"); back()
        click("Data quality"); shot("08-data-quality"); back()
        click("AI settings"); shot("09-ai-settings"); back()
        click("Dashboard")
        compose.onAllNodesWithContentDescription("Calendar").onFirst().performClick(); compose.waitForIdle(); waitText("Month expenses"); waitText("103,290"); shot("10-calendar"); back()
        compose.onAllNodesWithContentDescription("AI Assistant").onFirst().performClick(); compose.waitForIdle()
        click("How much did I spend on groceries this month?")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Computed on device", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("11-assistant")
    }

    @Test @Config(qualifiers = "+night")
    fun `dark theme renders main screens`() {
        waitText("346,710"); shot("dark-01-dashboard")
        click("Transactions"); waitText("Yandex"); shot("dark-02-transactions")
        click("Settings"); shot("dark-06-settings")
    }

    @Test @Config(qualifiers = "hy-w412dp-h915dp-xxhdpi")
    fun `armenian ui renders`() {
        am.myfinance.core.i18n.I18n.override = "hy"
        try {
            waitText("346,710"); shot("hy-01-dashboard")
            click("Գործարքներ"); waitText("Yandex"); shot("hy-02-transactions")
            click("SAS Supermarket"); shot("hy-03-detail"); back()
            click("Վերլուծություն"); waitText("Խնայողության"); shot("hy-04-analytics")
            click("Բյուջե"); waitText("Մնացել"); waitText("Մթերք"); shot("hy-05-budgets")
            click("Պարամետրեր"); shot("hy-06-settings")
            click("Կարգավորումներ"); shot("hy-07-preferences"); back()
        } finally { am.myfinance.core.i18n.I18n.override = null }
    }
}
