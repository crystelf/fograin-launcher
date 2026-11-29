// Android-only game runtime: embedded JVM loader, EGL/GL bridge and input
// queue. This module deliberately does not depend on `:shared`; the Compose
// game UI lives in `:android` and talks to this module through small typed
// interfaces. See README.md for the module contract and asset policy.
plugins {
    alias(libs.plugins.android.library)
}

// Release builds ship one APK per ABI; `-Pfograin.abi=arm64-v8a` narrows a
// local build to a single ABI. Debug builds default to both so the emulator
// and a physical device share one artifact.
val requestedAbis = providers.gradleProperty("fograin.abi").orNull
    ?.split(',')
    ?.map(String::trim)
    ?.filter(String::isNotEmpty)
    ?.takeIf { it.isNotEmpty() }
    ?: listOf("arm64-v8a", "x86_64")

android {
    namespace = "com.fograin.launcher.runtime"
    compileSdk = 37
    // Pinned to the NDK CI installs; a newer local NDK changes codegen and
    // makes native crashes unreproducible.
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")

        externalNativeBuild {
            cmake {
                // `-fvisibility=hidden` keeps the JNI entry points explicit;
                // `c++_shared` is the STL the JVM launcher will link against.
                cppFlags += listOf("-std=c++20", "-fvisibility=hidden")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }

        ndk {
            abiFilters += requestedAbis
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            // The embedded JVM is dlopen'd from the filesystem, so the shared
            // objects must be extracted rather than mapped from the APK.
            useLegacyPackaging = true
            pickFirsts += "**/libc++_shared.so"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
