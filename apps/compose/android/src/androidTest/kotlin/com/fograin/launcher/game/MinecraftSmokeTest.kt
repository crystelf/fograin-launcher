package com.fograin.launcher.game

import android.content.Intent
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fograin.launcher.GameActivity
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.platform.CoreLaunchPlanResponse
import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M2 end-to-end smoke: start [GameActivity] with a hand-written plan for an
 * installed 1.20.1 instance and wait for the title screen.
 *
 * This deliberately bypasses the download UI so the graphics stack can be
 * iterated on without a network round trip. The plan mirrors what
 * `launch.plan` produces for Android: desktop LWJGL jars are excluded and the
 * Android LWJGL natives are loaded from the APK's `nativeLibraryDir`.
 */
@RunWith(AndroidJUnit4::class)
class MinecraftSmokeTest {

    @Test(timeout = 300_000)
    fun reachesTheTitleScreen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val external = context.getExternalFilesDir(null)
        assumeTrue("external files dir is unavailable", external != null)
        val shared = File(external, "shared")
        val clientJar = File(shared, "versions/1.20.1/1.20.1.jar")
        val instanceDir = File(external, "instances/m2")
        val assets = File(shared, "assets")
        val pack = File(context.filesDir, "runtimes/jre21")
        assumeTrue("Minecraft 1.20.1 is not staged", clientJar.isFile)
        assumeTrue("runtime pack is not installed", File(pack, "lib/server/libjvm.so").isFile)

        val androidLwjgl = File(external, "m2-classpath").listFiles()
            ?.filter { it.isFile && it.name.endsWith(".jar") }
            ?.sortedBy { it.name }
            ?: emptyList()
        assumeTrue("Android LWJGL jars are not staged", androidLwjgl.size >= 4)
        val libraries = File(shared, "libraries").walkTopDown()
            .filter { it.isFile && it.name.endsWith(".jar") }
            // The desktop natives and LWJGL jars are replaced by the
            // Android build in nativeLibraryDir + game-classpath.
            .filterNot { it.path.contains("/org/lwjgl/") }
            .toList()
        assumeTrue("no Minecraft libraries are staged", libraries.isNotEmpty())
        // The Android LWJGL jars must win over anything else; desktop LWJGL
        // is filtered out of the vanilla library set below.
        val classpath = (androidLwjgl + libraries + clientJar)
            .joinToString(File.pathSeparator) { it.absolutePath }

        val nativeDir = context.applicationInfo.nativeLibraryDir
        val logFile = File(external, "m2-minecraft.log").apply { delete() }
        // log4j appends to latest.log; without truncating, an old
        // "Sound engine started" makes this test pass even when the new run
        // crashed during resource loading.
        File(instanceDir, "logs/latest.log").delete()
        File(instanceDir, "crash-reports").listFiles()?.forEach { it.delete() }
        val jvmArgs = arrayOf(
            "--add-opens=java.base/java.nio=ALL-UNNAMED",
            "--add-opens=java.base/java.lang=ALL-UNNAMED",
            "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-opens=jdk.unsupported/sun.misc=ALL-UNNAMED",
            "-Djava.library.path=$nativeDir",
            "-Dorg.lwjgl.librarypath=$nativeDir",
            "-Dorg.lwjgl.opengl.libname=libgl4es.so",
            "-Dorg.lwjgl.openal.libname=libopenal.so",
            "-Dorg.lwjgl.system.DisableFunctionChecks=true",
            "-Dorg.lwjgl.opengl.maxVersion=2.1",
            "-Djava.awt.headless=true",
            "-Djava.io.tmpdir=${context.cacheDir.absolutePath}",
            "-Djna.tmpdir=${context.cacheDir.absolutePath}",
            "-cp", classpath,
        )
        val gameArgs = arrayOf(
            "--username", "Fograin",
            "--version", "1.20.1",
            "--gameDir", instanceDir.absolutePath,
            "--assetsDir", assets.absolutePath,
            "--assetIndex", "5",
            "--uuid", "00000000000000000000000000000000",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
        )
        val plan = CoreLaunchPlan(
            schema = 1,
            platform = "android",
            instanceId = "m2",
            javaHome = pack.absolutePath,
            jvmLibrary = File(pack, "lib/server/libjvm.so").absolutePath,
            jliLibrary = null,
            jvmArgs = jvmArgs.toList(),
            mainClass = "net.minecraft.client.main.Main",
            gameArgs = gameArgs.toList(),
            env = mapOf(
                "LD_LIBRARY_PATH" to nativeDir,
                "FOGRAIN_RENDERER" to "gl4es",
                "LIBGL_ES" to "3",
                "LIBGL_GL" to "31",
                "LIBGL_MIPMAP" to "3",
                "LIBGL_NORMALIZE" to "1",
                "LIBGL_NOINTOVLHACK" to "1",
                "LIBGL_NOERROR" to "1",
            ),
            classpath = emptyList(),
            nativesDir = nativeDir,
            assetsDir = assets.absolutePath,
            gameDir = instanceDir.absolutePath,
            logFile = logFile.absolutePath,
            renderer = "gl4es",
        )
        val planFile = File(context.filesDir, "m2-plan.json").apply {
            writeText(Json.encodeToString(CoreLaunchPlanResponse(plan = plan)))
        }
        val intent = Intent(context, GameActivity::class.java).apply {
            putExtra(GameActivity.EXTRA_PLAN_PATH, planFile.absolutePath)
            putExtra(GameActivity.EXTRA_INSTANCE_ID, "m2")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)

        // log4j writes the game log itself; stdout is redirected as a fallback.
        val gameLog = File(instanceDir, "logs/latest.log")
        val deadline = System.currentTimeMillis() + 150_000
        val crashDir = File(instanceDir, "crash-reports").apply { mkdirs() }
        val startedAt = System.currentTimeMillis()
        var reached = false
        while (System.currentTimeMillis() < deadline) {
            val text = buildString {
                if (gameLog.isFile) append(gameLog.readText())
                if (logFile.isFile) append('\n').append(logFile.readText())
            }
            if (text.contains("Sound engine started")) {
                // The sound engine starts while the resource reload is still
                // finishing; the title screen follows a few seconds later.
                Thread.sleep(20_000)
                reached = true
                break
            }
            if (text.contains("Exception in thread \"main\"") ||
                text.contains("A fatal error has been detected")
            ) {
                break
            }
            val crash = crashDir.listFiles()
                ?.filter { it.isFile && it.lastModified() >= startedAt }
                ?.maxByOrNull { it.lastModified() }
            if (crash != null) {
                println("--- crash report ---\n" + crash.readText().take(6_000))
                break
            }
            Thread.sleep(1_000)
        }

        val screenshot = File(external, "m2-title.png")
        runCatching {
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation
                .takeScreenshot()
            FileOutputStream(screenshot).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val tail = buildString {
            if (gameLog.isFile) append(gameLog.readText().takeLast(8_000))
            if (logFile.isFile) append("\n--- jvm ---\n").append(logFile.readText().takeLast(8_000))
        }
        println(tail)
        assertTrue("Minecraft did not reach the title screen:\n$tail", reached)
        val logText = if (gameLog.isFile) gameLog.readText() else ""
        assertTrue("Minecraft crashed after the sound engine:\n$tail",
            !logText.contains("Default font failed to load") &&
                !logText.contains("Couldn't compile vertex program"))
    }
}
