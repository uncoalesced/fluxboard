// Engineered by uncoalesced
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
    }
}

rootProject.name = "StickyKeys"

include(":app")
include(":sticker-core")
include(":keyboard-core")
include(":transfer")
include(":baselineprofile")
include(":sherpa-onnx")
include(":native-core")
