package com.fograin.launcher.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AndroidRuntimePacksTest {

    @Test
    fun parsesBundledAndIndexedPackIds() {
        assertEquals(21, runtimePackMajor("jre21"))
        assertEquals(17, runtimePackMajor("jre17-arm64"))
        assertEquals(17, runtimePackMajor("android-jre17-arm64"))
    }

    @Test
    fun ignoresEntriesThatAreNotRuntimePacks() {
        assertNull(runtimePackMajor("cache"))
        assertNull(runtimePackMajor("jre17x"))
        assertNull(runtimePackMajor("jre-arm64"))
    }
}
