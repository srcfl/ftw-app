plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.baselineprofile) apply false
}

// One command before every handoff: ./gradlew verify
// Every JVM unit test, Android lint for :app and :charts, and a debug build.
tasks.register("verify") {
    group = "verification"
    description = "Runs every JVM unit test, lint for :app and :charts, and a debug build of :app."
    dependsOn(
        ":wire:test",
        ":shared:test",
        ":kit:test",
        ":demo:test",
        ":charts:testDebugUnitTest",
        ":app:testDebugUnitTest",
        ":charts:lintDebug",
        ":app:lintDebug",
        ":app:assembleDebug",
    )
}
