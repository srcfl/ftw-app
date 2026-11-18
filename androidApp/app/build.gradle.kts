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
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key for now, so a release build installs
            // on the emulator and on a test phone. The real release key comes
            // with the release step (A10) and never lives in this repository.
            signingConfig = signingConfigs.getByName("debug")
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

    baselineProfile(project(":benchmark"))

    testImplementation(kotlin("test-junit"))
}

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
