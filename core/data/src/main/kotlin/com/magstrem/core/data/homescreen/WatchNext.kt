package com.magstrem.core.data.homescreen

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.util.Log
import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.data.work.ReminderWorker
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.ResumeEntry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** One card in the TV's Play Next row: the last live channel, or an unfinished film or episode. */
data class WatchNextCard(
    /** Ours, stable per item ("live" or "vod:<key>"), so a card is updated in place instead of duplicated. */
    val id: String,
    val kind: Kind,
    val title: String,
    val episodeTitle: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** Only addresses safe to hand to another app (see [WatchNextCards.safeImage]). */
    val image: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val engagedAt: Long,
    /** What opening the card does: tune this channel, or resume this title. */
    val channel: Pair<Long, String>? = null,
    val mediaKey: String? = null,
) {
    enum class Kind { LIVE_CHANNEL, MOVIE, EPISODE }
}

/** Which cards the row should hold, and what to change to get there. No Android calls: tested on its own. */
object WatchNextCards {
    const val LIVE_ID = "live"
    const val MAX_TITLES = 10

    /**
     * The last channel this profile watched (unless live TV is off for it), then its unfinished films and episodes,
     * most recent first. Titles with no known length or too little watched are left out, as in Continue watching.
     */
    fun build(lastChannel: Channel?, channelEngagedAt: Long, resume: List<ResumeEntry>, liveTvOff: Boolean): List<WatchNextCard> = buildList {
        if (lastChannel != null && !liveTvOff) add(
            WatchNextCard(
                id = LIVE_ID, kind = WatchNextCard.Kind.LIVE_CHANNEL, title = lastChannel.name, image = safeImage(lastChannel.logoUrl),
                engagedAt = channelEngagedAt, channel = lastChannel.playlistId to lastChannel.remoteId,
            ),
        )
        resume.filter { it.progress.durationMs > 0 && !it.progress.completed && (it.type == MediaType.MOVIE || it.type == MediaType.EPISODE || it.type == MediaType.VIDEO) }
            .sortedByDescending { it.progress.updatedAt }
            .take(MAX_TITLES)
            .forEach { e ->
                val episode = e.type == MediaType.EPISODE
                add(
                    WatchNextCard(
                        id = "vod:${e.key.encode()}", kind = if (episode) WatchNextCard.Kind.EPISODE else WatchNextCard.Kind.MOVIE,
                        title = if (episode) e.seriesTitle ?: e.title else e.title, episodeTitle = e.title.takeIf { episode && e.seriesTitle != null },
                        season = e.seasonNumber.takeIf { episode }, episode = e.episodeNumber.takeIf { episode },
                        image = safeImage(e.posterUrl) ?: safeImage(e.backdropUrl),
                        positionMs = e.progress.positionMs, durationMs = e.progress.durationMs, engagedAt = e.progress.updatedAt,
                        mediaKey = e.key.encode(),
                    ),
                )
            }
    }

    /**
     * Artwork the launcher may load: plain http(s) addresses only. One that carries a login, token or key (a media
     * server's api_key, X-Plex-Token, an Xtream path login…) is never handed to another app; the card shows its title.
     */
    fun safeImage(url: String?): String? {
        val u = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!u.startsWith("https://", ignoreCase = true) && !u.startsWith("http://", ignoreCase = true)) return null
        return u.takeIf { Redaction.url(it) == it }
    }

    data class Plan(val insert: List<WatchNextCard>, val update: List<Pair<Long, WatchNextCard>>, val delete: List<Long>)

    /** [existing]: our rows now in the row (our id → the provider's row id). */
    fun plan(existing: Map<String, Long>, wanted: List<WatchNextCard>): Plan {
        val wantedIds = wanted.map { it.id }.toSet()
        return Plan(
            insert = wanted.filter { it.id !in existing },
            update = wanted.mapNotNull { c -> existing[c.id]?.let { it to c } },
            delete = existing.filterKeys { it !in wantedIds }.values.toList(),
        )
    }
}

/**
 * Keeps the TV's Play Next row (Google TV, and launchers that show it) in step with the active profile: its last
 * channel and its unfinished films and episodes. Uses the platform TV provider (Android 8+), no extra library.
 * A TV without the provider, or one that refuses, simply has no row; nothing else changes. Artwork is sent only when
 * its address carries no credentials, and stream addresses are never sent: a card opens the app, which looks the
 * channel or title up itself.
 */
@Singleton
class WatchNextPublisher @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val channels: ChannelRepository,
    private val progress: ProgressRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)
    @Volatile private var unavailable = false
    private var lastChannelKey: Pair<Long, String>? = null
    private var channelEngagedAt = 0L

    @OptIn(FlowPreview::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            combine(settings.homeScreenRow, channels.observeRecent(1), progress.observeContinueWatching(WatchNextCards.MAX_TITLES * 2), profiles.activeProfile) { on, recent, resume, profile ->
                if (!on) emptyList() else {
                    val last = recent.firstOrNull()
                    val key = last?.let { it.playlistId to it.remoteId }
                    if (key != lastChannelKey) { lastChannelKey = key; channelEngagedAt = System.currentTimeMillis() }
                    WatchNextCards.build(last, channelEngagedAt, resume, liveTvOff = profile?.liveTvOff == true)
                }
            }.distinctUntilChanged().debounce(2_000).collectLatest { cards -> publish(cards) }
        }
    }

    private suspend fun publish(cards: List<WatchNextCard>) = withContext(Dispatchers.IO) {
        if (unavailable) return@withContext
        runCatching {
            val resolver = context.contentResolver
            val existing = HashMap<String, Long>()
            // The provider returns only this app's rows.
            resolver.query(TvContract.WatchNextPrograms.CONTENT_URI, arrayOf(TvContract.WatchNextPrograms._ID, TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID), null, null, null)?.use { c ->
                while (c.moveToNext()) c.getString(1)?.let { existing[it] = c.getLong(0) }
            }
            val plan = WatchNextCards.plan(existing, cards)
            plan.delete.forEach { resolver.delete(TvContract.buildWatchNextProgramUri(it), null, null) }
            plan.update.forEach { (row, card) -> resolver.update(TvContract.buildWatchNextProgramUri(row), values(card), null, null) }
            plan.insert.forEach { card -> resolver.insert(TvContract.WatchNextPrograms.CONTENT_URI, values(card)) }
        }.onFailure { e ->
            // No TV provider (not a TV, or a launcher without it) or access refused: stop trying for this session.
            unavailable = true
            Log.i(TAG, "Play Next row not available: ${e.javaClass.simpleName}")
        }
    }

    private fun values(card: WatchNextCard): ContentValues = ContentValues().apply {
        put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, card.id)
        put(TvContract.WatchNextPrograms.COLUMN_TITLE, card.title)
        put(
            TvContract.WatchNextPrograms.COLUMN_TYPE,
            when (card.kind) {
                WatchNextCard.Kind.LIVE_CHANNEL -> TvContract.WatchNextPrograms.TYPE_CHANNEL
                WatchNextCard.Kind.MOVIE -> TvContract.WatchNextPrograms.TYPE_MOVIE
                WatchNextCard.Kind.EPISODE -> TvContract.WatchNextPrograms.TYPE_TV_EPISODE
            },
        )
        put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
        put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, card.engagedAt)
        put(TvContract.WatchNextPrograms.COLUMN_LIVE, if (card.kind == WatchNextCard.Kind.LIVE_CHANNEL) 1 else 0)
        card.episodeTitle?.let { put(TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE, it) }
        card.season?.let { put(TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER, it.toString()) }
        card.episode?.let { put(TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, it.toString()) }
        if (card.durationMs > 0) {
            put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, card.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, card.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
        card.image?.let {
            put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, it)
            put(
                TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
                if (card.kind == WatchNextCard.Kind.LIVE_CHANNEL) TvContract.WatchNextPrograms.ASPECT_RATIO_1_1 else TvContract.WatchNextPrograms.ASPECT_RATIO_2_3,
            )
        }
        openIntent(card)?.let { put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, it.toUri(Intent.URI_INTENT_SCHEME)) }
    }

    /** Opens this app on the card's channel or title; the app checks profiles and locks as for any launch. */
    private fun openIntent(card: WatchNextCard): Intent? {
        val launch = context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName) ?: return null
        return launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).apply {
            card.channel?.let { (pid, rid) -> putExtra(ReminderWorker.EXTRA_PLAYLIST_ID, pid); putExtra(ReminderWorker.EXTRA_REMOTE_ID, rid) }
            card.mediaKey?.let { putExtra(EXTRA_MEDIA_KEY, it) }
        }
    }

    companion object {
        private const val TAG = "WatchNext"
        /** An unfinished film or episode to resume (an encoded media key). */
        const val EXTRA_MEDIA_KEY = "com.magstrem.extra.MEDIA_KEY"
    }
}
