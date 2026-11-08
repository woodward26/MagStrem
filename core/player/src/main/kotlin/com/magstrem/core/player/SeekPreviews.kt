package com.magstrem.core.player

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import com.magstrem.core.model.SeekableSource
import com.magstrem.core.model.SeekableSourceOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Seek-preview thumbnails generated on the device: the nearest keyframe at the scrub position, decoded by
 * the platform's MediaMetadataRetriever on its own read of the file (HTTP, local file, or SMB through the
 * seekable openers). Positions are bucketed to 10 s and cached, so scrubbing back and forth is cheap.
 * Segmented streams (HLS/DASH) are not supported by the retriever and get no previews.
 */
class SeekPreviews(
    private val url: String,
    private val headers: Map<String, String>,
    private val openers: Set<SeekableSourceOpener>,
) : Closeable {
    private val mutex = Mutex()
    private var retriever: MediaMetadataRetriever? = null
    private var failed = false
    private val cache = LruCache<Long, Bitmap>(40)

    suspend fun frame(positionMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        val bucket = positionMs.coerceAtLeast(0) / BUCKET_MS * BUCKET_MS
        cache.get(bucket)?.let { return@withContext it }
        mutex.withLock {
            cache.get(bucket)?.let { return@withLock it }
            if (failed) return@withLock null
            val r = retriever ?: open()?.also { retriever = it } ?: run { failed = true; return@withLock null }
            val us = bucket * 1000
            val bmp = runCatching {
                if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, HEIGHT)
                else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { Bitmap.createScaledBitmap(it, WIDTH, HEIGHT, true) }
            }.getOrNull()
            bmp?.also { cache.put(bucket, it) }
        }
    }

    private fun open(): MediaMetadataRetriever? = runCatching {
        MediaMetadataRetriever().apply {
            val opener = openers.firstOrNull { it.canOpen(url) }
            when {
                opener != null -> setDataSource(SeekableMediaDataSource(opener.open(url)))
                url.startsWith("file:") -> setDataSource(File(java.net.URI(url)).absolutePath)
                else -> setDataSource(url, headers)
            }
        }
    }.getOrNull()

    override fun close() {
        runCatching { retriever?.release() }
        retriever = null
        cache.evictAll()
    }

    companion object {
        const val BUCKET_MS = 10_000L
        private const val WIDTH = 384
        private const val HEIGHT = 216

        /** Progressive sources only (the retriever cannot read HLS/DASH manifests). */
        fun supports(url: String): Boolean {
            val path = url.substringBefore('?').lowercase()
            return !path.endsWith(".m3u8") && !path.endsWith(".mpd")
        }
    }
}

/** Adapts a [SeekableSource] (SMB) to the platform's random-access MediaDataSource. */
private class SeekableMediaDataSource(private val source: SeekableSource) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        if (size == 0) 0 else source.read(position, buffer, offset, size)

    override fun getSize(): Long = source.length
    override fun close() = source.close()
}
