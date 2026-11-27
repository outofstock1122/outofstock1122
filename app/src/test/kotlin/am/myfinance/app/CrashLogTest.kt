package am.myfinance.app

import am.myfinance.app.service.CrashLog
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashLogTest {
    @Test fun reportContainsLogAndCrash() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        CrashLog.install(app)
        CrashLog.log("screen dashboard")
        val t = Thread { throw IllegalStateException("boom-test") }
        val handler = Thread.getDefaultUncaughtExceptionHandler()!!
        handler.uncaughtException(t, IllegalStateException("boom-test"))
        val f = CrashLog.buildReportFile(app)
        val text = f.readText()
        assertTrue(text.contains("screen dashboard"))
        assertTrue(text.contains("boom-test"))
        assertTrue(text.contains("=== logcat"))
        assertTrue(CrashLog.hasUnseenProblem(app))
        CrashLog.acknowledge(app)
        Thread.sleep(5)
    }
}
