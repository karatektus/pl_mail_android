package de.plmail.feature.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.data.ApplicationScope
import de.plmail.core.data.WidgetMailRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * Redraws the widgets when the mail changes: a push, a sync, or something done in the app (#244).
 *
 * All of these happen in this process, so following the tables is enough and nothing is polled.
 */
@Singleton
class WidgetUpdater
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val mail: WidgetMailRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private var following: Job? = null

    /** Called once, from the application object. */
    fun start() {
        if (following?.isActive == true) return

        following = scope.launch {
            mail.changes.conflate().collect {
                runCatching {
                    val placed =
                        GlanceAppWidgetManager(context).getGlanceIds(MailWidget::class.java)
                    if (placed.isNotEmpty()) MailWidget().updateAll(context)
                }
                // A sync writes many rows one after another; once for the lot is enough.
                delay(SETTLE_MILLIS)
            }
        }
    }

    private companion object {
        const val SETTLE_MILLIS = 1_000L
    }
}
