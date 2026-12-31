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

rootProject.name = "os11"

include(":modules:policy")
include(":apps:os11shield")

// Experiments that need Go, Rust and the NDK: prototypes/packet-stack/README.md
if (providers.gradleProperty("os11.prototypes").isPresent) {
    include(":prototypes:packet-stack:app")
}
