package com.fograin.launcher.runtime

/**
 * Embedded JVM entry point.
 *
 * The plan's argv is handed to `JLI_Launch` inside the `:game` process. The
 * call blocks until the JVM exits and returns its exit code; callers run it on
 * a dedicated thread with a large stack, never on the UI thread.
 *
 * No `CoreClient` is created here: the game process only reads the launch plan
 * and reports its result through a file.
 */
object VMLauncher {
    init {
        // Loading here (rather than lazily in [RuntimeNative]) makes a
        // packaging error surface before the game plan is consumed.
        RuntimeNative.ensureLoaded()
    }

    /**
     * Starts the JVM.
     *
     * @param jvmLibrary absolute path to `libjvm.so`.
     * @param jliLibrary absolute path to `libjli.so`, or `null` to use
     *   `JNI_CreateJavaVM`.
     * @param workingDirectory the instance's `.minecraft` directory.
     * @param logFile file that receives the game's stdout/stderr.
     * @param jvmArgs JVM options before the main class.
     * @param gameArgs arguments after the main class.
     * @param environment additional environment variables (`LD_LIBRARY_PATH`,
     *   renderer selection, …).
     * @return the JVM exit code, or a negative value when startup failed.
     */
    @JvmStatic
    external fun launch(
        jvmLibrary: String,
        jliLibrary: String?,
        workingDirectory: String,
        logFile: String,
        jvmArgs: Array<String>,
        mainClass: String,
        gameArgs: Array<String>,
        environment: Map<String, String>,
    ): Int
}
