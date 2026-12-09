package de.plmail.feature.mail.reader

import android.text.format.DateUtils
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.core.designsystem.PlMailAvatar
import de.plmail.feature.mail.R

/**
 * The middle of a long conversation, folded into one card (#138): the faces of who wrote it, how
 * many messages, who wrote how many, and when. Tapping it puts the messages in its place.
 *
 * No divider touches it, above or below (design B2): the card's own fill sets it apart, and a rule
 * on top of its edge reads as two.
 */
@Composable
internal fun FoldCard(messages: List<ReaderMessage>, onOpen: () -> Unit) {
    val senders = messages.foldSenders()
    val context = LocalContext.current
    val count = pluralStringResource(R.plurals.fold_count, messages.size, messages.size)
    val showLabel = stringResource(R.string.fold_show_label)

    // Earliest to latest whichever way round the conversation is drawn (#192):
    // a range reads from low to high.
    val received = messages.mapNotNull { it.email.receivedAt }
    val dates =
        listOfNotNull(received.minOrNull(), received.maxOrNull())
            .map {
                DateUtils.formatDateTime(
                    context,
                    it,
                    DateUtils.FORMAT_SHOW_DATE or
                        DateUtils.FORMAT_ABBREV_MONTH or
                        DateUtils.FORMAT_NO_YEAR,
                )
            }
            .distinct()
            .joinToString("–")
    val who = senders.joinToString(" · ") { "${it.name.substringBefore(' ')} ${it.count}" }
    val summary = listOf(who, dates).filter { it.isNotEmpty() }.joinToString(" · ")

    val card = MaterialTheme.colorScheme.surfaceContainerHigh

    Surface(
        color = card,
        shape = RoundedCornerShape(16.dp),
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics { contentDescription = "$count. $summary. $showLabel" },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // At most four faces: the pile says who, the line beside it says
            // how many.
            val faces = senders.take(4)
            Box(modifier = Modifier.size(width = (32 + 22 * (faces.size - 1)).dp, height = 32.dp)) {
                faces.forEachIndexed { index, sender ->
                    // A ring in the card's colour between overlapping faces,
                    // drawn as a gap around the avatar rather than on it: the
                    // avatar paints its own circle over anything beneath.
                    Box(
                        modifier =
                            Modifier.offset(x = (22 * index).dp)
                                .size(32.dp)
                                .border(2.dp, card, CircleShape)
                                .padding(2.dp)
                    ) {
                        PlMailAvatar(
                            seed = sender.address,
                            label = sender.name.firstOrNull()?.uppercase().orEmpty(),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = count,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Icon(
                imageVector = Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
