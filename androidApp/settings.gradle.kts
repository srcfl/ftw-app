pluginManagement {
    repositories {
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ftw-android"

// Named like the iPhone app's modules, so a file finds its twin:
// FTWWire, FTWShared, FTWKit, FTWDemo, FTWCharts and the FTW app.
include(":wire")
include(":shared")
include(":kit")
include(":demo")
include(":charts")
include(":app")
include(":benchmark")
// Runs :wire's known answers and shared vectors on a device (Conscrypt).
include(":devicecheck")
