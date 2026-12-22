package com.magstrem.core.data

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.EpgMappingStatus
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
    private val flakyCalls = java.util.concurrent.atomic.AtomicInteger()
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var epg: EpgRepository
    private lateinit var profiles: ProfileRepository

    @Volatile private var playlistBody = ""
    @Volatile private var playlistCode = 200
    @Volatile private var xmltvBody = ""
    private val shortEpgCalls = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var shortEpgUp = true

    /** The panel's own now/next for a channel (base64 titles, Unix seconds), or a server error while it is "down". */
    private fun shortEpg(streamId: String?): MockResponse {
        shortEpgCalls.incrementAndGet()
        if (!shortEpgUp) return MockResponse.Builder().code(500).build()
        val now = System.currentTimeMillis() / 1000
        fun b64(t: String) = java.util.Base64.getEncoder().encodeToString(t.toByteArray())
        return MockResponse.Builder().body(
            """{"epg_listings":[{"title":"${b64("Match Night $streamId")}","description":"${b64("Live")}","start_timestamp":"${now - 600}","stop_timestamp":"${now + 3000}"}]}""",
        ).build()
    }

    private val archiveCalls = java.util.concurrent.atomic.AtomicInteger()

    /** The panel's full listing for a channel (`get_simple_data_table`): two days ago, yesterday and now, archive flags set. */
    private fun archiveEpg(streamId: String?): MockResponse {
        archiveCalls.incrementAndGet()
        if (!archiveUp) return MockResponse.Builder().code(500).build()
        val now = System.currentTimeMillis() / 1000
        fun b64(t: String) = java.util.Base64.getEncoder().encodeToString(t.toByteArray())
        fun entry(title: String, start: Long, stop: Long) =
            """{"title":"${b64(title)}","description":"${b64("From the archive")}","start_timestamp":"$start","stop_timestamp":"$stop","has_archive":1}"""
        return MockResponse.Builder().body(
            """{"epg_listings":[${entry("Two Days Ago $streamId", now - 2 * 86_400, now - 2 * 86_400 + 3_600)},""" +
                """${entry("Yesterday $streamId", now - 86_400, now - 86_400 + 3_600)},${entry("Now $streamId", now - 600, now + 3_000)}]}""",
        ).build()
    }

    private val guideCalls = java.util.concurrent.atomic.AtomicInteger()
    /** The first download of /guide.xml comes slowly, as a big guide does. */
    @Volatile private var firstGuideSlow = false
    @Volatile private var archiveUp = true
    private val taggedFull = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var taggedDown = false

    private lateinit var settings: SettingsRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java)
            .addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/list.m3u" -> MockResponse.Builder().code(playlistCode).body(playlistBody).build()
                "/guide.xml" -> {
                    val slow = guideCalls.incrementAndGet() == 1 && firstGuideSlow
                    MockResponse.Builder().body(xmltvBody).apply { if (slow) throttleBody(32 * 1024L, 100, java.util.concurrent.TimeUnit.MILLISECONDS) }.build()
                }
                "/tagged.xml" -> when {
                    taggedDown -> MockResponse.Builder().code(500).build()
                    request.headers["If-None-Match"] == "\"v1\"" -> MockResponse.Builder().code(304).build()
                    else -> { taggedFull.incrementAndGet(); MockResponse.Builder().body(xmltvBody).addHeader("ETag", "\"v1\"").build() }
                }
                "/player_api.php" -> when (request.url.queryParameter("action")) {
                    "get_short_epg" -> shortEpg(request.url.queryParameter("stream_id"))
                    "get_simple_data_table" -> archiveEpg(request.url.queryParameter("stream_id"))
                    else -> MockResponse.Builder().body(xtreamResponse(request.url.queryParameter("action"))).build()
                }
                "/xmltv.php" -> MockResponse.Builder().body(xmltvBody).build()
                "/ok.ts" -> MockResponse.Builder().body("G-ts-bytes").build()
                "/gone.ts" -> MockResponse.Builder().code(404).build()
                "/flaky.ts" -> if (flakyCalls.getAndIncrement() == 0) MockResponse.Builder().code(503).build() else MockResponse.Builder().body("G-ts-bytes").build()
                "/bad.m3u8" -> MockResponse.Builder().body("<html>blocked</html>").build()
                "/good.m3u8" -> MockResponse.Builder().body("#EXTM3U\n#EXT-X-VERSION:3\n").build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        val http = OkHttpClient()
        val fetcher = HttpFetcher(http)
        val xtream = XtreamClient(http)
        playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, fetcher, PlaylistParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
        settings = SettingsRepository(context)
        profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        channels = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, xtream, profiles, Dispatchers.IO)
        newEpg = { EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), secrets, settings, fetcher, XmltvParser { Xml.newPullParser() }, xtream, profiles, Dispatchers.IO) }
        epg = newEpg()
    }

    /** The guide as the next start of the app has it: same database and settings, nothing in memory. */
    private lateinit var newEpg: () -> EpgRepository

    @After fun tearDown() {
        db.close()
        server.close()
    }

    private fun m3u(vararg entries: Triple<String, String, String>) = buildString {
        append("#EXTM3U url-tvg=\"${server.url("/guide.xml")}\"\n")
        entries.forEach { (tvgId, name, url) -> append("#EXTINF:-1 tvg-id=\"$tvgId\" group-title=\"News\",$name\n$url\n") }
    }

    private fun xmltvTime(ms: Long) = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** [past]: also two programmes shown earlier today on CNN (inside a three-day catch-up archive). */
    private fun guide(past: Boolean = false): String {
        val now = System.currentTimeMillis()
        val earlier = if (!past) "" else
            """<programme start="${xmltvTime(now - 5 * 3_600_000)}" stop="${xmltvTime(now - 4 * 3_600_000)}" channel="CNN.us"><title>Early Brief</title></programme>""" +
                """<programme start="${xmltvTime(now - 3 * 3_600_000)}" stop="${xmltvTime(now - 2 * 3_600_000)}" channel="CNN.us"><title>Morning Brief</title></programme>"""
        return """<tv>
            <channel id="CNN.us"><display-name>CNN</display-name></channel>
            <channel id="BBCNews.uk"><display-name>BBC News</display-name></channel>
            <programme start="${xmltvTime(now - 600_000)}" stop="${xmltvTime(now + 600_000)}" channel="CNN.us"><title>Newsroom</title></programme>
            <programme start="${xmltvTime(now + 600_000)}" stop="${xmltvTime(now + 1_200_000)}" channel="CNN.us"><title>Later</title></programme>
            <programme start="${xmltvTime(now - 600_000)}" stop="${xmltvTime(now + 600_000)}" channel="BBCNews.uk"><title>BBC Bulletin</title><desc>Headlines, then the weather.</desc></programme>
            $earlier
        </tv>"""
    }

    @Test fun `backup servers - a playlist loads from a backup, keeps main addresses, and plays from the server in use`() = runBlocking {
        val backup = MockWebServer()
        backup.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                // The backup lists its streams on its own address.
                "/list.m3u" -> MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\" group-title=\"News\",Alpha\n${backup.url("/ok.ts")}\n").build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
        backup.start()
        try {
            val servers = PlaylistServers(secrets)
            val http = OkHttpClient()
            val pl = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, HttpFetcher(http), PlaylistParser { Xml.newPullParser() }, XtreamClient(http), Dispatchers.IO, servers)
            val ch = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, XtreamClient(http), profiles, Dispatchers.IO, servers = servers)
            val mainBase = server.url("/").toString().trimEnd('/')
            val backupBase = backup.url("/").toString().trimEnd('/')
            playlistCode = 503 // the main server is down
            val id = pl.addM3u("Two servers", "$mainBase/list.m3u", null, null)
            pl.setBackupServers(id, listOf(" ", backupBase, backupBase, "$mainBase/"))
            assertThat(pl.backupServers(id)).containsExactly(backupBase) // blanks, repeats and the main one left out

            assertThat(pl.refresh(id)).isInstanceOf(RefreshOutcome.Success::class.java)
            val channel = db.channelDao().getByRemoteId(id, "a|Alpha|News")!!
            // Stored with the main server's address, played from the backup that delivered.
            assertThat(channel.streamUrl).isEqualTo("$mainBase/ok.ts")
            assertThat(ch.playbackRequest(channel.id).url).isEqualTo("$backupBase/ok.ts")

            // Failing there on every retry: on to the next server (wrapping to the main one).
            assertThat(ch.switchServer(id)).isTrue()
            assertThat(ch.playbackRequest(channel.id).url).isEqualTo("$mainBase/ok.ts")

            // No backups: nothing to switch to.
            pl.setBackupServers(id, emptyList())
            assertThat(pl.backupServers(id)).isEmpty()
            assertThat(ch.switchServer(id)).isFalse()
        } finally {
            playlistCode = 200
            backup.close()
        }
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
        // Never downloaded: the app updates the guide when it opens.
        assertThat(epg.needsRefresh()).isTrue()
        val progress = mutableListOf<String>()
        val results = epg.refreshAll { progress += it }
        assertThat(results.single().error).isNull()
        // The viewer sees what the refresh is doing, and the source says what it delivered.
        assertThat(progress.first()).startsWith("Downloading")
        assertThat(progress.any { it.startsWith("Reading") }).isTrue()
        assertThat(progress.last()).startsWith("Matching")
        val source = epg.observeSourcesWithStats().first().single()
        assertThat(source.programmes).isGreaterThan(0)
        assertThat(source.matchedChannels).isEqualTo(2)
        assertThat(source.playlistChannels).isEqualTo(2)
        // Just downloaded and covering now: nothing to do. Run out: update.
        assertThat(epg.needsRefresh(aheadMs = 0)).isFalse()
        assertThat(epg.needsRefresh(now = System.currentTimeMillis() + 13 * 3_600_000L, aheadMs = 0)).isTrue()
        // A guide about to run out is asked again, but not at every start: a provider that lists only the next hours
        // would be downloaded each time.
        assertThat(epg.needsRefresh(aheadMs = 30L * 86_400_000L)).isFalse()
        assertThat(epg.needsRefresh(now = System.currentTimeMillis() + 3 * 3_600_000L, aheadMs = 30L * 86_400_000L)).isTrue()
        val cnn = channels.zapList(id).first { it.name == "CNN HD" }
        val bbcAfter = channels.zapList(id).first { it.name.contains("BBC") }
        assertThat(cnn.epgChannelId).isEqualTo("CNN.us")
        assertThat(bbcAfter.epgChannelId).isEqualTo("BBCNews.uk")
        val nowNext = epg.nowNext(id, cnn.remoteId)
        assertThat(nowNext.now?.title).isEqualTo("Newsroom")
        assertThat(nowNext.next?.title).isEqualTo("Later")
        assertThat(epg.nowPlaying(id).mapValues { it.value.title }).containsEntry(bbcAfter.remoteId, "BBC Bulletin")

        // The viewer's guide time correction: every read moves the programmes, the stored guide is untouched.
        val from = System.currentTimeMillis() - 6 * 3_600_000L
        val to = System.currentTimeMillis() + 12 * 3_600_000L
        val before = epg.storedGuide(id, listOf(cnn.remoteId), from, to)[cnn.remoteId].orEmpty().associate { it.title to it.startMillis }
        settings.updateGuideFixes { it.withPlaylistOffset(id, 90) }
        val after = epg.storedGuide(id, listOf(cnn.remoteId), from, to)[cnn.remoteId].orEmpty().associate { it.title to it.startMillis }
        assertThat(after.keys).containsAtLeastElementsIn(before.keys)
        before.forEach { (title, start) -> assertThat(after[title]).isEqualTo(start + 90 * 60_000L) }
        assertThat(epg.upcoming(id, cnn.remoteId).firstOrNull()?.startMillis).isEqualTo(after["Newsroom"])
        // The channel's own offset takes the place of the playlist's; removing both restores the guide.
        settings.updateGuideFixes { it.withChannelOffset(id, cnn.remoteId, -30) }
        assertThat(epg.storedGuide(id, listOf(cnn.remoteId), from, to)[cnn.remoteId]?.first { it.title == "Later" }?.startMillis).isEqualTo(before["Later"]!! - 30 * 60_000L)
        settings.updateGuideFixes { it.withChannelOffset(id, cnn.remoteId, null).withPlaylistOffset(id, 0) }
        assertThat(epg.storedGuide(id, listOf(cnn.remoteId), from, to)[cnn.remoteId].orEmpty().associate { it.title to it.startMillis }).isEqualTo(before)

        // Rejecting a link removes it and a rematch does not resurrect it.
        epg.reject(id, bbcAfter.remoteId)
        epg.rematchAll()
        assertThat(db.epgDao().mappings(id).single { it.remoteId == bbcAfter.remoteId }.status).isEqualTo(EpgMappingStatus.REJECTED.name)
        assertThat(channels.zapList(id).first { it.name.contains("BBC") }.epgChannelId).isNull()

        // Manual assignment sticks across re-matching.
        val option = epg.searchGuideChannels("BBC").single()
        epg.assignManual(id, bbcAfter.remoteId, option)
        epg.rematchAll()
        assertThat(channels.zapList(id).first { it.name.contains("BBC") }.epgChannelId).isEqualTo("BBCNews.uk")

        // Guide window + search.
        val window = epg.guide(id, listOf(cnn.remoteId, bbcAfter.remoteId), System.currentTimeMillis() - 3_600_000, System.currentTimeMillis() + 3_600_000)
        assertThat(window[cnn.remoteId]!!.map { it.title }).containsExactly("Newsroom", "Later").inOrder()
        assertThat(epg.searchProgrammes("bullet").single().channelName).isEqualTo("UK: BBC News FHD")
        // A word only in the description finds the programme too.
        assertThat(epg.searchProgrammes("weather").map { it.programme.title }).containsExactly("BBC Bulletin")
        assertThat(channels.search("cnn").single().name).isEqualTo("CNN HD")

        // A second profile sees none of the first profile's favourites; hiding is per profile.
        val kids = profiles.create("Kids", 2)
        profiles.switchTo(kids)
        assertThat(profiles.activeId()).isEqualTo(kids)
        assertThat(channels.observeFavorites().first()).isEmpty()
        channels.setHidden(cnn, true)
        assertThat(channels.zapList(id).map { it.name }).containsExactly("UK: BBC News FHD")
        assertThat(channels.search("cnn")).isEmpty()
        assertThat(profiles.delete(kids)).isTrue()
        assertThat(profiles.activeId()).isNotEqualTo(kids)
        assertThat(channels.zapList(id)).hasSize(2)
    }

    @Test fun `background check marks a stream dead only after two failures, playing clears it, and hidden lists leave it out`() = runBlocking {
        val gate = com.magstrem.core.common.PlaybackGate()
        val health = StreamHealthRepository(db.streamHealthDao(), Dispatchers.IO)
        val probe = StreamProbe(OkHttpClient(), channels, health, gate, Dispatchers.IO)
        playlistBody = m3u(
            Triple("", "Works", server.url("/ok.ts").toString()),
            Triple("", "Dead", server.url("/gone.ts").toString()),
            Triple("", "Hiccup", server.url("/flaky.ts").toString()),
        )
        val pid = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(pid)
        assertThat(channels.dueForCheck(System.currentTimeMillis(), 10)).hasSize(3)

        // Nothing is checked while something plays.
        gate.acquire()
        assertThat(probe.sample(10, retryDelayMs = 0)).isEqualTo(0)
        gate.release()

        assertThat(probe.sample(10, retryDelayMs = 0)).isEqualTo(3)
        val byName = channels.zapList(pid).associateBy { it.name }
        assertThat(byName.getValue("Works").health?.offline).isFalse()
        assertThat(byName.getValue("Hiccup").health?.offline).isFalse() // failed once, answered on the second try
        assertThat(byName.getValue("Dead").health?.offline).isTrue()
        assertThat(channels.dueForCheck(System.currentTimeMillis() - SAMPLE_MAX_AGE_MS, 10)).isEmpty()

        assertThat(channels.observeLogical(pid, null, grouped = true, hideOffline = true).first().map { it.primary.name }).containsExactly("Works", "Hiccup")
        assertThat(channels.observeLogical(pid, null, grouped = true).first()).hasSize(3)

        // Real playback proves it works again.
        health.recordPlayback(byName.getValue("Dead"), "720p", 900)
        assertThat(channels.channel(byName.getValue("Dead").id)?.health?.offline).isFalse()
    }

    @Test fun `recent channels keep the last 15 watched, most recent first`() = runBlocking {
        playlistBody = m3u(*Array(20) { i -> Triple("", "Channel $i", server.url("/c$i.ts").toString()) })
        val pid = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(pid)
        val all = channels.zapList(pid).associateBy { it.name }
        // Watched in a shuffled order, each at its own time: Channel 7 last of all.
        val order = listOf(3, 0, 19, 12, 5, 8, 1, 14, 6, 17, 2, 10, 15, 4, 11, 9, 18, 13, 16, 7)
        order.forEachIndexed { t, i -> channels.markWatched(all.getValue("Channel $i"), now = 1_000L + t * 1_000L) }
        // Watching one again moves it to the front.
        channels.markWatched(all.getValue("Channel 3"), now = 100_000L)

        val recent = channels.observeRecentChannels().first().map { it.name }
        assertThat(recent).hasSize(RECENT_CHANNELS)
        assertThat(recent.first()).isEqualTo("Channel 3")
        val expected = listOf(3) + order.reversed().filter { it != 3 }.take(RECENT_CHANNELS - 1)
        assertThat(recent).containsExactlyElementsIn(expected.map { "Channel $it" }).inOrder()

        // One taken off the list: gone from it, still in the playlist; the next older one moves up.
        channels.removeFromRecent(all.getValue("Channel 3"))
        val after = channels.observeRecentChannels().first().map { it.name }
        assertThat(after).doesNotContain("Channel 3")
        assertThat(after.first()).isEqualTo("Channel 7")
        assertThat(channels.zapList(pid).map { it.name }).contains("Channel 3")
        // Cleared: empty until something is watched again.
        channels.clearRecent()
        assertThat(channels.observeRecentChannels().first()).isEmpty()
        channels.markWatched(all.getValue("Channel 5"), now = 200_000L)
        assertThat(channels.observeRecentChannels().first().map { it.name }).containsExactly("Channel 5")
        Unit
    }

    @Test fun `parental locks stop a locked group and channel until the main PIN opens them`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsRepository(context)
        val locks = ParentalLocks(settings, profiles)
        val guarded = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, XtreamClient(OkHttpClient()), profiles, Dispatchers.IO, locks)
        playlistBody = m3u(Triple("", "Late Film", "http://s/live/1.ts"), Triple("", "Cartoons", "http://s/live/2.ts"))
        val pid = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(pid)
        val all = channels.zapList(pid)
        val film = all.first { it.name == "Late Film" }
        val cartoons = all.first { it.name == "Cartoons" }
        try {
            assertThat(locks.canLock()).isFalse() // no PIN on the main profile yet
            profiles.setPin(profiles.mainProfile()!!.id, "1234")
            assertThat(locks.canLock()).isTrue()

            // The whole group, named with other spacing and case than the playlist uses.
            locks.setGroupLocked(pid, "  NEWS ", true)
            assertThat(runCatching { guarded.playbackRequest(film.id) }.exceptionOrNull()).isInstanceOf(ChannelLockedException::class.java)
            assertThat(runCatching { guarded.playbackRequest(cartoons.id) }.exceptionOrNull()).isInstanceOf(ChannelLockedException::class.java)
            // The unguarded repository (tests, DVR by remote id) is not affected.
            assertThat(channels.playbackRequest(film.id).url).isEqualTo("http://s/live/1.ts")

            // Only one channel.
            locks.setGroupLocked(pid, "News", false)
            locks.setChannelLocked(film, true)
            assertThat(runCatching { guarded.playbackRequest(film.id) }.exceptionOrNull()).isInstanceOf(ChannelLockedException::class.java)
            assertThat(guarded.playbackRequest(cartoons.id).url).isEqualTo("http://s/live/2.ts")

            // Wrong PIN keeps it shut, the right one opens every lock for the session, Lock now shuts them again.
            assertThat(locks.unlock("9999")).isNotEqualTo(ProfileRepository.PinResult.Ok)
            assertThat(locks.isLocked(film)).isTrue()
            assertThat(locks.unlock("1234")).isEqualTo(ProfileRepository.PinResult.Ok)
            assertThat(guarded.playbackRequest(film.id).url).isEqualTo("http://s/live/1.ts")
            locks.relock()
            assertThat(locks.isLocked(film)).isTrue()
            assertThat(ParentalLocks.isMarked(film, setOf(ParentalLocks.channelKey(pid, film.remoteId)), emptySet())).isTrue()
            assertThat(ParentalLocks.isMarked(cartoons, emptySet(), setOf(ParentalLocks.groupKey(pid, "news")))).isTrue()
            assertThat(ParentalLocks.isMarked(cartoons, emptySet(), setOf(ParentalLocks.groupKey(pid + 1, "news")))).isFalse()
        } finally {
            locks.setChannelLocked(film, false)
            locks.setGroupLocked(pid, "News", false)
        }
    }

    @Test fun `DRM declared in the playlist reaches the player request, and clear channels have none`() = runBlocking {
        playlistBody = """
            #EXTM3U
            #EXTINF:-1,Protected
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key=0123456789abcdef0123456789abcdef:fedcba9876543210fedcba9876543210
            http://s/dash/protected.mpd
            #EXTINF:-1,Clear
            http://s/live/clear.ts
        """.trimIndent()
        val id = playlists.addM3u("Drm", server.url("/list.m3u").toString(), null, null)
        assertThat(playlists.refresh(id)).isInstanceOf(RefreshOutcome.Success::class.java)
        val list = channels.zapList(id)
        val protected = channels.playbackRequest(list.single { it.name == "Protected" }.id)
        assertThat(protected.drm?.scheme).isEqualTo(com.magstrem.core.model.DrmScheme.CLEARKEY)
        assertThat(protected.drm?.clearKeys).containsExactly("0123456789abcdef0123456789abcdef", "fedcba9876543210fedcba9876543210")
        assertThat(channels.playbackRequest(list.single { it.name == "Clear" }.id).drm).isNull()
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

        // Catch-up: the archive address uses the panel's time zone (London) and whole minutes.
        assertThat(list[0].catchupDays).isEqualTo(3)
        val start = java.time.ZonedDateTime.of(java.time.LocalDate.now().minusDays(1), java.time.LocalTime.of(20, 0), java.time.ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        val r = channels.catchupRequest(id, "11", start, start + 45 * 60_000)
        assertThat(r.isLive).isFalse()
        assertThat(r.url).endsWith("/timeshift/alice/pw/45/${java.time.LocalDate.now().minusDays(1)}:20-00/11.ts")
        // Outside the archive, or a channel without one: refused.
        assertThat(runCatching { channels.catchupRequest(id, "11", start - 5 * 86_400_000L, start) }.isFailure).isTrue()
        assertThat(runCatching { channels.catchupRequest(id, "12", start, start + 60_000) }.isFailure).isTrue()
    }

    @Test fun `programme search finds what a channel's catch-up archive still holds`() = runBlocking<Unit> {
        xmltvBody = guide(past = true)
        val id = playlists.addXtream("IPTV", server.url("/").toString(), "alice", "pw")
        assertThat(playlists.refresh(id)).isInstanceOf(RefreshOutcome.Success::class.java)
        epg.refreshAll()
        val hits = epg.searchCatchup("brief")
        assertThat(hits.map { it.programme.title }).containsExactly("Morning Brief", "Early Brief").inOrder() // newest first
        val key = com.magstrem.core.model.MediaKey.decode(hits.first().catchupKey!!)
        assertThat(key?.sourceId).isEqualTo(com.magstrem.core.model.MediaKey.CATCHUP_SOURCE)
        // On now or still to come: not catch-up; and the upcoming search leaves past programmes out.
        assertThat(epg.searchCatchup("newsroom")).isEmpty()
        assertThat(epg.searchProgrammes("brief")).isEmpty()
        assertThat(epg.searchProgrammes("newsroom").map { it.programme.title }).containsExactly("Newsroom")
    }

    @Test fun `guide from the store needs no network, the panel fills the rest and a failed answer is left out to retry`() = runBlocking<Unit> {
        xmltvBody = guide() // has CNN, nothing for Sports 4K
        val id = playlists.addXtream("IPTV", server.url("/").toString(), "alice", "pw")
        playlists.refresh(id)
        epg.refreshAll()
        val now = System.currentTimeMillis()
        val from = now - 3_600_000; val to = now + 6 * 3_600_000

        shortEpgCalls.set(0)
        val stored = epg.storedGuide(id, listOf("11", "12"), from, to)
        assertThat(stored["11"].orEmpty().map { it.title }).containsExactly("Newsroom", "Later").inOrder()
        assertThat(stored["12"]).isNull()
        assertThat(shortEpgCalls.get()).isEqualTo(0) // the stored guide alone never waits on the panel

        // The panel is down: the channel is left out (not cached as empty), so asking again later can succeed.
        shortEpgUp = false
        assertThat(epg.panelGuide(id, listOf("12"), from, to)).isEmpty()
        shortEpgUp = true
        assertThat(epg.panelGuide(id, listOf("12"), from, to)["12"].orEmpty().map { it.title }).containsExactly("Match Night 12")
        // The combined call still gives both.
        assertThat(epg.guide(id, listOf("11", "12"), from, to).keys).containsExactly("11", "12")
    }

    @Test fun `past programmes stay through a guide refresh whose file starts later, without duplicates`() = runBlocking<Unit> {
        // CNN keeps a three-day archive. The first download still lists this morning; the next ones start at now.
        xmltvBody = guide(past = true)
        val id = playlists.addXtream("IPTV", server.url("/").toString(), "alice", "pw")
        playlists.refresh(id)
        assertThat(epg.refreshAll().single().error).isNull()
        val now = System.currentTimeMillis()
        fun titles() = runBlocking { epg.storedGuide(id, listOf("11"), now - 6 * 3_600_000, now + 3_600_000) }["11"].orEmpty().map { it.title }
        assertThat(titles()).containsExactly("Early Brief", "Morning Brief", "Newsroom", "Later").inOrder()

        xmltvBody = guide()
        assertThat(epg.refreshAll().single().error).isNull()
        assertThat(titles()).containsExactly("Early Brief", "Morning Brief", "Newsroom", "Later").inOrder()

        // A file that lists the morning again replaces the kept copies rather than doubling them.
        xmltvBody = guide(past = true)
        assertThat(epg.refreshAll().single().error).isNull()
        assertThat(titles()).containsExactly("Early Brief", "Morning Brief", "Newsroom", "Later").inOrder()
    }

    @Test fun `catch-up days the stored guide lacks come from the panel's archive listing`() = runBlocking<Unit> {
        xmltvBody = guide() // nothing before now
        val id = playlists.addXtream("IPTV", server.url("/").toString(), "alice", "pw")
        playlists.refresh(id)
        epg.refreshAll()
        val now = System.currentTimeMillis()
        archiveCalls.set(0)
        // The stored-only read (what the catch-up guide shows at once) never asks the panel, and says the panel is needed.
        val storedOnly = epg.catchupListing(id, "11", "11", now - 26 * 3_600_000, now - 20 * 3_600_000, panel = false)
        assertThat(storedOnly).isEmpty()
        assertThat(epg.needsArchive(storedOnly, now - 26 * 3_600_000, now - 20 * 3_600_000, now)).isTrue()
        assertThat(archiveCalls.get()).isEqualTo(0)
        // Yesterday: nothing stored, so the panel's archive listing answers.
        val yesterday = epg.catchupListing(id, "11", "11", now - 26 * 3_600_000, now - 20 * 3_600_000)
        assertThat(yesterday.map { it.title }).containsExactly("Yesterday 11")
        // Asked again: remembered, no second request.
        epg.catchupListing(id, "11", "11", now - 50 * 3_600_000, now - 44 * 3_600_000).let { assertThat(it.map { p -> p.title }).containsExactly("Two Days Ago 11") }
        assertThat(archiveCalls.get()).isEqualTo(1)
        // Today, which the stored guide covers: its own programmes, the panel's overlapping entry left out.
        val today = epg.catchupListing(id, "11", "11", now - 3_600_000, now + 3_600_000)
        assertThat(today.map { it.title }).containsAtLeast("Newsroom", "Later")
        // A window the stored guide covers from its start needs no panel.
        val firstStored = today.filter { it.title == "Newsroom" }.minOf { it.startMillis }
        assertThat(epg.needsArchive(today, firstStored, now + 3_600_000, now)).isFalse()
        // Tomorrow has not aired: nothing to ask the panel for.
        assertThat(epg.needsArchive(emptyList(), now + 20 * 3_600_000, now + 26 * 3_600_000, now)).isFalse()
        // An M3U playlist has no panel to ask: the stored guide only.
        playlistBody = m3u(Triple("CNN.us", "CNN HD", "http://s/live/u/t/1.ts"))
        val m3u = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(m3u)
        val cnn = channels.zapList(m3u).single()
        assertThat(epg.catchupListing(m3u, cnn.remoteId, cnn.remoteId, now - 26 * 3_600_000, now - 20 * 3_600_000)).isEmpty()
        assertThat(archiveCalls.get()).isEqualTo(1)
    }

    @Test fun `past days asked of the panel are still there after a restart, without asking again`() = runBlocking<Unit> {
        xmltvBody = guide() // nothing before now
        val id = playlists.addXtream("IPTV", server.url("/").toString(), "alice", "pw")
        playlists.refresh(id)
        epg.refreshAll()
        val now = System.currentTimeMillis()
        suspend fun EpgRepository.yesterday() = catchupListing(id, "11", "11", now - 26 * 3_600_000, now - 20 * 3_600_000).map { it.title }
        suspend fun EpgRepository.dayBefore() = catchupListing(id, "11", "11", now - 50 * 3_600_000, now - 44 * 3_600_000).map { it.title }
        archiveCalls.set(0)
        assertThat(epg.yesterday()).containsExactly("Yesterday 11")
        assertThat(archiveCalls.get()).isEqualTo(1)

        val restarted = newEpg()
        assertThat(restarted.yesterday()).containsExactly("Yesterday 11")
        assertThat(restarted.dayBefore()).containsExactly("Two Days Ago 11")
        assertThat(archiveCalls.get()).isEqualTo(1)
        // Freeing memory does not cost the provider another question either.
        restarted.trim(com.magstrem.core.common.TrimLevel.CRITICAL)
        assertThat(restarted.yesterday()).containsExactly("Yesterday 11")
        assertThat(archiveCalls.get()).isEqualTo(1)

        // Hours later: a past day does not change, so it is still not asked again; the hours aired since then are.
        db.openHelper.writableDatabase.execSQL("UPDATE panel_listing SET fetchedAt = fetchedAt - ${5 * 3_600_000}")
        assertThat(newEpg().yesterday()).containsExactly("Yesterday 11")
        assertThat(archiveCalls.get()).isEqualTo(1)
        newEpg().catchupListing(id, "11", "11", now - 4 * 3_600_000, now - 3_600_000)
        assertThat(archiveCalls.get()).isEqualTo(2)
        // The panel is down: what is kept still answers.
        db.openHelper.writableDatabase.execSQL("UPDATE panel_listing SET fetchedAt = fetchedAt - ${40 * 3_600_000}")
        archiveUp = false
        assertThat(newEpg().yesterday()).containsExactly("Yesterday 11")
        // Removing the playlist removes them.
        playlists.delete(id)
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM panel_listing").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(0) }
    }

    @Test fun `the panel's now and next survive a restart while they cover the time asked for`() = runBlocking<Unit> {
        xmltvBody = guide()
        val id = playlists.addXtream("IPTV", server.url("/").toString(), "alice", "pw")
        playlists.refresh(id)
        epg.refreshAll()
        val now = System.currentTimeMillis()
        shortEpgCalls.set(0)
        assertThat(epg.panelGuide(id, listOf("12"), now, now + 600_000)["12"]?.single()?.title).isEqualTo("Match Night 12")
        assertThat(shortEpgCalls.get()).isEqualTo(1)
        db.openHelper.writableDatabase.execSQL("UPDATE panel_listing SET fetchedAt = fetchedAt - ${40 * 60_000}")
        assertThat(newEpg().panelGuide(id, listOf("12"), now, now + 600_000)["12"]?.single()?.title).isEqualTo("Match Night 12")
        assertThat(shortEpgCalls.get()).isEqualTo(1)
        // Further ahead than what is kept: asked again.
        newEpg().panelGuide(id, listOf("12"), now, now + 6 * 3_600_000)
        assertThat(shortEpgCalls.get()).isEqualTo(2)
    }

    /** A guide whose one channel has [n] programmes of a minute each from now on. */
    private fun longGuide(n: Int): String {
        val now = System.currentTimeMillis()
        return (0 until n).joinToString("", """<tv><channel id="CNN.us"><display-name>CNN</display-name></channel>""", "</tv>") { i ->
            """<programme start="${xmltvTime(now + i * 60_000L)}" stop="${xmltvTime(now + (i + 1) * 60_000L)}" channel="CNN.us"><title>Show $i</title></programme>"""
        }
    }

    @Test fun `two guide refreshes at once do not eat each other's programmes`() = runBlocking<Unit> {
        // At app start the scheduled refresh (overdue after a night in standby) and the one for a stale guide both ran.
        xmltvBody = longGuide(3_000)
        firstGuideSlow = true
        val id = epg.addSource("Big", server.url("/guide.xml").toString())
        val first = async(Dispatchers.IO) { epg.refreshAll() }
        while (guideCalls.get() == 0) kotlinx.coroutines.delay(10)
        kotlinx.coroutines.delay(700)
        epg.refreshAll()
        first.await()
        assertThat(epg.observeSourcesWithStats().first().single { it.id == id }.programmes).isEqualTo(3_000)
    }

    @Test fun `a guide that cannot be had does not make the app download the others at every start`() = runBlocking<Unit> {
        xmltvBody = longGuide(2_000) // covers a day and a half
        val good = epg.addSource("Good", server.url("/guide.xml").toString())
        val bad = epg.addSource("Gone", server.url("/nothing.xml").toString())
        assertThat(epg.needsRefresh()).isTrue()
        val first = epg.refreshAll()
        assertThat(first.single { it.sourceId == good }.error).isNull()
        assertThat(first.single { it.sourceId == bad }.error).isNotNull()
        assertThat(guideCalls.get()).isEqualTo(1)
        // The next start: nothing to do. (It used to download every guide again, each time.)
        assertThat(newEpg().needsRefresh()).isFalse()
        assertThat(newEpg().refreshDue()).isEmpty()
        // Hours later the missing one is tried again, by itself.
        val later = System.currentTimeMillis() + 5 * 3_600_000L
        assertThat(newEpg().refreshDue(now = later).map { it.sourceId }).containsExactly(bad)
        assertThat(guideCalls.get()).isEqualTo(1)
        // The next day the good one has its turn.
        assertThat(newEpg().refreshDue(now = System.currentTimeMillis() + 21 * 3_600_000L).map { it.sourceId }).contains(good)
        assertThat(guideCalls.get()).isEqualTo(2)
    }

    @Test fun `an address that never worked is not tried again within minutes, a guide that has is`() {
        fun failed(hasWorked: Boolean) = EpgRefreshResult(1, 0, "404", hasWorked = hasWorked)
        val ok = EpgRefreshResult(2, 10, null, hasWorked = true)
        fun retry(dueOnly: Boolean, vararg r: EpgRefreshResult) = com.magstrem.core.data.work.EpgRefreshWorker.worthRetrying(r.toList(), dueOnly)
        assertThat(retry(true, failed(false))).isFalse()
        assertThat(retry(true, failed(true))).isTrue()
        assertThat(retry(false, failed(false))).isTrue() // the viewer pressed the button
        assertThat(retry(true, failed(true), ok)).isFalse()
        assertThat(retry(true)).isFalse() // nothing was due
    }

    @Test fun `a refresh that waited for another finds nothing left to do`() = runBlocking<Unit> {
        xmltvBody = longGuide(3_000)
        firstGuideSlow = true
        epg.addSource("Big", server.url("/guide.xml").toString())
        val first = async(Dispatchers.IO) { epg.refreshDue() }
        while (guideCalls.get() == 0) kotlinx.coroutines.delay(10)
        assertThat(epg.refreshDue()).isEmpty()
        assertThat(first.await()).hasSize(1)
        assertThat(guideCalls.get()).isEqualTo(1)
    }

    @Test fun `a server that can say unchanged is asked more often than one that sends the whole guide`() = runBlocking<Unit> {
        xmltvBody = longGuide(4_000)
        val whole = epg.addSource("Whole", server.url("/guide.xml").toString())
        val tagged = epg.addSource("Tagged", server.url("/tagged.xml").toString())
        epg.refreshAll()
        assertThat(epg.refreshDue(now = System.currentTimeMillis() + 7 * 3_600_000L).map { it.sourceId to it.unchanged }).containsExactly(tagged to true)
        assertThat(guideCalls.get()).isEqualTo(1)
        assertThat(whole).isNotEqualTo(tagged)
    }

    @Test fun `channel lists are built and grouped on the io dispatcher, not in the collector, and equal lists are not sent again`() = runBlocking<Unit> {
        playlistBody = m3u(Triple("CNN.us", "CNN HD", "http://s/live/u/t/1.ts"), Triple("CNN.us", "CNN SD", "http://s/live/u/t/2.ts"), Triple("BBC.uk", "BBC One", "http://s/live/u/t/3.ts"))
        val id = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(id)
        // A dispatcher that counts the work handed to it: the screens collect on their main thread, so the models and the
        // grouping must be done here.
        val dispatched = java.util.concurrent.atomic.AtomicInteger()
        val countingIo = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { dispatched.incrementAndGet(); Dispatchers.IO.dispatch(context, block) }
        }
        val repo = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, XtreamClient(OkHttpClient()), profiles, countingIo)
        val grouped = repo.observeLogical(id, null, grouped = true).first()
        assertThat(grouped.map { it.variants.size }.sorted()).containsExactly(1, 2).inOrder()
        assertThat(dispatched.get()).isGreaterThan(0)
        dispatched.set(0)
        repo.observeAllChannels(id).first()
        assertThat(dispatched.get()).isGreaterThan(0)
        dispatched.set(0)
        repo.logicalZapList(id)
        assertThat(dispatched.get()).isGreaterThan(0)
        // A write that leaves this list as it was (another playlist's channel table rows untouched) sends nothing new.
        val seen = java.util.Collections.synchronizedList(mutableListOf<List<com.magstrem.core.model.LogicalChannel>>())
        val job = launch(Dispatchers.IO) { repo.observeLogical(id, null, grouped = true).collect { seen += it } }
        kotlinx.coroutines.withTimeout(5_000) { while (seen.isEmpty()) kotlinx.coroutines.delay(20) }
        playlists.addM3u("Other", server.url("/list.m3u").toString(), null, null).also { playlists.refresh(it) }
        kotlinx.coroutines.delay(500)
        job.cancel()
        assertThat(seen).hasSize(1)
    }

    @Test fun `m3u catch-up follows the playlist's rule, also when it is set once for all channels`() = runBlocking {
        playlistBody = "#EXTM3U catchup=\"shift\" catchup-days=\"2\"\n" +
            "#EXTINF:-1 tvg-id=\"a\",Shifted\nhttp://s/live/a.m3u8?t=1\n" +
            "#EXTINF:-1 tvg-id=\"b\" catchup=\"default\" catchup-source=\"http://s/arch/b.ts?start={utc}&dur={duration:60}\",Templated\nhttp://s/live/b.ts\n"
        val id = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(id)
        val list = channels.zapList(id)
        assertThat(list.map { it.catchupDays }).containsExactly(2, 2).inOrder()
        val start = (System.currentTimeMillis() / 1000 - 3 * 3600) * 1000
        val shifted = channels.catchupRequest(id, list[0].remoteId, start, start + 3_600_000)
        assertThat(shifted.url).startsWith("http://s/live/a.m3u8?t=1&utc=${start / 1000}&lutc=")
        val templated = channels.catchupRequest(id, list[1].remoteId, start, start + 30 * 60_000)
        assertThat(templated.url).isEqualTo("http://s/arch/b.ts?start=${start / 1000}&dur=30")
        // Archive requests are on-demand from an explicit start and never cached as a film.
        assertThat(templated.isLive).isFalse()
        assertThat(templated.archive).isTrue()

        // A jump into the programme asks the archive from that second (these addresses name seconds).
        val jumped = channels.catchupStream(id, list[0].remoteId, start, start + 3_600_000, fromMs = start + 125_400)
        assertThat(jumped.archiveStartMs).isEqualTo(start + 125_000)
        assertThat(jumped.request.url).startsWith("http://s/live/a.m3u8?t=1&utc=${(start + 125_000) / 1000}&lutc=")
        // Never before the programme, never past what has aired.
        assertThat(channels.catchupStream(id, list[0].remoteId, start, start + 3_600_000, fromMs = start - 60_000).archiveStartMs).isEqualTo(start)
    }

    @Test fun `a guide address can be tested before it is used, and using it switches off the failing one`() = runBlocking<Unit> {
        // A playlist whose own guide address is broken.
        playlistBody = "#EXTM3U url-tvg=\"${server.url("/missing.xml")}\"\n#EXTINF:-1 tvg-id=\"CNN.us\",CNN\nhttp://s/live/u/t/1.ts\n"
        val id = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(id)
        assertThat(epg.refreshAll().single().error).isNotNull()
        val broken = epg.observeSources().first().single()

        assertThat(epg.testSource(broken.id).let { it.ok to it.message }).isEqualTo(false to "The server answered with an error (HTTP 404)")
        assertThat(epg.testGuideUrl("ftp://example/guide.xml").ok).isFalse()
        assertThat(epg.testGuideUrl(server.url("/bad.m3u8").toString()).message).isEqualTo("It answered, but what it sent is not an XMLTV guide")
        xmltvBody = guide()
        val good = epg.testGuideUrl(server.url("/guide.xml").toString())
        assertThat(good.ok).isTrue()
        assertThat(good.channels).isEqualTo(2)
        assertThat(good.programmes).isEqualTo(3)

        epg.useGuideUrl(id, server.url("/guide.xml").toString())
        val sources = epg.observeSources().first()
        assertThat(sources).hasSize(2)
        assertThat(sources.single { it.id == broken.id }.enabled).isFalse()
        assertThat(epg.refreshAll().single().error).isNull()
        val cnn = channels.zapList(id).single()
        assertThat(epg.nowNext(id, cnn.remoteId).now?.title).isEqualTo("Newsroom")
        // Using the same address again reuses it.
        epg.useGuideUrl(id, server.url("/guide.xml").toString())
        assertThat(epg.observeSources().first()).hasSize(2)
    }

    @Test fun `a guide that declares a channel again later in the file still loads`() = runBlocking<Unit> {
        playlistBody = m3u(Triple("CNN.us", "CNN HD", "http://s/live/u/t/1.ts"))
        val id = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(id)
        val now = System.currentTimeMillis()
        // More than one write batch (1,000 entries) between the two declarations of the same channel, as merged feeds do.
        xmltvBody = buildString {
            append("<tv><channel id=\"CNN.us\"><display-name>CNN</display-name></channel>")
            for (i in 0 until 1_500) append("<programme start=\"${xmltvTime(now - 10_000 + i * 30_000L)}\" stop=\"${xmltvTime(now - 10_000 + (i + 1) * 30_000L)}\" channel=\"CNN.us\"><title>Slot $i</title></programme>")
            append("<channel id=\"CNN.us\"><display-name>CNN repeat</display-name></channel></tv>")
        }
        val result = epg.refreshAll().single()
        assertThat(result.error).isNull()
        assertThat(result.programmes).isEqualTo(1_500)
        val listed = channels.zapList(id).single()
        assertThat(epg.nowNext(id, listed.remoteId, now).now?.title).isEqualTo("Slot 0")
    }

    private fun xtreamResponse(action: String?) = when (action) {
        null -> """{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["m3u8"]},"server_info":{"timezone":"Europe/London"}}"""
        "get_live_categories" -> """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"}]"""
        "get_live_streams" -> """[{"num":1,"name":"CNN","stream_id":11,"epg_channel_id":"CNN.us","category_id":"1","tv_archive":1,"tv_archive_duration":"3"},{"num":2,"name":"Sports 4K","stream_id":12,"category_id":"2"}]"""
        else -> "[]"
    }

    @Test fun `probe records reachability and waits for the player gate`() = runBlocking {
        playlistBody = "#EXTM3U\n" + listOf("ok.ts", "gone.ts", "bad.m3u8", "good.m3u8").joinToString("") { "#EXTINF:-1,$it\n${server.url("/$it")}\n" }
        val id = playlists.addM3u("Probe", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(id)
        val gate = com.magstrem.core.common.PlaybackGate()
        val probe = StreamProbe(OkHttpClient(), channels, StreamHealthRepository(db.streamHealthDao(), Dispatchers.IO), gate, Dispatchers.IO)
        val ids = channels.zapList(id).map { it.id }
        val progress = mutableListOf<ProbeProgress>()
        probe.probeAll(ids) { progress += it }
        val byName = channels.zapList(id).associateBy { it.name }
        assertThat(byName.getValue("ok.ts").health?.reachable).isTrue()
        assertThat(byName.getValue("ok.ts").health?.latencyMs).isNotNull()
        assertThat(byName.getValue("gone.ts").health?.reachable).isFalse()
        assertThat(byName.getValue("bad.m3u8").health?.reachable).isFalse()
        assertThat(byName.getValue("good.m3u8").health?.reachable).isTrue()
        assertThat(progress.last()).isEqualTo(ProbeProgress(4, 4, 2))

        // While a player holds the gate, probing does not start.
        gate.acquire()
        val job = kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) { probe.probeAll(ids) }
        kotlinx.coroutines.delay(300)
        assertThat(job.isActive).isTrue()
        gate.release()
        kotlinx.coroutines.withTimeout(10_000) { job.join() }
    }

    @Test fun `an unchanged guide is answered 304 and kept, and a failed refresh keeps the guide and reports it`() = runBlocking<Unit> {
        xmltvBody = guide()
        val id = epg.addSource("Tagged", server.url("/tagged.xml").toString())
        fun mine() = runBlocking { epg.observeSourcesWithStats().first() }.single { it.id == id }
        val first = epg.refreshAll().single { it.sourceId == id }
        assertThat(first.unchanged).isFalse()
        assertThat(first.error).isNull()
        val stored = mine().programmes
        val firstAt = mine().lastRefreshedAt!!
        Thread.sleep(5)
        // Second refresh: the server says "not modified"; nothing is downloaded, the guide stays, and it counts as fresh.
        val second = epg.refreshAll().single { it.sourceId == id }
        assertThat(second.unchanged).isTrue()
        assertThat(taggedFull.get()).isEqualTo(1)
        assertThat(mine().programmes).isEqualTo(stored)
        assertThat(mine().lastRefreshedAt!!).isGreaterThan(firstAt)
        // The server fails: the stored guide is kept and the failure is recorded for the screens to show.
        taggedDown = true
        val third = epg.refreshAll().single { it.sourceId == id }
        assertThat(third.error).contains("500")
        assertThat(mine().programmes).isEqualTo(stored)
        assertThat(mine().lastError).contains("500")
    }

    @Test fun `scheduled playlist refresh only runs what is due, and freshness says when it went stale`() {
        val now = 100L * 3_600_000L
        assertThat(isDue(6, null, now)).isTrue()                         // never loaded
        assertThat(isDue(6, now - 5 * 3_600_000L, now)).isFalse()        // 5 h of 6
        assertThat(isDue(6, now - 6 * 3_600_000L + 5 * 60_000L, now)).isTrue() // within the 10 min slack
        assertThat(isDue(0, null, now)).isFalse()                        // refresh off
        val f = com.magstrem.core.model.Freshness
        assertThat(f.of(now - 2 * 3_600_000L, 6, now)).isEqualTo(com.magstrem.core.model.Freshness("Updated 2 h ago", stale = false))
        assertThat(f.of(now - 13 * 3_600_000L, 6, now).stale).isTrue()  // more than twice the interval
        assertThat(f.of(now - 30 * 3_600_000L, 0, now).stale).isFalse() // off: never "stale"
        assertThat(f.of(null, 6, now).label).isEqualTo("Not loaded yet")
        assertThat(f.intervalLabel(0)).isEqualTo("Off")
    }

    @Test fun `provider health counts come from the database, diagnostics name each failure, and the export carries no logins`() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        playlistBody = m3u(
            Triple("CNN.us", "CNN HD", "http://s/live/bob/secret123/1.ts"),
            Triple("", "UK: BBC News FHD", "http://s/live/bob/secret123/2.ts"),
        )
        xmltvBody = guide()
        val id = playlists.addM3u("Home", server.url("/list.m3u").toString() + "?password=secret123", null, null)
        playlists.refresh(id)
        epg.refreshAll()
        val http = OkHttpClient()
        val health = ProviderHealthRepository(
            context, db.playlistDao(), playlists, channels, epg, secrets,
            com.magstrem.core.data.onboarding.PlaylistProbe(http, XtreamClient(http), Dispatchers.IO), CrashRecorder(context), Dispatchers.IO,
        )
        val h = health.health(id)
        assertThat(h.channels).isEqualTo(2)
        assertThat(h.withGuide).isAtLeast(1)
        assertThat(h.missingGuide).isEqualTo(h.channels - h.withGuide)
        // Cached for a minute: a second read makes no new query result even if the database changed.
        val before = server.requestCount
        assertThat(health.health(id)).isEqualTo(h)
        assertThat(server.requestCount).isEqualTo(before) // opening the screen makes no network call
        // Diagnostics: six steps; the playlist answers, there is no catch-up channel; a broken playlist names its error.
        val steps = health.runDiagnostics(id)
        assertThat(steps.map { it.name }).containsExactly("Network", "Playlist", "Guide", "Catch-up", "Storage", "Decoders").inOrder()
        assertWithMessage(steps.joinToString("\n") { "${it.name} ${it.ok} ${it.detail}" }).that(steps.first { it.name == "Playlist" }.ok).isTrue()
        assertThat(steps.first { it.name == "Catch-up" }.ok).isNull()
        playlistCode = 503
        assertThat(health.runDiagnostics(id).first { it.name == "Playlist" }.detail).startsWith("HTTP 503")
        assertThat(steps.joinToString { it.detail }).doesNotContain("secret123")
        // Export: a zip of health.json, logs.txt, device.json, with no login or address in it.
        com.magstrem.core.common.Breadcrumbs.add("opened http://s/live/bob/secret123/1.ts")
        val zip = health.exportBundle()
        val entries = java.util.zip.ZipFile(zip).use { z -> z.entries().toList().associate { e -> e.name to z.getInputStream(e).readBytes().decodeToString() } }
        assertThat(entries.keys).containsExactly("health.json", "logs.txt", "device.json")
        assertThat(entries["health.json"]).contains("\"channels\":2")
        entries.values.forEach { text -> assertThat(text).doesNotContain("secret123"); assertThat(text).doesNotContain("bob") }
        com.magstrem.core.common.Breadcrumbs.clear()
    }

    @Test fun `channel names in capitals show in normal case while the option is on, in lists already open too`() = runBlocking<Unit> {
        playlistBody = m3u(Triple("sky.uk", "UK: SKY NEWS HD", "http://x/1.ts"), Triple("bbc.uk", "BBC One", "http://x/2.ts"))
        val id = playlists.addM3u("Home", server.url("/list.m3u").toString(), null, null)
        playlists.refresh(id)
        val seen = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
        val job = launch(Dispatchers.IO) { channels.observeAllChannels(id).collect { l -> seen += l.map { it.name } } }
        suspend fun shown(vararg names: String) = kotlinx.coroutines.withTimeout(10_000) { while (seen.lastOrNull() != names.toList()) kotlinx.coroutines.delay(20) }
        try {
            shown("UK: SKY NEWS HD", "BBC One")
            ChannelNameStyle.normalCase.value = true
            shown("UK: Sky News HD", "BBC One")
            assertThat(channels.search("sky news").map { it.name }).containsExactly("UK: Sky News HD")
        } finally {
            ChannelNameStyle.normalCase.value = false
            job.cancel()
        }
        assertThat(channels.zapList(id).map { it.name }).containsExactly("UK: SKY NEWS HD", "BBC One")
    }
}
