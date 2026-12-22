package de.plmail.feature.calendar

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import de.plmail.core.designsystem.PlMailPane
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.calendar.DialIn
import de.plmail.jmap.calendar.OnlineMeeting
import kotlinx.coroutines.launch

/**
 * The call an event is held in: join it, or dial in (#214). The web's Online meeting card.
 *
 * [fullText] is the event's whole description, which the server's shorter one replaced above.
 */
@Composable
internal fun MeetingCard(meeting: OnlineMeeting, fullText: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val theme = PlMailTheme.values

    PlMailPane(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(theme.spacing.medium),
            verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
        ) {
            Text(
                text = stringResource(R.string.calendar_meeting),
                style = MaterialTheme.typography.titleSmall,
                color = theme.colors.ink,
            )

            meeting.joinUrl?.takeIf(::isWebAddress)?.let { url ->
                Button(
                    onClick = { context.follow(url) },
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = theme.colors.accent,
                            contentColor = theme.colors.onAccent,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Videocam,
                        contentDescription = null,
                        modifier = Modifier.padding(end = theme.spacing.small).size(18.dp),
                    )
                    Text(stringResource(joinWords(meeting.provider)))
                }
            }

            meeting.meetingId?.let { Copyable(stringResource(R.string.calendar_meeting_id), it) }
            meeting.passcode?.let {
                Copyable(stringResource(R.string.calendar_meeting_passcode), it)
            }

            if (meeting.dialIns.isNotEmpty()) DialIns(meeting)

            meeting.links
                .filter { isWebAddress(it.url) }
                .forEach { link ->
                    Text(
                        text = link.label.ifBlank { link.url },
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.colors.accent,
                        modifier =
                            Modifier.clickable { context.follow(link.url) }
                                .padding(vertical = theme.spacing.tiny),
                    )
                }

            fullText?.takeIf { it.isNotBlank() }?.let { FullText(it) }
        }
    }
}

@Composable
private fun DialIns(meeting: OnlineMeeting) {
    val context = LocalContext.current
    val theme = PlMailTheme.values

    Text(
        text = stringResource(R.string.calendar_meeting_phone),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = theme.colors.inkMuted,
    )

    meeting.dialIns.take(MAX_DIAL_INS).forEach { line ->
        Row(
            modifier =
                Modifier.fillMaxWidth().heightIn(min = theme.spacing.touchTarget).clickable {
                    context.dial(line)
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(theme.spacing.small),
        ) {
            Icon(
                imageVector = Icons.Outlined.Call,
                contentDescription = null,
                tint = theme.colors.inkMuted,
                modifier = Modifier.size(18.dp),
            )
            Column {
                Text(
                    text = line.number,
                    style = MaterialTheme.typography.bodyLarge,
                    color = theme.colors.accent,
                )
                line.place
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = theme.colors.inkMuted,
                        )
                    }
            }
        }
    }

    if (meeting.dialIns.size > MAX_DIAL_INS) {
        Text(
            text =
                stringResource(
                    R.string.calendar_meeting_more_numbers,
                    meeting.dialIns.size - MAX_DIAL_INS,
                ),
            style = MaterialTheme.typography.bodySmall,
            color = theme.colors.inkMuted,
        )
    }

    meeting.conferenceId?.let { Copyable(stringResource(R.string.calendar_meeting_conference), it) }
}

@Composable
private fun Copyable(label: String, value: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val theme = PlMailTheme.values

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = theme.colors.inkMuted,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = theme.colors.ink,
            )
        }
        IconButton(
            onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, value)))
                }
            }
        ) {
            Icon(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = stringResource(R.string.calendar_meeting_copy, label),
                tint = theme.colors.inkSoft,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun FullText(text: String) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val theme = PlMailTheme.values

    Row(
        modifier =
            Modifier.fillMaxWidth().heightIn(min = theme.spacing.touchTarget).clickable {
                isOpen = !isOpen
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.calendar_meeting_full_text),
            style = MaterialTheme.typography.bodyMedium,
            color = theme.colors.inkSoft,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (isOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = theme.colors.inkMuted,
        )
    }

    if (isOpen) LinkedText(text)
}

private fun joinWords(provider: String?): Int =
    when (provider) {
        "teams" -> R.string.calendar_join_teams
        "zoom" -> R.string.calendar_join_zoom
        "meet" -> R.string.calendar_join_meet
        "webex" -> R.string.calendar_join_webex
        "goto" -> R.string.calendar_join_goto
        "jitsi" -> R.string.calendar_join_jitsi
        "nextcloud" -> R.string.calendar_join_nextcloud
        else -> R.string.calendar_join_other
    }

/**
 * Whether [text] is a web address and nothing else: a link out of an invitation opens no app of its
 * choosing.
 */
internal fun isWebAddress(text: String): Boolean = WEB_ADDRESS.matches(text.trim())

/** Opens [uri] in whatever handles it, which for a meeting is its app where it is installed. */
internal fun Context.follow(uri: String, action: String = Intent.ACTION_VIEW) {
    // Nothing on the phone may handle it; the text is still there to read.
    runCatching {
        startActivity(Intent(action, uri.trim().toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun Context.dial(line: DialIn) {
    val uri = line.telUri?.takeIf { it.startsWith("tel:") } ?: ("tel:" + line.number)

    follow(uri, Intent.ACTION_DIAL)
}

private val WEB_ADDRESS = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

/** As many as the web shows; the rest are in the full text. */
private const val MAX_DIAL_INS = 4
