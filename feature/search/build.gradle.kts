plugins {
    alias(libs.plugins.plmail.android.library)
    alias(libs.plugins.plmail.android.compose)
    alias(libs.plugins.plmail.android.hilt)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "de.plmail.feature.search"

    // Robolectric renders against stubbed resources otherwise, and every
    // screenshot comes out blank.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(projects.core.data)
    implementation(projects.core.database)
    implementation(projects.core.datastore)
    implementation(projects.core.designsystem)
    implementation(projects.core.ui)
    // The screen draws SearchQuery's fields as chips and SearchSnippet's HTML as
    // highlights, so the protocol types are part of this module's vocabulary
    // rather than something to re-model on the way through.
    implementation(projects.core.jmap)

    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.paging.compose)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)

    // The chip row, the recent searches and the suggestions (#205) are
    // layout, which a diff cannot show; :feature:compose's setup, unchanged.
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    // Robolectric is JUnit 4; without the vintage engine the screenshot class
    // is silently not discovered.
    testRuntimeOnly(libs.junit.vintage.engine)
}

tasks.matching { it.name == "check" }.configureEach { dependsOn("verifyRoborazziDebug") }
