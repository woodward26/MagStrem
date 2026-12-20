package com.magstrem.core.data

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.FrameRateMode
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CompanionBackendTest {
    private lateinit var db: MagStremDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var backend: CompanionBackend
    private lateinit var playlists: PlaylistRepository
    private val xtreamServer = mockwebserver3.MockWebServer().apply {
        enqueue(mockwebserver3.MockResponse.Builder().body("""{"user_info":{"auth":1,"status":"Active"},"server_info":{}}""").build())
        start()
    }
    private val secrets = object : SecretStore {
        val map = HashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String) = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    /** Stands in for TMDB/WeTrakr: accepts keys starting with "good". */
    private val keys = object : CompanionKeyActions {
        var state = ByokConfigState(loaded = true)
        val saved = mutableMapOf<String, String>()
        override fun state() = state
        override suspend fun setTmdb(apiKey: String?, readToken: String?): com.magstrem.core.data.media.KeyTestResult {
            val v = apiKey ?: readToken ?: ""
            if (!v.startsWith("good")) return com.magstrem.core.data.media.KeyTestResult(false, "TMDB refused this key", invalid = true)
            saved["tmdb"] = v; state = state.copy(tmdbApiKeyMask = ByokCredentialStore.mask(v), tmdbStatus = KeyStatus.CONNECTED)
            return com.magstrem.core.data.media.KeyTestResult(true, "TMDB accepted the key")
        }
        override suspend fun setOmdb(key: String) = com.magstrem.core.data.media.KeyTestResult(true, "OMDb key saved").also { saved["omdb"] = key }
        override suspend fun setWeTrakrAppKey(appKey: String) = com.magstrem.core.data.media.KeyTestResult(appKey.startsWith("good"), if (appKey.startsWith("good")) "WeTrakr accepted the app key" else "WeTrakr does not know this app key")
    }

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        settings = SettingsRepository(context)
        val http = OkHttpClient()
        val xtream = XtreamClient(http)
        val profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, HttpFetcher(http), PlaylistParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
        val epg = EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), secrets, settings, HttpFetcher(http), XmltvParser { Xml.newPullParser() }, xtream, profiles, Dispatchers.IO)
        val channels = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, xtream, profiles, Dispatchers.IO)
        backend = CompanionBackend(playlists, epg, channels, profiles, settings, RefreshScheduler(context), keys, PhoneWatch(RepositoryLessWatch, PhonePicks()))
    }

    @After fun tearDown() = runBlocking { settings.setFrameRateMode(FrameRateMode.SEAMLESS); db.close(); xtreamServer.close() }

    private fun call(m: String, p: JsonObject = JsonObject(emptyMap())) = runBlocking { backend.call(m, p) }
    private fun fails(m: String, p: JsonObject) = runCatching { call(m, p) }.exceptionOrNull()

    @Test fun `bulk channel management covers groups, many channels, favourites order and guide links`() = runBlocking<Unit> {
        val m3u = mockwebserver3.MockWebServer().apply {
            enqueue(mockwebserver3.MockResponse.Builder().body(
                """#EXTM3U
                |#EXTINF:-1 group-title="News",News One
                |http://s.example/live/secret-token/1.ts
                |#EXTINF:-1 group-title="News",News Two
                |http://s.example/live/secret-token/2.ts
                |#EXTINF:-1 group-title="Sport",Sport One
                |http://s.example/live/secret-token/3.ts
                |""".trimMargin(),
            ).build())
            start()
        }
        try {
            val pid = playlists.addM3u("Home", m3u.url("/list.m3u").toString(), null, null)
            playlists.refresh(pid)
            fun groups() = call("groups.list", buildJsonObject { put("id", pid) }).jsonArray.associate { g -> g.jsonObject["name"]!!.jsonPrimitive.content to g.jsonObject }
            val news = groups().getValue("News")
            assertThat(news["total"]!!.jsonPrimitive.content).isEqualTo("2")
            val newsId = news["id"]!!.jsonPrimitive.content.toLong()

            // A whole group hidden, then listed with its hidden channels, never with a stream address.
            assertThat(call("groups.hide", buildJsonObject { put("id", pid); put("groupId", newsId); put("hidden", true) }).jsonPrimitive.content).isEqualTo("2")
            assertThat(groups().getValue("News")["hidden"]!!.jsonPrimitive.content).isEqualTo("2")
            val listed = call("channels.list", buildJsonObject { put("id", pid); put("groupId", newsId) })
            assertThat(listed.jsonArray.map { it.jsonObject["hidden"]!!.jsonPrimitive.content }).containsExactly("true", "true")
            assertThat(listed.toString()).doesNotContain("secret-token")

            // Many at once: showing both again.
            val newsIds = listed.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content.toLong() }
            assertThat(call("channels.hide", buildJsonObject { put("ids", JsonArray(newsIds.map { JsonPrimitive(it) })); put("hidden", false) }).jsonPrimitive.content).isEqualTo("2")
            assertThat(fails("channels.hide", buildJsonObject { put("ids", JsonArray((1..2001).map { JsonPrimitive(it) })); put("hidden", true) })?.message).contains("At most")

            // Favourites in the phone's order; a stale id is ignored and the rest keep their place after.
            val sportId = call("channels.search", buildJsonObject { put("query", "Sport One") }).jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content.toLong()
            (newsIds + sportId).forEach { call("channels.favorite", buildJsonObject { put("id", it) }) }
            call("favorites.reorder", buildJsonObject { put("ids", JsonArray(listOf(sportId, 999_999L, newsIds[1]).map { JsonPrimitive(it) })) })
            assertThat(call("favorites.list").jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }).containsExactly("Sport One", "News Two", "News One").inOrder()

            // Guide link set from the phone.
            val source = call("epg.add", buildJsonObject { put("name", "Guide"); put("url", "https://epg.example/guide.xml") }).jsonPrimitive.content.toLong()
            call("epg.assign", buildJsonObject { put("id", sportId); put("sourceId", source); put("xmltvId", "sport.one") })
            val sportGroup = groups().getValue("Sport")["id"]!!.jsonPrimitive.content.toLong()
            assertThat(call("channels.list", buildJsonObject { put("id", pid); put("groupId", sportGroup) }).jsonArray.single().jsonObject["guide"]!!.jsonPrimitive.content).isEqualTo("sport.one")
        } finally { m3u.close() }
    }

    @Test fun `dashboard actions work and stored secrets are never readable`() {
        call("playlist.addM3u", buildJsonObject { put("name", "Home"); put("url", "http://provider.example/get.php?username=u&password=hunter2") })
        call("playlist.addXtream", buildJsonObject { put("name", "X"); put("server", xtreamServer.url("/").toString()); put("username", "bob"); put("password", "s3cret") })
        call("epg.add", buildJsonObject { put("name", "Guide"); put("url", "https://epg.example/guide.xml") })
        call("profile.add", buildJsonObject { put("name", "Kids") })
        call("settings.set", buildJsonObject { put("key", "frameRateMode"); put("value", "ALWAYS") })

        val status = call("status").jsonObject
        val text = status.toString()
        assertThat(status["playlists"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }).containsExactly("Home", "X")
        assertThat(status["profiles"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }).contains("Kids")
        assertThat(status["epgSources"]!!.jsonArray).hasSize(1)
        assertThat(text).doesNotContain("hunter2")
        assertThat(text).doesNotContain("s3cret")
        assertThat(text).doesNotContain("get.php")
        assertThat(runBlocking { settings.current() }.frameRateMode).isEqualTo(FrameRateMode.ALWAYS)

        assertThat(fails("playlist.addM3u", buildJsonObject { put("url", "file:///sdcard/x.m3u") })!!.message).contains("must start with http")
        assertThat(fails("settings.set", buildJsonObject { put("key", "timeshiftMinutes"); put("value", "999") })).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(fails("system.exec", JsonObject(emptyMap()))!!.message).isEqualTo("Unknown action")
        assertThat(fails("channels.search", buildJsonObject { put("query", "a") })!!.message).contains("2 letters")
        assertThat(call("channels.search", buildJsonObject { put("query", "news") }).jsonArray).isEmpty()
        assertThat(JsonPrimitive(true)).isEqualTo(call("playlist.delete", buildJsonObject { put("id", status["playlists"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content.toLong()) }))
    }

    @Test fun `keys from the phone are checked first, and only masks ever come back`() {
        val refused = fails("keys.setTmdb", buildJsonObject { put("apiKey", "bad-key-0000") })
        assertThat(refused?.message).isEqualTo("TMDB refused this key")
        assertThat(keys.saved).doesNotContainKey("tmdb")
        val ok = call("keys.setTmdb", buildJsonObject { put("apiKey", "good-key-a8f9") }) as JsonObject
        assertThat(ok["message"].toString()).contains("TMDB accepted")
        val status = call("keys.status").toString()
        assertThat(status).contains("••••a8f9")
        assertThat(status).doesNotContain("good-key")
        assertThat(fails("keys.setWeTrakr", buildJsonObject { put("appKey", "") })?.message).isEqualTo("Enter the WeTrakr app key")
        assertThat(fails("keys.setWeTrakr", buildJsonObject { put("appKey", "nope") })?.message).isEqualTo("WeTrakr does not know this app key")
    }
}

/** The phone's Watch tab is covered in PhoneWatchTest; here nothing is on the lists. */
private object RepositoryLessWatch : WatchSource {
    override suspend fun continueWatching() = emptyList<com.magstrem.core.model.ResumeEntry>()
    override suspend fun myList() = emptyList<com.magstrem.core.model.MediaItem>()
    override suspend fun favorites() = emptyList<com.magstrem.core.model.Channel>()
    override suspend fun recent() = emptyList<com.magstrem.core.model.Channel>()
    override suspend fun onNow(channels: List<com.magstrem.core.model.Channel>) = emptyMap<Long, String>()
    override suspend fun searchChannels(query: String) = emptyList<com.magstrem.core.model.Channel>()
    override suspend fun searchProgrammes(query: String) = emptyList<com.magstrem.core.model.ProgrammeHit>()
    override suspend fun searchTitles(query: String) = emptyList<com.magstrem.core.model.MediaItem>()
}
