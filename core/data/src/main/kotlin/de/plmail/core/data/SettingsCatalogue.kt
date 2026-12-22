package de.plmail.core.data

import de.plmail.jmap.methods.SettingsAreaNode
import de.plmail.jmap.methods.SettingsPageNode
import de.plmail.jmap.methods.UserSetting
import java.text.Normalizer
import kotlinx.serialization.json.JsonElement

/** The server's settings as last read, and the version of the server that described them. */
data class SettingsCatalogue(
    val areas: List<SettingsAreaNode>,
    val settings: List<UserSetting>,
    val serverVersion: String? = null,
) {
    fun setting(id: String): UserSetting? = settings.firstOrNull { it.id == id }

    fun area(id: String): SettingsAreaNode? = areas.firstOrNull { it.id == id }

    fun page(areaId: String, id: String): SettingsPageNode? =
        area(areaId)?.pages?.firstOrNull { it.id == id }

    /** What a card draws. A page can be in the tree with nothing on it to show. */
    fun shown(page: SettingsPageNode, cardId: String): List<UserSetting> = settings.filter {
        it.page == page.id && it.card == cardId && it.visible
    }

    fun shownPages(area: SettingsAreaNode): List<SettingsPageNode> =
        area.pages.filter { page ->
            page.visible && settings.any { it.page == page.id && it.visible }
        }

    /**
     * The settings every word of [query] is found in: their own text, and the names of the page and
     * card they are on. Case and accents do not count, so "uberall" finds "Überall".
     */
    fun search(query: String): List<UserSetting> {
        val words = query.foldedForSearch().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()

        return settings.filter { setting ->
            val page = page(setting.area, setting.page)
            val text =
                listOfNotNull(
                        setting.label,
                        setting.hint,
                        setting.keywords,
                        page?.label,
                        page?.cards?.firstOrNull { it.id == setting.card }?.label,
                    )
                    .joinToString(" ")
                    .foldedForSearch()

            setting.visible && page?.visible != false && words.all { it in text }
        }
    }

    internal fun with(id: String, value: JsonElement): SettingsCatalogue =
        copy(settings = settings.map { if (it.id == id) it.copy(value = value) else it })
}

private val MARKS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")

private fun String.foldedForSearch(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(MARKS, "")
        .lowercase()
        .replace(SPACES, " ")
