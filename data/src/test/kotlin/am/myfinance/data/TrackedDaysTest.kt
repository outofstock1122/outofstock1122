package am.myfinance.data

import am.myfinance.core.time.DateRange
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.StatsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class TrackedDaysTest {
    private val jan2020 = DateRange(LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 31))

    @Test fun `daily average counts days from install, not from the start of the period`() = runTest {
        val e = TestEnv.inMemory(); e.setup()
        val stats = StatsRepository(e.db, e.settings)
        val rs = e.settings.current().regional
        assertThat(stats.trackedDays(jan2020, rs)).isEqualTo(31)
        e.settings.put(SettingsRepository.K.TRACKING_START, LocalDate.of(2020, 1, 20).toEpochDay())
        assertThat(stats.trackedDays(jan2020, rs)).isEqualTo(12)
        // Tracking started after the period → nothing tracked.
        assertThat(stats.trackedDays(DateRange(LocalDate.of(2019, 12, 1), LocalDate.of(2019, 12, 31)), rs)).isEqualTo(0)
    }
}
