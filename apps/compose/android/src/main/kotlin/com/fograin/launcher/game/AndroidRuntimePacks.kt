package com.fograin.launcher.game

/**
 * Java major encoded in an installed runtime pack directory name.
 *
 * The runtime index names its downloads `jre17-arm64` while runtimes bundled in
 * the APK use `jre21`; launch planning must understand both. Returns null for
 * directories that are not runtime packs.
 */
internal fun runtimePackMajor(directoryName: String): Int? =
    Regex("(?:^|-)jre(\\d+)(?:-|$)")
        .find(directoryName)
        ?.groupValues
        ?.getOrNull(1)
        ?.toIntOrNull()
