// The palette, the type and the chart drawing, the twin of FTWCharts.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "energy.ftw.charts"
    compileSdk = 37

    defaultConfig {
        minSdk = 33
    }

    testOptions {
        // AGP's Compose Preview task fails ./gradlew tasks without this.
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
    }

    // PaletteTests reads appleApp/FTWCharts/Theme.xcassets in place, the one
    // palette source, never a copy. ThemeTests reads every module's main
    // sources for a colour written in code.
    testOptions {
        unitTests.all { test ->
            val repoRoot = rootDir.parentFile
            test.systemProperty("ftw.repoRoot", repoRoot.path)
            test.inputs.dir(repoRoot.resolve("appleApp/FTWCharts/Theme.xcassets"))
                .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("themeAssets")
            test.inputs.files(fileTree(rootDir) { include("*/src/main/**/*.kt", "*/src/main/**/*.kts", "*/src/main/**/*.xml") })
                .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("mainSources")
        }
    }
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // :shared's steppers (ScrubStep, TouchIntent, ScaleSpring) give their
        // next value; a dropped one is a build error here too.
        freeCompilerArgs.addAll("-Xreturn-value-checker=check", "-Xwarning-level=RETURN_VALUE_NOT_USED:error")
    }
}

dependencies {
    api(project(":kit"))

    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.graphics)
    api(libs.androidx.compose.animation.core)
    implementation(libs.androidx.compose.material3)
    constraints {
        // Material 3 brings lifecycle 2.9, whose lint checks this lint cannot
        // load. The app runs on the catalog's lifecycle anyway.
        implementation("androidx.lifecycle:lifecycle-runtime:${libs.versions.lifecycle.get()}")
    }

    testImplementation(kotlin("test-junit"))
}

// Same reason: the Compose Preview task wants unit tests in every variant.
androidComponents {
    beforeVariants { it.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true }
}
