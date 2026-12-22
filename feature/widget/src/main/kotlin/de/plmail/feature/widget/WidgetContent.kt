package de.plmail.feature.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.components.CircleIconButton
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import de.plmail.core.data.WidgetMail
import de.plmail.core.data.WidgetPlace
import de.plmail.core.database.ThreadEntity
import de.plmail.core.ui.R as UiR
import de.plmail.core.ui.asListDate

/** What the widget says for [mail], or that there is no server yet where it is null. */
@Composable
internal fun WidgetContent(mail: WidgetMail?, destinations: WidgetDestinations) {
    val context = LocalContext.current

    Column(
        modifier =
            GlanceModifier.fillMaxSize()
                .appWidgetBackground()
                .background(GlanceTheme.colors.widgetBackground)
                .cornerRadius(android.R.dimen.system_app_widget_background_radius)
                .padding(horizontal = 12.dp)
    ) {
        Header(mail?.place, destinations)

        when {
            mail == null -> Message(context.getString(R.string.widget_not_connected), destinations)
            mail.rows.isEmpty() -> Message(context.getString(R.string.widget_empty), destinations)
            else ->
                LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                    items(mail.rows, itemId = { it.uid.hashCode().toLong() }) { row ->
                        MailRow(row, destinations)
                    }
                }
        }
    }
}

@Composable
private fun Header(place: WidgetPlace?, destinations: WidgetDestinations) {
    val context = LocalContext.current
    val isNarrow = LocalSize.current.width < MailWidget.SHORT.width
    val title = place?.title(context) ?: context.getString(R.string.widget_name)

    Row(
        modifier = GlanceModifier.fillMaxWidth().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier =
                GlanceModifier.defaultWeight().clickable(actionStartActivity(destinations.mail())),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isNarrow) {
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_mail),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
                    modifier = GlanceModifier.size(24.dp),
                )
                Spacer(GlanceModifier.width(8.dp))
            }
            Column {
                Text(
                    text =
                        if (place != null && place.unread > 0) {
                            context.getString(R.string.widget_title_unread, title, place.unread)
                        } else {
                            title
                        },
                    maxLines = 1,
                    style =
                        TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                )
                place?.account?.let { Secondary(it) }
            }
        }
        CircleIconButton(
            imageProvider = ImageProvider(R.drawable.ic_widget_compose),
            contentDescription = context.getString(R.string.widget_compose),
            onClick = actionStartActivity(destinations.compose()),
            backgroundColor = GlanceTheme.colors.primary,
            contentColor = GlanceTheme.colors.onPrimary,
            modifier = GlanceModifier.size(48.dp),
        )
    }
}

@Composable
private fun Message(text: String, destinations: WidgetDestinations) {
    Box(
        modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(destinations.mail())),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp),
        )
    }
}

/** A conversation: whole in a tall widget, its sender and subject alone in a small one. */
@Composable
private fun MailRow(row: ThreadEntity, destinations: WidgetDestinations) {
    val context = LocalContext.current
    val size = LocalSize.current
    val isNarrow = size.width < MailWidget.SHORT.width
    val isTall = size.height >= MailWidget.TALL.height
    val sender = row.participantsSummary.ifBlank { row.participantsAddress.orEmpty() }
    val weight = if (row.isUnread) FontWeight.Bold else FontWeight.Normal
    val subject =
        row.subject?.takeIf { it.isNotBlank() } ?: context.getString(UiR.string.no_subject)

    Row(
        modifier =
            GlanceModifier.fillMaxWidth()
                .padding(vertical = 6.dp)
                .clickable(
                    actionStartActivity(destinations.conversation(row.accountKey, row.threadId))
                )
                // The weight says it to the eye alone.
                .semantics {
                    contentDescription =
                        listOfNotNull(
                                context.getString(R.string.widget_unread).takeIf { row.isUnread },
                                sender,
                                subject,
                                row.latestReceivedAt.asListDate(),
                            )
                            .joinToString(", ")
                },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!isNarrow) {
            Box(
                modifier =
                    GlanceModifier.size(36.dp)
                        .cornerRadius(18.dp)
                        .background(GlanceTheme.colors.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initials(sender),
                    maxLines = 1,
                    style =
                        TextStyle(
                            color = GlanceTheme.colors.onSecondaryContainer,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                )
            }
            Spacer(GlanceModifier.width(12.dp))
        }
        Column(modifier = GlanceModifier.defaultWeight()) {
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Primary(sender, weight, GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(8.dp))
                Secondary(row.latestReceivedAt.asListDate())
            }
            Primary(subject, weight)
            if (isTall && row.snippet.isNotBlank()) Secondary(row.snippet)
        }
    }
}

@Composable
private fun Primary(
    text: String,
    weight: FontWeight,
    modifier: GlanceModifier = GlanceModifier,
) {
    Text(
        text = text,
        maxLines = 1,
        modifier = modifier,
        style =
            TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 14.sp,
                fontWeight = weight,
            ),
    )
}

@Composable
private fun Secondary(text: String) {
    Text(
        text = text,
        maxLines = 1,
        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
    )
}

/** Of the first two words that start with a letter or digit, so "Kim, Lea" is "KL". */
internal fun initials(name: String): String =
    name
        .substringBefore('@')
        .split(' ', ',')
        .mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
        .take(2)
        .joinToString("")
        .uppercase()
        .ifEmpty { "?" }

/** In the drawer's words: this app's for what the server keeps in every account, else its name. */
internal fun WidgetPlace.title(context: Context): String =
    when (role) {
        "flagged" -> R.string.widget_flagged
        "snoozed" -> R.string.widget_snoozed
        "sent" -> R.string.widget_sent
        "drafts" -> R.string.widget_drafts
        "archive" -> R.string.widget_archive
        "junk" -> R.string.widget_junk
        "trash" -> R.string.widget_trash
        else -> null
    }?.let(context::getString)
        ?: name
        ?: context.getString(if (isOther) R.string.widget_other else R.string.widget_inbox)
