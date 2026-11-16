package com.magstrem.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MediaEndpoints
import com.magstrem.core.data.media.MediaSourceRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.database.ChannelEntity
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.database.PlaylistEntity
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecommendationRepositoryTest {
    private lateinit var db: MagStremDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var history: WatchHistoryRepository
    private lateinit var recs: RecommendationRepository
    private lateinit var channels: ChannelRepository
    private val zone = ZoneId.of("UTC")

    private object NoSecrets : SecretStore {
        override suspend fun put(key: String, value: String) = Unit
        override suspend fun get(key: String): String? = null
        override suspend fun remove(key: String) = Unit
    }

    @Before fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        settings = SettingsRepository(context)
        settings.setPrivateViewing(false)
        val profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        val http = OkHttpClient()
        channels = ChannelRepository(db.channelDao(), db.playlistDao(), NoSecrets, XtreamClient(http), profiles, Dispatchers.IO)
        val sources = MediaSourceRepository(db.mediaSourceDao(), db.playlistDao(), NoSecrets, http, XtreamClient(http), MediaEndpoints(), Dispatchers.IO)
        val epgRepo = EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), NoSecrets, settings, HttpFetcher(http), com.magstrem.data.xmltv.XmltvParser { android.util.Xml.newPullParser() }, XtreamClient(http), profiles, Dispatchers.IO)
        val library = LibraryRepository(sources, ProgressRepository(db.watchProgressDao(), profiles, sources, Dispatchers.IO), db.recordingDao(), channels, epgRepo, Dispatchers.IO)
        history = WatchHistoryRepository(db.watchHistoryDao(), profiles, Dispatchers.IO)
        recs = RecommendationRepository(history, channels, library, sources, Dispatchers.IO).also { it.zone = zone }
        val pid = db.playlistDao().insert(PlaylistEntity(name = "P", type = "M3U_URL", epgUrlHint = null, userAgent = null, autoRefreshHours = 24, lastRefreshedAt = null, lastError = null, activeGeneration = 1, createdAt = 0))
        db.channelDao().insertChannels(listOf("news" to "News 24", "sport" to "Sport 1").mapIndexed { i, (rid, name) ->
            ChannelEntity(playlistId = pid, generation = 1, remoteId = rid, number = i + 1, name = name, categoryId = null, logoUrl = null, streamUrl = "http://x/$rid.ts",
                tvgId = null, tvgName = null, variantKey = rid, qualityRank = 0, userAgent = null, referrer = null, headersJson = null, catchupDays = null, sortOrder = i)
        })
    }

    @After fun tearDown() = runBlocking { settings.setPrivateViewing(false); db.close() }

    private fun at(day: Int, h: Int) = LocalDateTime.of(2026, 11, day, h, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun `sessions become time-of-day recommendations and private viewing records nothing`() = runBlocking {
        val sport = channels.channelByRemoteId(1, "sport")!!
        val news = channels.channelByRemoteId(1, "news")!!
        for (d in 1..6) {
            history.recordChannel(sport, at(d, 20), 80 * 60_000)
            history.recordChannel(news, at(d, 7), 20 * 60_000)
            history.recordChannel(news, at(d, 20), 10_000) // a 10 s zap is not stored
        }
        val evening = recs.channelsForNow(now = at(7, 20))
        assertThat(evening.map { it.channel.name }).containsExactly("Sport 1")
        assertThat(evening.single().reason).isEqualTo("You often watch this around 8 pm on weekdays") // Nov 1 is a Sunday: 5 of 6 sessions on weekdays
        assertThat(recs.channelsForNow(now = at(7, 7)).first().channel.name).isEqualTo("News 24")

        val before = history.history(at(8, 0)).size
        settings.setPrivateViewing(true)
        history.recordChannel(sport, at(7, 21), 60 * 60_000)
        assertThat(history.history(at(8, 0)).size).isEqualTo(before)

        history.clear()
        assertThat(recs.channelsForNow(now = at(7, 20))).isEmpty()
    }
}
