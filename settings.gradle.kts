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

rootProject.name = "cathode"

include(
    ":app",
    ":core-protocol",
    ":core-pairing",
    ":core-pairing-android",
    ":stick-core",
    ":remote-client",
    ":cli",
    ":core-design",
    ":stick-services",
    ":tv-launcher",
    ":remote-ui",
    ":remote-app",
    ":adapters",
    ":voice",
    ":library",
    ":automation",
    ":smarthome",
    ":social",
    ":web",
    ":putio",
    ":vision",
    ":core-media",
)
