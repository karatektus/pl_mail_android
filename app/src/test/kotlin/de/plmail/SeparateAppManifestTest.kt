package de.plmail

import de.plmail.AppSeparateAppIcons.Companion.activity
import de.plmail.core.data.SeparateApp
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

/**
 * The separate apps' launcher aliases, read out of the manifest the build actually produces.
 *
 * **Every claim the feature rests on is a manifest attribute**, and every one of them fails
 * silently. An alias that inherits the wrong task affinity still launches; an alias left enabled
 * ships a second icon to everybody; a `targetActivity` pointed at the wrong class resolves at
 * install time and not at build time. None of that is visible from Kotlin, and the only place the
 * pieces exist together is the merged manifest — the flavour manifests, the library manifests and
 * `src/main`'s are three files until the merger has run.
 *
 * So this reads the merged file rather than the source one. It is found through
 * `com.android.tools.test_config.properties`, which AGP writes onto the unit-test classpath when
 * `isIncludeAndroidResources` is on and which is what Robolectric itself uses to find the same
 * file. That indirection is the point: the path it names is per variant, so this suite runs four
 * times over four merged manifests and the two flavours are checked rather than assumed to match.
 */
class SeparateAppManifestTest {

    private val manifest: Element by lazy {
        val config =
            checkNotNull(javaClass.classLoader?.getResourceAsStream(TEST_CONFIG)) {
                "No $TEST_CONFIG on the test classpath. " +
                    "android.testOptions.unitTests.isIncludeAndroidResources must be on."
            }

        val properties = config.use { Properties().apply { load(it) } }
        val path =
            checkNotNull(properties.getProperty("android_merged_manifest")) {
                "$TEST_CONFIG names no android_merged_manifest"
            }

        // The path AGP writes is relative to the module directory, which is what
        // Gradle sets a test task's working directory to. Resolved rather than
        // assumed absolute, so this does not silently start looking in whatever
        // directory a future runner happens to start in.
        val file = File(path).absoluteFile
        assertTrue(file.isFile, "expected a merged manifest at $file")

        DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
            .documentElement
    }

    private val applicationId: String by lazy { manifest.getAttribute("package") }

    @Test
    fun `every app has an alias in every paint of the seal`() {
        val paints = LauncherIcon.all.filter { it.motif == SEAL }.map { it.paint }.toSet()

        forEachApp { app ->
            assertEquals(
                paints,
                SeparateAppIcon.all.filter { it.app == app }.map { it.paint }.toSet(),
                "$app",
            )
        }

        // And the table and the manifest agree, alias for alias, both ways.
        assertEquals(
            SeparateAppIcon.all.map { it.alias }.toSet(),
            separateAliases().map { it.android("name") }.toSet(),
        )
    }

    @Test
    fun `the calendar in the seal's own colours keeps the alias name it shipped with`() {
        // A phone that switched the calendar icon on before there were paints has
        // CalendarLauncher enabled, stored against that name. Renamed, the icon
        // would vanish in the update.
        assertEquals(
            "$NAMESPACE.CalendarLauncher",
            SeparateAppIcon.of(SeparateApp.CALENDAR, LauncherIcon.ORIGINAL).alias,
        )
    }

    @Test
    fun `every alias is off until asked for, exported, and opens its app`() {
        SeparateAppIcon.all.forEach { icon ->
            val alias = alias(icon)

            // Absent means default, and the default for a component with an intent
            // filter is enabled -- which would ship a second icon to every install.
            assertEquals("false", alias.android("enabled"), icon.alias)

            // The launcher is another app, so this one has to be true. It is the
            // alias's flag that the permission check reads, which is why the
            // activity behind it can stay unexported.
            assertEquals("true", alias.android("exported"), icon.alias)

            assertEquals(icon.app.activity.name, alias.android("targetActivity"), icon.alias)

            val filters =
                alias.children("intent-filter").map { filter ->
                    filter.children("action").map { it.android("name") } to
                        filter.children("category").map { it.android("name") }
                }
            assertTrue(
                filters.any { (actions, categories) ->
                    "android.intent.action.MAIN" in actions &&
                        "android.intent.category.LAUNCHER" in categories
                },
                "${icon.alias} must carry MAIN + LAUNCHER or no launcher will draw it: $filters",
            )
        }
    }

    @Test
    fun `every alias carries its app's label and an icon of its own`() {
        SeparateAppIcon.all.forEach { icon ->
            val alias = alias(icon)
            val app = icon.app.name.lowercase()

            assertEquals("@string/${app}_app_name", alias.android("label"), icon.alias)
            assertEquals(
                "@mipmap/ic_launcher_${app}_${icon.paint.replace('-', '_')}",
                alias.android("icon"),
                icon.alias,
            )
            assertEquals(alias.android("icon"), alias.android("roundIcon"), icon.alias)
        }
    }

    @Test
    fun `each opens in a task of its own`() {
        val mail = activity("$NAMESPACE.MainActivity")
        val affinities =
            SeparateApp.entries.map { activity(it.activity.name).android("taskAffinity") }

        // A leading colon, so the affinity is expanded against the applicationId
        // at install time: de.plmail:calendar for foss and
        // de.pluetzner.plmail:calendar for the other, with .debug folded in. Two
        // flavours side by side on one device therefore cannot share a task.
        assertEquals(listOf(":calendar", ":tasks", ":contacts"), affinities)

        // The mail keeps the default, which is the applicationId itself, and no
        // two separate apps share one either: without that, opening tasks would
        // bring an open calendar forward instead.
        assertTrue(mail.android("taskAffinity") !in affinities)

        forEachApp { app ->
            val activity = activity(app.activity.name)

            // singleTask, so each icon brings its own task forward rather than
            // stacking a second copy.
            assertEquals("singleTask", activity.android("launchMode"), "$app")

            // Not exported. The launcher names an alias, or a shortcut this app
            // published, and both start it as this app.
            assertEquals("false", activity.android("exported"), "$app")
        }
    }

    @Test
    fun `every alias is declared after the activity it targets`() {
        // The platform's parser resolves targetActivity only against activities
        // it has already read. The aliases arrive from an overlay, and the merger
        // moves each after its target; this is what says it still does.
        val components = application().children().map { it.tagName to it.android("name") }

        SeparateAppIcon.all.forEach { icon ->
            val target = components.indexOf("activity" to icon.app.activity.name)
            val alias = components.indexOf("activity-alias" to icon.alias)

            assertTrue(target in 0..<alias, "${icon.alias}: expected the activity before it")
        }
    }

    @Test
    fun `the aliases belong to this build's application id`() {
        // The aliases' class names are fixed to the namespace while the package
        // they are switched under is the applicationId. This suite runs once per
        // variant, so this is where the two are seen to differ.
        assertEquals(BuildConfig.APPLICATION_ID, applicationId)
        SeparateAppIcon.all.forEach { icon ->
            assertTrue(icon.alias.startsWith("$NAMESPACE."), "expected ${icon.alias} under it")
        }
    }

    private fun forEachApp(check: (SeparateApp) -> Unit) = SeparateApp.entries.forEach(check)

    private fun separateAliases(): List<Element> =
        application().children("activity-alias").filter { alias ->
            SeparateApp.entries.any { alias.android("targetActivity") == it.activity.name }
        }

    private fun application(): Element =
        manifest.children("application").singleOrNull()
            ?: error("expected exactly one <application> in the merged manifest")

    /** The alias by the name [AppSeparateAppIcons] switches at runtime. */
    private fun alias(icon: SeparateAppIcon): Element =
        application().children("activity-alias").singleOrNull { it.android("name") == icon.alias }
            ?: error("no <activity-alias> named ${icon.alias}")

    private fun activity(name: String): Element =
        application().children("activity").singleOrNull { it.android("name") == name }
            ?: error("no <activity> named $name")

    /** An attribute in the Android namespace, or null when it is not declared at all. */
    private fun Element.android(name: String): String? = getAttributeNodeNS(ANDROID, name)?.value

    private fun Element.children(tag: String? = null): List<Element> =
        (0..<childNodes.length)
            .map { childNodes.item(it) }
            .filterIsInstance<Element>()
            .filter { tag == null || it.tagName == tag }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"

        /**
         * The module's namespace, which is what `android:name=".Foo"` resolves against, and
         * deliberately not `BuildConfig.APPLICATION_ID`: those two are the same string in the foss
         * debug build and differ in the other three.
         */
        const val NAMESPACE = "de.plmail"

        /** The motif whose paints the separate apps wear. */
        const val SEAL = "wax-seal"

        /**
         * A path and not a dotted name. The file is `test_config.properties` inside the
         * `com/android/tools` package, and asking the class loader for
         * `com.android.tools.test_config.properties` finds nothing at all — quietly, because a
         * missing resource is a null rather than an error. Robolectric reads the same file by the
         * same path.
         */
        const val TEST_CONFIG = "com/android/tools/test_config.properties"
    }
}
