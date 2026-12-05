package com.fograin.launcher.platform

import com.fograin.launcher.runtime.BundledRuntime
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual fun bundledJavaRuntimes(): List<BundledJavaRuntime> {
    val context = AndroidPlatform.applicationContext() ?: return emptyList()
    return BundledRuntime.catalog(context).map { pack ->
        BundledJavaRuntime(
            id = pack.id,
            major = pack.major,
            version = pack.version,
            arch = pack.arch,
            home = pack.home?.absolutePath ?: "",
            extracted = pack.extracted,
            sizeBytes = pack.sizeBytes,
        )
    }
}

actual fun ensureBundledJavaRuntimes(): List<BundledJavaRuntime> {
    val context = AndroidPlatform.applicationContext() ?: return emptyList()
    BundledRuntime.ensureAll(context)
    return bundledJavaRuntimes()
}

actual suspend fun installerJava(): InstallerJava? = withContext(Dispatchers.IO) {
    val context = AndroidPlatform.applicationContext() ?: return@withContext null
    // Forge 47/NeoForge 1.20.1 support Java 21; the same runtime also covers
    // 1.20.5+ games, so one bundled major is enough for installers.
    val home = BundledRuntime.ensure(context, 21) ?: return@withContext null
    val launcher = File(context.applicationInfo.nativeLibraryDir, "libfograin_java.so")
    if (!launcher.isFile) {
        return@withContext null
    }
    InstallerJava(launcher.absolutePath, home.absolutePath)
}
