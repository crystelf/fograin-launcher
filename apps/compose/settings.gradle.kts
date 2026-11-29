import org.gradle.api.initialization.resolve.RepositoriesMode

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

rootProject.name = "FograinCompose"

// `:android-runtime` is the Android-only game runtime (embedded JVM, EGL/GL
// bridge, input queue). It must never appear in `:desktop`'s graph; only
// `:android` depends on it.
include(":shared", ":android", ":desktop", ":android-runtime")
