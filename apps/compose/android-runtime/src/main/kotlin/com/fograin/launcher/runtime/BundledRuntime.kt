package com.fograin.launcher.runtime

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Installs the Android OpenJDK bundled in the APK.
 *
 * The runtime lives in app-private storage because Android's linker refuses
 * to `dlopen` shared objects from the external FUSE volume. The archive is an
 * asset (never committed; `scripts/package-android-jre.sh` produces it) and
 * is extracted once into `filesDir/runtimes/jre17`.
 */
object BundledRuntime {
    private const val ASSET = "runtime/jre17.zip"
    private const val DIRECTORY = "jre17"
    private const val MARKER = "fograin-android-pack.json"

    /**
     * Ensures the bundled runtime is extracted and returns its home, or null
     * when this APK was built without a JRE asset.
     */
    @Synchronized
    fun ensure(context: Context): File? {
        val root = File(context.filesDir, "runtimes")
        val target = File(root, DIRECTORY)
        if (File(target, "lib/server/libjvm.so").isFile) {
            return target
        }
        val hasAsset = runCatching {
            context.assets.list("runtime")?.contains("$DIRECTORY.zip") == true
        }.getOrDefault(false)
        if (!hasAsset) {
            return null
        }
        val staging = File(root, ".$DIRECTORY-staging")
        staging.deleteRecursively()
        if (!staging.mkdirs()) {
            return null
        }
        try {
            context.assets.open(ASSET).use { raw ->
                ZipInputStream(raw.buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = entry.name
                        if (name.startsWith("__MACOSX/") || name.contains("/._")) {
                            zip.closeEntry()
                            continue
                        }
                        val destination = File(staging, name)
                        if (!destination.canonicalPath.startsWith(staging.canonicalPath)) {
                            zip.closeEntry()
                            continue
                        }
                        if (entry.isDirectory) {
                            destination.mkdirs()
                        } else {
                            destination.parentFile?.mkdirs()
                            FileOutputStream(destination).use { output -> zip.copyTo(output) }
                            if (name.endsWith(".so")) {
                                destination.setExecutable(true, false)
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }
            target.deleteRecursively()
            if (!staging.renameTo(target)) {
                return null
            }
            writeMarker(target)
            return target
        } catch (_: Throwable) {
            staging.deleteRecursively()
            return null
        }
    }

    private fun writeMarker(target: File) {
        val version = releaseValue(File(target, "release"), "JAVA_VERSION") ?: "17"
        val arch = when (Build.SUPPORTED_ABIS.firstOrNull()) {
            "arm64-v8a" -> "arm64"
            "x86_64" -> "x86_64"
            "armeabi-v7a" -> "arm"
            "x86" -> "x86"
            else -> "arm64"
        }
        val marker = """
            {"schemaVersion":1,"id":"$DIRECTORY","major":17,"arch":"$arch",
             "version":"$version","home":"","installedAtMs":${System.currentTimeMillis()}}
        """.trimIndent()
        File(target, MARKER).writeText(marker)
    }

    private fun releaseValue(release: File, key: String): String? {
        if (!release.isFile) return null
        return release.readLines()
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            ?.trim('"')
    }
}
