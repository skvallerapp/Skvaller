package io.github.skvallerapp.skvaller

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale
import uniffi.skvaller_ffi.Clock
import uniffi.skvaller_ffi.DateFormat
import android.text.format.DateFormat as SystemFormat

/**
 * Dates and times as the user reads them, as the desktop's `dates.rs` has them: in the
 * system's time zone, formatted for the system's region. The settings can pick the clock
 * and the order of day and month; month and weekday names follow the region either way.
 * Today and Yesterday are the app's words.
 */
object Dates {
    private class Formats(val clock: Clock, val order: DateFormat, val system24: Boolean) {
        val locale: Locale = Locale.getDefault(Locale.Category.FORMAT)

        /** The region's own pattern for the fields of [skeleton], such as `yMMMd`. */
        fun best(skeleton: String): DateTimeFormatter =
            DateTimeFormatter.ofPattern(SystemFormat.getBestDateTimePattern(locale, skeleton), locale)

        /** `Hm` or `hm`, as the setting, or the system's own when it says System. */
        val hours = when (clock) {
            Clock.H24 -> "Hm"
            Clock.H12 -> "hm"
            Clock.SYSTEM -> if (system24) "Hm" else "hm"
        }
        val time = best(hours)
        val day = best("MMMd")
        val dayInYear: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        val longDay: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)
        val fullDay: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        val full = best("yMMMMEEEEd$hours")

        /**
         * Whether the region's medium date names the month, so a short name is one dates
         * use: Finnish and Czech write it as a number there, and take the long name.
         */
        val shortNamed = DateTimeFormatterBuilder.getLocalizedDateTimePattern(
            FormatStyle.MEDIUM, null, IsoChronology.INSTANCE, locale,
        ).let { "MMM" in it || "LLL" in it }
        val weekday = DateTimeFormatter.ofPattern("EEEE", locale)
        val shortMonth = DateTimeFormatter.ofPattern("MMM", locale)
        val longMonth = DateTimeFormatter.ofPattern("MMMM", locale)
    }

    private var formats by mutableStateOf(Formats(Clock.SYSTEM, DateFormat.SYSTEM, system24 = true))

    /**
     * Formats with [clock] and [order] from now on, and the system's clock and region as
     * they are now: the screens read them again when that changes anything.
     */
    fun use(context: Context, clock: Clock, order: DateFormat) {
        val system24 = SystemFormat.is24HourFormat(context)
        val f = formats
        val region = Locale.getDefault(Locale.Category.FORMAT)
        if (f.clock == clock && f.order == order && f.system24 == system24 && f.locale == region) return
        formats = Formats(clock, order, system24)
    }

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun local(millis: Long): ZonedDateTime = Instant.ofEpochMilli(millis).atZone(zone)

    fun date(millis: Long): LocalDate = local(millis).toLocalDate()

    /** The time of day: "20:34". */
    fun time(millis: Long): String = local(millis).format(formats.time)

    /** Today's date with its year, to show what [order] looks like in the settings. */
    fun today(order: DateFormat): String {
        val f = formats
        return date(Formats(f.clock, order, f.system24), LocalDate.now(zone), long = false, withYear = true)
    }

    /** A day as the list's headers name it: Today, Yesterday, or its weekday and full date. */
    fun dayName(day: LocalDate): String {
        val today = LocalDate.now(zone)
        val f = formats
        return when {
            day == today -> I18n.t("format.todayName")
            day == today.minusDays(1) -> I18n.t("format.yesterdayName")
            f.order == DateFormat.SYSTEM -> day.format(f.fullDay)
            else -> "${weekday(f, day)} ${date(f, day, long = true, withYear = true)}"
        }
    }

    /** When something happened, as the accounts screen says it: "Today at 20:34", "12 Oct at 09:12". */
    fun moment(millis: Long): String {
        val day = date(millis)
        val today = LocalDate.now(zone)
        val time = time(millis)
        return when (day) {
            today -> I18n.t("format.today", "time" to time)
            today.minusDays(1) -> I18n.t("format.yesterday", "time" to time)
            else -> I18n.t(
                "format.dayAt",
                "date" to date(formats, day, long = false, withYear = day.year != today.year),
                "time" to time,
            )
        }
    }

    /** For the article's header: weekday, date and time, "Monday, 9 November 2026, 20:34". */
    fun full(millis: Long): String {
        val f = formats
        val d = local(millis)
        if (f.order == DateFormat.SYSTEM) return d.format(f.full)
        return "${weekday(f, d.toLocalDate())} ${date(f, d.toLocalDate(), long = true, withYear = true)}, ${d.format(f.time)}"
    }

    /** The weekday, with a comma after it before a month first. */
    private fun weekday(f: Formats, day: LocalDate): String =
        day.format(f.weekday) + if (f.order == DateFormat.MONTH_DAY) "," else ""

    /**
     * The date in the settings' order: "9 Nov 2026", "Nov 9, 2026" or "2026-11-09", with
     * the month's long name when [long]. ISO always has the year. A region that names
     * months by number gets its own format instead.
     */
    private fun date(f: Formats, day: LocalDate, long: Boolean, withYear: Boolean): String {
        if (f.order == DateFormat.ISO) return day.toString()
        val month = if (f.order == DateFormat.SYSTEM) {
            null
        } else {
            // The short name when the region's dates use one, else the long, as dates.rs.
            day.format(if (!long && f.shortNamed) f.shortMonth else f.longMonth)
                .takeIf { name -> name.any(Char::isLetter) && name.none(Char::isDigit) }
        }
        if (month == null) {
            return day.format(
                when {
                    long -> f.longDay
                    withYear -> f.dayInYear
                    else -> f.day
                },
            )
        }
        val dayMonth = if (f.order == DateFormat.DAY_MONTH) "${day.dayOfMonth} $month" else "$month ${day.dayOfMonth}"
        return when {
            !withYear -> dayMonth
            f.order == DateFormat.DAY_MONTH -> "$dayMonth ${day.year}"
            else -> "$dayMonth, ${day.year}"
        }
    }
}
