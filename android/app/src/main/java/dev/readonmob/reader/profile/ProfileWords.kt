package dev.readonmob.reader.profile

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import dev.readonmob.reader.R
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** How Profile writes times, dates and numbers. */
internal class ProfileWords(private val resources: Resources, private val locale: Locale) {
    private val formats = HashMap<String, DateTimeFormatter>()

    private fun date(day: Long, pattern: String): String =
        formats.getOrPut(pattern) { DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH) }
            .format(LocalDate.ofEpochDay(day)).withShortSeptember(Locale.ENGLISH)

    /** "104 h", "3 h 12 min" or "22 min". Whole hours stand alone from ten hours on. */
    fun total(millis: Long): String {
        val hours = millis / HOUR
        return if (hours >= 10) resources.getString(R.string.time_hours, number(hours)) else time(millis)
    }

    fun time(millis: Long): String {
        val minutes = millis / ActivityFacts.MINUTE
        return when {
            minutes == 0L && millis > 0 -> resources.getString(R.string.time_under_a_minute)
            minutes < 60 -> resources.getString(R.string.time_minutes, minutes)
            minutes % 60 == 0L -> resources.getString(R.string.time_hours, number(minutes / 60))
            else -> resources.getString(R.string.time_hours_minutes, minutes / 60, minutes % 60)
        }
    }

    /** An average, to the nearest minute. Time that was really read is never rounded up. */
    fun averageMinutes(millis: Long): String = minutes(nearestMinute(millis))

    fun minutes(millis: Long): String =
        if (millis in 1 until ActivityFacts.MINUTE) time(millis) else resources.getString(R.string.time_minutes, millis / ActivityFacts.MINUTE)

    /** "8.5 h", for the short words beside a bar. */
    fun hours(millis: Long): String =
        if (millis < HOUR) minutes(millis) else resources.getString(R.string.time_hours, decimal(millis * 10 / HOUR / 10.0))

    fun number(value: Long): String = NumberFormat.getIntegerInstance(locale).format(value)
    private fun decimal(value: Double) = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(value)
    fun many(value: Long): String =
        if (value >= MILLION) resources.getString(R.string.activity_million, decimal(value / MILLION.toDouble())) else number(value)

    /** "22 November", with the year when it is not [thisYear]. */
    fun day(day: Long, thisYear: Int): String = date(day, if (LocalDate.ofEpochDay(day).year == thisYear) "d MMMM" else "d MMMM yyyy")
    fun shortDay(day: Long, thisYear: Int): String = date(day, if (LocalDate.ofEpochDay(day).year == thisYear) "d MMM" else "d MMM yyyy")
    fun weekdayAndDay(day: Long): String = date(day, "EEEE d")
    fun month(day: Long): String = date(day, "MMMM yyyy")
    fun shortMonth(day: Long): String = date(day, "MMM yyyy")

    /** A day to finish a book. A day more than a year away is only a guess at the month. */
    fun finish(day: Long, today: Long): String = when {
        day == today -> resources.getString(R.string.activity_today)
        day > today + 365 -> shortMonth(day)
        else -> shortDay(day, LocalDate.ofEpochDay(today).year)
    }

    fun weekday(index: Int, full: Boolean = false): String =
        DayOfWeek.of(index + 1).getDisplayName(if (full) TextStyle.FULL_STANDALONE else TextStyle.NARROW_STANDALONE, Locale.ENGLISH)
    fun weekdayOf(day: Long, full: Boolean = false) = weekday(LocalDate.ofEpochDay(day).dayOfWeek.value - 1, full)

    /** [index] counts from January as 0. */
    fun month(index: Int, style: TextStyle): String = monthName(index, style, Locale.ENGLISH)

    private companion object {
        const val HOUR = 3_600_000L
        const val MILLION = 1_000_000L
    }
}

internal fun monthName(index: Int, style: TextStyle, locale: Locale): String = Month.of(index + 1).getDisplayName(style, locale).withShortSeptember(locale)

/** British and Indian English write "Sept". The pictures give every short month three letters. */
internal fun String.withShortSeptember(locale: Locale): String = if (locale.language == "en") replace(LONG_SHORT_SEPTEMBER, "Sep") else this
private val LONG_SHORT_SEPTEMBER = Regex("\\bSept\\b")

@Composable
internal fun rememberProfileWords(): ProfileWords {
    val configuration = LocalConfiguration.current
    val resources = LocalResources.current
    return remember(configuration, resources) { ProfileWords(resources, configuration.locales[0]) }
}

/** Less than a minute stays as it is, so it can still read "under a minute". */
internal fun nearestMinute(millis: Long): Long =
    if (millis < ActivityFacts.MINUTE) millis else (millis + ActivityFacts.MINUTE / 2) / ActivityFacts.MINUTE * ActivityFacts.MINUTE
