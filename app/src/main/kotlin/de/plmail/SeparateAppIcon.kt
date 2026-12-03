package de.plmail

import androidx.annotation.DrawableRes
import de.plmail.core.data.SeparateApp

/**
 * One separate app in one paint: the alias that shows it on the home screen, and its icon.
 *
 * The icons are generated — the wax seal with the app's glyph, once per paint of the seal; see
 * `LauncherIconsConventionPlugin` — so each app has an alias per paint, and at most one of them is
 * enabled at a time: the one in the paint the mail's own icon is wearing. [mipmap] is what the
 * long-press shortcuts wear too, so a shortcut and the icon beside it are the same picture.
 */
data class SeparateAppIcon(
    val app: SeparateApp,
    val paint: String,
    val alias: String,
    @param:DrawableRes val mipmap: Int,
) {
    companion object {

        /**
         * Every separate app's icon in this build, one per alias.
         *
         * Lazy, and the three below with it: the generated table that holds these is initialised
         * by the same class initialiser that constructs them, so a plain read here would see the
         * table half-built — null — the first time anything touched a `SeparateAppIcon`.
         */
        val all: List<SeparateAppIcon> by lazy { SEPARATE_APP_ICONS }

        private val byPair by lazy { all.associateBy { it.app to it.paint } }

        private val byAlias by lazy { all.associateBy { it.alias } }

        /**
         * [app] in [paint], or in the seal's own colours when this build has no such paint.
         *
         * The paint comes from the mail's icon, which can be the pl mark — whose paints are the
         * seal's minus `original` — or a paint added on the server after this build shipped. Never
         * null, for the reason `LauncherIcon.resolve` gives: the answer switches an icon, so "not
         * known" has to end at a real one.
         */
        fun of(app: SeparateApp, paint: String?): SeparateAppIcon =
            paint?.let { byPair[app to it] } ?: byPair.getValue(app to LauncherIcon.ORIGINAL)

        /** The icon an alias name belongs to, or null for any other component. */
        fun byAlias(alias: String?): SeparateAppIcon? = byAlias[alias]
    }
}
