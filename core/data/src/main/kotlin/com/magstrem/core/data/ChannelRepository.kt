package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.ChannelDao
import com.magstrem.core.database.ChannelEntity
import com.magstrem.core.database.PlaylistDao
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.matching.LogicalChannels
import com.magstrem.core.matching.RadioChannels
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

class PlaybackUnavailableException(message: String) : IllegalStateException(message)

/** Channel access for the active profile. Prefs (favourite/hidden/history) are always profile-scoped. */
@Singleton
class ChannelRepository @Inject constructor(
    private val channelDao: ChannelDao,
    private val playlistDao: PlaylistDao,
    private val secrets: SecretStore,
    private val xtream: XtreamClient,
    private val profiles: ProfileRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
    /** Parental locks; null in tests that do not need them. */
    private val parental: ParentalLocks? = null,
    /** Backup server addresses and the server in use per playlist. */
    private val servers: PlaylistServers = PlaylistServers(secrets),
    private val failed: FailedVersions = FailedVersions(),
) {
    private val headerJson = MapSerializer(String.serializer(), String.serializer())
    // Lists are read again when the profile or the way names are shown changes.
    private val profile = kotlinx.coroutines.flow.combine(profiles.activeProfileId, ChannelNameStyle.normalCase) { id, _ -> id }

    /**
     * Channel lists run to thousands of rows: building the models and grouping versions happen on the IO thread, not in
     * the collector (a screen's main thread), and a list equal to the last one is not sent again. Favourite, health and
     * watched writes touch the channel table and re-run these queries; on the main thread each re-run cost frames.
     */
    private fun <T> Flow<List<T>>.offMain(): Flow<List<T>> = distinctUntilChanged().flowOn(io)

    fun observeCategories(playlistId: Long): Flow<List<ChannelCategory>> = profile.flatMapLatest { pid ->
        channelDao.observeCategories(playlistId, pid).map { rows -> rows.map { ChannelCategory(it.id, it.playlistId, it.name, it.channelCount) } }
    }.offMain()

    fun observeChannels(playlistId: Long, categoryId: Long?): Flow<List<Channel>> =
        profile.flatMapLatest { pid -> channelDao.observeChannels(playlistId, categoryId, pid).map { rows -> rows.map { it.toModel() } } }.offMain()

    fun observeAllChannels(playlistId: Long): Flow<List<Channel>> =
        profile.flatMapLatest { pid -> channelDao.observeChannelsOf(playlistId, pid).map { rows -> rows.map { it.toModel() } } }.offMain()

    /** Channels as logical entries; with [grouped] false every stream is its own entry. */
    /** [hideOffline]: leaves out streams the background check found dead (a channel stays while one version works). */
    fun observeLogical(playlistId: Long, categoryId: Long?, grouped: Boolean, hideOffline: Boolean = false): Flow<List<LogicalChannel>> =
        observeChannels(playlistId, categoryId).map { all ->
            val list = if (hideOffline) all.filterNot { it.health?.offline == true } else all
            if (grouped) LogicalChannels.group(list, failed.recent()) else list.map { LogicalChannel(it, listOf(it)) }
        }.offMain()

    /**
     * The channels of [playlistId] that keep an archive, versions grouped, read and grouped off the main thread: what
     * the catch-up guide lists. Only archive channels are read, so a large playlist opens it at once.
     */
    suspend fun catchupLogical(playlistId: Long): List<LogicalChannel> = withContext(io) {
        LogicalChannels.group(channelDao.catchupChannelsOf(playlistId, profiles.activeId()).map { it.toModel() })
    }

    /** Channels the background check should look at next. */
    suspend fun dueForCheck(before: Long, limit: Int): List<Long> = withContext(io) { channelDao.dueForCheck(before, limit) }

    fun observeFavorites(): Flow<List<Channel>> =
        profile.flatMapLatest { pid -> channelDao.observeFavorites(pid).map { rows -> rows.map { it.toModel() } } }.offMain()

    /** The player's recent-channels row: the last [RECENT_CHANNELS] channels watched, most recent first. */
    fun observeRecentChannels(): Flow<List<Channel>> = observeRecent(RECENT_CHANNELS)

    fun observeRecent(limit: Int = 20): Flow<List<Channel>> =
        profile.flatMapLatest { pid -> channelDao.observeRecent(limit, pid).map { rows -> rows.map { it.toModel() } } }.offMain()

    fun observeHidden(): Flow<List<Channel>> =
        profile.flatMapLatest { pid -> channelDao.observeHidden(pid).map { rows -> rows.map { it.toModel() } } }.offMain()

    suspend fun channel(id: Long): Channel? = withContext(io) { channelDao.getRow(id, profiles.activeId())?.toModel() }

    suspend fun channelByRemoteId(playlistId: Long, remoteId: String): Channel? =
        withContext(io) { channelDao.getRowByRemoteId(playlistId, remoteId, profiles.activeId())?.toModel() }

    /** Ordered list used for channel up/down and numeric entry (every stream, ungrouped). */
    suspend fun zapList(playlistId: Long): List<Channel> =
        withContext(io) { channelDao.channelsOf(playlistId, profiles.activeId()).map { it.toModel() } }

    /** Zap list collapsed to logical channels (one entry per variant group). */
    suspend fun logicalZapList(playlistId: Long): List<LogicalChannel> = withContext(io) { LogicalChannels.group(zapList(playlistId), failed.recent()) }

    suspend fun variants(channel: Channel): List<Channel> = withContext(io) {
        LogicalChannels.order(channelDao.variants(channel.playlistId, channel.variantKey, profiles.activeId()).map { it.toModel() }, failed.recent())
    }

    /**
     * [channel] in the viewer's other playlists (matched by normalized name or tvg-id), best quality first per playlist
     * (the picture each really played at here, else its name's tag).
     */
    suspend fun otherSources(channel: Channel): List<Channel> = withContext(io) {
        channelDao.otherSources(channel.playlistId, channel.variantKey, channel.tvgId?.trim().orEmpty(), profiles.activeId()).map { it.toModel() }
            .sortedWith(compareBy<Channel> { it.playlistId }.thenByDescending { it.knownQuality.rank })
    }

    suspend fun search(query: String, limit: Int = 60): List<Channel> = withContext(io) {
        val q = query.trim()
        if (q.length < 2) emptyList() else channelDao.search(escapeLike(q), limit, profiles.activeId()).map { it.toModel() }
    }

    suspend fun toggleFavorite(channel: Channel): Boolean =
        withContext(io) { channelDao.toggleFavorite(profiles.activeId(), channel.playlistId, channel.remoteId, System.currentTimeMillis()) }

    suspend fun setHidden(channel: Channel, hidden: Boolean) =
        withContext(io) { channelDao.setHidden(profiles.activeId(), channel.playlistId, channel.remoteId, hidden) }

    /** Takes [channel] off the recent channels (it stays in the playlist and its favourites). */
    suspend fun removeFromRecent(channel: Channel) = withContext(io) { channelDao.forgetWatched(profiles.activeId(), channel.playlistId, channel.remoteId) }

    /** Empties this profile's recent channels. */
    suspend fun clearRecent() = withContext(io) { channelDao.forgetAllWatched(profiles.activeId()) }

    suspend fun markWatched(channel: Channel, now: Long = System.currentTimeMillis()) = withContext(io) {
        if (profiles.isPrivateViewing()) return@withContext
        channelDao.markWatched(profiles.activeId(), channel.playlistId, channel.remoteId, now)
    }

    /** Groups of a playlist with channel and hidden counts (the companion's group list). */
    suspend fun groupCounts(playlistId: Long): List<com.magstrem.core.database.GroupCount> =
        withContext(io) { channelDao.groupCounts(playlistId, profiles.activeId()) }

    /** Every channel in a group, hidden ones included. */
    suspend fun allInGroup(playlistId: Long, categoryId: Long): List<Channel> =
        withContext(io) { channelDao.allInCategory(playlistId, categoryId, profiles.activeId()).map { it.toModel() } }

    /** Hides or shows every channel of a group for the active profile; returns how many changed. */
    suspend fun setGroupHidden(playlistId: Long, categoryId: Long, hidden: Boolean): Int = withContext(io) {
        val pid = profiles.activeId()
        val changing = channelDao.allInCategory(playlistId, categoryId, pid).filter { it.isHidden != hidden }
        changing.forEach { channelDao.setHidden(pid, it.playlistId, it.remoteId, hidden) }
        changing.size
    }

    /** Hides or shows many channels at once; ids that no longer exist are skipped. Returns how many changed. */
    suspend fun setHiddenMany(ids: Collection<Long>, hidden: Boolean): Int = withContext(io) {
        val pid = profiles.activeId()
        ids.mapNotNull { channelDao.getRow(it, pid) }.filter { it.isHidden != hidden }
            .onEach { channelDao.setHidden(pid, it.playlistId, it.remoteId, hidden) }.size
    }

    suspend fun favorites(): List<Channel> = withContext(io) { channelDao.observeFavoritesOnce(profiles.activeId()).map { it.toModel() } }

    /**
     * Puts the favourites in the order of [ids] (the phone's drag order). Favourites not named keep their order
     * after them, and ids that are not favourites are ignored, so a list from a stale page cannot add or drop any.
     */
    suspend fun reorderFavorites(ids: List<Long>) = withContext(io) {
        val pid = profiles.activeId()
        val favorites = channelDao.observeFavoritesOnce(pid)
        val byId = favorites.associateBy { it.id }
        val named = ids.distinct().mapNotNull { byId[it] }
        val ordered = named + favorites.filter { it !in named }
        ordered.forEachIndexed { i, row -> channelDao.setFavoriteOrder(pid, row.playlistId, row.remoteId, i.toLong()) }
    }

    /** Moves a favourite one place up (delta = -1) or down (+1) in the profile's favourites order. */
    suspend fun moveFavorite(channel: Channel, delta: Int) = withContext(io) {
        val pid = profiles.activeId()
        val favorites = channelDao.observeFavoritesOnce(pid)
        val index = favorites.indexOfFirst { it.playlistId == channel.playlistId && it.remoteId == channel.remoteId }
        val target = index + delta
        if (index < 0 || target !in favorites.indices) return@withContext
        val reordered = favorites.toMutableList().apply { add(target, removeAt(index)) }
        // Rewrite a dense order so repeated moves never collide.
        reordered.forEachIndexed { i, row -> channelDao.setFavoriteOrder(pid, row.playlistId, row.remoteId, i.toLong()) }
    }

    /** Resolves a channel to a playable request, injecting credentials for Xtream at the last moment. */
    suspend fun playbackRequest(channelId: Long, enforceLocks: Boolean = true): PlaybackRequest = withContext(io) {
        val ch = channelDao.get(channelId) ?: throw PlaybackUnavailableException("Channel no longer exists (playlist was refreshed)")
        if (enforceLocks) parental?.let { p -> channelDao.getRow(channelId, profiles.activeId())?.toModel()?.let { p.check(it) } }
        requestFor(ch)
    }

    /** Same as [playbackRequest] but by the channel's stable remote id (used by the DVR). */
    suspend fun playbackRequest(playlistId: Long, remoteId: String): PlaybackRequest = withContext(io) {
        val ch = channelDao.getByRemoteId(playlistId, remoteId) ?: throw PlaybackUnavailableException("Channel is no longer in the playlist")
        requestFor(ch)
    }

    private suspend fun requestFor(ch: ChannelEntity): PlaybackRequest {
        val playlist = playlistDao.get(ch.playlistId) ?: throw PlaybackUnavailableException("Playlist was removed")
        val url = if (ch.streamUrl.startsWith(PlaylistRepository.XTREAM_SCHEME)) {
            val creds = secrets.xtreamCredentials(ch.playlistId) ?: throw PlaybackUnavailableException("Xtream login missing; edit the playlist")
            val streamId = ch.streamUrl.removePrefix(PlaylistRepository.XTREAM_SCHEME).toLong()
            xtream.liveStreamUrl(creds, streamId, playlist.allowedFormats?.split(',')?.filter { it.isNotBlank() }.orEmpty())
        } else ch.streamUrl
        return requestOn(ch, playlist, servers.onActive(ch.playlistId, url))
    }

    private suspend fun requestOn(ch: ChannelEntity, playlist: com.magstrem.core.database.PlaylistEntity, url: String): PlaybackRequest {
        val expectsPicture = channelDao.getRow(ch.id, profiles.activeId())?.let { !RadioChannels.isRadio(it.name, it.categoryName, it.lastVideo) } ?: false
        val headers = buildMap {
            ch.headersJson?.let { putAll(Json.decodeFromString(headerJson, it)) }
            ch.referrer?.let { put("Referer", it) }
        }
        val drm = ch.drmJson?.let { runCatching { com.magstrem.core.model.StreamDrm.fromMap(Json.decodeFromString(headerJson, it)) }.getOrNull() }
        return PlaybackRequest(ch.id, url, headers, ch.userAgent ?: playlist.userAgent, drm = drm, expectsPicture = expectsPicture)
    }

    /** Days of catch-up the longest archive among the viewer's channels covers (0 = none, at most 7 used). */
    suspend fun maxCatchupDays(): Int = withContext(io) { channelDao.maxCatchupDays().coerceIn(0, 7) }

    private val panelZones = java.util.concurrent.ConcurrentHashMap<Long, java.time.ZoneId>()

    /**
     * A past (or the current) programme from the channel's catch-up archive, playable like a film: from its
     * start, seekable, nothing saved as "continue watching". Throws when the channel has no archive or the
     * playlist does not say how to reach it.
     */
    suspend fun catchupRequest(playlistId: Long, remoteId: String, startMs: Long, stopMs: Long): PlaybackRequest =
        catchupStream(playlistId, remoteId, startMs, stopMs).request

    /**
     * The archive of the programme [startMs]–[stopMs], beginning at [fromMs] (its start by default). Archive
     * addresses name their start to the minute (Xtream) or the second, so the stream really begins at
     * [CatchupStream.archiveStartMs], at or just before [fromMs]: the player places the picture on the
     * programme's timeline from that.
     */
    suspend fun catchupStream(playlistId: Long, remoteId: String, startMs: Long, stopMs: Long, fromMs: Long = startMs): CatchupStream = withContext(io) {
        val ch = channelDao.getByRemoteId(playlistId, remoteId) ?: throw PlaybackUnavailableException("Channel is no longer in the playlist")
        parental?.let { p -> channelByRemoteId(playlistId, remoteId)?.let { p.check(it) } }
        val live = requestFor(ch)
        val now = System.currentTimeMillis()
        com.magstrem.core.playback.Catchup.check(ch.catchupDays, startMs, now).message?.let { throw PlaybackUnavailableException(it) }
        val xtreamChannel = ch.streamUrl.startsWith(PlaylistRepository.XTREAM_SCHEME)
        val style = com.magstrem.core.playback.Catchup.style(xtreamChannel, ch.catchupType, ch.catchupSource, ch.streamUrl)
        val step = com.magstrem.core.playback.Catchup.startGranularityMs(xtreamChannel, ch.catchupType, ch.catchupSource, ch.streamUrl)
        val from = fromMs.coerceIn(startMs, maxOf(startMs, minOf(stopMs, now) - 1_000))
        val archiveStart = from - Math.floorMod(from, step)
        val url = if (xtreamChannel) {
            val creds = secrets.xtreamCredentials(ch.playlistId) ?: throw PlaybackUnavailableException("Xtream login missing; edit the playlist")
            val streamId = ch.streamUrl.removePrefix(PlaylistRepository.XTREAM_SCHEME).toLong()
            val base = xtream.serverBase(creds)
            fun build(zone: java.time.ZoneId) = com.magstrem.core.playback.Catchup.xtream(base, creds.username, creds.password, streamId, archiveStart, stopMs, zone)
            // The panel reads archive times in its own time zone, which it reports at sign-in (by name, or by its clock).
            val zone = panelZones[playlistId] ?: runCatching { xtream.authenticate(creds).serverZone }.getOrNull()?.also { panelZones[playlistId] = it }
            if (zone != null) build(zone) else {
                // It said neither: try the likely zones and keep the first whose archive answers with a stream.
                val candidates = com.magstrem.core.playback.Catchup.xtreamZoneCandidates(java.time.ZoneId.systemDefault())
                val found = candidates.firstOrNull { xtream.answersWithStream(build(it)) }
                found?.let { panelZones[playlistId] = it }
                android.util.Log.i("ChannelRepository", "catch-up: panel time zone unknown; ${if (found != null) "archive answered in $found" else "no candidate answered, using UTC"}")
                build(found ?: java.time.ZoneOffset.UTC)
            }
        } else {
            com.magstrem.core.playback.Catchup.m3u(ch.streamUrl, ch.catchupType, ch.catchupSource, archiveStart, stopMs, now)
                ?: throw PlaybackUnavailableException("The playlist marks this channel for catch-up but does not say where its archive is")
        }
        val onServer = servers.onActive(playlistId, url)
        // The address with its login, tokens and Xtream path parts removed: enough to see which form was built.
        android.util.Log.i("ChannelRepository", "catch-up ${style.name}: ${com.magstrem.core.common.Redaction.url(url)}")
        CatchupStream(live.copy(url = onServer, isLive = false, startPositionMs = 0, archive = true), archiveStart, style)
    }

    /**
     * The versions of a channel (HD, FHD, backup …) whose own archive covers a programme starting at [startMs], the
     * given one first; another version may keep an archive when this one's is missing or refused.
     */
    suspend fun catchupVersions(playlistId: Long, remoteId: String, startMs: Long): List<com.magstrem.core.model.Channel> = withContext(io) {
        val ch = channelByRemoteId(playlistId, remoteId) ?: return@withContext emptyList()
        val now = System.currentTimeMillis()
        variants(ch).filter { com.magstrem.core.playback.Catchup.available(it.catchupDays, startMs, now) }
            .sortedBy { if (it.remoteId == remoteId) 0 else 1 }
    }

    /**
     * After a channel failed on every retry: the playlist moves to its next server (a backup, or back to the main one).
     * True when it did, so the channel can be tried again there; false without backups.
     */
    suspend fun switchServer(playlistId: Long): Boolean = withContext(io) {
        val n = servers.next(playlistId) ?: return@withContext false
        android.util.Log.i("ChannelRepository", "playlist $playlistId: playing from server ${n + 1} of ${servers.servers(playlistId).size}")
        true
    }

    /** How many servers the playlist has (1: no backups). */
    suspend fun serverCount(playlistId: Long): Int = withContext(io) { servers.servers(playlistId).size.coerceAtLeast(1) }

    /** Simultaneous streams the account allows (Xtream `max_connections`); null for M3U or when unknown. */
    suspend fun connectionLimit(playlistId: Long): Int? = withContext(io) {
        val playlist = playlistDao.get(playlistId) ?: return@withContext null
        if (playlist.type != com.magstrem.core.model.PlaylistSourceType.XTREAM.name) return@withContext null
        val creds = secrets.xtreamCredentials(playlistId) ?: return@withContext null
        runCatching { xtream.authenticate(creds).maxConnections }.getOrNull()?.takeIf { it > 0 }
    }

    private fun escapeLike(q: String) = q.replace("%", "").replace("_", " ")
}

/** A catch-up stream and where on the clock it really begins (see [ChannelRepository.catchupStream]). */
data class CatchupStream(
    val request: PlaybackRequest,
    val archiveStartMs: Long,
    val style: com.magstrem.core.playback.CatchupStyle = com.magstrem.core.playback.CatchupStyle.UNKNOWN,
)

/** How many channels the player's recent row keeps. */
const val RECENT_CHANNELS = 15
