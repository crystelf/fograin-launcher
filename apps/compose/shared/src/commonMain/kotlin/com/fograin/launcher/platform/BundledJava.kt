package com.fograin.launcher.platform

/**
 * One Java runtime that ships inside the Android APK.
 *
 * Desktop builds return an empty list. The row is display data only; the
 * actual extraction and path live in `:android-runtime`.
 */
data class BundledJavaRuntime(
    val id: String,
    val major: Int,
    val version: String,
    val arch: String,
    val home: String,
    val extracted: Boolean,
    val sizeBytes: Long,
)

/** The Java runtime used for Forge/NeoForge/OptiFine installer processors. */
data class InstallerJava(
    val launcher: String,
    val home: String,
)

/** Bundled Android runtimes, without extracting anything. */
expect fun bundledJavaRuntimes(): List<BundledJavaRuntime>

/**
 * Extracts every bundled runtime and returns the complete list.
 *
 * Called before a game session and from the Java page's refresh action; it
 * must not run on the UI thread.
 */
expect fun ensureBundledJavaRuntimes(): List<BundledJavaRuntime>

/**
 * Resolves the Android installer JVM: the `fograin_java` wrapper in the APK
 * native directory and a bundled runtime that can run installer processors.
 */
expect suspend fun installerJava(): InstallerJava?
