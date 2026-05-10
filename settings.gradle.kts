// Root Gradle settings for Still Dialer.
// Mirrors still-sms / still-clock / still-contacts: one repo declaration, single :app module.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "still-dialer"
include(":app")
