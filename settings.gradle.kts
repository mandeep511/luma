pluginManagement {
    includeBuild("build-logic")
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
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "luma"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(
    ":app",
    ":core:common",
    ":core:data",
    ":core:database",
    ":core:designsystem",
    ":core:imageloading",
    ":core:media",
    ":core:ml",
    ":core:model",
    ":core:preferences",
    ":core:telemetry",
    ":feature:all",
    ":feature:editor",
    ":feature:folders",
    ":feature:people",
    ":feature:onboarding",
    ":feature:search",
    ":feature:settings",
    ":feature:viewer",
    ":feature:wardrobe",
    ":baselineprofile",
    ":benchmark",
)
