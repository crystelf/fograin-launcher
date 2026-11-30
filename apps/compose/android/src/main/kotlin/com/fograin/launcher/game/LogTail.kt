package com.fograin.launcher.game

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads only the tail of the game log.
 *
 * Minecraft's log can grow to several megabytes; the overlay refreshes every
 * 700 ms and must never read the whole file on the UI thread. The reader seeks
 * to the last 96 KiB and drops the first, possibly partial, line.
 */
object LogTail {

    const val DEFAULT_MAX_BYTES = 96 * 1024
    const val DEFAULT_MAX_LINES = 300

    fun read(
        file: File?,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        maxLines: Int = DEFAULT_MAX_LINES,
    ): List<String> {
        if (file == null || !file.isFile) return emptyList()
        val length = file.length()
        if (length <= 0L) return emptyList()
        val start = (length - maxBytes).coerceAtLeast(0L)
        val count = (length - start).toInt()
        if (count <= 0) return emptyList()
        val buffer = ByteArray(count)
        var read = 0
        try {
            RandomAccessFile(file, "r").use { access ->
                access.seek(start)
                while (read < count) {
                    val chunk = access.read(buffer, read, count - read)
                    if (chunk <= 0) break
                    read += chunk
                }
            }
        } catch (error: Throwable) {
            return emptyList()
        }
        if (read <= 0) return emptyList()
        var text = String(buffer, 0, read, Charsets.UTF_8)
        if (start > 0L) {
            // The window almost always starts mid-line; drop the fragment so
            // the first rendered line is not a chopped suffix.
            val newline = text.indexOf('\n')
            text = if (newline >= 0) text.substring(newline + 1) else ""
        }
        return text.lineSequence()
            .map(String::trimEnd)
            .filter(String::isNotEmpty)
            .toList()
            .takeLast(maxLines)
    }
}
