package com.magstrem.core.data

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.Redaction
import com.magstrem.core.database.CategoryEntity
import com.magstrem.core.database.ChannelDao
import com.magstrem.core.database.ChannelEntity
import com.magstrem.core.database.EpgDao
import com.magstrem.core.database.EpgSourceEntity
import com.magstrem.core.database.PlaylistDao
import com.magstrem.core.database.PlaylistEntity
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.matching.StreamVariants
import com.magstrem.core.model.Playlist
import com.magstrem.core.model.PlaylistEntry
import com.magstrem.core.model.PlaylistSourceType
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xtream.XtreamClient
import com.magstrem.data.xtream.XtreamCredentials
import com.magstrem.data.xtream.XtreamLiveStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

sealed interface RefreshOutcome {
    data class Success(val channels: Int, val skipped: Int, val durationMs: Long) : RefreshOutcome
    data class Failure(val message: String, val retryable: Boolean) : RefreshOutcome
}

@Singleton
class PlaylistRepository @Inject constructor(
    private val playlistDao: PlaylistDao,
    private val channelDao: ChannelDao,
    private val epgDao: EpgDao,
    private val secrets: SecretStore,
    private val fetcher: HttpFetcher,
    private val parser: PlaylistParser,
    private val xtream: XtreamClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
    /** Backup server addresses and the server in use per playlist. */
    private val servers: PlaylistServers = PlaylistServers(secrets),
) {

    suspend fun backupServers(id: Long): List<String> = withContext(io) { servers.backups(id) }

    /** Saves the playlist's backup addresses (one per entry; blank and repeated ones left out). */
    suspend fun setBackupServers(id: Long, backups: List<String>) = withContext(io) { servers.setBackups(id, backups) }

    fun observe(): Flow<List<Playlist>> = playlistDao.observeAll().map { rows -> rows.map { it.toModel() } }

    suspend fun addM3u(name: String, url: String, epgUrl: String?, userAgent: String?): Long = withContext(io) {
        val id = playlistDao.insert(
            PlaylistEntity(
                name = name.trim(), type = PlaylistSourceType.M3U_URL.name,
                epgUrlHint = epgUrl?.trim()?.ifEmpty { null }, userAgent = userAgent?.trim()?.ifEmpty { null },
                autoRefreshHours = DEFAULT_REFRESH_HOURS, lastRefreshedAt = null, lastError = null, createdAt = System.currentTimeMillis(),
            ),
        )
        // The URL frequently embeds username/password, so it is stored encrypted, not in Room.
        secrets.put(SecretKeys.m3uUrl(id), url.trim())
        epgUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { ensureEpgSource(id, "$name guide", it) }
        id
    }

    /** Validates the login against the server before saving, so typos surface immediately. */
    suspend fun addXtream(name: String, server: String, username: String, password: String): Long = withContext(io) {
        val creds = XtreamCredentials(server.trim(), username.trim(), password)
        val info = xtream.authenticate(creds)
        val id = playlistDao.insert(
            PlaylistEntity(
                name = name.trim(), type = PlaylistSourceType.XTREAM.name, epgUrlHint = null, userAgent = null,
                autoRefreshHours = DEFAULT_REFRESH_HOURS, lastRefreshedAt = null, lastError = null,
                allowedFormats = info.allowedOutputFormats.joinToString(","), createdAt = System.currentTimeMillis(),
            ),
        )
        secrets.put(SecretKeys.xtreamServer(id), creds.serverUrl)
        secrets.put(SecretKeys.xtreamUser(id), creds.username)
        secrets.put(SecretKeys.xtreamPass(id), creds.password)
        epgDao.insertSource(EpgSourceEntity(name = "$name guide", url = null, playlistId = id))
        id
    }

    /**
     * An Xtream account from a backup: saved without the login check (the TV may be offline while restoring);
     * the first refresh checks it and reports a wrong login on the playlist as usual.
     */
    suspend fun restoreXtream(name: String, server: String, username: String, password: String): Long = withContext(io) {
        val creds = XtreamCredentials(server.trim(), username.trim(), password)
        val id = playlistDao.insert(
            PlaylistEntity(
                name = name.trim(), type = PlaylistSourceType.XTREAM.name, epgUrlHint = null, userAgent = null,
                autoRefreshHours = DEFAULT_REFRESH_HOURS, lastRefreshedAt = null, lastError = null, createdAt = System.currentTimeMillis(),
            ),
        )
        secrets.put(SecretKeys.xtreamServer(id), creds.serverUrl)
        secrets.put(SecretKeys.xtreamUser(id), creds.username)
        secrets.put(SecretKeys.xtreamPass(id), creds.password)
        epgDao.insertSource(EpgSourceEntity(name = "$name guide", url = null, playlistId = id))
        id
    }

    suspend fun delete(id: Long) = withContext(io) {
        epgDao.deleteSourcesForPlaylist(id)
        playlistDao.delete(id) // channels, categories, prefs cascade
        SecretKeys.all(id).forEach { secrets.remove(it) }
    }

    suspend fun setAutoRefreshHours(id: Long, hours: Int) = withContext(io) { playlistDao.setAutoRefreshHours(id, hours.coerceIn(0, 24)) }

    /**
     * The scheduled refresh: only playlists whose own interval has passed (10 minutes' slack, as WorkManager runs
     * late); playlists with refresh off are left alone.
     */
    suspend fun refreshDue(now: Long = System.currentTimeMillis()): Map<Long, RefreshOutcome> =
        playlistDao.getAll().filter { isDue(it.autoRefreshHours, it.lastRefreshedAt, now) }.associate { it.id to refresh(it.id) }

    suspend fun refreshAll(): Map<Long, RefreshOutcome> =
        playlistDao.getAll().associate { it.id to refresh(it.id) }

    suspend fun refresh(id: Long): RefreshOutcome = withContext(io) {
        val playlist = playlistDao.get(id) ?: return@withContext RefreshOutcome.Failure("Playlist no longer exists", false)
        val generation = System.nanoTime().let { maxOf(it, playlist.activeGeneration + 1) }
        val started = System.currentTimeMillis()
        try {
            val (count, skipped) = fromAnyServer(playlist, generation) { server ->
                when (PlaylistSourceType.valueOf(playlist.type)) {
                    PlaylistSourceType.XTREAM -> ingestXtream(playlist, generation, server)
                    PlaylistSourceType.M3U_URL, PlaylistSourceType.M3U_FILE -> ingestM3u(playlist, generation, server)
                }
            }
            if (count == 0) {
                channelDao.discardGeneration(id, generation)
                val msg = "The playlist contained no playable channels ($skipped skipped)"
                playlistDao.setError(id, msg)
                return@withContext RefreshOutcome.Failure(msg, false)
            }
            channelDao.activateGeneration(id, generation, System.currentTimeMillis())
            val ms = System.currentTimeMillis() - started
            Log.i(TAG, "Playlist $id refreshed: $count channels, $skipped skipped in ${ms}ms")
            RefreshOutcome.Success(count, skipped, ms)
        } catch (e: CancellationException) {
            withContext(kotlinx.coroutines.NonCancellable) { channelDao.discardGeneration(id, generation) }
            throw e
        } catch (e: Exception) {
            channelDao.discardGeneration(id, generation)
            val msg = Redaction.text(e.message ?: e.javaClass.simpleName)
            Log.w(TAG, "Playlist $id refresh failed: $msg")
            playlistDao.setError(id, msg)
            RefreshOutcome.Failure(msg, retryable = e is java.io.IOException && e !is com.magstrem.data.xtream.XtreamException.AuthFailed)
        }
    }

    /**
     * Loads the playlist from its main address, then from each backup in turn when the main one cannot be reached.
     * A login refused or an empty answer is not retried elsewhere. Whichever server delivered is the one used for
     * playback from now on (the main one again once it delivers).
     */
    private suspend fun fromAnyServer(playlist: PlaylistEntity, generation: Long, load: suspend (Int) -> Pair<Int, Int>): Pair<Int, Int> {
        val count = servers.servers(playlist.id).size.coerceAtLeast(1)
        var first: Exception? = null
        for (i in 0 until count) {
            try {
                val result = try {
                    load(i)
                } catch (e: Http2FallbackException) {
                    // The server broke the download over HTTP/2: once more at once, now over HTTP/1.1.
                    channelDao.discardGeneration(playlist.id, generation)
                    load(i)
                }
                return result.also { servers.use(playlist.id, i); if (i > 0) Log.i(TAG, "Playlist ${playlist.id} loaded from backup server $i") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                if (e is com.magstrem.data.xtream.XtreamException.AuthFailed || e is com.magstrem.data.xtream.XtreamException.InvalidServer) throw e
                if (first == null) first = e
                // What a failed attempt wrote is thrown away before the next server is tried.
                channelDao.discardGeneration(playlist.id, generation)
            }
        }
        throw first ?: IllegalStateException("No server answered")
    }

    /** [server]: index into the playlist's servers (0, the main address); channels are stored with main-server addresses. */
    private suspend fun ingestM3u(playlist: PlaylistEntity, generation: Long, server: Int = 0): Pair<Int, Int> {
        val main = secrets.get(SecretKeys.m3uUrl(playlist.id))
            ?: throw IllegalStateException("Playlist URL is missing. Edit the playlist and enter it again.")
        val all = servers.servers(playlist.id)
        // A backup given as a whole playlist address is loaded as given; a bare server takes the main address's path.
        val url = when {
            server == 0 -> main
            com.magstrem.core.playback.ServerFailover.isBareServer(all[server]) -> com.magstrem.core.playback.ServerFailover.moveTo(main, all, all[server])
            else -> all[server]
        }
        val categories = HashMap<String, Long>()
        val seenKeys = HashMap<String, Int>()
        var index = 0
        val report = fetcher.fetch(url, playlist.userAgent) { stream ->
            pipeBatched<PlaylistEntry, com.magstrem.core.model.ParseReport>(
                produce = { emit -> parser.parse(stream, url, emit) },
                consume = { batch ->
                    val rows = batch.map { e ->
                        val group = e.group?.trim()?.ifEmpty { null } ?: UNCATEGORISED
                        val categoryId = categories[group] ?: channelDao.insertCategory(
                            CategoryEntity(playlistId = playlist.id, generation = generation, remoteId = group, name = group, sortOrder = categories.size),
                        ).also { categories[group] = it }
                        index++
                        val baseKey = "${e.tvgId.orEmpty()}|${e.title}|$group"
                        val occurrence = seenKeys.merge(baseKey, 1, Int::plus)!!
                        val stored = if (server == 0) e else e.copy(url = com.magstrem.core.playback.ServerFailover.moveTo(e.url, all, all[0]))
                        stored.toEntity(playlist.id, generation, if (occurrence == 1) baseKey else "$baseKey#$occurrence", categoryId, index)
                    }
                    channelDao.insertChannels(rows)
                },
            )
        }
        report.header.epgUrls.forEach { ensureEpgSource(playlist.id, "${playlist.name} guide", it) }
        if (playlist.epgUrlHint == null) report.header.epgUrls.firstOrNull()?.let { playlistDao.setEpgUrlHint(playlist.id, it) }
        return report.entryCount to report.skippedCount
    }

    private suspend fun ingestXtream(playlist: PlaylistEntity, generation: Long, server: Int = 0): Pair<Int, Int> {
        val mainCreds = secrets.xtreamCredentials(playlist.id)
            ?: throw IllegalStateException("Xtream login is missing. Edit the playlist and enter it again.")
        val creds = if (server == 0) mainCreds else mainCreds.copy(serverUrl = servers.servers(playlist.id)[server])
        val info = xtream.authenticate(creds)
        playlistDao.setAllowedFormats(playlist.id, info.allowedOutputFormats.joinToString(","))
        val categoryIds = HashMap<String, Long>()
        xtream.liveCategories(creds).forEachIndexed { i, c ->
            categoryIds[c.id] = channelDao.insertCategory(CategoryEntity(playlistId = playlist.id, generation = generation, remoteId = c.id, name = c.name, sortOrder = i))
        }
        // A channel whose group the panel does not list (or that has none) goes to "Uncategorised", so it still shows
        // in a group, as in other players, rather than only under All channels.
        var uncategorised: Long? = null
        suspend fun groupOf(categoryId: String?): Long = categoryId?.let(categoryIds::get) ?: uncategorised
            ?: channelDao.insertCategory(CategoryEntity(playlistId = playlist.id, generation = generation, remoteId = UNCATEGORISED, name = UNCATEGORISED, sortOrder = categoryIds.size))
                .also { uncategorised = it }
        var index = 0
        val count = pipeBatched<XtreamLiveStream, Int>(
            produce = { emit -> xtream.liveStreams(creds, sink = emit) },
            consume = { batch ->
                channelDao.insertChannels(
                    batch.map { s ->
                        index++
                        val traits = StreamVariants.traits(s.name)
                        ChannelEntity(
                            playlistId = playlist.id, generation = generation, remoteId = s.streamId.toString(),
                            number = s.number ?: index, name = s.name, categoryId = groupOf(s.categoryId),
                            logoUrl = s.iconUrl, streamUrl = "$XTREAM_SCHEME${s.streamId}", tvgId = s.epgChannelId, tvgName = null,
                            variantKey = StreamVariants.variantKey(s.name), qualityRank = traits.quality.rank,
                            userAgent = null, referrer = null, headersJson = null, catchupDays = s.tvArchiveDays, sortOrder = index,
                        )
                    },
                )
            },
        )
        if (epgDao.sourcesForPlaylist(playlist.id).none { it.url == null }) {
            epgDao.insertSource(EpgSourceEntity(name = "${playlist.name} guide", url = null, playlistId = playlist.id))
        }
        return count to 0
    }

    private suspend fun ensureEpgSource(playlistId: Long, name: String, url: String) {
        if (epgDao.sourcesForPlaylist(playlistId).none { it.url == url }) {
            epgDao.insertSource(EpgSourceEntity(name = name, url = url, playlistId = playlistId))
        }
    }

    internal companion object {
        const val TAG = "MagPlaylist"
        const val XTREAM_SCHEME = "xtream:"
        const val UNCATEGORISED = "Uncategorised"
    }
}

/** New playlists refresh every 6 hours unless the viewer changes it. */
const val DEFAULT_REFRESH_HOURS = 6

/** Whether a playlist's scheduled refresh is due. */
fun isDue(intervalHours: Int, lastRefreshedAt: Long?, now: Long): Boolean =
    intervalHours > 0 && (lastRefreshedAt == null || now - lastRefreshedAt >= intervalHours * 3_600_000L - 10 * 60_000L)

private val PLAYLIST_HEADER_JSON = MapSerializer(String.serializer(), String.serializer())

/** A playlist entry as the channel row a refresh stores (shared with [PerformanceCheck], so it measures the same work). */
internal fun PlaylistEntry.toEntity(playlistId: Long, generation: Long, remoteId: String, categoryId: Long, index: Int): ChannelEntity {
    val traits = StreamVariants.traits(title)
    return ChannelEntity(
        playlistId = playlistId, generation = generation, remoteId = remoteId,
        number = channelNumber ?: index, name = title, categoryId = categoryId, logoUrl = logoUrl,
        streamUrl = url, tvgId = tvgId, tvgName = tvgName,
        variantKey = StreamVariants.variantKey(title), qualityRank = traits.quality.rank,
        userAgent = userAgent, referrer = referrer,
        headersJson = headers.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(PLAYLIST_HEADER_JSON, it) },
        catchupDays = catchup?.days, sortOrder = index,
        catchupType = catchup?.type, catchupSource = catchup?.source,
        drmJson = drm?.let { Json.encodeToString(PLAYLIST_HEADER_JSON, it.toMap()) },
    )
}
