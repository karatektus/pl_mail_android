import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

/**
 * The version catalog, reachable from a plugin class.
 *
 * Build scripts get a generated `libs` accessor; precompiled plugin *classes* do not, so this is
 * how a convention plugin reads the same catalog the modules it configures are reading. Without it
 * every version would be declared twice.
 */
internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun Project.catalogVersion(name: String): String =
    libs.findVersion(name).get().requiredVersion

internal fun Project.catalogVersionInt(name: String): Int = catalogVersion(name).toInt()

/**
 * Java 17 bytecode from a JDK 21 toolchain.
 *
 * The toolchain is what compiles; the target is what Android runs. Pinning the toolchain rather
 * than inheriting `JAVA_HOME` means the build produces the same bytecode on a machine with a
 * different JDK installed, which is the whole point of declaring one.
 */
internal val JAVA_TARGET = JavaVersion.VERSION_17

/**
 * Metadata files several dependency jars carry under the same path. Nothing reads them at
 * runtime, and two copies of one fail the resource merge of any APK, the app's and every
 * module's instrumented-test APK alike.
 */
internal val DUPLICATE_JAR_METADATA =
    setOf(
        "/META-INF/{AL2.0,LGPL2.1}",
        "/META-INF/LICENSE*",
        // Build metadata both mime4j jars carry (#9).
        "/META-INF/DEPENDENCIES",
        "/META-INF/NOTICE*",
    )

internal fun Project.javaToolchainVersion(): JavaLanguageVersion =
    JavaLanguageVersion.of(catalogVersionInt("jdk"))

/**
 * Kotlin compiler settings shared by every module.
 *
 * Warnings are errors by default, because a warning nobody fails on is a warning nobody reads.
 * `-Pplmail.warningsAsErrors=false` turns it off for the one case that justifies it: bisecting
 * against a new compiler version that has started warning about something unrelated to the change
 * under test.
 */
internal fun Project.configureKotlin() {
    val warningsAsErrors =
        providers.gradleProperty("plmail.warningsAsErrors").orNull?.toBoolean() ?: true

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            allWarningsAsErrors.set(warningsAsErrors)
        }
    }
}

/**
 * JUnit 5 for unit tests, in Android modules too.
 *
 * Android's `testDebugUnitTest` is an ordinary Gradle `Test` task, so it takes `useJUnitPlatform()`
 * directly and needs no third-party plugin — only the engine on the test runtime classpath. Worth
 * knowing, because the usual advice is to reach for one. (Instrumented `androidTest` is a different
 * runner entirely and stays on JUnit 4.)
 *
 * ## The `--add-exports`
 *
 * Robolectric 4.17 sets up shared memory for the newer platform images through
 * `jdk.internal.access.SharedSecrets`, which JDK 21 does not export. Without the flag every
 * Robolectric test fails before its first line, with `IllegalAccessException … does not export
 * jdk.internal.access to unnamed module` — 216 of them at once when 4.17 first came in. Harmless on
 * earlier versions and on the plain JVM tests, which never touch the package.
 */
internal fun Project.configureUnitTestPlatform() {
    // Run on Temurin, as CI does, whichever JDK the machine has. Oracle's JDK
    // verifies the signature of the JCE framework itself, and that check cannot
    // initialise once Robolectric has loaded Android's classes into the same
    // JVM: every test that touches javax.crypto then failed on a developer's
    // machine and passed on CI, so a local build was never green and a real
    // failure among those tests looked like the usual noise.
    val temurin =
        extensions.getByType<JavaToolchainService>().launcherFor {
            languageVersion.set(javaToolchainVersion())
            vendor.set(JvmVendorSpec.ADOPTIUM)
        }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        javaLauncher.set(temurin)
        jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
    }
}

/**
 * Turns off lint's *unit-test* analysis, which races across variants and fails the build at random.
 *
 * ## What actually happens
 *
 * Lint resolves symbols through generated Java, and the source roots AGP hands its unit-test
 * analysis reach into **other variants**. Two caught in the act, both from daemon logs rather than
 * guessed at:
 * ```
 * :core:data:lintAnalyzeDebugUnitTest
 *   core/data/build/kspCaches/release/backups/.../AccountClients_Factory.java (No such file)
 * :app:lintAnalyzeFossDebugUnitTest
 *   app/build/generated/hilt/component_sources/fossRelease/.../_de_plmail_PlMailApplication.java
 * ```
 *
 * A *debug* analysis reading a *release* KSP scratch directory. `./gradlew build` assembles both
 * variants, `org.gradle.parallel` runs them together, and the release KSP and Hilt tasks rewrite
 * those files while the debug analysis is part-way through reading them. The file disappears
 * mid-read, lint reports "Unexpected failure during lint analysis (this is a bug in lint or one of
 * the libraries it depends on)", and the task fails — on nothing anybody changed, never twice in
 * the same place, and green on the very next run. Which is the worst possible shape for a gate: it
 * teaches people to re-run rather than to read.
 *
 * ## Why disabling is the fix rather than a workaround
 *
 * Neither path is a source directory. `kspCaches/…/backups` is KSP's own scratch, and the other is
 * a sibling variant's generated output — the analysis was reading files it has no business
 * resolving against, so the coverage it bought was never real. `lint { checkTestSources = false }`
 * looks like the switch for this and is not: it gates whether findings are *reported*, and the
 * tasks are created and run either way (verified — the task graph is unchanged by it).
 *
 * **Main-source lint is untouched.** `warningsAsErrors`, `abortOnError` and `checkDependencies` all
 * still hold, and every finding this project has ever acted on — NonObservableLocale,
 * PluralsCandidate, MissingOnRenderProcessGone, the GradleDependency set — came from main sources.
 *
 * Delete this the day AGP stops putting one variant's generated output on another's analysis path.
 */
internal fun Project.disableRacyUnitTestLint() {
    tasks.configureEach {
        if (name.startsWith("lintAnalyze") && name.endsWith("UnitTest")) enabled = false
    }
}

/**
 * Every `androidx.lifecycle` artifact at the catalog's version, in every module.
 *
 * A module that never names lifecycle still gets it through Compose and Activity, at whatever
 * version those were built against — `:core:designsystem` resolved `lifecycle-runtime` 2.9.4 while
 * the app ran 2.11.0. The lint checks inside that older jar call Kotlin analysis APIs that AGP
 * 9.5's lint no longer has, lint reports them as `ObsoleteLintCustomCheck`, and with
 * `warningsAsErrors` on that fails the build (#92). The artifacts are released together, so one
 * version for all of them is also simply what runs on the phone.
 */
internal fun Project.alignLifecycle() {
    val version = catalogVersion("lifecycle")

    configurations.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "androidx.lifecycle") {
                useVersion(version)
                because("one lifecycle across modules; older lint jars break AGP 9.5 lint")
            }
        }
    }
}
