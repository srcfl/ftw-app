// Everything that is not a pixel, the twin of FTWKit.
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

// FTWKit re-exports FTWShared and FTWWire (Exports.swift), so :app reads
// all three through :kit.
dependencies {
    api(project(":wire"))
    api(project(":shared"))
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnit()
    // The tests read protocol/registry.yaml in place, never a copy.
    val repoRoot = rootDir.parentFile
    systemProperty("ftw.repoRoot", repoRoot.path)
    inputs.file(repoRoot.resolve("protocol/registry.yaml")).withPathSensitivity(PathSensitivity.NONE).withPropertyName("registry")
}
