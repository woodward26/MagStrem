package com.magstrem.data.addons

import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaType
import com.magstrem.data.mediaservers.MediaPage
import com.magstrem.data.mediaservers.MediaServerClient
import com.magstrem.data.mediaservers.MediaServerException
import com.magstrem.data.mediaservers.StreamInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

/**
 * Stremio add-on protocol (https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/protocol.md).
 *
 * Add-ons are **declarative**: a manifest plus JSON responses at `/{resource}/{type}/{id}.json`. Nothing an
 * add-on returns is ever executed; it can only describe catalogues, metadata, stream URLs and subtitle
 * files. Permission boundaries:
 *  - only http(s) manifests, catalogues, stream and subtitle URLs are played directly; a torrent (infoHash) is
 *    kept only as its hash, to be played through the viewer's own debrid account (never fetched by the app);
 *    usenet, archives and YouTube ids are left out, web pages open in a browser;
 *  - stream request headers from `proxyHeaders` are limited to [ALLOWED_HEADERS];
 *  - the user sees [AddonPermissions] (what it provides, adult/P2P flags) before installing.
 * MagStrem bundles no add-ons and provides no content.
 */
data class AddonCatalog(val type: String, val id: String, val name: String, val supportsSkip: Boolean, val supportsSearch: Boolean, val searchRequired: Boolean)

data class AddonResource(val name: String, val types: List<String>, val idPrefixes: List<String>?)

data class AddonManifest(
    val id: String,
    val version: String,
    val name: String,
    val description: String?,
    val logo: String?,
    val types: List<String>,
    val resources: List<AddonResource>,
    val catalogs: List<AddonCatalog>,
    val idPrefixes: List<String>?,
    val adult: Boolean,
    val p2p: Boolean,
    val configurationRequired: Boolean,
) {
    fun provides(resource: String, type: String, id: String? = null): Boolean = resources.any { r ->
        r.name == resource && type in r.types &&
            (id == null || (r.idPrefixes ?: idPrefixes)?.let { p -> p.any { id.startsWith(it) } } ?: true)
    }
}

data class AddonPermissions(val catalogs: Int, val metadata: Boolean, val streams: Boolean, val subtitles: Boolean, val types: List<String>, val adult: Boolean, val p2p: Boolean) {
    /** Plain-language lines shown before installing. */
    val summary: List<String>
        get() = buildList {
            if (catalogs > 0) add("Adds $catalogs catalogue(s) to Movies & Series (${types.joinToString()})")
            if (metadata) add("Provides titles, posters and descriptions")
            if (streams) add("Provides video links (only direct web links are used)")
            if (subtitles) add("Provides subtitle files")
            if (adult) add("Declares adult content")
            if (p2p) add("Declares peer-to-peer streams: those are not supported and will be ignored")
            add("Cannot run code on this TV and cannot read your other accounts")
        }
}

class AddonException(message: String) : IOException(message)

object AddonManifests {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Accepts what users paste: `stremio://host/path/manifest.json`, an https URL with or without
     * `/manifest.json`. Returns the manifest URL. Only http(s) is accepted.
     */
    fun normalizeUrl(input: String): String {
        var s = input.trim()
        if (s.startsWith("stremio://", ignoreCase = true)) s = "https://" + s.substring("stremio://".length)
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) throw AddonException("Add-on address must start with https:// (or stremio://)")
        val url = s.toHttpUrlOrNull() ?: throw AddonException("Not a valid web address")
        val path = url.encodedPath.trimEnd('/')
        val manifestPath = if (path.endsWith("/manifest.json")) path else "$path/manifest.json"
        return url.newBuilder().encodedPath(manifestPath).query(null).fragment(null).build().toString()
    }

    /** Base URL that resource paths are appended to (the manifest URL without `/manifest.json`). */
    fun baseOf(manifestUrl: String): String = manifestUrl.removeSuffix("/manifest.json")

    fun parse(raw: String): AddonManifest {
        val o = runCatching { json.parseToJsonElement(raw) as JsonObject }.getOrNull() ?: throw AddonException("The manifest is not valid JSON")
        val id = o.s("id") ?: throw AddonException("The manifest has no id")
        val name = o.s("name") ?: throw AddonException("The manifest has no name")
        val version = o.s("version") ?: throw AddonException("The manifest has no version")
        val types = o.strings("types")
        val idPrefixes = (o["idPrefixes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val resources = (o["resources"] as? JsonArray).orEmpty().mapNotNull { r ->
            when (r) {
                is JsonPrimitive -> r.contentOrNull?.let { AddonResource(it, types, null) }
                is JsonObject -> r.s("name")?.let { n ->
                    AddonResource(n, r.strings("types").ifEmpty { types }, (r["idPrefixes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
                }
                else -> null
            }
        }
        if (resources.isEmpty()) throw AddonException("The manifest declares no resources")
        val catalogs = (o["catalogs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { c ->
            val extras = (c["extra"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val legacySupported = c.strings("extraSupported")
            val legacyRequired = c.strings("extraRequired")
            fun has(n: String) = extras.any { it.s("name") == n } || n in legacySupported
            fun required(n: String) = extras.any { it.s("name") == n && it.b("isRequired") == true } || n in legacyRequired
            // Catalogues that need an extra we never send (e.g. a mandatory genre) cannot be listed.
            val otherRequired = extras.any { it.b("isRequired") == true && it.s("name") !in setOf("search", "skip") } || legacyRequired.any { it !in setOf("search", "skip") }
            if (otherRequired) return@mapNotNull null
            AddonCatalog(c.s("type") ?: return@mapNotNull null, c.s("id") ?: return@mapNotNull null, c.s("name") ?: c.s("id")!!, has("skip"), has("search"), required("search"))
        }
        val hints = o["behaviorHints"] as? JsonObject
        return AddonManifest(
            id, version, name, o.s("description"), o.s("logo"), types, resources, catalogs, idPrefixes,
            adult = hints?.b("adult") == true, p2p = hints?.b("p2p") == true, configurationRequired = hints?.b("configurationRequired") == true,
        )
    }

    fun permissions(m: AddonManifest) = AddonPermissions(
        catalogs = m.catalogs.count { !it.searchRequired },
        metadata = m.resources.any { it.name == "meta" },
        streams = m.resources.any { it.name == "stream" },
        subtitles = m.resources.any { it.name == "subtitles" },
        types = (m.catalogs.map { it.type } + m.resources.flatMap { it.types }).distinct(),
        adult = m.adult, p2p = m.p2p,
    )

    internal fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    internal fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
    internal fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    internal fun JsonObject.strings(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
}

/** One playable stream an add-on offers: [name] and [description] are the add-on's own text about it. */
data class AddonStream(
    val addon: String,
    /** The playable address for [StreamPlayability.DIRECT] streams; empty otherwise. Never logged. */
    val url: String,
    val headers: Map<String, String>,
    val name: String?,
    val description: String?,
    val subtitles: List<ExternalSubtitle>,
    val playability: com.magstrem.core.model.StreamPlayability = com.magstrem.core.model.StreamPlayability.DIRECT,
    /** The web page for [StreamPlayability.EXTERNAL_ONLY] streams. */
    val externalUrl: String? = null,
    /** The torrent's info hash for [StreamPlayability.DEBRID_REQUIRED] streams (40 hex or 32 base32). Never logged. */
    val infoHash: String? = null,
    /** Which file of the torrent the stream is (0-based, the torrent's order), when the add-on says. */
    val fileIdx: Int? = null,
    /** The file's name, when the add-on gives it (`behaviorHints.filename`). */
    val fileName: String? = null,
) {
    // Stream addresses and torrent hashes are never printed.
    override fun toString() = "AddonStream(addon=$addon, name=$name, playability=$playability)"
}

/** Request headers an add-on may ask for on its stream URLs; anything else (e.g. Host, Authorization) is dropped. */
/** A BitTorrent info hash as add-ons send it: 40 hex characters or 32 base32 characters (lower-cased first). */
private val HASH = Regex("^([0-9a-f]{40}|[a-z2-7]{32})$")

val ALLOWED_HEADERS = setOf("user-agent", "referer", "origin", "cookie", "accept", "accept-language")

/**
 * One installed add-on exposed through MagStrem's [MediaServerClient] contract, so its catalogues show in
 * Movies & Series and play in the normal player. Item ids are `type|addonItemId`; episodes `series|videoId`.
 *
 * [peers] are the other installed add-ons: like Stremio, streams and subtitles for an item are collected
 * from every add-on that declares the `stream`/`subtitles` resource for its type and id prefix.
 */
class StremioAddonClient(
    private val http: OkHttpClient,
    /** The media source this add-on is installed as (its place in the viewer's add-on order). */
    val sourceId: Long,
    manifestUrl: String,
    val manifest: AddonManifest,
    private val peers: () -> List<StremioAddonClient> = { emptyList() },
) : MediaServerClient {
    private val base = AddonManifests.baseOf(manifestUrl)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override val allowsParallelReads: Boolean get() = true

    override fun libraries(): List<MediaLibrary> = manifest.catalogs.filter { !it.searchRequired }.map { c ->
        MediaLibrary(sourceId, "${c.type}|${c.id}", c.name, kindOf(c.type))
    }

    /** An add-on has no "recently added"; the head of its first catalogue is what it features. */
    override fun recentlyAdded(limit: Int): List<MediaItem> =
        libraries().firstOrNull()?.let { runCatching { items(it.id, 0, limit).items.take(limit) }.getOrDefault(emptyList()) }.orEmpty()

    override fun items(libraryId: String, offset: Int, limit: Int): MediaPage {
        val (type, id) = libraryId.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val catalog = manifest.catalogs.firstOrNull { it.type == type && it.id == id } ?: throw MediaServerException("Unknown catalogue", MediaServerException.Kind.NOT_FOUND)
        if (offset > 0 && !catalog.supportsSkip) return MediaPage(emptyList(), offset, null)
        val metas = get(resourcePath("catalog", type, id, if (offset > 0) mapOf("skip" to "$offset") else emptyMap())).arr("metas")
        val items = metas.mapNotNull { (it as? JsonObject)?.let(::toItem) }
        // The protocol has no total; another page exists only if this one was not short and skip is supported.
        val next = if (catalog.supportsSkip && items.isNotEmpty()) offset + items.size else null
        return MediaPage(items, offset + items.size + if (next != null) 1 else 0, next)
    }

    override fun children(item: MediaItem): List<MediaItem> {
        val (type, id) = split(item.key.itemId)
        val meta = get(resourcePath("meta", type, id)).obj("meta") ?: return emptyList()
        val videos = meta.arr("videos").mapNotNull { it as? JsonObject }
        val seriesTitle = meta.s("name")
        return when (item.type) {
            MediaType.SERIES -> videos.mapNotNull { it.int("season") }.distinct().sorted().map { s ->
                MediaItem(MediaKey(sourceId, "$type|$id|$s"), MediaType.SEASON, if (s == 0) "Specials" else "Season $s", seasonNumber = s, seriesKey = item.key, seriesTitle = seriesTitle)
            }.ifEmpty { videos.mapNotNull { v -> episode(v, type, item, seriesTitle) } }
            MediaType.SEASON -> {
                val season = item.key.itemId.substringAfterLast('|').toIntOrNull()
                videos.filter { it.int("season") == season }.sortedBy { it.int("episode") ?: 0 }.mapNotNull { v -> episode(v, type, item, seriesTitle) }
            }
            else -> emptyList()
        }
    }

    private fun episode(v: JsonObject, type: String, parent: MediaItem, seriesTitle: String?): MediaItem? {
        val vid = v.s("id") ?: return null
        return MediaItem(
            MediaKey(sourceId, "$type|$vid"), MediaType.EPISODE, v.s("title") ?: v.s("name") ?: "Episode",
            overview = v.s("overview") ?: v.s("description"), posterUrl = v.s("thumbnail"),
            seasonNumber = v.int("season"), episodeNumber = v.int("episode"), parentKey = parent.key,
            seriesKey = parent.seriesKey ?: parent.key, seriesTitle = seriesTitle,
            premiereAt = v.s("released")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() },
        )
    }

    override fun item(itemId: String): MediaItem {
        val (type, id) = split(itemId)
        if (!manifest.provides("meta", type, id)) {
            // No meta resource: an item is only what its catalogue said; rebuild a minimal one.
            return MediaItem(MediaKey(sourceId, itemId), kindOf(type), id)
        }
        val meta = get(resourcePath("meta", type, id)).obj("meta") ?: throw MediaServerException("Item not found", MediaServerException.Kind.NOT_FOUND)
        return toItem(meta) ?: throw MediaServerException("Item not found", MediaServerException.Kind.NOT_FOUND)
    }

    /**
     * The trailers the add-on's meta lists: `trailerStreams` (a direct `url` plays here, a `ytId` goes to YouTube) and the
     * older `trailers` list (YouTube ids). Nothing when the add-on has no meta resource.
     */
    override fun trailers(item: MediaItem): List<com.magstrem.core.model.Trailer> {
        val (type, id) = split(item.key.itemId)
        if (!manifest.provides("meta", type, id)) return emptyList()
        val meta = runCatching { get(resourcePath("meta", type, id)).obj("meta") }.getOrNull() ?: return emptyList()
        return trailersOf(meta, manifest.name)
    }

    override fun search(query: String, limit: Int): List<MediaItem> = search(query, null, limit)

    /** What this add-on's search catalogues of [type] (`movie`, `series`; null for every type) list for [query]. */
    fun search(query: String, type: String?, limit: Int): List<MediaItem> = manifest.catalogs.filter { it.supportsSearch && (type == null || it.type == type) }.flatMap { c ->
        runCatching { get(resourcePath("catalog", c.type, c.id, mapOf("search" to query))).arr("metas").mapNotNull { (it as? JsonObject)?.let(::toItem) } }.getOrDefault(emptyList())
    }.take(limit)

    override fun stream(item: MediaItem): StreamInfo {
        val (type, id) = split(item.key.itemId)
        val providers = (listOf(this) + peers().filter { it !== this }).filter { it.manifest.provides("stream", type, id) }
        if (providers.isEmpty()) throw MediaServerException("No installed add-on provides video for this item", MediaServerException.Kind.NOT_FOUND)
        var lastError: Exception? = null
        for (p in providers) {
            val streams = try {
                p.get(p.resourcePath("stream", type, id)).arr("streams").mapNotNull { it as? JsonObject }
            } catch (e: Exception) { lastError = e; continue }
            val playable = streams.firstNotNullOfOrNull { s -> s.s("url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { s to it } } ?: continue
            val (s, url) = playable
            val headers = (s.obj("behaviorHints")?.obj("proxyHeaders")?.obj("request")).orEmpty()
                .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
                .filter { (k, _) -> k.lowercase() in ALLOWED_HEADERS }.toMap()
            val subs = subtitlesFrom(s.arr("subtitles")) + collectSubtitles(type, id)
            return StreamInfo(url, headers, item.runtimeMs, subs.distinctBy { it.url }, isLive = type == "tv" || type == "channel")
        }
        throw (lastError as? MediaServerException) ?: MediaServerException("The add-ons returned no playable web stream (torrent and other link types are not supported)", MediaServerException.Kind.NOT_FOUND)
    }

    /**
     * Every directly playable (http/https) stream this add-on lists for [type]/[id] (`movie`/`tt0111161`, or
     * `series`/`tt0903747:1:2` for an episode). Torrent and other link kinds are left out. Empty when the
     * add-on does not provide streams for the id. Subtitles are this add-on's own for each stream.
     */
    fun streams(type: String, id: String, timeoutMs: Long = 0): List<AddonStream> {
        if (!manifest.provides("stream", type, id)) return emptyList()
        return get(resourcePath("stream", type, id), timeoutMs).arr("streams").mapNotNull { it as? JsonObject }.mapNotNull { s ->
            // Every kind is classified: direct links play, torrents and web pages are offered with what they need,
            // YouTube ids and unknown kinds are left out. A torrent keeps its hash (validated, never printed) and which
            // file the add-on meant, for the viewer's debrid service.
            val playability = com.magstrem.core.model.StreamPlayability.of(s.s("url"), s.s("infoHash"), s.s("externalUrl"), s.s("ytId"))
            if (playability == com.magstrem.core.model.StreamPlayability.UNPLAYABLE) return@mapNotNull null
            val headers = (s.obj("behaviorHints")?.obj("proxyHeaders")?.obj("request")).orEmpty()
                .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
                .filter { (k, _) -> k.lowercase() in ALLOWED_HEADERS }.toMap()
            AddonStream(
                addon = manifest.name, url = if (playability == com.magstrem.core.model.StreamPlayability.DIRECT) s.s("url").orEmpty() else "", headers = headers,
                name = s.s("name"), description = s.s("description") ?: s.s("title"),
                subtitles = subtitlesFrom(s.arr("subtitles")),
                playability = playability,
                externalUrl = s.s("externalUrl")?.takeIf { playability == com.magstrem.core.model.StreamPlayability.EXTERNAL_ONLY },
                infoHash = s.s("infoHash")?.trim()?.lowercase()?.takeIf { playability == com.magstrem.core.model.StreamPlayability.DEBRID_REQUIRED && HASH.matches(it) },
                fileIdx = (s["fileIdx"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 },
                fileName = s.obj("behaviorHints")?.s("filename"),
            )
        }
    }

    private fun collectSubtitles(type: String, id: String): List<ExternalSubtitle> =
        (listOf(this) + peers().filter { it !== this }).filter { it.manifest.provides("subtitles", type, id) }.flatMap { p ->
            runCatching { p.subtitlesFrom(p.get(p.resourcePath("subtitles", type, id)).arr("subtitles")) }.getOrDefault(emptyList())
        }

    private fun subtitlesFrom(list: List<JsonElement>): List<ExternalSubtitle> = list.mapNotNull { it as? JsonObject }.mapNotNull { s ->
        val url = s.s("url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return@mapNotNull null
        val ext = url.substringBefore('?').substringAfterLast('.', "")
        val mime = ExternalSubtitle.mimeForExtension(ext) ?: ExternalSubtitle.MIME_SRT // OpenSubtitles-style add-ons serve SRT without an extension
        val lang = s.s("lang")
        ExternalSubtitle(url, mime, lang, "${lang ?: "Subtitle"}\u2003${manifest.name}")
    }

    private fun toItem(o: JsonObject): MediaItem? {
        val id = o.s("id") ?: return null
        val type = o.s("type") ?: return null
        val kind = kindOf(type)
        val year = o.s("releaseInfo")?.take(4)?.toIntOrNull() ?: o.s("year")?.take(4)?.toIntOrNull()
        return MediaItem(
            key = MediaKey(sourceId, "$type|$id"), type = kind, title = o.s("name") ?: return null, year = year,
            contentType = com.magstrem.core.model.VodContentClassifier.classify(
                com.magstrem.core.model.VodRaw(com.magstrem.core.model.VodSourceKind.ADDON, o.s("name").orEmpty(), declaredType = type, sourceKey = sourceId.toString()),
            ).type,
            overview = o.s("description"), posterUrl = o.s("poster"), backdropUrl = o.s("background"),
            runtimeMs = o.s("runtime")?.let { Regex("""(\d+)\s*min""").find(it)?.groupValues?.get(1)?.toLongOrNull()?.times(60_000) },
            genres = o.strings("genres").ifEmpty { o.strings("genre") },
            serverRating = o.d("imdbRating"),
            imdbId = id.takeIf { it.startsWith("tt") }?.substringBefore(':'),
        )
    }

    private fun kindOf(type: String) = when (type) {
        "movie" -> MediaType.MOVIE
        "series" -> MediaType.SERIES
        else -> MediaType.VIDEO // tv, channel, other: directly playable
    }

    /** `type|id` (items) or `type|id|season` (seasons) → (type, id). */
    private fun split(itemId: String): Pair<String, String> {
        val parts = itemId.split('|')
        if (parts.size < 2 || parts[0].isEmpty()) throw MediaServerException("Malformed add-on item", MediaServerException.Kind.MALFORMED)
        return parts[0] to parts[1]
    }

    internal fun resourcePath(resource: String, type: String, id: String, extra: Map<String, String> = emptyMap()): String {
        val enc = { s: String -> URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20") }
        val extraPart = if (extra.isEmpty()) "" else "/" + extra.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        return "$base/$resource/${enc(type)}/${enc(id)}$extraPart.json"
    }

    /** GETs [url] as JSON; with [timeoutMs] above 0 the whole call (connect, wait, read) is abandoned after that long. */
    internal fun get(url: String, timeoutMs: Long = 0): JsonObject {
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        val call = http.newCall(req).apply { if (timeoutMs > 0) timeout().timeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
        val r = try { call.execute() } catch (e: IOException) {
            throw MediaServerException("Add-on unreachable: ${e.javaClass.simpleName}", MediaServerException.Kind.UNREACHABLE, e)
        }
        r.use {
            if (it.code == 404) throw MediaServerException("Not found", MediaServerException.Kind.NOT_FOUND)
            if (!it.isSuccessful) throw MediaServerException("Add-on returned HTTP ${it.code}", MediaServerException.Kind.HTTP)
            val body = readLimited(it.body) ?: throw MediaServerException("Add-on response too large", MediaServerException.Kind.MALFORMED)
            return runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull()
                ?: throw MediaServerException("Add-on returned malformed JSON", MediaServerException.Kind.MALFORMED)
        }
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull?.toInt() ?: it.contentOrNull?.toIntOrNull() }
    private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()
    private fun JsonObject.strings(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    companion object {
        /** Trailers from a meta object (see [trailers]); only http(s) links count as files. */
        fun trailersOf(meta: JsonObject, addon: String): List<com.magstrem.core.model.Trailer> {
            fun o(e: kotlinx.serialization.json.JsonElement) = e as? JsonObject
            fun JsonObject.txt(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val streams = (meta["trailerStreams"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull(::o).mapNotNull { t ->
                val title = t.txt("title") ?: t.txt("name") ?: "Trailer"
                val url = t.txt("url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                when {
                    url != null -> com.magstrem.core.model.Trailer(title, addon, url = url)
                    else -> com.magstrem.core.model.Trailer.youtubeIdOf(t.txt("ytId"))?.let { com.magstrem.core.model.Trailer(title, addon, youtubeId = it) }
                }
            }
            val legacy = (meta["trailers"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull(::o).mapNotNull { t ->
                com.magstrem.core.model.Trailer.youtubeIdOf(t.txt("source"))?.let { com.magstrem.core.model.Trailer(t.txt("type") ?: "Trailer", addon, youtubeId = it) }
            }
            return streams + legacy
        }

        private const val MAX_BODY = 8L * 1024 * 1024

        /** Body as text, or null when it exceeds [MAX_BODY] (checked while reading, not after). */
        internal fun readLimited(body: okhttp3.ResponseBody): String? {
            if (body.contentLength() > MAX_BODY) return null
            val source = body.source()
            if (source.request(MAX_BODY + 1)) return null
            return source.buffer.readUtf8()
        }

        /** Downloads and validates a manifest; the caller shows [AddonManifests.permissions] before saving. */
        fun fetchManifest(http: OkHttpClient, input: String): Pair<String, AddonManifest> {
            val url = AddonManifests.normalizeUrl(input)
            val body = try {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw AddonException("The add-on answered HTTP ${r.code}")
                    readLimited(r.body) ?: throw AddonException("The add-on manifest is too large")
                }
            } catch (e: AddonException) { throw e } catch (e: IOException) { throw AddonException("Could not reach the add-on (${e.javaClass.simpleName})") }
            val m = AddonManifests.parse(body)
            if (m.configurationRequired) throw AddonException("This add-on must be configured on its website first; paste the configured address")
            return url to m
        }
    }
}
