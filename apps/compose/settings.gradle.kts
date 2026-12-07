import org.gradle.api.initialization.resolve.RepositoriesMode

pluginManagement {
    repositories {
        google()
        mavenCentral()
        // Fallback for Maven Central rate limits (HTTP 429) on shared CI
        // runners. Central stays first so local builds keep the canonical
        // artifacts; the mirror is only consulted when it fails.
        maven("https://repo.huaweicloud.com/repository/maven/")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://repo.huaweicloud.com/repository/maven/")
    }
}

rootProject.name = "FograinCompose"

// `:android-runtime` is the Android-only game runtime (embedded JVM, EGL/GL
// bridge, input queue). It must never appear in `:desktop`'s graph; only
// `:android` depends on it.
include(":shared", ":android", ":desktop", ":android-runtime")
