package de.plmail.notifications

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import de.plmail.CalendarActivity
import de.plmail.MainActivity
import de.plmail.TasksActivity
import de.plmail.WidgetSettingsActivity
import de.plmail.core.notifications.MailDestinations
import de.plmail.feature.widget.WidgetDestinations
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What a notification opens, expressed as intents at `MainActivity`.
 *
 * This lives in `:app` because it is the only module that can name the activity — every other one
 * is beneath it. It is also where the flags belong, and they matter more than they look.
 */
@Singleton
class AppMailDestinations
@Inject
constructor(@param:ApplicationContext private val context: Context) :
    MailDestinations, WidgetDestinations {

    override fun openConversation(accountKey: String, threadId: String): PendingIntent =
        activity(ACTION_OPEN_CONVERSATION, accountKey, threadId, "open#$accountKey#$threadId")

    override fun reply(accountKey: String, emailId: String): PendingIntent =
        activity(ACTION_REPLY, accountKey, emailId, "reply#$accountKey#$emailId")

    /**
     * The calendar as its own task, which is what [CalendarActivity] is, opened on [day].
     *
     * Not exported and it does not need to be: this intent is sent by the system on the app's own
     * behalf, with the app's identity. One request code per day: with one for every reminder, as
     * before days were passed, `FLAG_UPDATE_CURRENT` would rewrite the day of every reminder still
     * in the shade to the newest one's.
     */
    override fun openCalendar(day: LocalDate?): PendingIntent =
        PendingIntent.getActivity(
            context,
            CALENDAR_REQUEST + (day?.toEpochDay()?.toInt() ?: 0),
            Intent(context, CalendarActivity::class.java).apply {
                if (day != null) putExtra(CalendarActivity.EXTRA_DAY, day.toString())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /**
     * The tasks as their own app, [TasksActivity], opened on one task. One request code per task,
     * for the reason [openCalendar] gives: a shared one would make every task reminder in the shade
     * open the newest one's task.
     */
    override fun openTask(taskId: String): PendingIntent =
        PendingIntent.getActivity(
            context,
            "task#$taskId".hashCode(),
            Intent(context, TasksActivity::class.java).apply {
                putExtra(TasksActivity.EXTRA_TASK, taskId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /**
     * The intent a conversation notification carries, for starting the mail on one conversation
     * from the app's own screens: the contacts as their own app open a contact's email with it.
     */
    fun conversationIntent(accountKey: String, threadId: String): Intent =
        intent(ACTION_OPEN_CONVERSATION, accountKey, threadId)

    override fun conversation(accountKey: String, threadId: String): Intent =
        conversationIntent(accountKey, threadId)

    override fun mail(): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    override fun list(key: String): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_LIST)
            .putExtra(EXTRA_LIST, key)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** In a task of its own, so that choosing ends back on the home screen and not in the mail. */
    override fun choose(appWidgetId: Int): Intent =
        Intent(context, WidgetSettingsActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    /** An empty `mailto:`, which the activity already answers with the composer. */
    override fun compose(): Intent =
        Intent(Intent.ACTION_SENDTO, "mailto:".toUri(), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun intent(action: String, accountKey: String, objectId: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            this.action = action
            putExtra(EXTRA_ACCOUNT, accountKey)
            putExtra(EXTRA_OBJECT, objectId)
            // The activity is singleTask, so a tap while the app is already
            // open must reach the running instance rather than stack a
            // second copy of the mailbox. CLEAR_TOP with SINGLE_TOP is what
            // routes it into onNewIntent instead.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

    private fun activity(
        action: String,
        accountKey: String,
        objectId: String,
        requestKey: String,
    ): PendingIntent {
        val intent = intent(action, accountKey, objectId)

        return PendingIntent.getActivity(
            context,
            // Distinct per conversation. The system compares request code,
            // component and action -- never the extras -- so a shared code
            // silently makes every notification in the shade open whichever
            // conversation was posted first.
            requestKey.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class NotificationDestinationsModule {

    @Binds @Singleton abstract fun destinations(real: AppMailDestinations): MailDestinations

    @Binds @Singleton abstract fun widgetDestinations(real: AppMailDestinations): WidgetDestinations
}

/** What a notification asked for, once the activity has read its intent. */
sealed interface NotificationRequest {
    data class OpenConversation(val accountKey: String, val threadId: String) : NotificationRequest

    data class Reply(val accountKey: String, val emailId: String) : NotificationRequest

    /** A list by its [de.plmail.core.data.MailView] key, from the widget's title. */
    data class OpenList(val key: String) : NotificationRequest
}

/**
 * The request an intent carries, or null when it is an ordinary launch.
 *
 * Reading it here rather than in the activity keeps the extras' names in one file with the code
 * that writes them — two copies of a string key is exactly how a notification comes to open the
 * inbox instead of the conversation, silently and only in release.
 */
fun Intent.notificationRequest(): NotificationRequest? {
    if (action == ACTION_OPEN_LIST) {
        return getStringExtra(EXTRA_LIST)?.let(NotificationRequest::OpenList)
    }

    val account = getStringExtra(EXTRA_ACCOUNT) ?: return null
    val objectId = getStringExtra(EXTRA_OBJECT) ?: return null

    return when (action) {
        ACTION_OPEN_CONVERSATION -> NotificationRequest.OpenConversation(account, objectId)
        ACTION_REPLY -> NotificationRequest.Reply(account, objectId)
        else -> null
    }
}

private const val ACTION_OPEN_CONVERSATION = "de.plmail.OPEN_CONVERSATION"
private const val ACTION_REPLY = "de.plmail.REPLY"
private const val ACTION_OPEN_LIST = "de.plmail.OPEN_LIST"
private const val EXTRA_LIST = "list"
private const val EXTRA_ACCOUNT = "account"
private const val EXTRA_OBJECT = "object"
private const val CALENDAR_REQUEST = 0x63616c
