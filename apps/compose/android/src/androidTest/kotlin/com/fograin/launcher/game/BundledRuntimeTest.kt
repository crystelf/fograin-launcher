package com.fograin.launcher.game

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fograin.launcher.runtime.BundledRuntime
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the APK-bundled OpenJDK extracts into a `dlopen`-able location. */
@RunWith(AndroidJUnit4::class)
class BundledRuntimeTest {

    @Test(timeout = 180_000)
    fun extractsBundledJre() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(
            "APK has no runtime/jre21.zip asset",
            context.assets.list("runtime")?.contains("jre21.zip") == true,
        )
        val target = File(context.filesDir, "runtimes/jre21")
        target.deleteRecursively()
        val home = BundledRuntime.ensure(context, 21)
        assertNotNull("APK has no runtime/jre21.zip asset", home)
        val jvm = File(requireNotNull(home), "lib/server/libjvm.so")
        assertTrue("libjvm.so was not extracted", jvm.isFile)
        assertTrue("libjvm.so is not executable", jvm.canExecute())
        assertTrue("pack marker missing", File(home, "fograin-android-pack.json").isFile)
        println("bundled jre: ${home.absolutePath}")
    }
}
