plugins {
    alias(libs.plugins.plmail.android.library)
    alias(libs.plugins.plmail.android.compose)
    alias(libs.plugins.plmail.android.hilt)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "de.plmail.feature.compose"

    // Robolectric needs the real resources to inflate anything, and Roborazzi
    // is Robolectric with a canvas attached. Without this the composer renders
    // against stubbed resources and every screenshot is blank.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(projects.core.designsystem)
    implementation(projects.core.data)
    implementation(projects.core.database)
    implementation(projects.core.datastore)
    // EmailAddress and the reply/forward composer are this module's vocabulary:
    // the screen draws addresses and the ViewModel asks DraftComposer what a
    // reply should start as.
    implementation(projects.core.jmap)

    // IntentCompat, and nothing else. Reading EXTRA_STREAM off a share means
    // getParcelableExtra, whose untyped overload is deprecated from API 33 --
    // and deprecation is an error in this build -- while the typed one does not
    // exist at minSdk 31. The compat shim is the only spelling that compiles on
    // both, and writing it by hand would be an SDK_INT branch per call site.
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    // The images in a message's text (#153).
    implementation(libs.coil.compose)
    // Only for the window size class: whether there is room to present the
    // composer as a dialog rather than as a screen is a question about the
    // window, and asking it any other way means hardcoding a breakpoint that
    // then disagrees with the one the mail pane uses.
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.kotlinx.coroutines.core)

    // The one third-party dependency in this path, and the reason is narrow:
    // Compose ships no rich-text editor and plMail round-trips HTML bodies, so
    // the alternative is writing an HTML serialiser over AnnotatedString. It
    // never sees foreign markup -- a quoted original is appended at send time
    // rather than loaded into the editor -- so its parser is not on the hook
    // for anyone else's mail.
    implementation(libs.richeditor.compose)
    implementation(libs.jsoup)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.kotlinx.coroutines.test)

    // Screenshot tests run on the JVM under Robolectric rather than on a
    // device, the same way :feature:mail's do: the composer's header has two
    // shapes and a floating suggestion list, none of which can be checked by
    // reading a diff, and an emulator in that loop would mean they are checked
    // on no build at all.
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    testRuntimeOnly(libs.junit.platform.launcher)
    // Robolectric, and therefore Roborazzi, is JUnit 4. This module's other
    // tests are JUnit 5, and the platform runs both engines side by side --
    // but only if the vintage one is present. Without it the screenshot class
    // is silently not discovered and the task reports success having rendered
    // nothing.
    testRuntimeOnly(libs.junit.vintage.engine)
}

// `verifyScreenshotsOnCheck` — a baseline recorded from a broken build once
// shipped describing itself as proof of the fix, and nothing noticed.
tasks.matching { it.name == "check" }.configureEach { dependsOn("verifyRoborazziDebug") }

// The screenshots are a gate, not documentation — see core/ui/build.gradle.kts
// for why this is wired by hand and why it is safe to make mandatory.
tasks.matching { it.name == "check" }.configureEach { dependsOn("verifyRoborazziDebug") }
