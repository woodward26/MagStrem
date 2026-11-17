package com.magstrem.data.mediaservers

import com.magstrem.core.model.ExternalSubtitle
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

    override fun stream(item: MediaItem): StreamInfo {
        val path = item.key.itemId
        val siblings = runCatching { share.list(path.substringBeforeLast('\\', "")) }.getOrDefault(emptyList())
        return StreamInfo(uri(sourceId, path), subtitles = siblingSubtitles(path, siblings.filter { !it.isDirectory }.map { it.path }).map { (p, lang) ->
            ExternalSubtitle(uri(sourceId, p), ExternalSubtitle.mimeForExtension(p.substringAfterLast('.'))!!, lang, lang?.uppercase() ?: p.substringAfterLast('\\'))
        })
    }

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
            // Loose files: an episode pattern in the name or a "Season n" folder puts it under TV Shows.
            contentType = com.magstrem.core.model.VodContentClassifier.classify(
                com.magstrem.core.model.VodRaw(com.magstrem.core.model.VodSourceKind.SMB, e.name, season = clean.season, episode = clean.episode, path = e.path, sourceKey = sourceId.toString()),
            ).type,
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
        /**
         * Subtitle files next to a video: `Movie.srt`, `Movie.en.srt`, `Movie.eng.forced.vtt`. Returns each
         * path with the language tag found after the video's base name, if any.
         */
        fun siblingSubtitles(videoPath: String, siblingPaths: List<String>): List<Pair<String, String?>> {
            val base = videoPath.substringAfterLast('\\').substringBeforeLast('.').lowercase()
            return siblingPaths.mapNotNull { p ->
                val name = p.substringAfterLast('\\')
                val ext = name.substringAfterLast('.', "")
                if (ExternalSubtitle.mimeForExtension(ext) == null) return@mapNotNull null
                val stem = name.dropLast(ext.length + 1)
                if (!stem.lowercase().startsWith(base)) return@mapNotNull null
                val rest = stem.drop(base.length)
                if (rest.isNotEmpty() && rest[0] != '.' && rest[0] != '_' && rest[0] != '-') return@mapNotNull null
                val lang = rest.split('.', '_', '-').firstOrNull { it.length in 2..3 && it.all(Char::isLetter) }?.lowercase()
                p to lang
            }.sortedBy { it.first }
        }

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
