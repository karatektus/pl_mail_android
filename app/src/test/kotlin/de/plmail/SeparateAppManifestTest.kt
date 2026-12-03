package de.plmail

import de.plmail.AppSeparateAppIcons.Companion.activity
import de.plmail.AppSeparateAppIcons.Companion.alias
import de.plmail.core.data.SeparateApp
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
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
    fun `each alias exists and is off until asked for`() = forEachApp { app ->
        val alias = alias(app)

        // Absent means default, and the default for a component with an intent
        // filter is enabled -- which would ship a second icon to every install.
        assertEquals(
            "false",
            alias.android("enabled"),
            "$app: the alias must be disabled in the manifest; the settings toggle enables it",
        )

        // The launcher is another app, so this one has to be true. It is the
        // alias's flag that the permission check reads, which is why the
        // activity behind it can stay unexported.
        assertEquals("true", alias.android("exported"), "$app")

        assertEquals(
            app.activity.name,
            alias.android("targetActivity"),
            "$app: the alias must point at the activity that owns its task",
        )
    }

    @Test
    fun `each alias is a launcher entry in its own right`() = forEachApp { app ->
        val filters =
            alias(app).children("intent-filter").map { filter ->
                filter.children("action").map { it.android("name") } to
                    filter.children("category").map { it.android("name") }
            }

        assertTrue(
            filters.any { (actions, categories) ->
                "android.intent.action.MAIN" in actions &&
                    "android.intent.category.LAUNCHER" in categories
            },
            "$app: the alias must carry MAIN + LAUNCHER or no launcher will draw it: $filters",
        )
    }

    @Test
    fun `each alias carries its own label and its own icon`() {
        val aliases = SeparateApp.entries.map(::alias)

        // Resolved to resource references rather than literals at this stage,
        // so what is asserted is that each has its own and not the app's, and
        // not one another's.
        aliases.forEach { alias ->
            assertNotNull(alias.android("label"))
            assertNotEquals(
                "@string/app_name",
                alias.android("label"),
                "a second icon labelled plMail is two icons called plMail",
            )
            assertNotEquals("@mipmap/ic_launcher", alias.android("icon"))
            assertNotEquals("@mipmap/ic_launcher_round", alias.android("roundIcon"))
        }

        assertEquals(aliases.size, aliases.map { it.android("label") }.toSet().size)
        assertEquals(aliases.size, aliases.map { it.android("icon") }.toSet().size)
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
        // Asserted as literals because the expansion is the platform's and
        // happens well after this file is written.
        assertEquals(listOf(":calendar", ":tasks", ":contacts"), affinities)

        // The mail keeps the default, which is the applicationId itself, and no
        // two separate apps share one either: without that, opening tasks would
        // bring an open calendar forward instead.
        assertTrue(mail.android("taskAffinity") !in affinities)

        forEachApp { app ->
            val activity = activity(app.activity.name)

            // singleTask, so each icon brings its own task forward rather than
            // stacking a second copy, and the affinity above is what keeps "its
            // own" true.
            assertEquals("singleTask", activity.android("launchMode"), "$app")

            // Not exported. The launcher never names it -- it names the alias,
            // and the alias's own exported flag is what is checked.
            assertEquals("false", activity.android("exported"), "$app")
        }
    }

    @Test
    fun `each alias is declared after the activity it targets`() = forEachApp { app ->
        // A manifest requirement rather than a style: the merger and the
        // platform both resolve targetActivity against what has already been
        // read, and an alias above its target is a build that fails somewhere
        // less obvious than here.
        val components = application().children().map { it.tagName to it.android("name") }
        val target = components.indexOf("activity" to app.activity.name)
        val alias = components.indexOf("activity-alias" to app.alias)

        assertTrue(target in 0..<alias, "$app: expected the activity before the alias")
    }

    @Test
    fun `the aliases belong to this build's application id`() {
        // The aliases' class names are fixed to the namespace while the package
        // they are switched under is the applicationId. This suite runs once per
        // variant, so this is where the two are seen to differ on the flavours
        // where they do -- on google they do not even share a prefix.
        assertEquals(BuildConfig.APPLICATION_ID, applicationId)
        forEachApp { app ->
            assertTrue(app.alias.startsWith("$NAMESPACE."), "expected $app under $NAMESPACE")
        }
    }

    private fun forEachApp(check: (SeparateApp) -> Unit) = SeparateApp.entries.forEach(check)

    private fun application(): Element =
        manifest.children("application").singleOrNull()
            ?: error("expected exactly one <application> in the merged manifest")

    /**
     * The alias by the name [AppSeparateAppIcons] switches at runtime. Found by that name, so this
     * is also what keeps the constants and the manifest from drifting apart.
     */
    private fun alias(app: SeparateApp): Element =
        application().children("activity-alias").singleOrNull { it.android("name") == app.alias }
            ?: error("no <activity-alias> named ${app.alias}")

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
