package com.fograin.launcher.game

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fograin.launcher.platform.CoreAndroidPackMarker
import com.fograin.launcher.runtime.VMLauncher
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M1 smoke test: boot a real Android OpenJDK pack, run a `main` class and read
 * its exit code and log.
 *
 * The test is skipped unless a runtime pack is installed under the launcher data
 * root (`runtimes/<id>/fograin-android-pack.json`), because the pack is a
 * third-party binary and is not committed. It is the only place that exercises
 * `JLI_Launch` end to end; unit tests cover the plan and the pack installer.
 */
@RunWith(AndroidJUnit4::class)
class VMLauncherSmokeTest {

    @Test
    fun launchesAMainClassAndWritesTheLog() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val home = findInstalledPack(context.getExternalFilesDir(null), context.filesDir)
        assumeTrue(
            "install an Android runtime pack under runtimes/ before running this smoke test",
            home != null,
        )
        val packHome = requireNotNull(home)
        val jvmLibrary = listOf(
            File(packHome, "lib/server/libjvm.so"),
            File(packHome, "lib/aarch64/server/libjvm.so"),
            File(packHome, "lib/amd64/server/libjvm.so"),
        ).firstOrNull(File::isFile)
        assumeTrue("runtime pack has no libjvm.so", jvmLibrary != null)

        val work = File(context.filesDir, "jvm-smoke").apply { mkdirs() }
        val jar = File(work, "hello.jar").apply { writeHelloJar(this) }
        val log = File(work, "hello.log").apply { delete() }

        val exitCode = VMLauncher.launch(
            jvmLibrary = requireNotNull(jvmLibrary).absolutePath,
            jliLibrary = File(packHome, "lib/libjli.so").takeIf(File::isFile)?.absolutePath,
            workingDirectory = work.absolutePath,
            logFile = log.absolutePath,
            jvmArgs = arrayOf("-Djava.class.path=${jar.absolutePath}"),
            mainClass = "HelloJvm",
            gameArgs = emptyArray(),
            // `libjli.so` and `libnio.so` resolve their siblings through
            // `LD_LIBRARY_PATH`; JLI_Launch does not add the pack's `lib`
            // directory on Android, so a bare invocation fails on libnet.so.
            environment = mapOf(
                "LD_LIBRARY_PATH" to listOf(
                    File(packHome, "lib"),
                    File(packHome, "lib/server"),
                ).joinToString(":"),
            ),
        )

        assertEquals("JLI_Launch must return the JVM exit code", 0, exitCode)
        assertTrue("the game log must receive stdout", log.readText().contains("fograin-hello"))
    }

    /** Finds an installed pack, honoring the marker's relative `home`. */
    private fun findInstalledPack(vararg roots: File?): File? {
        for (root in roots) {
            if (root == null) continue
            val runtimes = File(root, "runtimes")
            val candidates = runtimes.listFiles() ?: continue
            for (candidate in candidates) {
                val markerFile = File(candidate, "fograin-android-pack.json")
                if (!markerFile.isFile) continue
                val marker = runCatching {
                    Json { ignoreUnknownKeys = true }
                        .decodeFromString<CoreAndroidPackMarker>(markerFile.readText())
                }.getOrNull() ?: continue
                return if (marker.home.isBlank()) {
                    candidate
                } else {
                    File(candidate, marker.home)
                }
            }
        }
        return null
    }

    private fun writeHelloJar(file: File) {
        val bytes = Base64.decode(HELLO_JVM, Base64.NO_WRAP)
        JarOutputStream(file.outputStream()).use { jar ->
            jar.putNextEntry(JarEntry("HelloJvm.class"))
            jar.write(bytes)
            jar.closeEntry()
        }
    }

    private companion object {
        /**
         * `javac --release 17` output of:
         *
         * ```java
         * public final class HelloJvm {
         *     public static void main(String[] args) {
         *         System.out.println("fograin-hello");
         *     }
         * }
         * ```
         *
         * Kept as bytes so the test has no build step and no checked-in jar.
         */
        const val HELLO_JVM =
            "yv66vgAAAD0AHQoAAgADBwAEDAAFAAYBABBqYXZhL2xhbmcvT2JqZWN0AQAGPGluaXQ+AQADKClWCQAIAAkHAAoMAAsADAEAEGph" +
                "dmEvbGFuZy9TeXN0ZW0BAANvdXQBABVMamF2YS9pby9QcmludFN0cmVhbTsIAA4BAA1mb2dyYWluLWhlbGxvCgAQABEHABIMABMA" +
                "FAEAE2phdmEvaW8vUHJpbnRTdHJlYW0BAAdwcmludGxuAQAVKExqYXZhL2xhbmcvU3RyaW5nOylWBwAWAQAISGVsbG9Kdm0BAARD" +
                "b2RlAQAPTGluZU51bWJlclRhYmxlAQAEbWFpbgEAFihbTGphdmEvbGFuZy9TdHJpbmc7KVYBAApTb3VyY2VGaWxlAQANSGVsbG9K" +
                "dm0uamF2YQAxABUAAgAAAAAAAgACAAUABgABABcAAAAdAAEAAQAAAAUqtwABsQAAAAEAGAAAAAYAAQAAAAIACQAZABoAAQAXAAAA" +
                "JQACAAEAAAAJsgAHEg22AA+xAAAAAQAYAAAACgACAAAABQAIAAYAAQAbAAAAAgAc"
    }
}
