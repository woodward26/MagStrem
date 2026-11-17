package com.magstrem.core.data

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Database baseline at a realistic large-provider size: a 20,000-channel playlist and a 5,000-channel guide
 * with 48 programmes each (240,000 programmes), ingested through the real repositories, then the queries
 * behind zapping, the guide grid, "On now" and search are timed, and the guide query's plan is checked so it
 * cannot silently regress to scanning the programme table. Host SQLite (Robolectric) timings; see
 * docs/PERFORMANCE.md for how they relate to TVs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DatabaseScaleTest {
    private lateinit var db: MagStremDatabase
    private lateinit var server: MockWebServer
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var epg: EpgRepository
    private val now = System.currentTimeMillis() / 3_600_000 * 3_600_000
    private val secrets = object : SecretStore {
        val map = HashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String) = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }
    private val results = LinkedHashMap<String, Long>()

    private fun xt(ms: Long) = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    private val m3u: Buffer by lazy {
        Buffer().apply {
            writeUtf8("#EXTM3U\n")
            for (i in 0 until 20_000) writeUtf8("#EXTINF:-1 tvg-id=\"ch$i.tv\" group-title=\"Group ${i % 200}\",Channel $i HD\nhttp://provider.example/live/$i.ts\n")
        }
    }
    private val guide: Buffer by lazy {
        Buffer().apply {
            writeUtf8("<tv>")
            for (c in 0 until 5_000) writeUtf8("<channel id=\"ch$c.tv\"><display-name>Channel $c HD</display-name></channel>")
            for (c in 0 until 5_000) for (p in 0 until 48) {
                val start = now - 6 * 3_600_000L + p * 30 * 60_000L
                writeUtf8("<programme start=\"${xt(start)}\" stop=\"${xt(start + 30 * 60_000L)}\" channel=\"ch$c.tv\"><title>Show $p</title><desc>Episode $p of a long-running series, with guests, news from the week and a look ahead.</desc></programme>")
            }
            writeUtf8("</tv>")
        }
    }

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(if (request.url.encodedPath == "/guide.xml") guide.clone() else m3u.clone()).build()
        }
        server.start()
        val http = OkHttpClient.Builder().readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build()
        val settings = SettingsRepository(context)
        val profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        val xtream = XtreamClient(http)
        playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, HttpFetcher(http), PlaylistParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
        channels = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, xtream, profiles, Dispatchers.IO)
        epg = EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), secrets, settings, HttpFetcher(http), XmltvParser { Xml.newPullParser() }, xtream, profiles, Dispatchers.IO)
    }

    @After fun tearDown() {
        println("DB scale: " + results.entries.joinToString { "${it.key}=${it.value}ms" })
        db.close(); server.close()
    }

    private inline fun <T> timed(name: String, block: () -> T): T {
        val t0 = System.nanoTime()
        return block().also { results[name] = (System.nanoTime() - t0) / 1_000_000 }
    }

    @Test fun `large provider ingest and hot queries stay within budget`() = runBlocking {
        val id = playlists.addM3u("Big", server.url("/list.m3u").toString(), server.url("/guide.xml").toString(), null)
        val r = timed("playlistRefresh20k") { playlists.refresh(id) }
        assertThat(r).isInstanceOf(RefreshOutcome.Success::class.java)
        val e = timed("guideRefresh240k") { epg.refreshAll() }
        assertThat(e.single().error).isNull()

        val zap = timed("zapList") { channels.zapList(id) }
        assertThat(zap).hasSize(20_000)
        timed("zapListWarm") { channels.zapList(id) }
        val ids = zap.take(40).map { it.remoteId }
        val grid = timed("guideWindow40ch6h") { epg.guide(id, ids, now, now + 6 * 3_600_000L) }
        assertThat(grid.values.sumOf { it.size }).isAtLeast(400)
        val onNow = timed("nowPlaying") { epg.nowPlaying(id, now + 60_000) }
        assertThat(onNow.size).isAtLeast(4_900)
        val hits = timed("searchChannels") { channels.search("Channel 1999", 60) }
        assertThat(hits.map { it.name }).contains("Channel 1999 HD")
        timed("searchProgrammes") { epg.searchProgrammes("Show 47", 60) }
        // Titles and descriptions, on a word that is in neither: the whole table is read, the worst case.
        timed("searchProgrammesMiss") { epg.searchProgrammes("zzqx", 60) }

        // Budgets are generous on purpose (host CPU, Robolectric SQLite); they catch order-of-magnitude regressions.
        assertThat(results.getValue("playlistRefresh20k")).isLessThan(60_000)
        assertThat(results.getValue("guideRefresh240k")).isLessThan(120_000)
        assertThat(results.getValue("guideWindow40ch6h")).isLessThan(1_000)
        assertThat(results.getValue("nowPlaying")).isLessThan(3_000)
        assertThat(results.getValue("zapListWarm")).isLessThan(3_000)
        assertThat(results.getValue("searchChannels")).isLessThan(1_000)
        assertThat(results.getValue("searchProgrammes")).isLessThan(1_000)
        assertThat(results.getValue("searchProgrammesMiss")).isLessThan(1_500)

        // The guide grid query must use the programme index, never scan the programme table.
        val plan = db.openHelper.readableDatabase.query(
            """EXPLAIN QUERY PLAN SELECT p.title FROM epg_mapping m JOIN programme p ON p.sourceId = m.sourceId AND p.channelId = m.xmltvId
               JOIN epg_source s ON s.id = p.sourceId WHERE m.playlistId = ? AND m.remoteId IN (?, ?) AND p.generation = s.activeGeneration
               AND p.stopMillis > ? AND p.startMillis < ?""",
            arrayOf<Any>(id, ids[0], ids[1], now, now + 3_600_000),
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(3)) } }
        println("guideWindow plan: $plan")
        assertThat(plan.any { it.contains("programme") && it.contains("USING INDEX") }).isTrue()
        assertThat(plan.none { it.startsWith("SCAN p") || it == "SCAN programme" }).isTrue()
    }
}
