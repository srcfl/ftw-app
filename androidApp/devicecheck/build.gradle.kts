// :wire's and :shared's known answers and the shared vectors, run on a device, where
// Conscrypt rather than the JDK does the crypto. Its only content is an
// instrumented test; nothing ships from here.
//
//   ./gradlew :devicecheck:connectedDebugAndroidTest
//
// With more than one device attached, pick one with ANDROID_SERIAL.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "energy.ftw.devicecheck"
    compileSdk = 37

    defaultConfig {
        minSdk = 33
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The vector files are read in place from the iPhone tests' resources,
    // never copied: one file proves both apps.
    sourceSets.getByName("androidTest") {
        assets.directories.add(rootDir.resolve("../appleApp/FTWKit/Tests/FTWKitTests/Resources").normalize().path)
        // FTWSharedTests' files go in as Java resources, not assets: both
        // folders hold a cloud-vectors.json, and the two copies differ.
        resources.directories.add(rootDir.resolve("../appleApp/FTWKit/Tests/FTWSharedTests/Resources").normalize().path)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    androidTestImplementation(testFixtures(project(":wire")))
    androidTestImplementation(testFixtures(project(":shared")))
    androidTestImplementation(testFixtures(project(":kit")))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
