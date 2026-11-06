package com.magstrem.data.mediaservers

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaType
import com.magstrem.data.metadata.TitleCleaner

/**
 * A network share as a media source: folders are browsable, video files are playable.
 * Item ids are share-relative paths; playback goes through `smb://<sourceId>/<path>` which the
 * player opens with an [com.magstrem.core.model.SeekableSourceOpener].
 */
class SmbMediaClient(
    private val share: SmbShare,
    private val sourceId: Long,
    private val rootPath: String,
    private val shareName: String,
) : MediaServerClient {

    override fun libraries(): List<MediaLibrary> {
        val dirs = share.list(rootPath).filter { it.isDirectory }
        return if (dirs.isEmpty()) listOf(MediaLibrary(sourceId, rootPath, shareName, MediaType.FOLDER))
        else dirs.sortedBy { it.name.lowercase() }.map { MediaLibrary(sourceId, it.path, it.name, MediaType.FOLDER) }
    }

    override fun items(libraryId: String, offset: Int, limit: Int): MediaPage {
        val all = entries(libraryId)
        val slice = all.drop(offset).take(limit)
        return MediaPage(slice, all.size, (offset + slice.size).takeIf { it < all.size })
    }

    override fun children(item: MediaItem): List<MediaItem> = if (item.type == MediaType.FOLDER) entries(item.key.itemId) else emptyList()

    override fun item(itemId: String): MediaItem {
        val parent = itemId.substringBeforeLast('\\', "")
        return share.list(parent).firstOrNull { it.path == itemId }?.let(::toItem)
            ?: throw MediaServerException("File not found on the share", MediaServerException.Kind.NOT_FOUND)
    }

    /** Shares have no index: searches the current library tree is out of scope; returns nothing rather than walking the NAS. */
    override fun search(query: String, limit: Int): List<MediaItem> = emptyList()

    override fun stream(item: MediaItem): StreamInfo = StreamInfo(uri(sourceId, item.key.itemId))

    private fun entries(path: String): List<MediaItem> =
        share.list(path).filter { it.isDirectory || isVideo(it.name) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            .mapNotNull(::toItem)

    private fun toItem(e: SmbEntry): MediaItem? {
        if (e.isDirectory) return MediaItem(MediaKey(sourceId, e.path), MediaType.FOLDER, e.name)
        if (!isVideo(e.name)) return null
        val clean = TitleCleaner.clean(e.name)
        return MediaItem(
            key = MediaKey(sourceId, e.path),
            type = MediaType.VIDEO,
            title = clean.title,
            year = clean.year,
            seasonNumber = clean.season,
            episodeNumber = clean.episode,
            overview = null,
        )
    }

    companion object {
        private val videoExtensions = setOf("mkv", "mp4", "m4v", "avi", "mov", "ts", "m2ts", "webm", "wmv", "mpg", "mpeg")
        fun isVideo(name: String) = name.substringAfterLast('.', "").lowercase() in videoExtensions

        /** Custom scheme understood by the player: `smb://<sourceId>/<share-relative path with forward slashes>`. */
        fun uri(sourceId: Long, path: String) = "smb://$sourceId/" + path.replace('\\', '/').split('/').joinToString("/") { java.net.URLEncoder.encode(it, Charsets.UTF_8).replace("+", "%20") }

        fun parseUri(uri: String): Pair<Long, String>? {
            if (!uri.startsWith("smb://")) return null
            val rest = uri.removePrefix("smb://")
            val id = rest.substringBefore('/').toLongOrNull() ?: return null
            val path = rest.substringAfter('/', "").split('/').joinToString("\\") { java.net.URLDecoder.decode(it, Charsets.UTF_8) }
            return id to path
        }
    }
}
