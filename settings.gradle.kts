pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "Monochrome"

// The Windows build's machine (.github/workflows/windows.yml) has no Android
// SDK, NDK or submodules, and ":desktop" needs none of them: with
// -Ptryptify.desktopOnly=true the Android modules are not part of the build
// at all, so nothing of theirs is configured there.
val desktopOnly = providers.gradleProperty("tryptify.desktopOnly").orNull == "true"
if (!desktopOnly) {
    include(":app")
    include(":baselineprofile")
}
include(":desktop")
