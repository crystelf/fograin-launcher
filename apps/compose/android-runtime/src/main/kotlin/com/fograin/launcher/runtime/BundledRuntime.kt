package com.fograin.launcher.runtime

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Installs the Android OpenJDKs bundled in the APK.
 *
 * The runtimes live in app-private storage because Android's linker refuses
 * to `dlopen` shared objects from the external FUSE volume. Archives are
 * assets (never committed; `scripts/package-android-jre.sh` produces them)
 * and are extracted lazily into `filesDir/runtimes/jre<major>`.
 *
 * The Java runtime list must be visible before the first launch, so [catalog]
 * reports an archive even when it has not been extracted yet; [ensureAll] does
 * the extraction when a game session or the Java page needs a real `javaHome`.
 *
 * An APK update can replace `jre21.zip` with a newer OpenJDK. The pack marker
 * records the package's `lastUpdateTime`, so [ensure] re-extracts instead of
 * reusing a runtime that predates the installed APK.
 */
object BundledRuntime {
    private const val DIRECTORY_PREFIX = "jre"
    private const val MARKER = "fograin-android-pack.json"

    /** One bundled runtime, extracted or still inside the APK. */
    data class Pack(
        val id: String,
        val major: Int,
        val version: String,
        val arch: String,
        val home: File?,
        val extracted: Boolean,
        val sizeBytes: Long,
    )

    /**
     * Every bundled runtime offered by this APK, newest major first.
     *
     * Reads only the asset directory and the extracted `release` files; it
     * never unzips. That keeps the Java page responsive on first open.
     */
    @Synchronized
    fun catalog(context: Context): List<Pack> {
        val root = File(context.filesDir, "runtimes")
        val assets = runCatching { context.assets.list("runtime")?.toList() }.getOrDefault(null)
            ?: emptyList()
        return assets.mapNotNull { name ->
            val match = Regex("^jre(\\d+)\\.zip$").find(name) ?: return@mapNotNull null
            val major = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val target = File(root, "$DIRECTORY_PREFIX$major")
            // A directory labelled `jre21` is not enough: an interrupted
            // extraction or an old APK can leave another major there, and the
            // launch planner trusts this list when it picks Java 21.
            val releaseVersion = releaseValue(File(target, "release"), "JAVA_VERSION")
            val complete = File(target, "lib/server/libjvm.so").isFile &&
                javaMajor(releaseVersion) == major
            Pack(
                id = "$DIRECTORY_PREFIX$major",
                major = major,
                version = if (complete) releaseVersion ?: "" else "",
                arch = currentArch(),
                home = if (complete) target else null,
                extracted = complete,
                sizeBytes = if (complete) treeSize(target) else 0L,
            )
        }.sortedByDescending { it.major }
    }

    /**
     * Extracts every bundled archive that is not complete yet and removes
     * extracted runtimes that this APK no longer ships (the old Java 17).
     *
     * A missing archive is skipped: the slim emulator build intentionally has
     * no assets, and its Java page reports the missing runtime instead of
     * crashing.
     */
    fun ensureAll(context: Context): List<File> {
        val root = File(context.filesDir, "runtimes")
        val assets = runCatching { context.assets.list("runtime")?.toList() }.getOrDefault(null)
            ?: return emptyList()
        val bundled = assets
            .mapNotNull { name ->
                val match = Regex("^jre(\\d+)\\.zip$").find(name) ?: return@mapNotNull null
                match.groupValues[1].toIntOrNull()
            }
            .toSet()
        // Java 17 used to be bundled and may still be extracted on devices that
        // upgraded. It is downloaded on demand now, so drop the stale copy.
        root.listFiles().orEmpty()
            .filter { directory ->
                // Only the bundled `jre<major>` directories are ours; do not
                // touch `jre17-arm64` packs owned by AndroidPackManager.
                val major = Regex("^$DIRECTORY_PREFIX(\\d+)$")
                    .find(directory.name)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull()
                directory.isDirectory && major != null && major !in bundled
            }
            .forEach { directory -> directory.deleteRecursively() }
        return bundled
            .sortedDescending()
            .mapNotNull { major -> ensure(context, major) }
    }

    /** Extracts one bundled major (e.g. 21) and returns its home, or null. */
    @Synchronized
    fun ensure(context: Context, major: Int): File? {
        val root = File(context.filesDir, "runtimes")
        val target = File(root, "$DIRECTORY_PREFIX$major")
        if (isInstalled(context, target, major)) {
            return target
        }
        val asset = "$DIRECTORY_PREFIX$major.zip"
        val hasAsset = runCatching {
            context.assets.list("runtime")?.contains(asset) == true
        }.getOrDefault(false)
        if (!hasAsset) {
            return null
        }
        // The extracted copy is stale: an APK update can ship a newer runtime
        // under the same `jre21` name, and keeping the old directory would hide
        // that update. Delete it before extracting so a failure cannot leave a
        // half-valid runtime behind.
        target.deleteRecursively()
        val staging = File(root, ".$DIRECTORY_PREFIX$major-staging")
        staging.deleteRecursively()
        if (!staging.mkdirs()) {
            return null
        }
        try {
            context.assets.open("runtime/$asset").use { raw ->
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
            if (!File(staging, "lib/server/libjvm.so").isFile) {
                staging.deleteRecursively()
                return null
            }
            if (!staging.renameTo(target)) {
                staging.deleteRecursively()
                return null
            }
            writeMarker(target, major, context)
            return target
        } catch (_: Throwable) {
            staging.deleteRecursively()
            return null
        }
    }

    /**
     * True when [target] holds the complete runtime for [major] and was
     * extracted after the current APK was installed.
     *
     * The marker records the APK's `lastUpdateTime`; comparing the stored value
     * instead of file timestamps keeps the check stable when the clock moves.
     * Markers written by older launcher versions have no `apkUpdatedAtMs`, so
     * they are refreshed once after an update.
     */
    private fun isInstalled(context: Context, target: File, major: Int): Boolean {
        if (!File(target, "lib/server/libjvm.so").isFile) {
            return false
        }
        val releaseMajor = javaMajor(releaseValue(File(target, "release"), "JAVA_VERSION"))
        if (releaseMajor != major) {
            return false
        }
        val marker = File(target, MARKER)
        if (!marker.isFile) {
            return false
        }
        val installedFor = markerApkUpdatedAt(marker) ?: return false
        val current = apkUpdatedAt(context)
        return current <= 0L || installedFor == current
    }

    private fun writeMarker(target: File, major: Int, context: Context) {
        val version = releaseValue(File(target, "release"), "JAVA_VERSION") ?: major.toString()
        val marker = """
            {"schemaVersion":1,"id":"jre$major","major":$major,"arch":"${currentArch()}",
             "version":"$version","url":"","sha256":"","home":"",
             "installedAtMs":${System.currentTimeMillis()},
             "apkUpdatedAtMs":${apkUpdatedAt(context)}}
        """.trimIndent()
        File(target, MARKER).writeText(marker)
    }

    /** The APK's install/update time, or 0 when the package manager is unavailable. */
    @Suppress("DEPRECATION")
    private fun apkUpdatedAt(context: Context): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    private fun markerApkUpdatedAt(marker: File): Long? = runCatching {
        Regex("\"apkUpdatedAtMs\"\\s*:\\s*(\\d+)")
            .find(marker.readText())
            ?.groupValues
            ?.getOrNull(1)
            ?.toLongOrNull()
    }.getOrNull()

    /**
     * Extracts the major component from a `release` file value.
     *
     * Handles the legacy `1.8.0` spelling as well as `21.0.13.1`; the bundled
     * archives only use the latter, but a mislabelled download must not be
     * accepted as Java 21.
     */
    private fun javaMajor(version: String?): Int? {
        val value = version ?: return null
        val first = value.substringBefore('.').toIntOrNull() ?: return null
        if (first != 1) {
            return first
        }
        return value.substringAfter('.', "").substringBefore('.').toIntOrNull()
    }

    private fun currentArch(): String = when (Build.SUPPORTED_ABIS.firstOrNull()) {
        "arm64-v8a" -> "arm64"
        "x86_64" -> "x86_64"
        "armeabi-v7a" -> "arm"
        "x86" -> "x86"
        else -> "arm64"
    }

    private fun releaseValue(release: File, key: String): String? {
        if (!release.isFile) return null
        return release.readLines()
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            ?.trim('"')
    }

    private fun treeSize(root: File): Long =
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
