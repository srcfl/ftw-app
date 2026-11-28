// Plain values and words for the app and its widgets, the twin of FTWShared.
// Pure Kotlin on the JVM: no Android dependency, so its tests run on the
// Mac in seconds, without an emulator. Crypto comes from the platform's JCA.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    // The P-256 known answers and the push vector checks live in test
    // fixtures, so :devicecheck runs the very same checks on Android.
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
        // The values that give their next value where Swift mutates in place
        // (ScrubStep, ScaleSpring, TouchIntent, TimelineWindow) are marked
        // @MustUseReturnValues, and a call that drops the next value fails
        // the build. A module that calls them passes the same two flags.
        freeCompilerArgs.addAll("-Xreturn-value-checker=check", "-Xwarning-level=RETURN_VALUE_NOT_USED:error")
    }
}

// FTWShared stands alone, as in Package.swift: no project dependency.
dependencies {
    // A push's JSON and the small files beside the cache, read as
    // JsonElement. Public: parseJson hands one to :wire's callers.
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
    // The tests read the vector files and protocol/registry.yaml in place,
    // never a copy.
    val root = rootDir.parentFile
    jvmArgumentProviders += RepoRoot(root, root.resolve("appleApp/FTWKit/Tests/FTWSharedTests/Resources"))
    inputs.file(root.resolve("protocol/registry.yaml")).withPathSensitivity(PathSensitivity.NONE).withPropertyName("registry")
    // PushKindTest holds PushKind.all to the push catalogue, read in place.
    inputs.file(root.resolve("protocol/push-catalogue.yaml")).withPathSensitivity(PathSensitivity.NONE).withPropertyName("pushCatalogue")
    // WordTablesTest holds the Swedish word tables to the iPhone's .strings.
    inputs.dir(root.resolve("appleApp/FTWKit/Sources/FTWShared/Resources")).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("wordTables")
}
