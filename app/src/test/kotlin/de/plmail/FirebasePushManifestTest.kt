package de.plmail

import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.w3c.dom.Element

/**
 * The Firebase delivery path, read out of the manifest the build actually produces.
 *
 * **This suite exists because of a bug that shipped.** `GoogleFcmSupport` completes an FCM switch
 * with `FirebaseMessaging.register()`, and that method begins by asking
 * `GmsRegistrationClient.isV1RegistrationEnabled()`, which reads
 * `firebase_messaging_installation_id_enabled` off `ApplicationInfo.metaData` and returns false
 * when the key is **absent** — it asks `Bundle.containsKey` before `Bundle.getBoolean`. The flavour
 * manifest never declared it, so `register()` failed on its first instruction in every `google`
 * build ever published, `PushTransportManager.startFcm` reported `INIT_FAILED` and left the device
 * on the transport it had, and the symptom was a user who picked Firebase, saw a sentence about a
 * manifest flag, and went on receiving notifications over UnifiedPush. Nothing in Kotlin could have
 * caught it: the gate is a manifest attribute read at runtime through the package manager, and the
 * only artefact where the flavour manifest, `src/main`'s and Firebase's own exist together is the
 * merged one.
 *
 * So this reads the merged manifest, found through `com.android.tools.test_config.properties` the
 * way `CalendarLauncherManifestTest` describes at length. The indirection matters twice over here:
 * the path is per variant, and **the two flavours must disagree**. `google` carries a Firebase
 * service and the flag that arms it; `foss` must carry neither, which is the half that a
 * declaration misplaced into `src/main` would quietly break.
 *
 * Every test below therefore asserts something in both flavours rather than skipping one, because a
 * suite that silently does nothing on `foss` is how the separation stops being true.
 */
class FirebasePushManifestTest {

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

        // Relative to the module directory, which is a test task's working
        // directory. See CalendarLauncherManifestTest.
        val file = File(path).absoluteFile
        assertTrue(file.isFile, "expected a merged manifest at $file")

        DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
            .documentElement
    }

    @Test
    fun `the google build declares the flag that lets register() run at all`() {
        if (!BuildConfig.HAS_GOOGLE_PUSH) {
            // The foss build links no firebase-messaging, so a flag for it here
            // would be a claim about a library that is not in the APK -- and,
            // more to the point, its presence would mean this was declared in
            // src/main, where it would reach a build that cannot use it.
            assertNull(
                applicationMetaData(INSTALLATION_ID),
                "$INSTALLATION_ID must come from the google flavour manifest, not src/main",
            )
            return
        }

        val value =
            assertNotNull(
                applicationMetaData(INSTALLATION_ID),
                "no <meta-data android:name=\"$INSTALLATION_ID\"> in the merged manifest: " +
                    "FirebaseMessaging.register() refuses before any network call and " +
                    "every FCM switch falls back to UnifiedPush",
            )

        // Asserted as the literal string, because that is what AAPT wrote and
        // what `Bundle.getBoolean` will coerce. "1" would also be truthy to a
        // human and is not what the platform reads here.
        assertEquals(
            "true",
            value,
            "the flag must be true; false is as good as absent to isV1RegistrationEnabled",
        )
    }

    @Test
    fun `the flag is declared on the application and not on the service`() {
        val flag = applicationMetaData(INSTALLATION_ID)

        if (!BuildConfig.HAS_GOOGLE_PUSH) {
            assertNull(flag)
            return
        }

        assertNotNull(flag)

        // `isV1RegistrationEnabled` reads
        // `getApplicationInfo(packageName, GET_META_DATA).metaData` -- the
        // *application's* bundle. A meta-data nested in the <service> is a
        // perfectly valid manifest that this code can never see, and it would
        // fail exactly the way no declaration at all does. The assertion above
        // already looks only at direct children of <application>; this one says
        // out loud that the service must not be where it lives.
        val onService = service().children("meta-data").map { it.android("name") }

        assertFalse(
            INSTALLATION_ID in onService,
            "$INSTALLATION_ID on the service is invisible to the package-manager " +
                "lookup that reads it: $onService",
        )
    }

    @Test
    fun `nothing is minted before the user picks Firebase`() {
        if (!BuildConfig.HAS_GOOGLE_PUSH) {
            assertNull(applicationMetaData(AUTO_INIT))
            return
        }

        // The product promise, and the reason the flag above can be set without
        // costing anything: auto-init is what decides whether an install is
        // known to Google at all, and it stays off until GoogleFcmSupport turns
        // it on. Firebase consults the installation-id flag only from inside
        // register/unregister/getToken/deleteToken, so the two are independent
        // and this is the one that must remain false.
        assertEquals(
            "false",
            applicationMetaData(AUTO_INIT),
            "auto-init must stay off: with it on, every install mints a " +
                "Google-held token on first launch, including the ones that never use FCM",
        )
    }

    @Test
    fun `Firebase draws no notification of its own`() {
        if (!BuildConfig.HAS_GOOGLE_PUSH) return

        // plMail sends data-only messages so that nothing reaches the tray
        // before the app has decided whether the user is already looking at
        // that mailbox. These two keys are how a `notification` payload would
        // be drawn on the app's behalf, and declaring either advertises a path
        // that must not exist.
        assertNull(applicationMetaData(DEFAULT_ICON), "a default icon implies a tray path")
        assertNull(applicationMetaData(DEFAULT_CHANNEL))
    }

    @Test
    fun `the messaging service exists in google and nowhere else`() {
        val ours =
            application().children("service").filter {
                it.android("name") == "$NAMESPACE.push.PlMailFirebaseMessagingService"
            }

        if (!BuildConfig.HAS_GOOGLE_PUSH) {
            // The googleImplementation configuration is what keeps Firebase out
            // of this build; a service from it declared here would be a
            // manifest naming a class the APK does not contain.
            assertTrue(ours.isEmpty(), "the foss build must declare no Firebase service")
            return
        }

        val service = ours.singleOrNull() ?: error("expected one PlMailFirebaseMessagingService")

        // Not exported, and deliberately: this one is started through a binding
        // Firebase's own library sets up inside our process, unlike the
        // UnifiedPush receiver that a different app broadcasts to.
        assertEquals("false", service.android("exported"))

        val actions =
            service.children("intent-filter").flatMap { filter ->
                filter.children("action").map { it.android("name") }
            }

        assertTrue(
            "com.google.firebase.MESSAGING_EVENT" in actions,
            "without the MESSAGING_EVENT filter Firebase delivers to its own base " +
                "service and onMessageReceived never runs: $actions",
        )
    }

    @Test
    fun `the UnifiedPush receiver is exported in both builds`() {
        // Here because it is the transport the google build silently fell back
        // to, so the two belong in one suite: if this ever stops being
        // exported, the fallback that masked the bug above goes quiet too, and
        // a distributor will log a successful send either way.
        val receiver =
            application().children("receiver").singleOrNull {
                it.android("name") == "$NAMESPACE.push.PlMailPushReceiver"
            } ?: error("expected one PlMailPushReceiver")

        assertEquals(
            "true",
            receiver.android("exported"),
            "a distributor is a different app; a non-exported receiver cannot hear it",
        )
    }

    private fun application(): Element =
        manifest.children("application").singleOrNull()
            ?: error("expected exactly one <application> in the merged manifest")

    private fun service(): Element =
        application().children("service").singleOrNull {
            it.android("name") == "$NAMESPACE.push.PlMailFirebaseMessagingService"
        } ?: error("expected one PlMailFirebaseMessagingService")

    /**
     * The value of an application-level `<meta-data>`, or null when it is not declared.
     *
     * Direct children only, which is the whole point: that is the set the package manager folds
     * into `ApplicationInfo.metaData`.
     */
    private fun applicationMetaData(name: String): String? =
        application()
            .children("meta-data")
            .singleOrNull { it.android("name") == name }
            ?.android("value")

    /** An attribute in the Android namespace, or null when it is not declared at all. */
    private fun Element.android(name: String): String? = getAttributeNodeNS(ANDROID, name)?.value

    private fun Element.children(tag: String? = null): List<Element> =
        (0..<childNodes.length)
            .map { childNodes.item(it) }
            .filterIsInstance<Element>()
            .filter { tag == null || it.tagName == tag }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"

        /** See CalendarLauncherManifestTest: the namespace, not `BuildConfig.APPLICATION_ID`. */
        const val NAMESPACE = "de.plmail"

        /** See CalendarLauncherManifestTest for why this is a path and not a dotted name. */
        const val TEST_CONFIG = "com/android/tools/test_config.properties"

        const val INSTALLATION_ID = "firebase_messaging_installation_id_enabled"
        const val AUTO_INIT = "firebase_messaging_auto_init_enabled"
        const val DEFAULT_ICON = "com.google.firebase.messaging.default_notification_icon"
        const val DEFAULT_CHANNEL = "com.google.firebase.messaging.default_notification_channel_id"
    }
}
