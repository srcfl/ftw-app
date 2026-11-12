// The wire, the twin of FTWWire on iPhone.
// Pure Kotlin on the JVM: no Android dependency, so its tests run on the
// Mac in seconds, without an emulator. Crypto comes from the platform's JCA.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    // The known answers and the vector checks live in test fixtures, so
    // :devicecheck runs the very same checks on Android.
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

dependencies {
    // FTWWire depends on FTWShared (PushAlert.verify), and the Swift
    // package's users see both; :wire exposes :shared the same way.
    api(project(":shared"))
    // The box's HTTP answers are JsonElement (support/Json.kt).
    api(libs.kotlinx.serialization.json)
    testFixturesImplementation(kotlin("test"))
    testFixturesImplementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.serialization.json)
}

/**
 * The repository's root, for tests that read the shared vector files in
 * place under appleApp/. The files are an input, so a changed vector runs
 * the tests again; the absolute path is not, so the cache works anywhere.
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
    jvmArgumentProviders += RepoRoot(root, root.resolve("appleApp/FTWKit/Tests/FTWKitTests/Resources"))
    inputs.file(root.resolve("protocol/registry.yaml")).withPathSensitivity(PathSensitivity.NONE).withPropertyName("registry")
}
