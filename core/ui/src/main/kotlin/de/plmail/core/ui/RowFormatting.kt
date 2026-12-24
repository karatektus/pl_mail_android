package de.plmail.core.ui

import de.plmail.core.designsystem.PlMailClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The letter in the avatar.
 *
 * Takes the first letter *or digit*, skipping punctuation, because an address beginning with a
 * quote or a plus sign would otherwise show a symbol that identifies nobody. Falls back to a
 * placeholder rather than an empty circle.
 */
internal fun avatarLetter(seed: String): String =
    seed.firstOrNull { it.isLetterOrDigit() }?.uppercase(Locale.ROOT) ?: "?"

/**
 * The date as a mail list writes it: time today, weekday this week, otherwise a date.
 *
 * Relative to [today] rather than to the clock so the result is testable, and so a list rendered
 * either side of midnight cannot show two different answers for the same message.
 */
fun Long.asListDate(
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
): String {
    if (this <= 0) return ""

    val moment = Instant.ofEpochMilli(this).atZone(zone)
    val date = moment.toLocalDate()

    return when {
        date == today -> clock().format(moment)
        // Six days, not seven: a message from exactly one week ago would
        // otherwise be labelled with the same weekday as one from today.
        date.isAfter(today.minusDays(6)) && date.isBefore(today) ->
            listPatterns().weekday.format(moment)
        date.year == today.year -> listPatterns().dayAndMonth.format(moment)
        else -> listPatterns().withYear.format(moment)
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")

private fun clock(): DateTimeFormatter = PlMailClock.time { TIME }

/** The day and the time, on every row alike: what the list writes where the person asked for it. */
fun Long.asFullListDate(
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
): String {
    if (this <= 0) return ""

    val moment = Instant.ofEpochMilli(this).atZone(zone)
    val day = if (moment.year == today.year) listPatterns().dayAndMonth else listPatterns().withYear

    return "${day.format(moment)}, ${clock().format(moment)}"
}

/**
 * The patterns that spell a word out, in [locale]'s order: Korean writes the month before the day.
 */
private class ListPatterns(val locale: Locale) {
    private val isKorean = locale.language == "ko"

    val weekday: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", locale)
    val dayAndMonth: DateTimeFormatter =
        DateTimeFormatter.ofPattern(if (isKorean) "M월 d일" else "d MMM", locale)
    val withYear: DateTimeFormatter =
        DateTimeFormatter.ofPattern(if (isKorean) "yyyy. M. d." else "dd.MM.yyyy", locale)
}

@Volatile private var held = ListPatterns(Locale.getDefault())

/** For the language now, which the person can change without the app starting again. */
private fun listPatterns(): ListPatterns {
    val locale = Locale.getDefault()

    return held.takeIf { it.locale == locale } ?: ListPatterns(locale).also { held = it }
}
