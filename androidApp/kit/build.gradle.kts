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
}

// FTWKit re-exports FTWShared and FTWWire (Exports.swift), so :app reads
// all three through :kit.
dependencies {
    api(project(":wire"))
    // LocalPairing.request stops when its coroutine is cancelled.
    implementation(libs.kotlinx.coroutines.core)
    api(project(":shared"))
    // The sealed files and the secure store keep JSON as JsonElement.
    api(libs.kotlinx.serialization.json)
    testFixturesImplementation(kotlin("test"))
    testFixturesImplementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.serialization.json)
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
}
