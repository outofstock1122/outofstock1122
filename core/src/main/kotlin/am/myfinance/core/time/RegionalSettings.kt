package am.myfinance.core.time

import am.myfinance.core.money.CurrencyCode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * User-configurable regional settings. Defaults: AMD, Asia/Yerevan, dd.MM.yyyy.
 * Nothing else in the app should hard-code these values.
 */
data class RegionalSettings(
    val primaryCurrency: CurrencyCode = CurrencyCode.AMD,
    val zoneId: ZoneId = ZoneId.of("Asia/Yerevan"),
    val datePattern: String = "dd.MM.yyyy",
    val timePattern: String = "HH:mm",
    val firstDayOfWeek: java.time.DayOfWeek = java.time.DayOfWeek.MONDAY,
) {
    val dateFormatter: DateTimeFormatter get() = DateTimeFormatter.ofPattern(datePattern)
    val timeFormatter: DateTimeFormatter get() = DateTimeFormatter.ofPattern(timePattern)

    fun toLocalDate(epochMillis: Long): LocalDate = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()

    fun formatDate(epochMillis: Long): String = dateFormatter.format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))
    fun formatTime(epochMillis: Long): String = timeFormatter.format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))
    fun formatDateTime(epochMillis: Long): String = "${formatDate(epochMillis)} ${formatTime(epochMillis)}"

    fun startOfDay(date: LocalDate): Long = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
    /** Exclusive end of the given day. */
    fun endOfDay(date: LocalDate): Long = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
}
