package com.fograin.launcher.game

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fograin.launcher.runtime.BundledRuntime
import com.fograin.launcher.runtime.PojavBridge
import com.fograin.launcher.runtime.VMLauncher
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Boots Pojav with a detached surface and checks Krypton/GL4ES framebuffers.
 */
@RunWith(AndroidJUnit4::class)
class PojavProbeTest {
    @Test(timeout = 180_000)
    fun kryptonFramebufferIsComplete() {
        // The emulator's GLESv2/GLESv3 stubs do not share EGL's dispatch
        // table; this probe is meaningful only on hardware.
        assumeTrue(
            "Krypton FBO probing requires a real GLES dispatch",
            !android.os.Build.FINGERPRINT.contains("generic", ignoreCase = true),
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pack = BundledRuntime.ensure(context, 17) ?: BundledRuntime.ensure(context, 21)
        assumeTrue("bundle a runtime pack first", pack != null)
        val jvm = File(pack!!, "lib/server/libjvm.so")
        assumeTrue("runtime pack has no libjvm.so", jvm.isFile)

        val classpathDir = File(context.filesDir, "pojav-probe-classpath").apply { deleteRecursively() }
        assumeTrue("cannot create classpath dir", classpathDir.mkdirs())
        val assets = context.assets.list("runtime/game-classpath").orEmpty()
        assumeTrue("stage the game classpath first", assets.isNotEmpty())
        for (name in assets.filter { it.endsWith(".jar") }) {
            context.assets.open("runtime/game-classpath/$name").use { input ->
                File(classpathDir, name).outputStream().use { input.copyTo(it) }
            }
        }
        // The probe itself ships in the test APK, not the production assets.
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("pojav-probe.jar")
            .use { input -> File(classpathDir, "pojav-probe.jar").outputStream().use { input.copyTo(it) } }
        val classpath = classpathDir.listFiles()
            ?.filter { it.isFile && it.extension == "jar" }
            ?.sortedBy { it.name }
            ?.joinToString(File.pathSeparator) { it.absolutePath }
        assumeTrue("empty classpath", !classpath.isNullOrEmpty())

        PojavBridge.install(context)
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(1280, 720) }
        val surface = Surface(texture)
        PojavBridge.setupBridgeWindow(surface)
        PojavBridge.nativeSendScreenSize(1280, 720)

        val work = File(context.filesDir, "pojav-probe").apply { mkdirs() }
        val log = File(work, "probe.log").apply { delete() }
        val nativeDir = context.applicationInfo.nativeLibraryDir
        try {
            val exit = VMLauncher.launch(
                jvmLibrary = jvm.absolutePath,
                jliLibrary = null,
                workingDirectory = work.absolutePath,
                logFile = log.absolutePath,
                jvmArgs = arrayOf(
                    "-Djava.class.path=$classpath",
                    "-Djava.library.path=$nativeDir",
                    "-Dorg.lwjgl.librarypath=$nativeDir",
                    "-Dorg.lwjgl.opengl.libname=libng_gl4es.so",
                    "-Dorg.lwjgl.egl.libname=libEGL.so",
                    "-Djava.io.tmpdir=${work.absolutePath}",
                    "-Djna.tmpdir=${work.absolutePath}",
                    "-Dorg.lwjgl.system.SharedLibraryExtractPath=${work.absolutePath}",
                ),
                mainClass = "PojavProbe",
                gameArgs = emptyArray(),
                environment = mapOf(
                    "POJAV_RENDERER" to "opengles3",
                    "POJAVEXEC_EGL" to "libEGL.so",
                    "POJAV_NATIVEDIR" to nativeDir,
                    "LIBGL_USE_MC_COLOR" to "1",
                    "LIBGL_ES" to "3",
                    "LIBGL_GL" to "31",
                    "LIBGL_NORMALIZE" to "1",
                    "LIBGL_NOINTOVLHACK" to "1",
                    "LIBGL_NOERROR" to "1",
                    "LIBGL_MIPMAP" to "3",
                ),
            )
            val output = if (log.isFile) log.readText() else ""
            println(output)
            assertEquals("probe exited $exit:\n$output", 0, exit)
            assertTrue("GL_VERSION missing:\n$output", output.contains("GL_VERSION="))
            assertTrue("window was not created:\n$output", output.contains("probe: window="))
            assertTrue(
                "off-screen framebuffer is incomplete:\n$output",
                output.contains("fboStatus=0x8cd5"),
            )
            assertTrue(
                "main framebuffer is incomplete:\n$output",
                output.contains("mainStatus=0x8cd5"),
            )
        } finally {
            PojavBridge.releaseBridgeWindow()
            surface.release()
            texture.release()
        }
    }
    @Test(timeout = 180_000)
    fun gl4esFramebufferIsComplete() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pack = BundledRuntime.ensure(context, 17) ?: BundledRuntime.ensure(context, 21)
        assumeTrue("bundle a runtime pack first", pack != null)
        val jvm = File(pack!!, "lib/server/libjvm.so")
        assumeTrue("runtime pack has no libjvm.so", jvm.isFile)

        val classpathDir = File(context.filesDir, "pojav-probe-classpath").apply { deleteRecursively() }
        assumeTrue("cannot create classpath dir", classpathDir.mkdirs())
        val assets = context.assets.list("runtime/game-classpath").orEmpty()
        assumeTrue("stage the game classpath first", assets.isNotEmpty())
        for (name in assets.filter { it.endsWith(".jar") }) {
            context.assets.open("runtime/game-classpath/$name").use { input ->
                File(classpathDir, name).outputStream().use { input.copyTo(it) }
            }
        }
        // The probe itself ships in the test APK, not the production assets.
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("pojav-probe.jar")
            .use { input -> File(classpathDir, "pojav-probe.jar").outputStream().use { input.copyTo(it) } }
        val classpath = classpathDir.listFiles()
            ?.filter { it.isFile && it.extension == "jar" }
            ?.sortedBy { it.name }
            ?.joinToString(File.pathSeparator) { it.absolutePath }
        assumeTrue("empty classpath", !classpath.isNullOrEmpty())

        PojavBridge.install(context)
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(1280, 720) }
        val surface = Surface(texture)
        PojavBridge.setupBridgeWindow(surface)
        PojavBridge.nativeSendScreenSize(1280, 720)

        val work = File(context.filesDir, "pojav-probe").apply { mkdirs() }
        val log = File(work, "probe.log").apply { delete() }
        val nativeDir = context.applicationInfo.nativeLibraryDir
        try {
            val exit = VMLauncher.launch(
                jvmLibrary = jvm.absolutePath,
                jliLibrary = null,
                workingDirectory = work.absolutePath,
                logFile = log.absolutePath,
                jvmArgs = arrayOf(
                    "-Djava.class.path=$classpath",
                    "-Djava.library.path=$nativeDir",
                    "-Dorg.lwjgl.librarypath=$nativeDir",
                    "-Dorg.lwjgl.opengl.libname=libgl4es.so",
                    "-Dorg.lwjgl.egl.libname=libEGL.so",
                    "-Djava.io.tmpdir=${work.absolutePath}",
                    "-Djna.tmpdir=${work.absolutePath}",
                    "-Dorg.lwjgl.system.SharedLibraryExtractPath=${work.absolutePath}",
                ),
                mainClass = "PojavProbe",
                gameArgs = emptyArray(),
                environment = mapOf(
                    "POJAV_RENDERER" to "opengles3",
                    "POJAVEXEC_EGL" to "libEGL.so",
                    "POJAV_NATIVEDIR" to nativeDir,
                    "LIBGL_USE_MC_COLOR" to "1",
                    "LIBGL_ES" to "3",
                    "LIBGL_GL" to "31",
                    "LIBGL_NORMALIZE" to "1",
                    "LIBGL_NOINTOVLHACK" to "1",
                    "LIBGL_NOERROR" to "1",
                    "LIBGL_MIPMAP" to "3",
                ),
            )
            val output = if (log.isFile) log.readText() else ""
            println(output)
            assertEquals("probe exited $exit:\n$output", 0, exit)
            assertTrue("GL_VERSION missing:\n$output", output.contains("GL_VERSION="))
            assertTrue("window was not created:\n$output", output.contains("probe: window="))
            assertTrue(
                "off-screen framebuffer is incomplete:\n$output",
                output.contains("fboStatus=0x8cd5"),
            )
            assertTrue(
                "main framebuffer is incomplete:\n$output",
                output.contains("mainStatus=0x8cd5"),
            )
        } finally {
            PojavBridge.releaseBridgeWindow()
            surface.release()
            texture.release()
        }
    }
}
