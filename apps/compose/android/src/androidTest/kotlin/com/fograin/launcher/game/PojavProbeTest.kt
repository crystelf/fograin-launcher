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

/** Boots Pojav with a detached surface and checks both GLES-backed renderers. */
@RunWith(AndroidJUnit4::class)
class PojavProbeTest {
    @Test(timeout = 180_000)
    fun kryptonFramebufferIsComplete() = probeFramebuffer("krypton", "libng_gl4es.so")

    @Test(timeout = 180_000)
    fun gl4esFramebufferIsComplete() = probeFramebuffer("gl4es", "libgl4es.so")

    @Test(timeout = 180_000)
    fun unavailableEglDoesNotFallBackToSystem() {
        val library = InstrumentationRegistry.getArguments().getString("probeEglLibrary")
            ?: "libEGL_fograin_probe_missing.so"
        val output = runProbe("gl4es", "libgl4es.so", eglLibrary = library)
        assertTrue("GLFW initialized despite EGL load failure:\n$output", output.contains("probe: glfwInit=false"))
    }

    private fun probeFramebuffer(renderer: String, library: String) {
        val output = runProbe(renderer, library)
        assertTrue("GL_VERSION missing:\n$output", output.contains("GL_VERSION="))
        assertTrue("off-screen framebuffer is incomplete:\n$output", output.contains("fboStatus=0x8cd5"))
        assertTrue("main framebuffer is incomplete:\n$output", output.contains("mainStatus=0x8cd5"))
    }

    private fun runProbe(renderer: String, library: String, eglLibrary: String = "libEGL.so"): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val pack = BundledRuntime.ensure(context, 17) ?: BundledRuntime.ensure(context, 21)
        assumeTrue("bundle a runtime pack first", pack != null)
        val jvm = File(pack!!, "lib/server/libjvm.so")
        assumeTrue("runtime pack has no libjvm.so", jvm.isFile)

        val nativeDir = context.applicationInfo.nativeLibraryDir
        val classpathDir = File(context.filesDir, "pojav-probe-classpath").apply { mkdirs() }
        val assets = context.assets.list("runtime/game-classpath").orEmpty().filter { it.endsWith(".jar") }
        assumeTrue("stage the game classpath first", assets.isNotEmpty())
        for (name in assets) {
            context.assets.open("runtime/game-classpath/$name").use { input ->
                File(classpathDir, name).outputStream().use { input.copyTo(it) }
            }
        }
        // The probe itself ships in the test APK, not the production assets.
        val probeJar = File(classpathDir, "pojav-probe.jar")
        instrumentation.context.assets.open(probeJar.name).use { input ->
            probeJar.outputStream().use { input.copyTo(it) }
        }
        val classpath = (assets + probeJar.name).sorted().joinToString(File.pathSeparator) {
            File(classpathDir, it).absolutePath
        }

        PojavBridge.install(context)
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(1280, 720) }
        val surface = Surface(texture)
        PojavBridge.setupBridgeWindow(surface)
        PojavBridge.nativeSendScreenSize(1280, 720)

        val work = File(context.filesDir, "pojav-probe").apply { mkdirs() }
        val log = File(work, "probe.log").apply { delete() }
        val environment = mutableMapOf(
            "FOGRAIN_RENDERER" to renderer,
            "POJAV_RENDERER" to "opengles3",
            "POJAVEXEC_EGL" to eglLibrary,
            "POJAV_NATIVEDIR" to nativeDir,
            "LIBGL_ES" to "3",
            "LIBGL_GL" to "31",
            "LIBGL_NORMALIZE" to "1",
            "LIBGL_NOINTOVLHACK" to "1",
            "LIBGL_NOERROR" to "1",
        )
        if (renderer == "krypton") {
            environment["LIBGL_USE_MC_COLOR"] = "1"
        } else {
            environment["LIBGL_MIPMAP"] = "3"
        }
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
                    "-Dorg.lwjgl.opengl.libname=$library",
                    "-Dorg.lwjgl.egl.libname=libEGL.so",
                    "-Djava.io.tmpdir=${work.absolutePath}",
                    "-Djna.tmpdir=${work.absolutePath}",
                    "-Dorg.lwjgl.system.SharedLibraryExtractPath=${work.absolutePath}",
                ),
                mainClass = "PojavProbe",
                gameArgs = emptyArray(),
                environment = environment,
            )
            val output = if (log.isFile) log.readText() else ""
            println(output)
            assertEquals("probe exited $exit:\n$output", 0, exit)
            return output
        } finally {
            PojavBridge.releaseBridgeWindow()
            surface.release()
            texture.release()
        }
    }
}
