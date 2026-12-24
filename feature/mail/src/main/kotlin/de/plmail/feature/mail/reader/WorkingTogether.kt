package de.plmail.feature.mail.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.core.data.Teammate
import de.plmail.core.data.people
import de.plmail.core.database.AccountEntity
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.mail.R
import de.plmail.jmap.mail.EmailWriters
import de.plmail.jmap.mail.ThreadPresence

/** What the server says about the others in an open shared conversation (#255), never stored. */
data class WorkingTogether(
    val others: List<ThreadPresence> = emptyList(),
    /** By email id, for the messages written in plMail. */
    val writers: Map<String, EmailWriters> = emptyMap(),
)

/** Whom a shared mailbox's conversation is given to, and to whom it can be. */
data class Assignment(
    val assigneeId: String? = null,
    /** Null when it is given to nobody, or to somebody the mailbox no longer names. */
    val name: String? = null,
    /** Given to somebody who can no longer answer from here, so it needs somebody else. */
    val isLost: Boolean = false,
    /** Whom this person can give it to. Empty for somebody who may not. */
    val choices: List<Teammate> = emptyList(),
)

/** Null where there is nothing to say: no names, or nobody assigned and no right to change that. */
internal fun assignmentOf(account: AccountEntity, assigneeId: String?): Assignment? {
    val people = account.people()
    if (people.isEmpty()) return null

    val choices = if (account.maySend) people.filter { it.mayBeAssigned } else emptyList()
    if (assigneeId == null && choices.isEmpty()) return null

    val assignee = people.firstOrNull { it.id == assigneeId }

    return Assignment(
        assigneeId = assigneeId,
        name = assignee?.name,
        isLost = assigneeId != null && assignee?.mayBeAssigned != true,
        choices = choices,
    )
}

/** "Assign", or whom it is given to, as something to press where this person may change it. */
@Composable
internal fun AssigneeChip(assignment: Assignment, onAssign: (String?) -> Unit) {
    val theme = PlMailTheme.values
    var isOpen by remember { mutableStateOf(false) }

    val isAssigned = assignment.assigneeId != null
    val text =
        when {
            !isAssigned -> stringResource(R.string.assign)
            assignment.name == null -> stringResource(R.string.assign_no_access)
            assignment.isLost -> "${assignment.name} · ${stringResource(R.string.assign_no_access)}"
            else -> assignment.name
        }
    val ink = if (assignment.isLost) theme.colors.warning else theme.colors.inkSoft

    Box {
        Box(
            modifier =
                Modifier.heightIn(min = theme.spacing.touchTarget)
                    .then(
                        if (assignment.choices.isEmpty()) Modifier
                        else
                            Modifier.clickable(
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.assign_title),
                            ) {
                                isOpen = true
                            }
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Pill(accent = theme.colors.warning.takeIf { assignment.isLost }) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(theme.spacing.tiny),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector =
                            when {
                                assignment.isLost -> Icons.Outlined.WarningAmber
                                isAssigned -> Icons.Outlined.PersonOutline
                                else -> Icons.Outlined.PersonAddAlt
                            },
                        contentDescription =
                            if (isAssigned) stringResource(R.string.assigned) else null,
                        tint = ink,
                        modifier = Modifier.size(CHIP_ICON),
                    )
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelMedium,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = NAME_MAX_WIDTH),
                    )
                }
            }
        }

        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            fun choose(id: String?) {
                isOpen = false
                if (id != assignment.assigneeId) onAssign(id)
            }

            assignment.choices.forEach { person ->
                DropdownMenuItem(
                    text = { Text(person.name) },
                    leadingIcon = {
                        if (person.id == assignment.assigneeId)
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = stringResource(R.string.assigned),
                                tint = theme.colors.accent,
                            )
                        else Spacer(Modifier.size(MENU_ICON))
                    },
                    onClick = { choose(person.id) },
                )
            }

            if (isAssigned) {
                HorizontalDivider(color = theme.colors.line)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.assign_nobody)) },
                    leadingIcon = { Spacer(Modifier.size(MENU_ICON)) },
                    onClick = { choose(null) },
                )
            }
        }
    }
}

/** One line for each other person who has the conversation open, read out when it appears. */
@Composable
internal fun PresenceLines(others: List<ThreadPresence>, modifier: Modifier = Modifier) {
    val spacing = PlMailTheme.spacing
    val colors = PlMailTheme.colors

    others.forEach { person ->
        Row(
            modifier =
                modifier
                    .fillMaxWidth()
                    .padding(top = spacing.tiny, end = spacing.gutter)
                    .clip(RoundedCornerShape(PlMailTheme.radii.control))
                    .background(colors.successSoft)
                    .padding(horizontal = spacing.medium, vertical = spacing.small)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(PRESENCE_DOT).clip(CircleShape).background(colors.success))
            Text(
                text =
                    stringResource(
                        if (person.isReplying) R.string.presence_replying
                        else R.string.presence_reading,
                        person.name,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink,
            )
        }
    }
}

/**
 * "Started by Ana · last edited by Ben" on a draft, "Answered by Ana, as the mailbox" on a message
 * that was sent. Null for mail that came in, and for a writer the mailbox no longer names.
 */
@Composable
internal fun writersLine(
    writers: EmailWriters?,
    people: Map<String, String>,
    isDraft: Boolean,
): String? {
    if (writers == null) return null
    val sentBy = people[writers.sentBy]

    if (!isDraft) {
        return sentBy?.let {
            stringResource(
                if (writers.onBehalf) R.string.answered_on_behalf else R.string.answered_as,
                it,
            )
        }
    }

    val starterId = writers.startedBy ?: writers.sentBy
    val starter = people[starterId] ?: return null
    val started = stringResource(R.string.draft_started_by, starter)

    return if (sentBy == null || writers.sentBy == starterId) started
    else "$started · ${stringResource(R.string.draft_edited_by, sentBy)}"
}

private val CHIP_ICON = 16.dp
private val MENU_ICON = 24.dp
private val PRESENCE_DOT = 8.dp
private val NAME_MAX_WIDTH = 180.dp
