package de.plmail.feature.widget

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.data.ApplicationScope
import de.plmail.core.data.FeedRepository
import de.plmail.core.data.WidgetMailRepository
import de.plmail.core.data.WidgetPlace
import de.plmail.core.designsystem.PlMailTheme
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Which list one widget shows, chosen when it is placed and again from the launcher (#244). */
@HiltViewModel
class WidgetSettingsViewModel
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    mail: WidgetMailRepository,
    private val feeds: FeedRepository,
    @param:ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {

    val places: StateFlow<List<WidgetPlace>> =
        mail.places.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _chosen = MutableStateFlow<String?>(null)

    /** The list shown now, by key; null for a widget that was never asked. */
    val chosen: StateFlow<String?> = _chosen.asStateFlow()

    fun open(appWidgetId: Int) {
        viewModelScope.launch {
            _chosen.value =
                getAppWidgetState(
                    context,
                    PreferencesGlanceStateDefinition,
                    glanceId(appWidgetId),
                )[MailWidget.PLACE]
        }
    }

    /** [onStored] closes the page; the first page of an unopened list arrives behind it. */
    fun choose(appWidgetId: Int, place: WidgetPlace, onStored: () -> Unit) {
        viewModelScope.launch {
            val id = glanceId(appWidgetId)

            updateAppWidgetState(context, id) { it[MailWidget.PLACE] = place.key }
            MailWidget().update(context, id)
            appScope.launch { runCatching { feeds.prefetch(listOf(place.view)) } }
            onStored()
        }
    }

    private fun glanceId(appWidgetId: Int): GlanceId =
        GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetSettingsScreen(
    appWidgetId: Int,
    onStored: () -> Unit,
    viewModel: WidgetSettingsViewModel = hiltViewModel(),
) {
    val places by viewModel.places.collectAsStateWithLifecycle()
    val chosen by viewModel.chosen.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(appWidgetId) { viewModel.open(appWidgetId) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = PlMailTheme.colors.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.widget_choose)) },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = PlMailTheme.colors.surface,
                        titleContentColor = PlMailTheme.colors.ink,
                    ),
            )
        },
    ) { insets ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(insets)) {
            places
                .groupBy { it.heading(context) }
                .forEach { (heading, group) ->
                    item(key = "#$heading") {
                        Text(
                            text = heading,
                            style = MaterialTheme.typography.titleSmall,
                            color = PlMailTheme.colors.inkMuted,
                            modifier =
                                Modifier.semantics { heading() }
                                    .padding(
                                        start = 16.dp,
                                        top = 16.dp,
                                        end = 16.dp,
                                        bottom = 4.dp,
                                    ),
                        )
                    }
                    items(group, key = { it.key }) { place ->
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable(role = Role.RadioButton) {
                                        viewModel.choose(appWidgetId, place, onStored)
                                    }
                                    .heightIn(min = 56.dp)
                                    .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = place.key == (chosen ?: places.first().key),
                                onClick = null,
                            )
                            Column(modifier = Modifier.padding(start = 16.dp)) {
                                Text(
                                    text = place.tabName(context) ?: place.listName(context),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = PlMailTheme.colors.ink,
                                )
                                place.account?.let {
                                    Text(
                                        text = it,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PlMailTheme.colors.inkMuted,
                                    )
                                }
                            }
                        }
                    }
                }
        }
    }
}

/** What a list is grouped under: the inbox whose tab it is, all of an inbox, or the labels. */
private fun WidgetPlace.heading(context: Context): String =
    when {
        tab != null -> listName(context)
        role == "inbox" -> context.getString(R.string.widget_whole_inbox)
        else -> context.getString(R.string.widget_labels)
    }
