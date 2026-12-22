package de.plmail

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import de.plmail.core.data.AppLocaleOverride
import de.plmail.feature.widget.WidgetSettingsScreen

/** The page the launcher opens for one mail widget (#244), in the app's own look. */
@AndroidEntryPoint
class WidgetSettingsActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleOverride.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val widget =
            intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            )
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)

        // Leaving without a choice puts no widget on the home screen.
        setResult(RESULT_CANCELED, result)

        if (widget == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            PlMailAppTheme {
                WidgetSettingsScreen(
                    appWidgetId = widget,
                    onStored = {
                        setResult(RESULT_OK, result)
                        finish()
                    },
                )
            }
        }
    }
}
