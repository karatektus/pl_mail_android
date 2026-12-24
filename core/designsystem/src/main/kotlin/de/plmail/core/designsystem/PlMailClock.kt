package de.plmail.core.designsystem

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

/** The person's clock (#257): what their language does, or the one they chose on the server. */
enum class ClockChoice(val wire: String?) {
    LANGUAGE(null),
    HOURS_12("12"),
    HOURS_24("24");

    companion object {
        fun fromWire(wire: String?): ClockChoice =
            entries.firstOrNull { it.wire == wire } ?: LANGUAGE
    }
}

/**
 * How the app writes a time of day.
 *
 * One value for the process rather than a CompositionLocal, because half of what writes a time is
 * no composable: the widget, a notification, a formatter in a view model. The value is Compose
 * state, so what does read it while composing is drawn again when it changes.
 */
object PlMailClock {

    var choice: ClockChoice by mutableStateOf(ClockChoice.LANGUAGE)

    /** Whether a time picker counts to 24; [language] is what it does where nothing was chosen. */
    fun is24Hour(language: Boolean): Boolean =
        when (choice) {
            ClockChoice.LANGUAGE -> language
            ClockChoice.HOURS_12 -> false
            ClockChoice.HOURS_24 -> true
        }

    /** A time of day, "14:05" or "2:05 PM"; [language] writes it where nothing was chosen. */
    fun time(
        locale: Locale = Locale.getDefault(),
        language: () -> DateTimeFormatter = {
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
        },
    ): DateTimeFormatter =
        pattern(locale)?.let { DateTimeFormatter.ofPattern(it, locale) } ?: language()

    /** A bare hour, "14" or "2 PM"; null where nothing was chosen. */
    fun hourPattern(locale: Locale = Locale.getDefault()): String? =
        when (choice) {
            ClockChoice.LANGUAGE -> null
            ClockChoice.HOURS_12 -> if (locale.language == "ko") "a h" else "h a"
            ClockChoice.HOURS_24 -> "HH"
        }

    /** A date and a time in the language's own order, with the time as chosen. */
    fun dateTime(
        date: FormatStyle = FormatStyle.MEDIUM,
        time: FormatStyle = FormatStyle.SHORT,
        locale: Locale = Locale.getDefault(),
    ): DateTimeFormatter {
        val chosen =
            pattern(locale, seconds = time != FormatStyle.SHORT)
                ?: return DateTimeFormatter.ofLocalizedDateTime(date, time).withLocale(locale)

        val whole = localized(date, time, locale)
        val clock = localized(null, time, locale)

        return DateTimeFormatter.ofPattern(
            if (clock in whole) whole.replace(clock, chosen)
            else "${localized(date, null, locale)}, $chosen",
            locale,
        )
    }

    private fun pattern(locale: Locale, seconds: Boolean = false): String? {
        val end = if (seconds) ":ss" else ""

        return when (choice) {
            ClockChoice.LANGUAGE -> null
            // Korean says the half of the day first.
            ClockChoice.HOURS_12 -> if (locale.language == "ko") "a h:mm$end" else "h:mm$end a"
            ClockChoice.HOURS_24 -> "HH:mm$end"
        }
    }

    private fun localized(date: FormatStyle?, time: FormatStyle?, locale: Locale): String =
        DateTimeFormatterBuilder.getLocalizedDateTimePattern(
            date,
            time,
            IsoChronology.INSTANCE,
            locale,
        )
}
