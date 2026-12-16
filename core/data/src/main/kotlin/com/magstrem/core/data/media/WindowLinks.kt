package com.magstrem.core.data.media

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaSourceType
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.StreamPlayability
import com.magstrem.core.model.VodLinks
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Where a MultiView window plays a film or episode from. */
sealed interface WindowLink {
    /** One line for the window's menu. */
    val label: String

    /**
     * The title's own copy. [account]: the IPTV playlist whose simultaneous streams it uses (an IPTV provider's film or
     * episode, or a catch-up programme); null for servers, shares and add-on catalogs, which use none.
     */
    data class Own(val sourceName: String?, val account: Long?) : WindowLink {
        override val label: String
            get() = if (account != null) "Playing from your IPTV provider (uses one of its streams)" else "Playing from ${sourceName ?: "its library"}"
    }

    /** A link an add-on found for the title (direct only). */
    data class Addon(val source: VodSource) : WindowLink {
        override val label: String
            get() = "Playing an add-on link: " + listOfNotNull(source.provider, source.tags.badges.firstOrNull()).joinToString(" · ") +
                ". Your IPTV streams stay free."
    }
}

/**
 * Which copies a MultiView window tries for a film or episode, in order. A title from an IPTV provider's on-demand
 * library holds one of the account's few simultaneous streams for as long as it plays, so while add-ons are used for
 * links (Settings → Add-ons) a direct add-on link is tried first and the provider's copy is the fallback: live windows
 * keep the account's streams. Titles from servers and shares play their own copy, unless links are set to add-ons only.
 */
object WindowLinks {
    /** Windows are small: links up to this height come first (larger files start slower and are heavier side by side). */
    const val PREFERRED_MAX_HEIGHT = 1080
    /** Add-on links kept to fall back on, one after another, when a link does not play. */
    const val MAX_ADDON_TRIES = 3

    /** Whether add-ons are asked before the title's own copy, for a title from a source of [type]. */
    fun addonsFirst(type: MediaSourceType?, links: VodLinks): Boolean = links.usesAddons && when (type) {
        MediaSourceType.XTREAM -> true
        MediaSourceType.JELLYFIN, MediaSourceType.EMBY, MediaSourceType.PLEX, MediaSourceType.SMB -> !links.usesProvider
        MediaSourceType.ADDON, null -> false
    }

    /**
     * The add-on links to try, best for a window first. Direct links only: a torrent needs the viewer's go-ahead before
     * it is added to their debrid service (given on the title page), and a web page does not play here. 1080p or less
     * first, then links that do not say, then taller ones; then the better picture, the add-on the viewer put first,
     * the smaller file.
     */
    fun ranked(found: List<VodSource>): List<VodSource> =
        found.filter { it.kind == SourceKind.ADDON && it.playability == StreamPlayability.DIRECT }
            .sortedWith(
                compareBy<VodSource> { tier(it.tags.height) }.thenByDescending { it.tags.rank }.thenBy { it.priority }
                    .thenBy { it.sizeBytes ?: Long.MAX_VALUE },
            )
            .take(MAX_ADDON_TRIES)

    private fun tier(height: Int?): Int = when {
        height == null -> 1
        height <= PREFERRED_MAX_HEIGHT -> 0
        else -> 2
    }

    /** The copies to try for a title: add-on links first when [addonsFirst], the own copy last when [ownAllowed]. */
    fun order(addon: List<VodSource>, own: WindowLink.Own, addonsFirst: Boolean, ownAllowed: Boolean): List<WindowLink> =
        if (!addonsFirst) listOf(own) else ranked(addon).map(WindowLink::Addon) + listOfNotNull(own.takeIf { ownAllowed })

    /**
     * The IMDb id of the catalogue entry that is [title] (cleaned of provider tags; [year] when known), among add-on
     * search results [hits]. With no year to tell remakes apart, only a single distinct match counts.
     */
    fun matchImdb(title: String, year: Int?, type: MediaType, hits: List<MediaItem>): String? {
        val clean = com.magstrem.data.metadata.TitleCleaner.clean(title)
        val wantedYear = year ?: clean.year
        fun norm(s: String) = s.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim()
        val ids = hits.asSequence()
            .filter { it.type == type && it.imdbId?.startsWith("tt") == true && norm(it.title).let { t -> t == norm(clean.title) || t == norm(title) } }
            .filter { wantedYear == null || it.year == null || it.year == wantedYear }
            .mapNotNull { it.imdbId }.distinct().toList()
        return if (wantedYear == null && ids.size > 1) null else ids.firstOrNull()
    }

    /** Year-less search text for [title] (provider tags such as "EN -" or "4K" removed). */
    fun searchText(title: String): String = com.magstrem.data.metadata.TitleCleaner.clean(title).title
}

/**
 * Finds the copies a MultiView window tries for a film or episode ([WindowLinks]), and their player requests.
 * Add-ons find links by IMDb id, which IPTV providers rarely give: it comes from the title itself, the metadata
 * provider (with the viewer's own TMDB key), or an add-on catalogue entry with the same title and year.
 */
@Singleton
class WindowLinkFinder @Inject constructor(
    private val sources: MediaSourceRepository,
    private val library: LibraryRepository,
    private val resolver: SourceResolver,
    private val metadata: MetadataRepository,
    private val settings: com.magstrem.core.datastore.SettingsRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** The copies to try for [item], in order; empty when links are add-ons only and none plays here. */
    suspend fun candidates(item: MediaItem): List<WindowLink> {
        val info = runCatching { sources.all() }.getOrDefault(emptyList()).firstOrNull { it.id == item.key.sourceId }
        val own = WindowLink.Own(info?.name, accountOf(item, info))
        val links = runCatching { settings.vodLinks.first() }.getOrDefault(VodLinks.PROVIDER_FIRST)
        val first = WindowLinks.addonsFirst(info?.type, links)
        val found = if (!first) emptyList() else withTimeoutOrNull(8_000) { runCatching { imdbFor(item) }.getOrNull() }
            ?.let { imdb -> runCatching { resolver.addonLinks(item, imdb) }.getOrDefault(emptyList()) }.orEmpty()
        return WindowLinks.order(found, own, first, ownAllowed = links.usesProvider)
    }

    /** The player request for [link], resuming [item] where it was left. */
    suspend fun request(link: WindowLink, item: MediaItem): PlaybackRequest = when (link) {
        is WindowLink.Own -> library.playback(item, fromStart = false)
        is WindowLink.Addon -> resolver.request(link.source.id, item, fromStart = false) ?: throw java.io.IOException("That add-on link is no longer available")
    }

    /**
     * Whether windows can play anything without an IPTV account stream: a media server or share, or (while add-ons are
     * used for links) an add-on that finds links.
     */
    suspend fun videoBeyondAccounts(): Boolean {
        val all = runCatching { sources.all() }.getOrDefault(emptyList())
        if (all.any { it.type in SERVERS }) return true
        val links = runCatching { settings.vodLinks.first() }.getOrDefault(VodLinks.PROVIDER_FIRST)
        return links.usesAddons && runCatching { sources.addonAbilities().values.any { it.links } }.getOrDefault(false)
    }

    private fun accountOf(item: MediaItem, info: com.magstrem.core.model.MediaSourceInfo?): Long? = when {
        item.key.sourceId == MediaKey.CATCHUP_SOURCE -> item.key.itemId.substringBefore(':').toLongOrNull()
        info?.type == MediaSourceType.XTREAM -> info.playlistId
        else -> null
    }

    /** A film's IMDb id, or for an episode its series'. */
    private suspend fun imdbFor(item: MediaItem): String? {
        val title = if (item.type == MediaType.EPISODE) item.seriesKey?.let { k -> runCatching { library.item(k) }.getOrNull() } ?: return null else item
        title.imdbId?.takeIf { it.startsWith("tt") }?.let { return it }
        runCatching { metadata.details(title).item.imdbId }.getOrNull()?.takeIf { it.startsWith("tt") }?.let { return it }
        val kind = if (title.type == MediaType.SERIES) MediaType.SERIES else MediaType.MOVIE
        val text = WindowLinks.searchText(title.title)
        val hits = coroutineScope {
            runCatching { sources.addonClients() }.getOrDefault(emptyList()).map { c ->
                async { withTimeoutOrNull(8_000) { withContext(io) { runCatching { c.search(text, 20) }.getOrDefault(emptyList()) } }.orEmpty() }
            }.awaitAll().flatten()
        }
        return WindowLinks.matchImdb(title.title, title.year, kind, hits)
    }

    private companion object {
        val SERVERS = setOf(MediaSourceType.JELLYFIN, MediaSourceType.EMBY, MediaSourceType.PLEX, MediaSourceType.SMB)
    }
}
