// Android-only game runtime: embedded JVM loader, EGL/GL bridge and input
// queue. This module deliberately does not depend on `:shared`; the Compose
// game UI lives in `:android` and talks to this module through small typed
// interfaces. See README.md for the module contract and asset policy.
plugins {
    alias(libs.plugins.android.library)
}

// Release builds ship one APK per ABI; `-Pfograin.abi=arm64-v8a` narrows a
// local build to a single ABI. arm64-v8a is the default because that is the
// shipping ABI and the one an Apple-silicon emulator runs natively; x86_64 is
// opt-in for Intel hosts.
val requestedAbis = providers.gradleProperty("fograin.abi").orNull
    ?.split(',')
    ?.map(String::trim)
    ?.filter(String::isNotEmpty)
    ?.takeIf { it.isNotEmpty() }
    ?: listOf("arm64-v8a")

// `-Pfograin.slim=true` builds a UI-only emulator APK: the embedded JRE and the
// game classpath are ~75 MB of assets and are only needed to launch Minecraft,
// not to exercise the Compose UI. scripts/build-android.sh --emulator sets it.
val slimRuntime = providers.gradleProperty("fograin.slim").orNull
    ?.toBooleanStrictOrNull() == true

// Minecraft 1.20.5 and newer refuse to start on Java 17, so a shippable APK
// must contain this archive. The asset is generated (and git-ignored) by
// scripts/fetch-android-runtime-deps.sh; keep the major in sync with
// package-android-jre.sh's default.
val bundledJavaMajor = 21
val runtimeAssets = layout.projectDirectory.dir("src/main/assets/runtime")
val bundledJavaArchive = runtimeAssets.file("jre$bundledJavaMajor.zip")
val verifyBundledJava = tasks.register("verifyBundledJava") {
    group = "verification"
    description = "Fails when the APK would ship without Java 21 or with an extra JRE."
    // The archive is an input when present, but the task must also run when it
    // is absent, so the check happens at execution time instead of during
    // Gradle configuration.
    doLast {
        val archive = bundledJavaArchive.asFile
        if (!archive.isFile || archive.length() == 0L) {
            throw GradleException(
                "The Android package must ship Java $bundledJavaMajor, but " +
                    "${archive.relativeTo(layout.projectDirectory.asFile)} is missing. " +
                    "Run ./scripts/fetch-android-runtime-deps.sh --abi arm64-v8a " +
                    "(or ./scripts/package-android-jre.sh --major $bundledJavaMajor).",
            )
        }
        // Java 17 used to ship here. It is now downloaded on demand, so a
        // leftover archive would silently add ~35 MB to every APK.
        val unexpected = runtimeAssets.asFile
            .listFiles { file -> file.isFile && Regex("^jre\\d+\\.zip$").matches(file.name) }
            .orEmpty()
            .filter { it.name != archive.name }
        if (unexpected.isNotEmpty()) {
            throw GradleException(
                "Only Java $bundledJavaMajor may ship in the APK, but " +
                    "${unexpected.joinToString { it.name }} is present. Remove it " +
                    "(./scripts/fetch-android-runtime-deps.sh does this automatically); " +
                    "other majors are downloaded on demand.",
            )
        }
    }
}
if (!slimRuntime) {
    // `--emulator` builds intentionally omit the runtime; every installable
    // APK goes through `preBuild`, so a missing archive fails there instead of
    // at launch with "Java 21 is required".
    tasks.named("preBuild").configure { dependsOn(verifyBundledJava) }
}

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

    sourceSets {
        getByName("main") {
            if (slimRuntime) {
                // Detach the asset tree: the JRE archives and game jars never
                // enter this APK. BundledRuntime then reports no packs, and
                // the launcher UI stays fully usable.
                assets.directories.clear()
            }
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
