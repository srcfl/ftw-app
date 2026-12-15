// The FTW app: screens, platform parts and every pixel, the twin of FTW.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "energy.ftw.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "energy.ftw.app"
        minSdk = 33
        targetSdk = 36
        // scripts/release.sh sets both: the code from the UTC year, day of
        // the year, hour and minute (263321415), as the iPhone's release.sh
        // makes its build numbers, and the name it is given. A build by hand
        // keeps these.
        versionCode = providers.gradleProperty("ftw.versionCode").orNull?.toInt() ?: 1
        versionName = providers.gradleProperty("ftw.versionName").orNull ?: "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The test builds' key, named by the environment and never by this
    // repository: FTW_ANDROID_KEYSTORE (a PKCS12 file), its password in
    // FTW_ANDROID_KEYSTORE_PASSWORD and the key's alias in
    // FTW_ANDROID_KEY_ALIAS. scripts/release.sh sets them from the Keychain.
    // https://app.ftw.energy/.well-known/assetlinks.json names this key, so
    // only a build it signs can make passkeys and open the app's links.
    // A release build is never signed with the debug key: without the three
    // variables (or with a keystore that is not there) packaging a release
    // fails, naming what is missing (checkReleaseSigning, below). Debug
    // builds, unit tests, lint and :benchmark need none of them.
    // -Pftw.allowUnsignedRelease=true builds an unsigned release instead.
    val keystore = providers.environmentVariable("FTW_ANDROID_KEYSTORE").orNull
    if (keystore != null) {
        signingConfigs.create("ftwTest") {
            storeFile = file(keystore)
            storeType = "pkcs12"
            storePassword = providers.environmentVariable("FTW_ANDROID_KEYSTORE_PASSWORD").orNull
            keyAlias = providers.environmentVariable("FTW_ANDROID_KEY_ALIAS").orNull
            // A PKCS12 file has one password for the file and its key.
            keyPassword = providers.environmentVariable("FTW_ANDROID_KEY_PASSWORD").orNull ?: storePassword
        }
    }

    buildTypes {
        debug {
            // A debug build may point at a local ftwcloudd and pair without
            // Google Password Manager, as the iPhone's debug build reads
            // -FTWCloudURL and -FTWCloudKey. The values come from the build,
            // never from a launch:
            //   ./gradlew :app:installDebug -Pftw.cloudUrl=ws://10.0.2.2:18080/v1/app \
            //     -Pftw.cloudKey=<base64url> -Pftw.fakePasskey=true
            // src/debug reads them; a release build has neither the fields
            // nor the code (DebugBuildTest, and the release APK's mapping).
            buildConfigField("String", "CLOUD_URL", quoted(providers.gradleProperty("ftw.cloudUrl").orNull))
            buildConfigField("String", "CLOUD_KEY", quoted(providers.gradleProperty("ftw.cloudKey").orNull))
            buildConfigField("boolean", "FAKE_PASSKEY", (providers.gradleProperty("ftw.fakePasskey").orNull == "true").toString())
            // A debug build as a release runs it, for frame times in the chart
            // gallery: no debugger hooks and R8 over the code.
            //   ./gradlew :app:installDebug -Pftw.releaseLike=true
            if (providers.gradleProperty("ftw.releaseLike").orNull == "true") {
                isDebuggable = false
                isMinifyEnabled = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The test key when the environment names it, else nothing:
            // checkReleaseSigning stops the build before an unsigned APK
            // can pass for a release, and never falls back to the debug key.
            // Play's upload key never lives in this repository either.
            signingConfig = signingConfigs.findByName("ftwTest")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // The version the box records in the app's hello, with no lookup at start.
        buildConfig = true
    }

    testOptions {
        // AGP's Compose Preview task fails ./gradlew tasks without this.
        unitTests.isIncludeAndroidResources = true
    }

    // The approval vectors are read in place from the iPhone tests'
    // resources, never copied, as :devicecheck reads them.
    sourceSets.getByName("androidTest") {
        assets.directories.add(rootDir.resolve("../appleApp/FTWKit/Tests/FTWKitTests/Resources").normalize().path)
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        // targetSdk stays at 36 by decision (plan A0) while compileSdk is 37.
        // Moving it is its own change, tested on a phone.
        disable += "OldTargetApi"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// :benchmark writes the Baseline Profile and the Startup Profile into
// src/release/generated/baselineProfiles; every release build carries them.
// Run ./gradlew :app:generateBaselineProfile with a device or emulator on.
baselineProfile {
    automaticGenerationDuringBuild = false
    dexLayoutOptimization = true
}

// The plugin leaves its tasks without a group, so ./gradlew tasks hides them.
tasks.configureEach {
    if (name == "generateBaselineProfile" || name == "generateReleaseBaselineProfile") {
        group = "baseline profile"
    }
}

dependencies {
    implementation(project(":kit"))
    implementation(project(":demo"))
    implementation(project(":charts"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.okhttp)
    // The pairing QR through the app's own camera: a preview and frames
    // that :kit's PairingImage (ZXing) reads, as it reads a picture.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    baselineProfile(project(":benchmark"))

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)

    // The approval key and the passkey ceremony, on an emulator or a phone:
    //   ./gradlew :app:connectedDebugAndroidTest
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.serialization.json)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(testFixtures(project(":kit")))
}

/**
 * Stops a release build that has no key to sign it with. It runs before
 * the release APK or bundle is packaged or signed, never while Gradle
 * configures, so debug builds, unit tests, lint and :benchmark pass without
 * a key. The environment reaches it through providers, read when it runs,
 * and the password only as whether it is set.
 */
abstract class CheckReleaseSigning : DefaultTask() {
    @get:Internal
    abstract val keystore: Property<String>

    @get:Internal
    abstract val hasPassword: Property<Boolean>

    @get:Internal
    abstract val alias: Property<String>

    @get:Internal
    abstract val allowUnsigned: Property<Boolean>

    @TaskAction
    fun check() {
        if (allowUnsigned.get()) {
            if (keystore.orNull.isNullOrEmpty()) logger.warn("ftw.allowUnsignedRelease: this release build is unsigned and will not install.")
            return
        }
        val missing = buildList {
            if (keystore.orNull.isNullOrEmpty()) add("FTW_ANDROID_KEYSTORE")
            if (!hasPassword.get()) add("FTW_ANDROID_KEYSTORE_PASSWORD")
            if (alias.orNull.isNullOrEmpty()) add("FTW_ANDROID_KEY_ALIAS")
        }
        val problems = buildList {
            if (missing.isNotEmpty()) add("not set: ${missing.joinToString()}")
            keystore.orNull?.takeIf { it.isNotEmpty() && !File(it).isFile }?.let { add("FTW_ANDROID_KEYSTORE names no file: $it") }
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "A release build is signed with the FTW key and never with the debug key; " +
                    problems.joinToString("; ") + ". " +
                    "Build a release with androidApp/scripts/release.sh, which sets them from the Keychain, " +
                    "or use a debug build. -Pftw.allowUnsignedRelease=true builds an unsigned release.",
            )
        }
    }
}

val checkReleaseSigning = tasks.register<CheckReleaseSigning>("checkReleaseSigning") {
    keystore.set(providers.environmentVariable("FTW_ANDROID_KEYSTORE"))
    hasPassword.set(providers.environmentVariable("FTW_ANDROID_KEYSTORE_PASSWORD").map { it.isNotEmpty() }.orElse(false))
    alias.set(providers.environmentVariable("FTW_ANDROID_KEY_ALIAS"))
    allowUnsigned.set(providers.gradleProperty("ftw.allowUnsignedRelease").map { it == "true" }.orElse(false))
    // It checks the environment, which no input names, so it runs every time.
    outputs.upToDateWhen { false }
}

// The tasks that package or sign the release APK and bundle. The variants
// :benchmark builds (benchmarkRelease, nonMinifiedRelease) are not among
// them: they are signed with the debug key, measured and never shipped.
tasks.configureEach {
    if (name in setOf("validateSigningRelease", "packageRelease", "packageReleaseBundle", "signReleaseBundle")) dependsOn(checkReleaseSigning)
}

/** A Java string literal for BuildConfig, or null. */
fun quoted(value: String?): String = value?.let { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" } ?: "null"

// Same reason: the Compose Preview task wants unit tests in every variant.
androidComponents {
    beforeVariants { it.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true }
}

/**
 * The license texts About shows, copied from the repository root into the
 * APK's `assets/Licenses` at build time, never kept as a copy, and the
 * commit About links to in `Licenses/REVISION`: 40 hex digits for a clean
 * tree, the same with `-dirty` for uncommitted changes, nothing when git
 * cannot say. `FTW_SOURCE_REVISION` gives it for a release, as on iPhone.
 * Git is asked when the task runs, never while Gradle configures, so an
 * edit does not cost the configuration cache; a file written the same as
 * before leaves the APK as it was.
 */
abstract class LicenseAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val texts: ConfigurableFileCollection

    @get:Internal
    abstract val repoRoot: Property<String>

    @get:Optional
    @get:Input
    abstract val pinned: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val dir = outputDir.get().asFile.resolve("Licenses")
        dir.mkdirs()
        for (f in texts.files) f.copyTo(dir.resolve(f.name), overwrite = true)
        dir.resolve("REVISION").writeText(revision())
    }

    private fun revision(): String {
        pinned.orNull?.let { rev ->
            require(rev.length == 40 && rev.all { it in '0'..'9' || it in 'a'..'f' }) { "FTW_SOURCE_REVISION must be a full 40-character commit, not '$rev'" }
            return rev
        }
        val head = git("rev-parse", "--verify", "HEAD") ?: return ""
        val changes = git("--no-optional-locks", "status", "--porcelain") ?: return ""
        return if (changes.isBlank()) head.trim() else "${head.trim()}-dirty"
    }

    private fun git(vararg args: String): String? = try {
        val p = ProcessBuilder(listOf("git", "-C", repoRoot.get()) + args).redirectErrorStream(false).start()
        val out = p.inputStream.bufferedReader().readText()
        if (p.waitFor() == 0) out else null
    } catch (_: java.io.IOException) {
        null
    }
}

val licenseAssets = tasks.register<LicenseAssets>("licenseAssets") {
    val root = rootDir.parentFile
    texts.from(listOf("LICENSE", "NOTICE", "LICENSING.md").map(root::resolve))
    repoRoot.set(root.absolutePath)
    pinned.set(providers.environmentVariable("FTW_SOURCE_REVISION"))
    outputDir.set(layout.buildDirectory.dir("generated/licenseAssets"))
    // The revision moves with the tree, which no input names.
    outputs.upToDateWhen { false }
}

androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(licenseAssets, LicenseAssets::outputDir) }
}

/**
 * The twin of the iPhone's `thereIsNoThirdPartyCode`: About names the
 * libraries the build carries, so this fails when the release build takes
 * one that THIRD-PARTY-NOTICES.txt does not name. Each Maven group maps
 * to the name the notices give its family. The unit tests depend on it,
 * so `./gradlew verify` runs it.
 */
abstract class ThirdPartyNotices : DefaultTask() {
    @get:Input
    abstract val groups: SetProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val notices: RegularFileProperty

    @get:OutputFile
    abstract val checked: RegularFileProperty

    @TaskAction
    fun check() {
        val text = notices.get().asFile.readText().substringAfter("Android builds")
        val missing = groups.get().sorted().filter { group ->
            val name = noticeName(group)
            name == null || !Regex("\\b" + Regex.escape(name) + "\\b").containsMatchIn(text)
        }
        if (missing.isNotEmpty()) {
            throw GradleException("THIRD-PARTY-NOTICES.txt does not name what the release build carries from: ${missing.joinToString()}")
        }
        checked.get().asFile.writeText(groups.get().sorted().joinToString("\n"))
    }

    /** The name the notices give a group's family; null for a group they have no family for. */
    private fun noticeName(group: String): String? = when {
        group == "androidx.compose" || group.startsWith("androidx.compose.") -> "Jetpack Compose"
        group.startsWith("androidx.") -> group.removePrefix("androidx.").substringBefore('.')
        group == "org.jetbrains.kotlin" -> "Kotlin standard library"
        group == "org.jetbrains.kotlinx" -> "kotlinx"
        group == "org.jetbrains" -> "JetBrains annotations"
        group == "org.jspecify" -> "JSpecify"
        group == "com.google.guava" -> "Guava"
        group == "com.google.android.gms" -> "Google Play services"
        group == "com.google.android.libraries.identity.googleid" -> "googleid"
        group == "com.squareup.okhttp3" -> "OkHttp"
        group == "com.squareup.okio" -> "Okio"
        group == "com.google.zxing" -> "ZXing"
        group == "com.google.auto.value" -> "AutoValue"
        group == "com.google.code.findbugs" -> "JSR-305"
        group == "com.google.dagger" -> "Dagger"
        group == "com.google.errorprone" -> "Error Prone"
        group == "com.google.j2objc" -> "J2ObjC"
        group == "jakarta.inject" -> "jakarta.inject"
        group == "javax.inject" -> "javax.inject"
        group == "org.checkerframework" -> "Checker Framework"
        else -> null
    }
}

val thirdPartyNotices = tasks.register<ThirdPartyNotices>("checkThirdPartyNotices") {
    notices.set(rootDir.parentFile.resolve("THIRD-PARTY-NOTICES.txt"))
    checked.set(layout.buildDirectory.file("thirdPartyNotices/checked.txt"))
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        thirdPartyNotices.configure {
            groups.set(
                variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map { root ->
                    val out = sortedSetOf<String>()
                    val seen = mutableSetOf<org.gradle.api.artifacts.result.ResolvedComponentResult>()
                    val next = ArrayDeque(listOf(root))
                    while (next.isNotEmpty()) {
                        val c = next.removeFirst()
                        if (!seen.add(c)) continue
                        (c.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier)?.let { out += it.group }
                        c.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>().forEach { next.addLast(it.selected) }
                    }
                    out
                },
            )
        }
    }
}

tasks.configureEach {
    if (name == "testDebugUnitTest" || name == "testReleaseUnitTest") dependsOn(thirdPartyNotices)
}
