// Plain values and words for the app and its widgets, the twin of FTWShared.
// Pure Kotlin on the JVM: no Android dependency, so its tests run on the
// Mac in seconds, without an emulator.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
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

// FTWShared stands alone, as in Package.swift: no project dependency.
dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnit()
}
