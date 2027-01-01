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

rootProject.name = "ScaleMindAI"

include(":app")
include(":core:scale-link")
include(":core:ui")
include(":core:ai")
include(":core:vision")
include(":core:data")
include(":feature:assistant")
include(":feature:cockpit")
include(":feature:barista")
