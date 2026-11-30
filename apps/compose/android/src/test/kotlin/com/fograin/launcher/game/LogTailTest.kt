package com.fograin.launcher.game

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogTailTest {

    private fun withFile(content: String, block: (File) -> Unit) {
        val directory = Files.createTempDirectory("fograin-log-tail").toFile()
        val file = File(directory, "game.log")
        file.writeText(content)
        try {
            block(file)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun returnsOnlyTheRequestedTailLines() = withFile(
        (1..500).joinToString("\n") { "line $it" } + "\n",
    ) { file ->
        val lines = LogTail.read(file, maxLines = 10)
        assertEquals(10, lines.size)
        assertEquals("line 491", lines.first())
        assertEquals("line 500", lines.last())
    }

    @Test
    fun dropsThePartialFirstLineWhenTheWindowStartsMidFile() {
        // 4 KiB window: the first line inside the window is cut in half.
        val longPrefix = "x".repeat(4_000)
        withFile("$longPrefix\ncomplete line\nanother line\n") { file ->
            val lines = LogTail.read(file, maxBytes = 1_024, maxLines = 50)
            assertTrue(lines.none { it.startsWith("xxxx") })
            assertTrue(lines.contains("another line"))
        }
    }

    @Test
    fun missingOrEmptyFilesReturnNoLines() {
        assertTrue(LogTail.read(null).isEmpty())
        withFile("") { file ->
            assertTrue(LogTail.read(file).isEmpty())
        }
    }
}
