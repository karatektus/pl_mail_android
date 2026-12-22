package de.plmail.feature.widget

import android.appwidget.AppWidgetManager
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
import androidx.glance.appwidget.LocalAppWidgetOptions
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
import de.plmail.core.data.MailCategory
import de.plmail.core.data.WidgetMail
import de.plmail.core.data.WidgetPlace
import de.plmail.core.database.ThreadEntity
import de.plmail.core.ui.R as UiR
import de.plmail.core.ui.asListDate

/** What the widget says for [mail], or that there is no server yet where it is null. */
@Composable
internal fun WidgetContent(
    mail: WidgetMail?,
    destinations: WidgetDestinations,
    appWidgetId: Int,
) {
    val context = LocalContext.current

    Column(
        modifier =
            GlanceModifier.fillMaxSize()
                .appWidgetBackground()
                .background(GlanceTheme.colors.widgetBackground)
                .cornerRadius(android.R.dimen.system_app_widget_background_radius)
                .padding(horizontal = 12.dp)
    ) {
        Header(mail?.place, destinations, appWidgetId)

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
private fun Header(
    place: WidgetPlace?,
    destinations: WidgetDestinations,
    appWidgetId: Int,
) {
    val context = LocalContext.current
    val isNarrow = LocalSize.current.width < MailWidget.SHORT.width
    val title = place?.title(context) ?: context.getString(R.string.widget_name)

    Row(
        modifier = GlanceModifier.fillMaxWidth().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier.defaultWeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isLong =
                maxOf(title.width(context), place?.account?.width(context) ?: 0f) >
                    widgetWidth() - AROUND_THE_NAME

            // The name opens the list it names; only what follows it changes the list. A long
            // name takes what is left and is cut, or it would push the arrow out of the row.
            Row(
                modifier =
                    (if (isLong) GlanceModifier.defaultWeight() else GlanceModifier)
                        .height(48.dp)
                        .clickable(
                            actionStartActivity(
                                place?.let { destinations.list(it.key) } ?: destinations.mail()
                            )
                        ),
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
                    TitleText(title)
                    place?.account?.let { Secondary(it) }
                }
            }
            if (place != null) {
                Row(
                    modifier =
                        GlanceModifier.height(48.dp)
                            .clickable(actionStartActivity(destinations.choose(appWidgetId)))
                            .padding(start = 8.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (place.unread > 0) TitleText("%d".format(place.unread))
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_expand),
                        contentDescription = context.getString(R.string.widget_choose),
                        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                        modifier = GlanceModifier.size(width = 32.dp, height = 24.dp),
                    )
                }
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
private fun TitleText(text: String) {
    Text(
        text = text,
        maxLines = 1,
        style =
            TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            ),
    )
}

/**
 * About how wide this is as a title, in dp. A guess on the wide side: a widget cannot measure text,
 * and has only to know whether the name may be too long for its row.
 */
private fun String.width(context: Context): Float =
    sumOf { if (it.code < FIRST_WIDE_CHARACTER) 9 else 16 }.toFloat() *
        context.resources.configuration.fontScale

/**
 * The widget's own width in dp, upright. Not [LocalSize], which is the least of the sizes the
 * launcher picks a layout by, and called every name long.
 */
@Composable
private fun widgetWidth(): Float =
    LocalAppWidgetOptions.current
        .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        .takeIf { it > 0 }
        ?.toFloat() ?: LocalSize.current.width.value

/** The icon, the number, the arrow, the compose button and the widget's own padding, in dp. */
private const val AROUND_THE_NAME = 180

/** Where Hangul starts, and the scripts drawn in full squares after it. */
private const val FIRST_WIDE_CHARACTER = 0x1100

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

/** The list's name, as the app titles it: the inbox before its tab only where there are several. */
internal fun WidgetPlace.title(context: Context): String {
    val tabName = tabName(context) ?: return listName(context)

    return if (view.inbox == null) tabName else "${listName(context)} · $tabName"
}

internal fun WidgetPlace.tabName(context: Context): String? = tab?.let {
    when (it.builtIn) {
        MailCategory.PRIMARY -> context.getString(R.string.widget_primary)
        MailCategory.SOCIAL -> context.getString(R.string.widget_social)
        MailCategory.PROMOTIONS -> context.getString(R.string.widget_promotions)
        MailCategory.UPDATES -> context.getString(R.string.widget_updates)
        MailCategory.FORUMS -> context.getString(R.string.widget_forums)
        null -> it.name ?: it.key
    }
}

/** In the drawer's words: this app's for what the server keeps in every account, else its name. */
internal fun WidgetPlace.listName(context: Context): String =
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
