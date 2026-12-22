package de.plmail.feature.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import de.plmail.core.data.WidgetMailRepository
import kotlinx.coroutines.flow.map

/** Where a tap on the widget goes. `:app` answers, being the one module that knows its activity. */
interface WidgetDestinations {
    fun mail(): Intent

    fun compose(): Intent

    /** The mail, on the list a [de.plmail.core.data.WidgetPlace.key] names. */
    fun list(key: String): Intent

    /** The page that picks what this one widget shows. */
    fun choose(appWidgetId: Int): Intent

    fun conversation(accountKey: String, threadId: String): Intent
}

/** Glance builds the widget itself, so its dependencies are fetched rather than injected. */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface WidgetEntryPoint {
    fun mail(): WidgetMailRepository

    fun destinations(): WidgetDestinations
}

/**
 * The mail widget (#244).
 *
 * Read once before the first frame, so a widget that is redrawn shows mail and not a placeholder,
 * and followed for as long as Glance keeps the session. After that [WidgetUpdater] asks for a new
 * one when the mail changes.
 */
class MailWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition

    override val sizeMode = SizeMode.Responsive(setOf(NARROW, SHORT, TALL))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry =
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                WidgetEntryPoint::class.java,
            )
        val repository = entry.mail()
        val stored = getAppWidgetState(context, stateDefinition, id)[PLACE]
        val first = repository.read(stored)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)

        provideContent {
            val place = currentState(PLACE)
            val mail by
                remember(place) { repository.changes.map { repository.read(place) } }
                    .collectAsState(first)

            GlanceTheme { WidgetContent(mail, entry.destinations(), appWidgetId) }
        }
    }

    internal companion object {
        /** The list this widget shows, by [de.plmail.core.data.WidgetPlace.key]. */
        val PLACE = stringPreferencesKey("place")

        val NARROW = DpSize(110.dp, 110.dp)
        val SHORT = DpSize(200.dp, 110.dp)
        val TALL = DpSize(200.dp, 240.dp)
    }
}

class MailWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MailWidget()
}
