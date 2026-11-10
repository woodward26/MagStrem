package com.magstrem.core.data

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.data.addons.AddonException
import com.magstrem.data.addons.StremioAddonClient
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/**
 * Network failure behaviour: every remote dependency is hit with 5xx, connections dropped mid-body, servers
 * that never answer, and garbage. Expectations: no crash, a readable error without credentials, and the
 * last good data stays in place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NetworkFaultTest {
    private lateinit var db: MagStremDatabase
    private lateinit var server: MockWebServer
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var epg: EpgRepository
    private val secrets = object : SecretStore {
        val map = HashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String) = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }
    @Volatile private var mode = "ok"
    /** Short timeouts so "server never answers" fails in a second instead of a minute. */
    private val http = OkHttpClient.Builder().connectTimeout(1, TimeUnit.SECONDS).readTimeout(1, TimeUnit.SECONDS).callTimeout(5, TimeUnit.SECONDS).build()

    private val m3u = "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttp://s/1.ts\n#EXTINF:-1 tvg-id=\"b\",Beta\nhttp://s/2.ts\n"
    // Today's date, not a fixed one: a refresh prunes programmes that ended more than a day ago, so a guide
    // written for one calendar day stops matching as soon as that day has passed.
    private val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
    private val ymd = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
    private val xmltv = """<tv><channel id="a"><display-name>Alpha</display-name></channel>
        <programme start="${today.format(ymd)}000000 +0000" stop="${today.plusDays(1).format(ymd)}000000 +0000" channel="a"><title>All day</title></programme></tv>"""

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = if (request.url.encodedPath.startsWith("/guide")) xmltv else m3u
                return when (mode) {
                    "ok" -> MockResponse.Builder().body(body).build()
                    "503" -> MockResponse.Builder().code(503).build()
                    "drop" -> MockResponse.Builder().body(body + "#EXTINF:-1,Gamma\n".repeat(20_000)).onResponseBody(SocketEffect.CloseSocket()).build()
                    "silent" -> MockResponse.Builder().body(body).headersDelay(3, TimeUnit.SECONDS).build()
                    "garbage" -> MockResponse.Builder().body("<html>Service unavailable</html>").build()
                    else -> MockResponse.Builder().code(500).build()
                }
            }
        }
        server.start()
        val settings = SettingsRepository(context)
        val profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        val xtream = XtreamClient(http)
        playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, HttpFetcher(http), PlaylistParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
        channels = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, xtream, profiles, Dispatchers.IO)
        epg = EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), secrets, settings, HttpFetcher(http), XmltvParser { Xml.newPullParser() }, xtream, profiles, Dispatchers.IO)
    }

    @After fun tearDown() { db.close(); server.close() }

    @Test fun `long streams are not cut by the app-wide call timeout`() {
        // A 3 s trickle stands in for a multi-hour stream; the base client allows 1 s per call.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(Buffer().write(ByteArray(30_000))).throttleBody(1_000, 100, TimeUnit.MILLISECONDS).build()
        }
        val base = OkHttpClient.Builder().callTimeout(1, TimeUnit.SECONDS).build()
        fun read(c: OkHttpClient) = c.newCall(Request.Builder().url(server.url("/live.ts")).build()).execute().use { it.body.bytes().size }
        assertThrows(InterruptedIOException::class.java) { read(base) } // the bug: streams died at the call limit
        assertThat(read(base.forStreaming())).isEqualTo(30_000)
    }

    @Test fun `playlist refresh failures keep the last good channels and never leak credentials`() = runBlocking {
        val url = server.url("/get.php?username=me&password=hunter2&type=m3u").toString()
        val id = playlists.addM3u("P", url, null, null)
        assertThat(playlists.refresh(id)).isInstanceOf(RefreshOutcome.Success::class.java)
        assertThat(channels.zapList(id).map { it.name }).containsExactly("Alpha", "Beta").inOrder()

        for (m in listOf("503", "drop", "silent", "garbage")) {
            mode = m
            val r = playlists.refresh(id)
            assertThat(r).isInstanceOf(RefreshOutcome.Failure::class.java)
            assertThat((r as RefreshOutcome.Failure).message).doesNotContain("hunter2")
            assertThat(channels.zapList(id).map { it.name }).containsExactly("Alpha", "Beta").inOrder() // generation swap: old data kept
            assertThat(db.playlistDao().get(id)!!.lastError.orEmpty()).doesNotContain("hunter2")
        }
        mode = "ok"
        assertThat(playlists.refresh(id)).isInstanceOf(RefreshOutcome.Success::class.java)
    }

    @Test fun `guide refresh failures keep the current guide`() = runBlocking {
        val id = playlists.addM3u("P", server.url("/list.m3u").toString(), server.url("/guide.xml").toString(), null)
        playlists.refresh(id)
        assertThat(epg.refreshAll().single().error).isNull()
        val alpha = channels.zapList(id).first { it.name == "Alpha" }.remoteId
        val noon = today.atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() // inside the programme
        val before = epg.nowNext(id, alpha, now = noon).now?.title
        assertThat(before).isEqualTo("All day")
        for (m in listOf("503", "drop", "silent")) {
            mode = m
            assertThat(epg.refreshAll().single().error).isNotNull()
            assertThat(epg.nowNext(id, alpha, now = noon).now?.title).isEqualTo("All day")
        }
    }

    @Test fun `add-on servers that fail give clear errors`() {
        for (m in listOf("503", "silent", "garbage")) {
            mode = m
            val e = assertThrows(AddonException::class.java) { StremioAddonClient.fetchManifest(http, server.url("/addon/manifest.json").toString()) }
            assertThat(e.message).isNotEmpty()
        }
    }
}
