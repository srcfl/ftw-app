// Everything that is not a pixel, the twin of FTWKit.
// Pure Kotlin on the JVM: no Android dependency, so its tests run on the
// Mac in seconds, without an emulator.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    // The identity's vector checks live in test fixtures, so :devicecheck
    // runs the very same checks on Android.
    `java-test-fixtures`
}

// Java 17 bytecode, which the Android modules take as is.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
    // The tests step the test dispatcher by hand (runCurrent), which
    // kotlinx-coroutines-test still marks experimental.
    sourceSets.named("test") {
        languageSettings.optIn("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }
}

// FTWKit re-exports FTWShared and FTWWire (Exports.swift), so :app reads
// all three through :kit.
dependencies {
    api(project(":wire"))
    api(project(":shared"))
    // The sealed files and the secure store keep JSON as JsonElement.
    api(libs.kotlinx.serialization.json)
    // The models hold Compose snapshot state, as SwiftUI's @Observable
    // models do: the runtime alone, no compiler plugin, so the module
    // stays plain Kotlin on the JVM. The models are part of what :app
    // reads, so the runtime is part of :kit's API.
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    // The models and the carriers run on coroutines, and LocalPairing.request
    // stops when its coroutine is cancelled.
    api(libs.kotlinx.coroutines.core)
    // PairingImage reads a pairing QR from a picture's pixels, as the
    // iPhone's reads it with Core Image: pure Java, no Play services.
    implementation(libs.zxing.core)
    testFixturesImplementation(kotlin("test"))
    testFixturesImplementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlinx.coroutines.test)
    // The signing cloud box and the vector files, shared with :wire's tests.
    testImplementation(testFixtures(project(":wire")))
    // The simulated box, the other end of the session's tests, as on
    // iPhone. Tests only: :kit's main code never reads :demo.
    testImplementation(project(":demo"))
}

/**
 * The repository's root, for tests that read the shared vector files in
 * place under appleApp/, as :wire's tests do. The files are an input, so a
 * changed vector runs the tests again; the absolute path is not, so the
 * cache works anywhere.
 */
class RepoRoot(
    @get:Internal val root: File,
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) val vectors: File,
) : CommandLineArgumentProvider {
    override fun asArguments(): List<String> = listOf("-Dftw.repoRoot=${root.absolutePath}")
}

tasks.test {
    useJUnit()
    // The tests read the shared vector files and protocol/registry.yaml in
    // place, never a copy. Both are inputs, so a change runs the tests again.
    val root = rootDir.parentFile
    jvmArgumentProviders += RepoRoot(root, root.resolve("appleApp/FTWKit/Tests/FTWKitTests/Resources"))
    inputs.file(root.resolve("protocol/registry.yaml")).withPathSensitivity(PathSensitivity.NONE).withPropertyName("registry")
    // AboutTests reads the license files the app shows; the word tests read
    // the Settings screens' sources in :app for the sentences they hand over.
    inputs.files(listOf("LICENSE", "NOTICE", "LICENSING.md", "licenses").map(root::resolve))
        .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("licenseTexts")
    inputs.files(fileTree(root.resolve("androidApp/app/src/main/kotlin")))
        .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("appSources")
}
