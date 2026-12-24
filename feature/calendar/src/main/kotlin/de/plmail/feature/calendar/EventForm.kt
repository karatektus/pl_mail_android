package de.plmail.feature.calendar

import de.plmail.core.data.EventDraft
import de.plmail.core.data.toDeviceClock
import de.plmail.core.database.CalendarEntity
import de.plmail.core.database.CalendarEventEntity
import de.plmail.jmap.calendar.RecurrenceRule
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * How often an event comes round, as the editor offers it.
 *
 * Five choices, matching the web's dropdown exactly. More elaborate rules — every second Tuesday,
 * weekdays only — are **not written by this product on either surface**, and are carried faithfully
 * when they arrive from an invitation, an import or a connected calendar. Which is why this only
 * ever reaches a *create*: see [EventDraft.recurrenceRule].
 */
enum class Repeat(val frequency: String?) {
    NEVER(null),
    DAILY("daily"),
    WEEKLY("weekly"),
    MONTHLY("monthly"),
    YEARLY("yearly");

    fun toRule(): RecurrenceRule? = frequency?.let { RecurrenceRule(frequency = it) }
}

/**
 * The editor's fields, as one value.
 *
 * Date and time are separate fields rather than one `LocalDateTime` because the two pickers are
 * separate controls and the all-day toggle uses only half of each — an all-day event has dates and
 * no times, and a state that carried a joined value would have to invent a time for it and then
 * remember to ignore it.
 */
data class EventFormState(
    val title: String = "",
    val startDate: LocalDate,
    val startTime: LocalTime,
    val endDate: LocalDate,
    val endTime: LocalTime,
    val isAllDay: Boolean = false,
    /** The `calendars` row this lands on, as its uid. Null before the list has been read. */
    val calendarKey: String? = null,
    val repeat: Repeat = Repeat.NEVER,
    val location: String = "",
    val description: String = "",
    /** A colour of the event's own, as the server spells it. Null draws the calendar's. */
    val color: String? = null,
    /** What [color] was when the form opened. */
    val savedColor: String? = null,
    /** The calendar an existing event is on, which decides which others it can move to. */
    val savedCalendarKey: String? = null,
) {

    val start: LocalDateTime
        get() = if (isAllDay) startDate.atStartOfDay() else LocalDateTime.of(startDate, startTime)

    val end: LocalDateTime
        get() = if (isAllDay) endDate.atStartOfDay() else LocalDateTime.of(endDate, endTime)

    /**
     * Whether the times are the wrong way round.
     *
     * Two rules rather than one, because "after" means something different on each side of the
     * all-day toggle. A timed event has to *end* after it starts; an all-day event covers whole
     * days, so a start and end on the same day is one day long and perfectly ordinary — comparing
     * the two midnights would refuse the commonest all-day event there is.
     */
    val endsBeforeStart: Boolean
        get() = if (isAllDay) endDate.isBefore(startDate) else !end.isAfter(start)

    /** How many whole days an all-day event covers, both ends included. */
    private val allDayLength: Duration
        get() = Duration.ofDays(ChronoUnit.DAYS.between(startDate, endDate) + 1)

    /**
     * What goes on the wire.
     *
     * [untitled] is the localised word, passed in rather than read here: JMAP refuses an empty
     * title outright, and the web stores the word *Untitled* rather than refusing the save.
     * Matching it means an event created on a phone and one created in a browser are the same
     * event, which they would not be if one of them were called "" and the other could not exist.
     *
     * **[recurrenceRule] is only ever set on a create**, and the caller decides by passing
     * [isCreating]. An update that sent one would be sending a rule derived from a dropdown rather
     * than from the event: the cache stores *whether* a series recurs and not what by, so an
     * elaborate imported rule would be flattened to "every week" by somebody correcting a typo in
     * the title — or, worse, cleared entirely, because null on that property means "stop
     * recurring".
     *
     * The time zone is deliberately left null, which means the calendar's own on a create and the
     * event's existing one on an update. That is what the web does, and it is the only answer this
     * editor can honestly give: it offers no zone control, so sending the *device's* zone would be
     * recording a decision the user never made. The times are the device's clock all the same — the
     * repository moves them onto the zone the event is kept in.
     */
    fun toDraft(untitled: String, isCreating: Boolean): EventDraft =
        EventDraft(
            title = title.trim().ifBlank { untitled },
            start = start,
            duration = if (isAllDay) allDayLength else Duration.between(start, end),
            isAllDay = isAllDay,
            timeZone = null,
            location = location.trim().takeIf { it.isNotBlank() },
            description = description.trim().takeIf { it.isNotBlank() },
            recurrenceRule = if (isCreating) repeat.toRule() else null,
            color = color,
            isColorChanged = color != savedColor,
            calendarKey = calendarKey,
        )

    companion object {

        /**
         * A new event, starting at the next whole hour and lasting one.
         *
         * The next hour rather than now: an editor opened at 14:07 that proposes 14:07 asks the
         * user to correct a time nobody would ever choose, and every calendar on every platform
         * rounds for the same reason.
         */
        fun forNewEvent(clock: Clock): EventFormState =
            at(LocalDateTime.now(clock).truncatedTo(ChronoUnit.HOURS).plusHours(1))

        /**
         * A new event at a slot the user pointed at, lasting an hour.
         *
         * The whole gesture is "an event *here*", so the proposed time is the slot and nothing is
         * rounded a second time — the slot arrived already snapped to the quarter hour by `slotAt`,
         * which is where that decision belongs and where it is tested. Rounding again here would
         * quietly move a long press on the 14:15 line to 15:00, which is the one thing the gesture
         * promises not to do.
         *
         * An hour long, like every other new event, because the grid says where a meeting starts
         * and has no way to say how long it is — a drag would, and drag is not in this milestone.
         */
        fun forNewEventAt(start: LocalDateTime): EventFormState = at(start)

        private fun at(start: LocalDateTime): EventFormState {
            val end = start.plusHours(1)

            return EventFormState(
                startDate = start.toLocalDate(),
                startTime = start.toLocalTime(),
                endDate = end.toLocalDate(),
                endTime = end.toLocalTime(),
            )
        }

        /**
         * An existing event, from the **series** row rather than from the occurrence that was
         * tapped.
         *
         * That is the whole reason the editor asks the repository for an event instead of taking
         * the agenda row it came from. An update sends whole properties, so a form seeded from one
         * occurrence of a weekly standup would send that Tuesday as the series' start — and saving
         * a corrected spelling would drag every other occurrence onto the week the user happened to
         * be looking at.
         */
        fun of(event: CalendarEventEntity, clock: Clock): EventFormState {
            val fallback = forNewEvent(clock)
            // On the device's clock, which is the one the agenda drew the event
            // on — a form that opened at the event's own 08:00 UTC under a row
            // saying 10:00 would be asking the user which of the two is true.
            // The repository converts back on the way out.
            val zone = event.timeZone.takeUnless { event.isAllDay }
            val own = event.start.toLocalDateTimeOrNull()
            val start = own?.toDeviceClock(zone, clock.zone) ?: fallback.start
            val end =
                own?.plusWireDuration(event.duration)?.toDeviceClock(zone, clock.zone)
                    ?: start.plusHours(1)

            return EventFormState(
                title = event.title,
                startDate = start.toLocalDate(),
                startTime = start.toLocalTime(),
                // An all-day event's stored duration counts whole days from
                // midnight, so its end lands on the midnight *after* the last
                // day it covers. Drawing that date in the "Ends" field would say
                // a one-day event lasts two.
                endDate = if (event.isAllDay) end.toLocalDate().minusDays(1) else end.toLocalDate(),
                endTime = end.toLocalTime(),
                isAllDay = event.isAllDay,
                calendarKey = event.calendarKey,
                // Left at "does not repeat" and never drawn for an event that
                // does: the cache holds whether a series recurs and not the rule
                // it recurs by, so any value here would be a guess, and the
                // editor shows a read-only line instead of the dropdown.
                repeat = Repeat.NEVER,
                location = event.location.orEmpty(),
                description = event.description.orEmpty(),
                color = event.color,
                savedColor = event.color,
                savedCalendarKey = event.calendarKey,
            )
        }
    }
}

/**
 * ISO 8601, and quietly null for a shape `Duration` cannot hold.
 *
 * `Duration.parse` takes `PT15M` and `P1D` and not `P1M` — a month is not a fixed number of
 * seconds. An event carrying one opens with an hour's default rather than refusing to open, because
 * a form that cannot be reached is worse than one whose end has to be corrected.
 */
private fun LocalDateTime.plusWireDuration(iso: String?): LocalDateTime? = iso?.let {
    runCatching { plus(Duration.parse(it)) }.getOrNull()
}

/**
 * Where a new event starts out: the default calendar, or the only one there is, and otherwise none,
 * so that nobody finds an event later in a calendar they did not pick (#267).
 *
 * A calendar hidden from the views does not count while there is one that is shown: an event saved
 * there would seem to have disappeared.
 */
internal fun calendarForNewEvent(writable: List<CalendarEntity>): CalendarEntity? {
    val offered = writable.filter { it.isVisible }.ifEmpty { writable }

    return offered.firstOrNull { it.isDefault } ?: offered.singleOrNull()
}
