package com.fograin.launcher.game

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fograin.launcher.runtime.BundledRuntime
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The loader installer launches `fograin_java` from the APK native directory. */
@RunWith(AndroidJUnit4::class)
class InstallerJavaTest {

    @Test(timeout = 120_000)
    fun runsTheInstallerJvmFromNativeLibraryDir() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val home = BundledRuntime.ensure(context, 21)
        assumeTrue("bundle runtime/jre21.zip first", home != null)
        val launcher = File(context.applicationInfo.nativeLibraryDir, "libfograin_java.so")
        assumeTrue("libfograin_java.so is not packaged", launcher.isFile)

        val process = ProcessBuilder(launcher.absolutePath, "-version")
            .redirectErrorStream(true)
            .apply {
                environment()["JAVA_HOME"] = home!!.absolutePath
                environment()["FOGRAIN_JAVA_HOME"] = home.absolutePath
            }
            .start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals("fograin_java failed:\n$output", 0, process.waitFor())
        assertTrue("fograin_java did not start:\n$output", output.contains("fograin_java"))
    }
}
