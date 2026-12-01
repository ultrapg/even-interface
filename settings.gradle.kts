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

rootProject.name = "even-interface"

include(
    ":protocol",
    ":sdk",
    ":connect",
    ":examples:hello-display",
    ":examples:interactive-nav",
    ":examples:mic-monitor",
    ":examples:device-monitor",
)
