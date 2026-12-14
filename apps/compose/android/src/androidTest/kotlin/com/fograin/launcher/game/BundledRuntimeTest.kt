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
        val marker = File(home, "fograin-android-pack.json")
        assertTrue("pack marker missing", marker.isFile)
        assertTrue(
            "marker does not pin the APK update that produced the runtime",
            marker.readText().contains("\"apkUpdatedAtMs\""),
        )
        println("bundled jre: ${home.absolutePath}")
    }

    /**
     * A runtime extracted before the current APK was installed cannot be
     * trusted: the archive behind `jre21.zip` can change between launcher
     * releases. Dropping the marker must trigger a fresh extraction instead of
     * reusing the stale directory.
     */
    @Test(timeout = 180_000)
    fun reExtractsWhenTheApkChanged() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(
            "APK has no runtime/jre21.zip asset",
            context.assets.list("runtime")?.contains("jre21.zip") == true,
        )
        val home = BundledRuntime.ensure(context, 21)
        assumeTrue("runtime pack is not installed", home != null)
        val marker = File(requireNotNull(home), "fograin-android-pack.json")
        marker.writeText("""{"schemaVersion":1,"id":"jre21","major":21}""")
        val again = BundledRuntime.ensure(context, 21)
        assertNotNull("runtime was not re-extracted", again)
        assertTrue("marker was not rewritten", marker.readText().contains("\"apkUpdatedAtMs\""))
    }
}
