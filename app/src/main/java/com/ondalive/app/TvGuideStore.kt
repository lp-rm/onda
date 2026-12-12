package com.ondalive.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal data class StoredGuide(val programmes: List<Programme>, val retryAt: Long)

internal class TvGuideStore(private val directory: File) {
    private var writes = 0

    fun read(key: String): StoredGuide? {
        val file = File(directory, "$key.guide")
        if (!file.isFile) return null
        return try {
            file.inputStream().buffered().use { source ->
                DataInputStream(GZIPInputStream(source).buffered()).use { input ->
                    val retryAt = input.readLong()
                    val count = input.readUnsignedByte()
                    if (count > 48) return null
                    val programmes = List(count) {
                        val start = input.readLong()
                        val end = input.readLong()
                        val title = input.readUTF()
                        val description = input.readUTF()
                        if (end <= start || title.isBlank() || title.length > 256 || description.length > 1_024) return null
                        Programme(title, start, end, description.ifEmpty { null })
                    }
                    // Read through the gzip checksum before trusting a cached schedule.
                    if (input.read() != -1) return null
                    StoredGuide(programmes, retryAt)
                }
            }
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun write(key: String, guide: StoredGuide) {
        if (!directory.isDirectory && !directory.mkdirs()) return
        val temporary = File(directory, "$key.tmp")
        try {
            temporary.outputStream().buffered().use { sink ->
                DataOutputStream(GZIPOutputStream(sink).buffered()).use { output ->
                    val programmes = guide.programmes.take(48)
                    output.writeLong(guide.retryAt)
                    output.writeByte(programmes.size)
                    for (programme in programmes) {
                        output.writeLong(programme.startMillis)
                        output.writeLong(programme.endMillis)
                        output.writeUTF(programme.title.take(256))
                        output.writeUTF(programme.description.orEmpty().take(1_024))
                    }
                }
            }
            val target = File(directory, "$key.guide")
            if (!temporary.renameTo(target)) {
                // Some filesystems reject renaming over an existing entry.
                if (!target.isFile || !target.delete() || !temporary.renameTo(target)) return
            }
            if (writes++ % 32 == 0) {
                directory.listFiles()?.filter { it.extension == "guide" }
                    ?.map { it to it.lastModified() }?.sortedByDescending { it.second }
                    ?.drop(256)?.forEach { it.first.delete() }
            }
        } catch (_: IOException) {
            // The in-memory guide still works if the TV runs out of storage.
        } finally {
            temporary.delete()
        }
    }
}
