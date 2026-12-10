plugins {
    alias(libs.plugins.plmail.android.library)
    alias(libs.plugins.plmail.android.compose)
    alias(libs.plugins.plmail.android.hilt)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "de.plmail.feature.onboarding"

    // Robolectric needs the real resources, or every screenshot is blank.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(projects.core.designsystem)
    implementation(projects.core.data)
    implementation(projects.core.datastore)

    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.core)

    // The camera half of pairing. camera-view supplies PreviewView, which is
    // what CameraX renders into; ML Kit does the decoding.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)

    // The credential store's constructor takes a DataStore, and :core:datastore
    // keeps that dependency `implementation`. Declared here so the in-memory
    // fake below implements the same DataStore the store was compiled against
    // rather than a coincidentally-named one off a different classpath.
    testImplementation(libs.androidx.datastore.preferences)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testRuntimeOnly(libs.junit.platform.launcher)

    // The Connected screen's pictures (#215), as :feature:settings takes them.
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(testFixtures(projects.core.ui))
    testImplementation(libs.androidx.test.ext.junit)
    // Robolectric is JUnit 4; without the vintage engine the screenshot class
    // is silently not discovered.
    testRuntimeOnly(libs.junit.vintage.engine)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

// The screenshots are a gate, not documentation — see core/ui/build.gradle.kts.
tasks.matching { it.name == "check" }.configureEach { dependsOn("verifyRoborazziDebug") }
