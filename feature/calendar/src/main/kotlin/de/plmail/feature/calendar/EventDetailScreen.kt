package de.plmail.feature.calendar

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.data.toEventClock
import de.plmail.core.database.AgendaRow
import de.plmail.core.database.CalendarEntity
import de.plmail.core.designsystem.PaneTone
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailPane
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.calendar.OnlineMeeting
import java.time.Duration
import java.time.ZoneId

/**
 * One occurrence, in full.
 *
 * A screen rather than a sheet, because it carries the two controls that change the event and a
 * sheet's dismissal gesture is the same swipe that scrolls a description.
 *
 * **Edit and Delete are drawn disabled rather than hidden** on a calendar that does not accept
 * changes — a mirrored feed, or somebody else's shared calendar. Hiding them would say the event
 * cannot be changed at all, when the truth is that it cannot be changed *here*; the reason is in
 * each button's description, where a screen reader gets it and a long press shows it.
 *
 * The rights come from `myRights` on the calendar, which is the only thing that decides this — not
 * `isDefault`, not the role. What the *server* does about a write it refuses is a separate answer
 * and is surfaced as it sends it; this is only what the screen offers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventDetailScreen(
    cluster: EventCluster,
    calendars: List<CalendarEntity>,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    viewModel: EventEditorViewModel = hiltViewModel(),
) {
    // The cluster's representative, which is the copy every single-valued
    // question is answered from -- and the copy Edit and Delete act on. A merged
    // meeting exists only while its members agree about everything a user would
    // notice, so there is no second answer here to choose between; what they do
    // NOT agree about is which calendars they are on, which is why the calendar
    // line below names all of them.
    val row = cluster.primary
    val calendar = calendars.firstOrNull { it.uid == row.calendarKey }
    val mayChange = calendar?.mayUpdateAll == true
    val mayDelete = calendar?.mayRemoveItems == true

    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmingDelete by remember(row.eventKey) { mutableStateOf(false) }

    // Whether *this* screen asked for the delete. The editor's ViewModel is
    // scoped to the activity, so an outcome left over from a previous event
    // would otherwise close this one the moment it opened.
    var isDeleting by remember(row.eventKey) { mutableStateOf(false) }

    // Anything the last write left behind belongs to whatever produced it, not
    // to this event.
    LaunchedEffect(row.eventKey) { viewModel.acknowledge() }

    // A delete that reached the server closes the screen; one the server refused
    // leaves it open with the reason on it, which is the whole reason this waits
    // for the outcome rather than closing on the tap.
    LaunchedEffect(state.outcome, isDeleting) {
        if (isDeleting && state.outcome == WriteOutcome.Deleted) onBack()
    }

    if (confirmingDelete) {
        DeleteConfirmation(
            isRecurring = row.isRecurring,
            onDismiss = { confirmingDelete = false },
            onConfirm = {
                confirmingDelete = false
                isDeleting = true
                viewModel.delete(row.eventKey)
            },
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = PlMailTheme.colors.surface,
        topBar = {
            TopAppBar(
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = PlMailTheme.colors.surface,
                        scrolledContainerColor = PlMailTheme.colors.surface,
                        titleContentColor = PlMailTheme.colors.ink,
                        navigationIconContentColor = PlMailTheme.colors.inkSoft,
                        actionIconContentColor = PlMailTheme.colors.inkSoft,
                    ),
                title = { Text(stringResource(R.string.calendar_event)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.calendar_back_agenda),
                        )
                    }
                },
                actions = {
                    val readOnly = stringResource(R.string.calendar_readonly)

                    IconButton(onClick = onEdit, enabled = mayChange) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            // The reason travels with the control. A greyed
                            // button with no explanation is a bug as far as
                            // anybody looking at it can tell.
                            contentDescription =
                                if (mayChange) stringResource(R.string.calendar_edit)
                                else stringResource(R.string.calendar_edit_forbidden, readOnly),
                            tint =
                                if (mayChange) PlMailTheme.colors.inkSoft
                                else PlMailTheme.colors.inkFaint,
                        )
                    }

                    IconButton(onClick = { confirmingDelete = true }, enabled = mayDelete) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription =
                                if (mayDelete) stringResource(R.string.calendar_delete)
                                else stringResource(R.string.calendar_delete_forbidden, readOnly),
                            tint =
                                if (mayDelete) PlMailTheme.colors.inkSoft
                                else PlMailTheme.colors.inkFaint,
                        )
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = PlMailTheme.spacing.gutter,
                        vertical = PlMailTheme.spacing.medium,
                    ),
            verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.large),
        ) {
            EventDetails(cluster)

            WriteNote(state.outcome)
        }
    }
}

/**
 * Everything the screen says about the event, without the controls that change it.
 *
 * Title and time on top, how to join next, and then a row per fact with an icon standing in for the
 * label it used to have (#207).
 */
@Composable
internal fun EventDetails(cluster: EventCluster) {
    val row = cluster.primary
    val context = LocalContext.current
    val meeting = remember(row.onlineMeeting) { OnlineMeeting.decode(row.onlineMeeting) }

    Header(cluster)

    meeting?.let { MeetingCard(it, fullText = row.description) }

    Column(verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small)) {
        row.location
            ?.takeIf { it.isNotBlank() }
            ?.let { place ->
                DetailRow(
                    icon = Icons.Outlined.Place,
                    label = stringResource(R.string.calendar_field_location),
                    value = place,
                    onClick = {
                        context.follow(
                            if (isWebAddress(place)) place else "geo:0,0?q=" + Uri.encode(place)
                        )
                    },
                )
            }

        CalendarLine(cluster)

        if (row.isRecurring) {
            DetailRow(
                icon = Icons.Outlined.Repeat,
                label = stringResource(R.string.calendar_repeat),
                value = stringResource(R.string.calendar_repeats),
            )
        }

        // Only when it is *not* confirmed. Saying "Confirmed" on every event
        // is a line that is always there and therefore never read, and it
        // would take the emphasis off the two states that mean something.
        row.status
            ?.takeIf { it != STATUS_CONFIRMED }
            ?.let {
                DetailRow(
                    icon = Icons.Outlined.Info,
                    label = stringResource(R.string.calendar_field_status),
                    value = statusWord(it),
                )
            }
    }

    // The organiser's own words where the server could tell them from the
    // service's block, and otherwise everything there is.
    val description = if (meeting == null) row.description else meeting.description

    description
        ?.takeIf { it.isNotBlank() }
        ?.let {
            PlMailDivider()
            LinkedText(it)
        }
}

@Composable
private fun Header(cluster: EventCluster) {
    val theme = PlMailTheme.values

    Row(
        modifier = Modifier.height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
    ) {
        CalendarRail(
            colors = cluster.dotColors(),
            modifier =
                Modifier.fillMaxHeight()
                    .width(HEADER_RAIL)
                    .clip(RoundedCornerShape(theme.radii.small)),
        )

        Column(verticalArrangement = Arrangement.spacedBy(theme.spacing.tiny)) {
            Text(
                text = cluster.primary.title,
                style = MaterialTheme.typography.headlineSmall,
                color = theme.colors.ink,
            )
            Times(cluster.primary)
        }
    }
}

/** One fact about the event. A tap does what the fact is for, where it is for something. */
@Composable
private fun DetailRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    val theme = PlMailTheme.values

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
                .heightIn(min = ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = theme.colors.inkMuted,
            modifier = Modifier.size(ICON),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = if (onClick == null) theme.colors.ink else theme.colors.accent,
        )
    }
}

/**
 * When the event is, in the three shapes an occurrence actually takes.
 *
 * An **all-day** event has no time to render and says so. A **timed** one gets its start, its end
 * and how long it lasts, because "09:00 – 09:15" and "15 min" answer different questions and the
 * second is the one somebody scanning a day is asking.
 *
 * A **floating** event — no zone at all — is drawn exactly as it is stored, in wall-clock time, and
 * that is the point of storing it that way: it means the same clock time wherever the reader is, so
 * resolving it into the device's zone is precisely the bug that makes a birthday move when somebody
 * travels.
 *
 * An event **written in another zone** is an instant, and is drawn on the reader's clock, as the
 * web draws it — the cache has already put it there. Underneath, it says what the time is where it
 * was written: "08:00 – 08:30 in UTC". Both, because they answer two questions — when do I have to
 * be there, and what did the invitation say — and the second is the one somebody checks a meeting
 * against.
 */
@Composable
private fun Times(row: AgendaRow) {
    val start = startTimeOf(row)
    val end = endTimeOf(row)

    val hours = stringResource(R.string.calendar_hours)
    val minutes = stringResource(R.string.calendar_minutes)

    val day = row.date.toLocalDateOrNull()?.format(DAY_HEADER) ?: row.date
    val clock =
        when {
            row.isAllDay || start == null -> stringResource(R.string.calendar_all_day)
            end == null -> start.format(CLOCK)
            else ->
                stringResource(R.string.calendar_time_range, start.format(CLOCK), end.format(CLOCK))
        }

    Text(
        text = stringResource(R.string.calendar_day_and_time, day, clock),
        style = MaterialTheme.typography.bodyLarge,
        color = PlMailTheme.colors.inkSoft,
    )

    if (row.isAllDay) return

    if (start != null && end != null) {
        durationWords(
                minutes = Duration.between(start, end).toMinutes(),
                hourWord = hours,
                minuteWord = minutes,
            )
            ?.let { Caption(it) }
    }

    val zone = row.zoneId

    when {
        zone == null -> Caption(stringResource(R.string.calendar_floating))
        zone != ZoneId.systemDefault().id ->
            Caption(stringResource(R.string.calendar_zone, row.timesWhereWritten(zone), zone))
    }
}

/**
 * The occurrence's times on the clock of the zone it was written in: "08:00 – 08:30".
 *
 * Converted back from the row, which holds the device's clock. The date is left out: it is the
 * reader's day that the screen is headed by, and a meeting that falls on a different date where it
 * was written is rare enough that a second date here would be noise on every other event.
 */
@Composable
private fun AgendaRow.timesWhereWritten(zone: String): String {
    val device = ZoneId.systemDefault()
    val start = startLocal.toLocalDateTimeOrNull()?.toEventClock(zone, device)?.format(CLOCK)
    val end = endLocal.toLocalDateTimeOrNull()?.toEventClock(zone, device)?.format(CLOCK)

    return when {
        start == null -> ""
        end == null -> start
        else -> stringResource(R.string.calendar_time_range, start, end)
    }
}

/**
 * Which calendar — or calendars — this is on, with the colours beside the names.
 *
 * **Plural, and that is the point of this screen taking a cluster.** A meeting held on two
 * calendars is one meeting and is drawn once everywhere else in the app; the one place a user
 * should be able to find out that there are two stored copies of it is here, where there is room to
 * say so. The dot is the same pie the row carried, so the two readings agree, and the label
 * switches to the plural word rather than listing "Calendar: A, B" under a singular heading.
 */
@Composable
private fun CalendarLine(cluster: EventCluster) {
    val theme = PlMailTheme.values
    val label =
        stringResource(
            if (cluster.isMerged) R.string.calendar_field_calendars
            else R.string.calendar_field_calendar
        )

    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
    ) {
        Box(
            modifier = Modifier.size(ICON).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            CalendarDot(
                colors = cluster.calendarColors.map { calendarColor(it) ?: theme.colors.inkFaint },
                size = DOT,
            )
        }

        Text(
            text = cluster.calendarNames.joinToString(", "),
            style = MaterialTheme.typography.bodyLarge,
            color = theme.colors.ink,
        )
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = PlMailTheme.colors.inkMuted,
    )
}

/**
 * What a write came to, said in the words its own failure deserves.
 *
 * Shared by the detail and the editor, because both make the same three requests and the two
 * failures have to keep reading differently wherever they surface: "the server said no, and here is
 * what it said" against "nothing answered, and the machine is called this".
 *
 * A success draws nothing — the screen that asked for it has already closed or moved on.
 */
@Composable
internal fun WriteNote(outcome: WriteOutcome?) {
    when (outcome) {
        is WriteOutcome.Refused ->
            Note(
                text =
                    if (outcome.isForbidden) stringResource(R.string.calendar_readonly)
                    else stringResource(R.string.calendar_write_refused, outcome.reason),
                tone = PaneTone.DANGER,
            )
        is WriteOutcome.Unreachable ->
            Note(
                text =
                    outcome.host?.let { stringResource(R.string.calendar_write_unreachable, it) }
                        ?: stringResource(R.string.calendar_write_unreachable_unnamed),
                tone = PaneTone.WARNING,
            )
        WriteOutcome.NoCalendar ->
            Note(text = stringResource(R.string.calendar_gone), tone = PaneTone.DANGER)
        WriteOutcome.Saved,
        WriteOutcome.Deleted,
        null -> Unit
    }
}

@Composable
private fun Note(text: String, tone: PaneTone) {
    PlMailPane(modifier = Modifier.fillMaxWidth(), tone = tone) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkSoft,
            modifier = Modifier.padding(PlMailTheme.spacing.small),
        )
    }
}

/**
 * The question a real delete has to ask.
 *
 * `CalendarEvent/set` `destroy` is a genuine delete, unlike `Email/set`'s, which moves a message to
 * Trash — there is no calendar bin to recover from, so this cannot borrow mail's undo snackbar and
 * has to ask first. A repeating event says so in the same breath, because "delete" on the
 * occurrence somebody is looking at reads as deleting that Tuesday.
 */
@Composable
internal fun DeleteConfirmation(
    isRecurring: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.calendar_delete_title)) },
        text = {
            Text(
                stringResource(
                    if (isRecurring) R.string.calendar_delete_body_recurring
                    else R.string.calendar_delete_body
                )
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.calendar_delete),
                    color = PlMailTheme.colors.danger,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.calendar_cancel)) }
        },
    )
}

/** The three states the wire uses, in the app's own words. */
@Composable
private fun statusWord(status: String): String =
    when (status) {
        STATUS_TENTATIVE -> stringResource(R.string.calendar_status_tentative)
        STATUS_CANCELLED -> stringResource(R.string.calendar_status_cancelled)
        // Unknown to this build rather than absent. Shown raw, because a status
        // added on a newer server is still something to say about the event and
        // substituting "confirmed" would be inventing an answer.
        else -> status
    }

private const val STATUS_CONFIRMED = "confirmed"
private const val STATUS_TENTATIVE = "tentative"
// STATUS_CANCELLED lives in EventCluster.kt: the clusterer needs the same word,
// and two spellings of it would agree until one of them was corrected.

private val DOT = 12.dp

private val ICON = 20.dp

private val ROW_HEIGHT = 40.dp

private val HEADER_RAIL = 4.dp
