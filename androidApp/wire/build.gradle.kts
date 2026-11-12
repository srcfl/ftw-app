// The wire, the twin of FTWWire on iPhone.
// Pure Kotlin on the JVM: no Android dependency, so its tests run on the
// Mac in seconds, without an emulator.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    // The known answers live in test fixtures, so a device can run the
    // very same checks.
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
    testFixturesImplementation(kotlin("test"))
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnit()
}
