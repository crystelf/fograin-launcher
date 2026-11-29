package com.fograin.launcher.game

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fograin.launcher.runtime.VMLauncher
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M2-B2 smoke: boot the embedded JVM with the Android LWJGL jars, create an
 * EGL context through the GLFW shim, and execute real GL calls on GL4ES.
 *
 * This runs in the embedded Android OpenJDK (not ART), which is the same JVM
 * the game uses. The classpath and native libraries are staged by
 * `scripts/fetch-android-runtime-deps.sh`; the test is skipped when they are
 * missing so a clean checkout still passes.
 */
@RunWith(AndroidJUnit4::class)
class GlSmokeTest {

    @Test(timeout = 120_000)
    fun clearsWithGl4es() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packHome = File(context.filesDir, "runtimes/jre17")
        assumeTrue(
            "install the Android runtime pack under files/runtimes/jre17",
            File(packHome, "fograin-android-pack.json").isFile,
        )
        val jvmLibrary = File(packHome, "lib/server/libjvm.so")
        assumeTrue("runtime pack has no libjvm.so", jvmLibrary.isFile)

        val classpathDir = File(context.getExternalFilesDir(null), "m2-classpath")
        assumeTrue(
            "stage the LWJGL jars under files/m2-classpath",
            File(classpathDir, "glsmoke.jar").isFile,
        )
        val classpath = classpathDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("jar", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.joinToString(File.pathSeparator) { it.absolutePath }
        assumeTrue("classpath is empty", classpath != null)

        val work = File(context.filesDir, "gl-smoke").apply { mkdirs() }
        val log = File(work, "gl-smoke.log").apply { delete() }
        val nativeDir = context.applicationInfo.nativeLibraryDir

        val exitCode = VMLauncher.launch(
            jvmLibrary = jvmLibrary.absolutePath,
            jliLibrary = null,
            workingDirectory = work.absolutePath,
            logFile = log.absolutePath,
            jvmArgs = arrayOf(
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=jdk.unsupported/sun.misc=ALL-UNNAMED",
                "-Djava.class.path=$classpath",
                "-Dorg.lwjgl.librarypath=$nativeDir",
                "-Dorg.lwjgl.opengl.libname=libgl4es.so",
                "-Dorg.lwjgl.opengl.maxVersion=2.1",
                "-Dorg.lwjgl.system.DisableFunctionChecks=true",
            ),
            mainClass = "GlSmoke",
            gameArgs = emptyArray(),
            environment = mapOf(
                "LIBGL_ES" to "3",
                "LIBGL_GL" to "31",
                "LIBGL_NOINTOVLHACK" to "1",
                "LIBGL_NOERROR" to "1",
            ),
        )

        val output = if (log.isFile) log.readText() else ""
        assertEquals("GlSmoke failed:\n$output", 0, exitCode)
        assertTrue("GL_VERSION missing:\n$output", output.contains("GL_VERSION="))
        assertTrue("GL4ES is not the renderer:\n$output", output.contains("gl4es"))
        assertTrue("glClearColor pointer is null:\n$output", !output.contains("glClearColorPtr=0"))
        assertTrue("FBO is incomplete:\n$output", output.contains("fboStatus=0x8cd5"))
        assertTrue("clear did not reach the framebuffer:\n$output",
            output.contains("pixel=26,51,77,255") || output.contains("pixel=25,51,76,255"))
        assertTrue("gl-smoke-done missing:\n$output", output.contains("gl-smoke-done"))
        println(output)
    }
}
