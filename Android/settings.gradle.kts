pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ZEPilot"
// core: the protocol engine, plain Kotlin, tested without a device. app: the Compose app.
include(":core", ":app")
