package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.ChannelDao
import com.magstrem.core.database.PlaylistDao
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

class PlaybackUnavailableException(message: String) : IllegalStateException(message)

@Singleton
class ChannelRepository @Inject constructor(
    private val channelDao: ChannelDao,
    private val playlistDao: PlaylistDao,
    private val secrets: SecretStore,
    private val xtream: XtreamClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val headerJson = MapSerializer(String.serializer(), String.serializer())

    fun observeCategories(playlistId: Long): Flow<List<ChannelCategory>> =
        channelDao.observeCategories(playlistId).map { rows -> rows.map { ChannelCategory(it.id, it.playlistId, it.name, it.channelCount) } }

    fun observeChannels(playlistId: Long, categoryId: Long?): Flow<List<Channel>> =
        channelDao.observeChannels(playlistId, categoryId).map { rows -> rows.map { it.toModel() } }

    fun observeFavorites(): Flow<List<Channel>> = channelDao.observeFavorites().map { rows -> rows.map { it.toModel() } }

    fun observeRecent(limit: Int = 20): Flow<List<Channel>> = channelDao.observeRecent(limit).map { rows -> rows.map { it.toModel() } }

    suspend fun channel(id: Long): Channel? = withContext(io) { channelDao.getRow(id)?.toModel() }

    suspend fun channelByRemoteId(playlistId: Long, remoteId: String): Channel? =
        withContext(io) { channelDao.getRowByRemoteId(playlistId, remoteId)?.toModel() }

    /** Ordered list used for channel up/down and numeric entry. */
    suspend fun zapList(playlistId: Long): List<Channel> = withContext(io) { channelDao.channelsOf(playlistId).map { it.toModel() } }

    suspend fun variants(channel: Channel): List<Channel> =
        withContext(io) { channelDao.variants(channel.playlistId, channel.variantKey).map { it.toModel() } }

    suspend fun toggleFavorite(channel: Channel): Boolean =
        withContext(io) { channelDao.toggleFavorite(channel.playlistId, channel.remoteId, System.currentTimeMillis()) }

    suspend fun markWatched(channel: Channel) =
        withContext(io) { channelDao.markWatched(channel.playlistId, channel.remoteId, System.currentTimeMillis()) }

    /** Resolves a channel to a playable request, injecting credentials for Xtream at the last moment. */
    suspend fun playbackRequest(channelId: Long): PlaybackRequest = withContext(io) {
        val ch = channelDao.get(channelId) ?: throw PlaybackUnavailableException("Channel no longer exists (playlist was refreshed)")
        val playlist = playlistDao.get(ch.playlistId) ?: throw PlaybackUnavailableException("Playlist was removed")
        val url = if (ch.streamUrl.startsWith(PlaylistRepository.XTREAM_SCHEME)) {
            val creds = secrets.xtreamCredentials(ch.playlistId) ?: throw PlaybackUnavailableException("Xtream login missing; edit the playlist")
            val streamId = ch.streamUrl.removePrefix(PlaylistRepository.XTREAM_SCHEME).toLong()
            xtream.liveStreamUrl(creds, streamId, playlist.allowedFormats?.split(',')?.filter { it.isNotBlank() }.orEmpty())
        } else ch.streamUrl
        val headers = buildMap {
            ch.headersJson?.let { putAll(Json.decodeFromString(headerJson, it)) }
            ch.referrer?.let { put("Referer", it) }
        }
        PlaybackRequest(channelId, url, headers, ch.userAgent ?: playlist.userAgent)
    }
}
