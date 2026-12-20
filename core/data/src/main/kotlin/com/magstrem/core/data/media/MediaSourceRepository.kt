package com.magstrem.core.data.media

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.xtreamCredentials
import com.magstrem.core.database.MediaSourceDao
import com.magstrem.core.database.MediaSourceEntity
import com.magstrem.core.database.PlaylistDao
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.model.AddonPreview
import com.magstrem.core.model.MediaSourceInfo
import com.magstrem.core.model.MediaSourceType
import com.magstrem.core.model.PlaylistSourceType
import com.magstrem.core.model.PlexLinkCode
import com.magstrem.data.addons.AddonException
import com.magstrem.data.addons.AddonManifests
import com.magstrem.data.addons.StremioAddonClient
import com.magstrem.data.mediaservers.JellyfinClient
import com.magstrem.data.mediaservers.JellyfinFlavor
import com.magstrem.data.mediaservers.MediaServerClient
import com.magstrem.data.mediaservers.MediaServerException
import com.magstrem.data.mediaservers.PlexAccountClient
import com.magstrem.data.mediaservers.PlexServerClient
import com.magstrem.data.mediaservers.SmbMediaClient
import com.magstrem.data.mediaservers.SmbShare
import com.magstrem.data.mediaservers.SmbTarget
import com.magstrem.data.mediaservers.XtreamVodClient
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.magstrem.core.model.metaLine

/** Overridable endpoints (tests point these at a mock server). */
data class MediaEndpoints(val plexApi: HttpUrl = "https://plex.tv/api/v2/".toHttpUrl())

/**
 * Configured media sources and live clients for them. Credentials go to the SecretStore
 * (`media:<id>:token|password|user`); Room only holds non-secret connection info.
 */
@Singleton
class MediaSourceRepository @Inject constructor(
    private val dao: MediaSourceDao,
    private val playlistDao: PlaylistDao,
    private val secrets: SecretStore,
    private val http: OkHttpClient,
    private val xtream: XtreamClient,
    private val endpoints: MediaEndpoints,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val clients = HashMap<Long, MediaServerClient>()
    private val shares = HashMap<Long, SmbShare>()

    fun observe(): Flow<List<MediaSourceInfo>> = dao.observeAll().map { list ->
        list.map { MediaSourceInfo(it.id, MediaSourceType.valueOf(it.type), it.name, it.baseUrl?.let(Redaction::url), it.lastError, it.playlistId) }
    }

    /** Every Xtream playlist also offers movies/series; create its media source on first use. */
    suspend fun ensureXtreamSources() = withContext(io) { createXtreamSources(dao, playlistDao) }

    suspend fun all(): List<MediaSourceInfo> = withContext(io) {
        dao.getAll().map { MediaSourceInfo(it.id, MediaSourceType.valueOf(it.type), it.name, it.baseUrl?.let(Redaction::url), it.lastError, it.playlistId) }
    }

    suspend fun addJellyfin(name: String, url: String, username: String, password: String): Long = withContext(io) {
        val device = deviceId()
        val probe = JellyfinClient(http, 0, url, JellyfinFlavor.JELLYFIN, device)
        val identity = probe.identity()
        val login = JellyfinClient(http, 0, url, identity.flavor, device).login(username, password)
        val type = if (identity.flavor == JellyfinFlavor.EMBY) MediaSourceType.EMBY else MediaSourceType.JELLYFIN
        val id = dao.insert(
            MediaSourceEntity(type = type.name, name = name.ifBlank { identity.name ?: type.label }, baseUrl = JellyfinClient.normalizeBase(url).toString(), userId = login.userId, playlistId = null, createdAt = System.currentTimeMillis()),
        )
        secrets.put(tokenKey(id), login.accessToken)
        id
    }

    suspend fun startPlexLink(): PlexLinkCode = withContext(io) { PlexAccountClient(http, deviceId(), endpoints.plexApi).createPin() }

    /**
     * Polls a PIN; once the user has linked, discovers servers, picks the first reachable connection of
     * the first server (local before remote before relay) and saves it. Returns the new source id or null
     * while still waiting.
     */
    suspend fun completePlexLink(pin: PlexLinkCode): Long? = withContext(io) {
        val account = PlexAccountClient(http, deviceId(), endpoints.plexApi)
        val accountToken = account.pollPin(pin.pinId) ?: return@withContext null
        val servers = account.servers(accountToken)
        if (servers.isEmpty()) throw MediaServerException("No Plex Media Server is available on this account", MediaServerException.Kind.NOT_FOUND)
        for (server in servers) {
            for (conn in server.connections) {
                val reachable = runCatching { PlexServerClient(http, 0, conn.uri, server.accessToken, deviceId()).identity() == server.machineId }.getOrDefault(false)
                if (!reachable) continue
                val id = dao.insert(MediaSourceEntity(type = MediaSourceType.PLEX.name, name = server.name, baseUrl = conn.uri, userId = server.machineId, playlistId = null, createdAt = System.currentTimeMillis()))
                secrets.put(tokenKey(id), server.accessToken)
                return@withContext id
            }
        }
        throw MediaServerException("Linked, but none of your Plex servers could be reached from this TV", MediaServerException.Kind.UNREACHABLE)
    }

    /** The add-on's manifest, fetched and parsed (nothing is installed). */
    suspend fun addonManifest(input: String): com.magstrem.data.addons.AddonManifest = withContext(io) { StremioAddonClient.fetchManifest(http, input).second }

    /** Fetches and validates an add-on manifest so the user can review what it provides before installing. */
    suspend fun previewAddon(input: String): AddonPreview = withContext(io) {
        val (url, m) = StremioAddonClient.fetchManifest(http, input)
        AddonPreview(url, m.name, m.version, m.description, AddonManifests.permissions(m).summary, m.adult)
    }

    /**
     * Installs an add-on. The manifest URL often embeds the user's add-on configuration (sometimes tokens),
     * so it is kept in the SecretStore; Room only stores the host for display and the add-on id.
     */
    suspend fun addAddon(input: String): Long = withContext(io) {
        val (url, m) = StremioAddonClient.fetchManifest(http, input)
        if (dao.getAll().any { it.type == MediaSourceType.ADDON.name && it.userId == m.id }) throw AddonException("${m.name} is already installed")
        val host = url.toHttpUrl().let { "${it.scheme}://${it.host}" }
        val id = dao.insert(MediaSourceEntity(type = MediaSourceType.ADDON.name, name = m.name, baseUrl = host, userId = m.id, playlistId = null, createdAt = System.currentTimeMillis()))
        secrets.put(addonKey(id), url)
        synchronized(clients) { clients.entries.removeAll { it.value is StremioAddonClient } } // peers lists rebuild with the new add-on
        id
    }

    /** Every installed add-on (for collecting streams and subtitles); ones that cannot be reached are skipped. */
    /**
     * What each installed add-on offers, from its manifest: how many catalogs (rows on Movies / TV Shows), whether it
     * finds video links, subtitles. Add-ons that cannot be read right now are left out.
     */
    suspend fun addonAbilities(): Map<Long, AddonAbilities> = addonClients().associate { c ->
        val p = AddonManifests.permissions(c.manifest)
        c.sourceId to AddonAbilities(
            movieCatalogs = c.manifest.catalogs.count { it.type == "movie" },
            seriesCatalogs = c.manifest.catalogs.count { it.type == "series" },
            links = p.streams, subtitles = p.subtitles,
        )
    }

    suspend fun addonClients(): List<StremioAddonClient> = withContext(io) {
        dao.getAll().filter { it.type == MediaSourceType.ADDON.name }.mapNotNull { runCatching { addonClient(it.id) }.getOrNull() }
    }

    private suspend fun addonClient(id: Long): StremioAddonClient {
        synchronized(clients) { clients[id] as? StremioAddonClient }?.let { return it }
        val url = secrets.get(addonKey(id)) ?: throw needsLogin()
        val (_, m) = StremioAddonClient.fetchManifest(http, url)
        val c = StremioAddonClient(http, id, url, m) { synchronized(clients) { clients.values.filterIsInstance<StremioAddonClient>() } }
        synchronized(clients) { clients[id] = c }
        return c
    }

    suspend fun addSmb(name: String, url: String, username: String?, password: String?): Long = withContext(io) {
        val (target, root) = SmbTarget.parse(url, username, password)
        SmbShare(target).use { it.list(root) } // validates host, credentials and path before saving
        val clean = "smb://${target.host}${if (target.port != 445) ":${target.port}" else ""}/${target.share}" + if (root.isNotEmpty()) "/" + root.replace('\\', '/') else ""
        val id = dao.insert(MediaSourceEntity(type = MediaSourceType.SMB.name, name = name.ifBlank { target.share }, baseUrl = clean, userId = null, playlistId = null, createdAt = System.currentTimeMillis()))
        username?.takeIf { it.isNotBlank() }?.let { secrets.put(userKey(id), it) }
        password?.let { secrets.put(passwordKey(id), it) }
        id
    }

    suspend fun delete(id: Long) = withContext(io) {
        synchronized(clients) { clients.remove(id) }
        synchronized(shares) { shares.remove(id) }?.close()
        dao.delete(id)
        listOf(tokenKey(id), userKey(id), passwordKey(id), addonKey(id)).forEach { secrets.remove(it) }
    }

    suspend fun setError(id: Long, error: String?) = withContext(io) { dao.setError(id, error?.let(Redaction::text)) }

    /** A ready client for a source (cached). */
    suspend fun client(id: Long): MediaServerClient = withContext(io) {
        synchronized(clients) { clients[id] }?.let { return@withContext it }
        val e = dao.get(id) ?: throw MediaServerException("Source removed", MediaServerException.Kind.NOT_FOUND)
        val c: MediaServerClient = when (MediaSourceType.valueOf(e.type)) {
            MediaSourceType.JELLYFIN, MediaSourceType.EMBY -> JellyfinClient(
                http, id, e.baseUrl!!, if (e.type == MediaSourceType.EMBY.name) JellyfinFlavor.EMBY else JellyfinFlavor.JELLYFIN,
                deviceId(), secrets.get(tokenKey(id)) ?: throw needsLogin(), e.userId,
            )
            MediaSourceType.PLEX -> PlexServerClient(http, id, e.baseUrl!!, secrets.get(tokenKey(id)) ?: throw needsLogin(), deviceId())
            MediaSourceType.XTREAM -> XtreamVodClient(xtream, id, secrets.xtreamCredentials(e.playlistId ?: -1) ?: throw needsLogin())
            MediaSourceType.ADDON -> {
                // Streams/subtitles come from every installed add-on: load the others too.
                dao.getAll().filter { it.type == MediaSourceType.ADDON.name && it.id != id }.forEach { runCatching { addonClient(it.id) } }
                return@withContext addonClient(id)
            }
            MediaSourceType.SMB -> {
                val (target, root) = SmbTarget.parse(e.baseUrl!!, secrets.get(userKey(id)), secrets.get(passwordKey(id)))
                SmbMediaClient(share(id, target), id, root, target.share)
            }
        }
        synchronized(clients) { clients[id] = c }
        c
    }

    /** The open SMB connection for a share source, used by the player's SMB data source. */
    suspend fun shareFor(id: Long): SmbShare = withContext(io) {
        synchronized(shares) { shares[id] }?.let { return@withContext it }
        val e = dao.get(id)?.takeIf { it.type == MediaSourceType.SMB.name } ?: throw MediaServerException("Not a share", MediaServerException.Kind.NOT_FOUND)
        val (target, _) = SmbTarget.parse(e.baseUrl!!, secrets.get(userKey(id)), secrets.get(passwordKey(id)))
        share(id, target)
    }

    private fun share(id: Long, target: SmbTarget): SmbShare = synchronized(shares) { shares.getOrPut(id) { SmbShare(target) } }

    private suspend fun deviceId(): String = secrets.get(DEVICE_KEY) ?: UUID.randomUUID().toString().also { secrets.put(DEVICE_KEY, it) }

    private fun needsLogin() = MediaServerException("Sign-in for this source is missing. Remove and add it again.", MediaServerException.Kind.AUTH)

    private companion object {
        const val DEVICE_KEY = "device:id"
        fun tokenKey(id: Long) = "media:$id:token"
        fun addonKey(id: Long) = "media:$id:addon"
        fun userKey(id: Long) = "media:$id:user"
        fun passwordKey(id: Long) = "media:$id:password"
    }
}

/** What one add-on offers: catalog rows per tab, video links ("streams"), subtitles. */
data class AddonAbilities(val movieCatalogs: Int, val seriesCatalogs: Int, val links: Boolean, val subtitles: Boolean) {
    /** One plain line for the add-ons list: "2 Movies rows  1 TV Shows row  Finds links". */
    val summary: String
        get() = listOfNotNull(
            movieCatalogs.takeIf { it > 0 }?.let { "$it Movies row" + if (it == 1) "" else "s" },
            seriesCatalogs.takeIf { it > 0 }?.let { "$it TV Shows row" + if (it == 1) "" else "s" },
            "Finds links".takeIf { links },
            "Subtitles".takeIf { subtitles },
        ).metaLine().ifEmpty { "Titles and details only" }
}

/** Gives every Xtream playlist its on-demand media source (shared with a backup restore, which needs them at once). */
internal suspend fun createXtreamSources(dao: MediaSourceDao, playlistDao: PlaylistDao) {
    playlistDao.getAll().filter { it.type == PlaylistSourceType.XTREAM.name }.forEach { pl ->
        if (dao.forPlaylist(pl.id) == null) {
            dao.insert(MediaSourceEntity(type = MediaSourceType.XTREAM.name, name = "${pl.name} on demand", baseUrl = null, userId = null, playlistId = pl.id, createdAt = System.currentTimeMillis()))
        }
    }
}
