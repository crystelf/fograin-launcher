package com.fograin.launcher.platform

actual fun bundledJavaRuntimes(): List<BundledJavaRuntime> = emptyList()

actual fun ensureBundledJavaRuntimes(): List<BundledJavaRuntime> = emptyList()

actual suspend fun installerJava(): InstallerJava? = null
