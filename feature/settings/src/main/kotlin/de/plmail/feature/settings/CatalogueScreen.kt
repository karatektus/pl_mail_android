package de.plmail.feature.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import de.plmail.core.data.SettingOutcome
import de.plmail.core.data.SettingsCatalogue
import de.plmail.core.designsystem.PaneTone
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.methods.SettingsAreaNode
import de.plmail.jmap.methods.SettingsPageNode
import de.plmail.jmap.methods.UserSetting
import kotlinx.serialization.json.JsonElement

/**
 * What a catalogue page needs beside the catalogue: where a value goes, what became of the last
 * one, and this app's own editors.
 */
internal class CatalogueActions(
    val problems: Map<String, SettingOutcome>,
    val onSet: (id: String, value: JsonElement) -> Unit,
    /** This app's editor for a setting, or null where only the web has one. */
    val editor: (UserSetting) -> (() -> Unit)?,
    val openUrl: (String) -> Unit,
)

/** Every area of the web, or what a search over all of them finds. */
@Composable
internal fun CatalogueAreasPage(
    catalogue: SettingsCatalogue,
    query: String,
    onQuery: (String) -> Unit,
    actions: CatalogueActions,
    onArea: (SettingsAreaNode) -> Unit,
    onBack: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_all), onBack = onBack) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text(stringResource(R.string.settings_search)) },
            leadingIcon = {
                Icon(Icons.Outlined.Search, contentDescription = null)
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (query.isBlank()) {
            Group {
                catalogue.areas
                    .filter { catalogue.shownPages(it).isNotEmpty() }
                    .forEach { area ->
                        SettingsRow(
                            icon = areaIcon(area.id),
                            title = area.label,
                            onClick = { onArea(area) },
                        )
                    }
            }
        } else {
            SearchResults(catalogue, query, actions)
        }
    }
}

/** Each hit is the setting itself, under where it lives, so it can be changed where it is found. */
@Composable
private fun SearchResults(
    catalogue: SettingsCatalogue,
    query: String,
    actions: CatalogueActions,
) {
    val found = catalogue.search(query)

    if (found.isEmpty()) {
        Text(
            text = stringResource(R.string.settings_search_none, query.trim()),
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkMuted,
        )
        return
    }

    found
        .groupBy { it.area to it.page }
        .forEach { (place, settings) ->
            val (areaId, pageId) = place
            val area = catalogue.area(areaId)
            val page = catalogue.page(areaId, pageId)

            Group(
                heading = listOfNotNull(area?.label, page?.label).distinct().joinToString(" · ")
            ) {
                CatalogueRows(settings, actions)
            }
        }
}

@Composable
internal fun CatalogueAreaPage(
    catalogue: SettingsCatalogue,
    area: SettingsAreaNode,
    onPage: (SettingsPageNode) -> Unit,
    onBack: () -> Unit,
) {
    SettingsPage(title = area.label, onBack = onBack) {
        Group {
            catalogue.shownPages(area).forEach { page ->
                SettingsRow(
                    icon = areaIcon(area.id),
                    title = page.label,
                    onClick = { onPage(page) },
                )
            }
        }
    }
}

/** A page of the web: its cards as groups, each setting drawn by its type. */
@Composable
internal fun CataloguePage(
    catalogue: SettingsCatalogue,
    page: SettingsPageNode,
    actions: CatalogueActions,
    onBack: () -> Unit,
    /** Something this phone has to add about the page, over its cards. */
    note: String? = null,
) {
    SettingsPage(title = page.label, onBack = onBack) {
        note?.let { Note(it, PaneTone.INFO) }

        page.cards.forEach { card ->
            val settings = catalogue.shown(page, card.id)
            if (settings.isNotEmpty()) {
                // A card that is one row of its own name says it once.
                val named = settings.size > 1 || settings.single().label != card.label
                Group(heading = card.label.takeIf { named && it.isNotBlank() }) {
                    CatalogueRows(settings, actions)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CatalogueRows(settings: List<UserSetting>, actions: CatalogueActions) {
    settings.forEach { setting -> CatalogueRow(setting, actions) }
}

private fun areaIcon(id: String): ImageVector =
    when (id) {
        "account" -> Icons.Outlined.Person
        "general" -> Icons.Outlined.Tune
        "mail_accounts" -> Icons.Outlined.AlternateEmail
        "inbox" -> Icons.Outlined.Inbox
        "search" -> Icons.Outlined.Search
        "reading_writing" -> Icons.Outlined.Edit
        "calendar_contacts" -> Icons.Outlined.CalendarMonth
        "assistant" -> Icons.Outlined.AutoAwesome
        "integrations" -> Icons.Outlined.Extension
        else -> Icons.Outlined.Settings
    }
