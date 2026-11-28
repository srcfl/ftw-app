plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.baselineprofile) apply false
}

// One command before every handoff: ./gradlew verify
// Every JVM unit test, Android lint for :app and :charts, a debug build, and
// the device check's and the app's test APKs, so they compile even when no
// device is near.
tasks.register("verify") {
    group = "verification"
    description = "Runs every JVM unit test, lint for :app and :charts, a debug build of :app, and builds the device tests' APKs."
    dependsOn(
        ":wire:test",
        ":shared:test",
        ":kit:test",
        ":demo:test",
        ":charts:testDebugUnitTest",
        ":app:testDebugUnitTest",
        // The release build's own: no debug override reaches it.
        ":app:testReleaseUnitTest",
        ":charts:lintDebug",
        ":app:lintDebug",
        ":app:assembleDebug",
        ":devicecheck:assembleDebugAndroidTest",
        ":app:assembleDebugAndroidTest",
    )
}
