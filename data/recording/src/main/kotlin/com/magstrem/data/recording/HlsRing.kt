package com.magstrem.data.recording

import java.io.File
import kotlin.math.ceil

/**
 * Rolling on-disk HLS window used for timeshift. Keeps segments until either [maxDurationMs] or
 * [maxBytes] is exceeded (whichever comes first), deleting the oldest; rewrites the live playlist
 * atomically (temp file + rename) so a reader never sees a half-written playlist.
 */
class HlsRing(private val dir: File, private val maxDurationMs: Long, private val maxBytes: Long) {
    private data class Entry(val seq: Long, val file: File, val durationMs: Long, val bytes: Long)

    private val entries = ArrayDeque<Entry>()
    val playlist: File = File(dir, "live.m3u8")

    init {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
    }

    val durationMs: Long @Synchronized get() = entries.sumOf { it.durationMs }
    val bytes: Long @Synchronized get() = entries.sumOf { it.bytes }
    val segmentCount: Int @Synchronized get() = entries.size

    @Synchronized
    fun add(segment: TsSegment) {
        val f = File(dir, "seg_${segment.sequence}.ts")
        val tmp = File(dir, "seg_${segment.sequence}.tmp")
        tmp.writeBytes(segment.bytes)
        tmp.renameTo(f)
        entries.addLast(Entry(segment.sequence, f, segment.durationMs, segment.bytes.size.toLong()))
        while (entries.size > MIN_SEGMENTS && (durationMs > maxDurationMs || bytes > maxBytes)) {
            entries.removeFirst().file.delete()
        }
        writePlaylist(ended = false)
    }

    /** Marks the stream finished (e.g. upstream ended) so players stop polling. */
    @Synchronized
    fun end() = writePlaylist(ended = true)

    @Synchronized
    fun clear() {
        entries.clear()
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun writePlaylist(ended: Boolean) {
        if (entries.isEmpty()) return
        val target = ceil(entries.maxOf { it.durationMs } / 1000.0).toInt().coerceAtLeast(1)
        val text = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n")
            append("#EXT-X-TARGETDURATION:").append(target).append('\n')
            append("#EXT-X-MEDIA-SEQUENCE:").append(entries.first().seq).append('\n')
            entries.forEach { e -> append("#EXTINF:").append("%.3f".format(java.util.Locale.US, e.durationMs / 1000.0)).append(",\n").append(e.file.name).append('\n') }
            if (ended) append("#EXT-X-ENDLIST\n")
        }
        val tmp = File(dir, "live.m3u8.tmp")
        tmp.writeText(text)
        tmp.renameTo(playlist)
    }

    private companion object { const val MIN_SEGMENTS = 3 }
}
