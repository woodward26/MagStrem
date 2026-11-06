package com.magstrem.core.data

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.EpgMappingStatus
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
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

private class MemorySecrets : SecretStore {
    val map = HashMap<String, String>()
    override suspend fun put(key: String, value: String) { map[key] = value }
    override suspend fun get(key: String) = map[key]
    override suspend fun remove(key: String) { map.remove(key) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RepositoryIntegrationTest {
    private lateinit var db: MagStremDatabase
    private lateinit var server: MockWebServer
    private val secrets = MemorySecrets()
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var epg: EpgRepository

    @Volatile private var playlistBody = ""
    @Volatile private var playlistCode = 200
    @Volatile private var xmltvBody = ""

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).allowMainThreadQueries().build()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/list.m3u" -> MockResponse.Builder().code(playlistCode).body(playlistBody).build()
                "/guide.xml" -> MockResponse.Builder().body(xmltvBody).build()
                "/player_api.php" -> MockResponse.Builder().body(xtreamResponse(request.url.queryParameter("action"))).build()
                "/xmltv.php" -> MockResponse.Builder().body(xmltvBody).build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        val http = OkHttpClient()
        val fetcher = HttpFetcher(http)
        val xtream = XtreamClient(http)
        playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, fetcher, PlaylistParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
        channels = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, xtream, Dispatchers.IO)
        epg = EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), secrets, SettingsRepository(context), fetcher, XmltvParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
    }

    @After fun tearDown() {
        db.close()
        server.close()
    }

    private fun m3u(vararg entries: Triple<String, String, String>) = buildString {
        append("#EXTM3U url-tvg=\"${server.url("/guide.xml")}\"\n")
        entries.forEach { (tvgId, name, url) -> append("#EXTINF:-1 tvg-id=\"$tvgId\" group-title=\"News\",$name\n$url\n") }
    }

    private fun xmltvTime(ms: Long) = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    private fun guide(): String {
        val now = System.currentTimeMillis()
        return """<tv>
            <channel id="CNN.us"><display-name>CNN</display-name></channel>
            <channel id="BBCNews.uk"><display-name>BBC News</display-name></channel>
            <programme start="${xmltvTime(now - 600_000)}" stop="${xmltvTime(now + 600_000)}" channel="CNN.us"><title>Newsroom</title></programme>
            <programme start="${xmltvTime(now + 600_000)}" stop="${xmltvTime(now + 1_200_000)}" channel="CNN.us"><title>Later</title></programme>
            <programme start="${xmltvTime(now - 600_000)}" stop="${xmltvTime(now + 600_000)}" channel="BBCNews.uk"><title>BBC Bulletin</title></programme>
        </tv>"""
    }

    @Test fun `refresh keeps prefs, survives failure, and links EPG`() = runBlocking {
        playlistBody = m3u(
            Triple("CNN.us", "CNN HD", "http://s/live/u/token1/1.ts"),
            Triple("", "UK: BBC News FHD", "http://s/live/u/token1/2.ts"),
            Triple("", "Local Weather", "http://s/live/u/token1/3.ts"),
        )
        val id = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        assertThat(secrets.map.values.any { it.contains("/list.m3u") }).isTrue()
        assertThat(playlists.refresh(id)).isInstanceOf(RefreshOutcome.Success::class.java)
        var list = channels.zapList(id)
        assertThat(list.map { it.name }).containsExactly("CNN HD", "UK: BBC News FHD", "Local Weather").inOrder()

        val bbc = list[1]
        assertThat(channels.toggleFavorite(bbc)).isTrue()

        // Provider rotates tokens and drops a channel: favourite must survive (stable remoteId).
        playlistBody = m3u(
            Triple("CNN.us", "CNN HD", "http://s/live/u/token2/1.ts"),
            Triple("", "UK: BBC News FHD", "http://s/live/u/token2/2.ts"),
        )
        playlists.refresh(id)
        list = channels.zapList(id)
        assertThat(list).hasSize(2)
        assertThat(list.single { it.name.contains("BBC") }.isFavorite).isTrue()
        assertThat(channels.observeFavorites().first().map { it.name }).containsExactly("UK: BBC News FHD")
        assertThat(channels.playbackRequest(list[0].id).url).contains("token2")

        // A failing refresh must not wipe the existing list.
        playlistCode = 500
        val failed = playlists.refresh(id)
        assertThat(failed).isInstanceOf(RefreshOutcome.Failure::class.java)
        assertThat(channels.zapList(id)).hasSize(2)
        assertThat(playlists.observe().first().single().lastError).contains("500")

        // Guide from the playlist header's url-tvg: exact tvg-id for CNN, fuzzy for BBC News.
        xmltvBody = guide()
        val results = epg.refreshAll()
        assertThat(results.single().error).isNull()
        val cnn = channels.zapList(id).first { it.name == "CNN HD" }
        val bbcAfter = channels.zapList(id).first { it.name.contains("BBC") }
        assertThat(cnn.epgChannelId).isEqualTo("CNN.us")
        assertThat(bbcAfter.epgChannelId).isEqualTo("BBCNews.uk")
        val nowNext = epg.nowNext(id, cnn.remoteId)
        assertThat(nowNext.now?.title).isEqualTo("Newsroom")
        assertThat(nowNext.next?.title).isEqualTo("Later")
        assertThat(epg.nowPlaying(id).mapValues { it.value.title }).containsEntry(bbcAfter.remoteId, "BBC Bulletin")

        // Rejecting a link removes it and a rematch does not resurrect it.
        epg.reject(id, bbcAfter.remoteId)
        epg.rematchAll()
        assertThat(db.epgDao().mappings(id).single { it.remoteId == bbcAfter.remoteId }.status).isEqualTo(EpgMappingStatus.REJECTED.name)
        assertThat(channels.zapList(id).first { it.name.contains("BBC") }.epgChannelId).isNull()
    }

    @Test fun `xtream playlist stores credentials encrypted-side and resolves stream urls`() = runBlocking {
        xmltvBody = guide()
        val id = playlists.addXtream("IPTV", server.url("/").toString(), "alice", "pw")
        assertThat(playlists.refresh(id)).isInstanceOf(RefreshOutcome.Success::class.java)
        val list = channels.zapList(id)
        assertThat(list.map { it.name }).containsExactly("CNN", "Sports 4K").inOrder()
        assertThat(list[0].categoryName).isEqualTo("News")
        assertThat(db.channelDao().get(list[0].id)!!.streamUrl).isEqualTo("xtream:11") // no credentials in Room
        assertThat(channels.playbackRequest(list[0].id).url).endsWith("/live/alice/pw/11.m3u8")
        epg.refreshAll()
        assertThat(channels.zapList(id).first().epgChannelId).isEqualTo("CNN.us")
    }

    private fun xtreamResponse(action: String?) = when (action) {
        null -> """{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["m3u8"]},"server_info":{}}"""
        "get_live_categories" -> """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"}]"""
        "get_live_streams" -> """[{"num":1,"name":"CNN","stream_id":11,"epg_channel_id":"CNN.us","category_id":"1"},{"num":2,"name":"Sports 4K","stream_id":12,"category_id":"2"}]"""
        else -> "[]"
    }
}
