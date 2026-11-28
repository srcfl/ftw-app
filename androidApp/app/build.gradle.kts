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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
        }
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
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.okhttp)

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

/** A Java string literal for BuildConfig, or null. */
fun quoted(value: String?): String = value?.let { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" } ?: "null"

// Same reason: the Compose Preview task wants unit tests in every variant.
androidComponents {
    beforeVariants { it.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true }
}
