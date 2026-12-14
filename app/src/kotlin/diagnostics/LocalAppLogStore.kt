package org.rankoffline.app

import java.io.File

/** Small, bounded diagnostic journal. Files live in noBackupFilesDir. */
internal class LocalAppLogStore(
    private val directory: File,
    private val maxBytes: Long = 512 * 1024
) {
    private val current get() = File(directory, "app.log")
    private val previous get() = File(directory, "app.log.1")

    init { require(maxBytes > 0) }

    @Synchronized
    fun append(line: String) {
        if (!directory.exists() && !directory.mkdirs()) return
        val encoded = (line.replace('\n', ' ').replace('\r', ' ') + "\n").toByteArray(Charsets.UTF_8)
        if (encoded.size > maxBytes) return
        if (current.length() + encoded.size > maxBytes) {
            if (previous.exists() && !previous.delete()) return
            if (current.exists() && !current.renameTo(previous)) return
        }
        current.appendBytes(encoded)
    }

    @Synchronized
    fun readRecent(maxLines: Int = 500): List<String> {
        require(maxLines >= 0)
        if (maxLines == 0) return emptyList()
        val lines = ArrayDeque<String>(maxLines)
        listOf(previous, current).forEach { file ->
            if (file.isFile) file.bufferedReader(Charsets.UTF_8).useLines { source ->
                source.forEach { line ->
                    if (lines.size == maxLines) lines.removeFirst()
                    lines.addLast(line)
                }
            }
        }
        return lines.toList()
    }
}
