package com.magstrem.core.data.recording

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.HttpFetcher
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.RecordingState
import com.magstrem.core.model.ScheduleResult
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private class Secrets : SecretStore {
    val map = HashMap<String, String>()
    override suspend fun put(key: String, value: String) { map[key] = value }
    override suspend fun get(key: String) = map[key]
    override suspend fun remove(key: String) { map.remove(key) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordingRepositoryTest {
    private lateinit var context: Context
    private lateinit var db: MagStremDatabase
    private lateinit var server: MockWebServer
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var epg: EpgRepository
    private lateinit var engine: RecordingEngine
    private lateinit var repo: RecordingRepository
    private lateinit var taps: TapRegistry
    private lateinit var scheduler: RecordingScheduler
    private val ts = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    private val now = System.currentTimeMillis()
    @Volatile private var liveRequests = 0

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java)
            .addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/list.m3u" -> MockResponse.Builder().body(playlist()).build()
                "/guide.xml" -> MockResponse.Builder().body(guide()).build()
                "/live.ts" -> { liveRequests++; MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(ts)).build() }
                // HLS at an address that does not say so, with a type that does not either.
                // In small pieces, as some servers send it: the first one holds only "#EXTM3U".
                "/live/5" -> { liveRequests++; MockResponse.Builder().addHeader("Content-Type", "application/octet-stream").body("#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6,\nseg1.ts\n").throttleBody(8, 30, java.util.concurrent.TimeUnit.MILLISECONDS).build() }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        val http = OkHttpClient()
        val secrets = Secrets()
        val xtream = XtreamClient(http)
        val settings = SettingsRepository(context)
        val profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, HttpFetcher(http), PlaylistParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
        channels = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, xtream, profiles, Dispatchers.IO)
        epg = EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), secrets, settings, HttpFetcher(http), XmltvParser { Xml.newPullParser() }, xtream, profiles, Dispatchers.IO)
        val storage = StorageLocations(context)
        engine = RecordingEngine(db.recordingDao(), channels, http, storage, Dispatchers.IO).apply { retryDelayMs = 20; progressIntervalMs = 0 }
        taps = TapRegistry()
        scheduler = RecordingScheduler(context, db.recordingDao(), taps)
        repo = RecordingRepository(db.recordingDao(), db.epgDao(), settings, storage, scheduler, engine, taps, Dispatchers.IO)
    }

    @After fun tearDown() {
        db.close()
        server.close()
    }

    private fun playlist() = """#EXTM3U
#EXTINF:-1 tvg-id="One.uk" group-title="UK",One HD
${server.url("/live.ts")}
#EXTINF:-1 tvg-id="Two.uk" group-title="UK",Two HD
${server.url("/live.ts")}
#EXTINF:-1 tvg-id="Hls.uk" group-title="UK",Hls Channel
${server.url("/hls/index.m3u8")}
#EXTINF:-1 tvg-id="Plain.uk" group-title="UK",Hls Without Ending
${server.url("/live/5")}
"""

    private fun xt(ms: Long) = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
    private fun prog(ch: String, startH: Int, title: String, ep: String?, new: Boolean) =
        """<programme start="${xt(now + startH * HOUR)}" stop="${xt(now + startH * HOUR + HOUR)}" channel="$ch"><title>$title</title>""" +
            (ep?.let { """<episode-num system="onscreen">$it</episode-num>""" } ?: "") + (if (new) "<new/>" else "") + "</programme>"

    private fun guide() = """<tv>
        <channel id="One.uk"><display-name>One HD</display-name></channel>
        <channel id="Two.uk"><display-name>Two HD</display-name></channel>
        ${prog("One.uk", 1, "Space Patrol", "S1 E1", true)}
        ${prog("One.uk", 3, "Space Patrol (R)", "S1 E1", false)}
        ${prog("Two.uk", 5, "Space Patrol", "S1 E2", true)}
        ${prog("Two.uk", 6, "Space Patrolling Today", null, true)}
        ${prog("One.uk", 2, "Quiz Night", null, true)}
    </tv>"""

    private suspend fun load(): List<Channel> {
        val pid = playlists.addM3u("P", server.url("/list.m3u").toString(), server.url("/guide.xml").toString(), null)
        playlists.refresh(pid)
        epg.refreshAll()
        return channels.zapList(pid)
    }

    @Test fun `scheduling applies padding, detects conflicts, and stop cancels`() = runBlocking {
        val (one, two) = load()
        val a = repo.schedule(one, EpgProgramme("One.uk", now + HOUR, now + 2 * HOUR, "Space Patrol")) as ScheduleResult.Scheduled
        assertThat(a.recording.prePaddingMs).isEqualTo(60_000)
        assertThat(a.recording.postPaddingMs).isEqualTo(5 * 60_000)
        assertThat(a.conflicts).isEmpty()
        assertThat(repo.schedule(one, EpgProgramme("One.uk", now + HOUR, now + 2 * HOUR, "Space Patrol"))).isInstanceOf(ScheduleResult.AlreadyScheduled::class.java)

        // Overlaps on the same playlist (one connection by default): saved but flagged.
        val b = repo.schedule(two, EpgProgramme("Two.uk", now + 90 * 60_000, now + 3 * HOUR, "Film")) as ScheduleResult.Scheduled
        assertThat(b.conflicts.map { it.id }).containsExactly(a.recording.id)
        assertThat(repo.conflictingIds()).containsExactly(a.recording.id, b.recording.id)
        repo.maxConcurrentPerPlaylist = { 2 }
        assertThat(repo.conflictingIds()).isEmpty()

        assertThat(repo.schedule(one, EpgProgramme("One.uk", now - 2 * HOUR, now - HOUR, "Old"))).isInstanceOf(ScheduleResult.Rejected::class.java)

        repo.stop(b.recording.id)
        assertThat(db.recordingDao().get(b.recording.id)!!.state).isEqualTo("CANCELLED")
        repo.delete(a.recording.id)
        assertThat(db.recordingDao().get(a.recording.id)).isNull()
    }

    @Test fun `series rule schedules every new episode once, on any channel`() = runBlocking {
        val (one) = load()
        val first = EpgProgramme("One.uk", now + HOUR, now + 2 * HOUR, "Space Patrol", episodeNumber = "S1 E1", isNew = true)
        val rule = repo.addSeriesRule(one, first, anyChannel = true, newOnly = false)
        val pending = db.recordingDao().pending()
        // E1 at +1h (picked), the E1 repeat at +3h skipped, E2 at +5h on channel Two; "Space Patrolling Today" and "Quiz Night" never match.
        assertThat(pending.map { it.title to it.channelName }).containsExactly("Space Patrol" to "One HD", "Space Patrol" to "Two HD")
        assertThat(pending.all { it.seriesRuleId == rule.id }).isTrue()

        // Re-applying after a guide refresh adds nothing new.
        assertThat(repo.applySeriesRules()).isEqualTo(0)
        repo.removeSeriesRule(rule.id)
        assertThat(db.recordingDao().pending()).isEmpty()
    }

    @Test fun `an episode already recorded is not recorded again, even after its recording was deleted`() = runBlocking<Unit> {
        val (one) = load()
        val dao = db.recordingDao()
        val rule = repo.addSeriesRule(one, EpgProgramme("One.uk", now + HOUR, now + 2 * HOUR, "Space Patrol", episodeNumber = "S1 E1", isNew = true), anyChannel = true, newOnly = false)
        val e1 = dao.pending().single { it.episode == "S1 E1" }
        dao.update(e1.copy(state = "COMPLETED", bytes = 188_000, filePath = "/nowhere/e1.ts"))
        // The repeat of S1 E1 at +3h is still in the guide.
        assertThat(repo.applySeriesRules()).isEqualTo(0)
        repo.delete(e1.id)
        assertThat(repo.observe().first().filter { it.isPlayable }).isEmpty()
        assertThat(repo.applySeriesRules()).isEqualTo(0)
        // The series is stopped: nothing about it is kept.
        repo.removeSeriesRule(rule.id)
        assertThat(repo.observe().first()).isEmpty()
    }

    @Test fun `a recording that failed is tried again at the repeat`() = runBlocking<Unit> {
        val (one) = load()
        val dao = db.recordingDao()
        repo.addSeriesRule(one, EpgProgramme("One.uk", now + HOUR, now + 2 * HOUR, "Space Patrol", episodeNumber = "S1 E1", isNew = true), anyChannel = true, newOnly = false)
        dao.setState(dao.pending().single { it.episode == "S1 E1" }.id, "FAILED", "No data was received")
        assertThat(repo.applySeriesRules()).isEqualTo(1)
        assertThat(dao.pending().filter { it.episode == "S1 E1" }.map { it.startMillis }).hasSize(1)
    }

    @Test fun `an airing the viewer cancelled is not scheduled again by the series`() = runBlocking<Unit> {
        val (one) = load()
        val dao = db.recordingDao()
        repo.addSeriesRule(one, EpgProgramme("One.uk", now + HOUR, now + 2 * HOUR, "Space Patrol", episodeNumber = "S1 E1", isNew = true), anyChannel = true, newOnly = false)
        val e2 = dao.pending().single { it.episode == "S1 E2" }
        repo.stop(e2.id)
        assertThat(repo.applySeriesRules()).isEqualTo(0)
        assertThat(dao.pending().map { it.episode }).containsExactly("S1 E1")
    }

    @Test fun `a word records every programme with it, shows what that is first, and stops with its rule`() = runBlocking<Unit> {
        val (one) = load()
        val dao = db.recordingDao()
        // Space Patrol S1 E1 (+1h; its repeat at +3h left out), S1 E2 (+5h). "Space Patrolling Today" is another word,
        // and Quiz Night has none.
        val preview = repo.wordMatches(one.playlistId, "patrol")
        assertThat(preview.map { it.title to it.channelName }).containsExactly("Space Patrol" to "One HD", "Space Patrol" to "Two HD").inOrder()
        assertThat(dao.pending()).isEmpty()

        val rule = repo.addWordRule(one.playlistId, "  patrol ")!!
        assertThat(rule.byWord).isTrue()
        assertThat(rule.title).isEqualTo("patrol")
        assertThat(dao.pending().map { it.episode }).containsExactly("S1 E1", "S1 E2")
        assertThat(repo.applySeriesRules()).isEqualTo(0)
        // The same word again is the same rule; a series of that name is another one.
        assertThat(repo.addWordRule(one.playlistId, "Patrol")!!.id).isEqualTo(rule.id)
        assertThat(repo.addSeriesRule(one, EpgProgramme("One.uk", now + HOUR, now + 2 * HOUR, "patrol"), anyChannel = true, newOnly = false).id).isNotEqualTo(rule.id)
        repo.removeSeriesRule(rule.id)
        assertThat(dao.pending().filter { it.seriesRuleId == rule.id }).isEmpty()
    }

    @Test fun `a word too short to mean anything makes no rule`() = runBlocking<Unit> {
        val (one) = load()
        assertThat(repo.wordMatches(one.playlistId, "a")).isEmpty()
        assertThat(repo.addWordRule(one.playlistId, " - ")).isNull()
        assertThat(repo.observeRules().first()).isEmpty()
    }

    @Test fun `a recording at a set time runs exactly then, named after the channel`() = runBlocking<Unit> {
        val (one) = load()
        val start = now + 4 * HOUR
        val r = repo.scheduleAt(one, start, minutes = 90) as ScheduleResult.Scheduled
        assertThat(r.recording.title).isEqualTo("One HD")
        assertThat(r.recording.recordFrom).isEqualTo(start)
        assertThat(r.recording.recordUntil).isEqualTo(start + 90 * 60_000L)
        assertThat(repo.scheduleAt(one, now - 3 * HOUR, minutes = 60)).isInstanceOf(ScheduleResult.Rejected::class.java)
    }

    @Test fun `engine records the stream to a file, reconnecting until the window ends`() = runBlocking {
        val (one) = load()
        val result = repo.recordNow(one, "Live test", minutes = 1) as ScheduleResult.Scheduled
        val id = result.recording.id
        var offset = 0L
        engine.clock = { System.currentTimeMillis() + offset }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            engine.tick(scope)
            assertThat(engine.active.value).containsExactly(id)
            withTimeout(10_000) { while (liveRequests < 2) delay(10) } // stream ended once → reconnected
            offset = 2 * 60_000 // window over
            withTimeout(10_000) { while (engine.active.value.isNotEmpty()) delay(10) }
        } finally {
            scope.cancel()
        }
        val row = db.recordingDao().get(id)!!
        assertThat(row.state).isEqualTo(RecordingState.COMPLETED.name)
        val file = File(row.filePath!!)
        assertThat(file.length()).isEqualTo(row.bytes)
        assertThat(row.bytes % 188).isEqualTo(0)
        // First connection delivered the whole 12 s clip; the reconnect was cut when the window ended.
        assertThat(row.bytes).isGreaterThan(ts.size.toLong())
        assertThat(row.recordedMs).isAtLeast(11_500) // measured from PTS, not wall time
        assertThat(file.name).endsWith("One HD - Live test.ts")
        repo.delete(id)
        assertThat(file.exists()).isFalse()
    }

    @Test fun `watching a channel being recorded plays from the recording's connection`() = runBlocking<Unit> {
        val (one, two) = load()
        val id = (repo.recordNow(one, "Live test", minutes = 1) as ScheduleResult.Scheduled).recording.id
        var offset = 0L
        engine.clock = { System.currentTimeMillis() + offset }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            engine.tick(scope)
            withTimeout(10_000) { while ((db.recordingDao().get(id)?.bytes ?: 0) == 0L) delay(10) }
            // Another channel is not being recorded: nothing to share.
            assertThat(engine.share(two.playlistId, "no-such-channel", 60_000)).isNull()
            val watch = engine.share(one.playlistId, one.remoteId, 60_000)!!
            assertThat(watch.recordingId).isEqualTo(id)
            // The window starts from what the file already holds, so it is playable at once.
            val ready = withTimeout(10_000) { watch.status.first { it is SharedWatchState.Ready && it.bufferedMs >= 4_000 } }
            assertThat(ready).isInstanceOf(SharedWatchState.Ready::class.java)
            val text = watch.playlist.readText()
            assertThat(text).contains("#EXTINF")
            assertThat(text).doesNotContain("#EXT-X-ENDLIST")
            assertThat(text).doesNotContain("http") // local segments only, never the provider's address

            // The recording ends: the viewer is told to go back to the provider; the window is marked finished.
            offset = 2 * 60_000
            withTimeout(10_000) { watch.status.first { it == SharedWatchState.Ended } }
            withTimeout(10_000) { while (engine.active.value.isNotEmpty()) delay(10) }
            assertThat(watch.playlist.readText()).contains("#EXT-X-ENDLIST")
            engine.unshare(watch)
            assertThat(watch.playlist.parentFile!!.listFiles().orEmpty()).isEmpty()
        } finally {
            scope.cancel()
        }
        assertThat(db.recordingDao().get(id)!!.state).isEqualTo(RecordingState.COMPLETED.name)
    }

    @Test fun `a viewer leaving the channel stops the shared window and the recording carries on`() = runBlocking<Unit> {
        val (one) = load()
        val id = (repo.recordNow(one, "Live test", minutes = 1) as ScheduleResult.Scheduled).recording.id
        var offset = 0L
        engine.clock = { System.currentTimeMillis() + offset }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            engine.tick(scope)
            withTimeout(10_000) { while ((db.recordingDao().get(id)?.bytes ?: 0) == 0L) delay(10) }
            val watch = engine.share(one.playlistId, one.remoteId, 60_000)!!
            withTimeout(10_000) { watch.status.first { it is SharedWatchState.Ready } }
            engine.unshare(watch)
            assertThat(watch.status.value).isEqualTo(SharedWatchState.Ended)
            assertThat(watch.playlist.parentFile!!.listFiles().orEmpty()).isEmpty()
            val before = db.recordingDao().get(id)!!.bytes
            withTimeout(10_000) { while (db.recordingDao().get(id)!!.bytes <= before) delay(10) }
            assertThat(engine.active.value).containsExactly(id)
            offset = 2 * 60_000
            withTimeout(10_000) { while (engine.active.value.isNotEmpty()) delay(10) }
        } finally {
            scope.cancel()
        }
        // Nothing was written into the window after the viewer left.
        assertThat(File(StorageLocations(context).timeshiftDir(), "rec$id").listFiles().orEmpty()).isEmpty()
    }

    @Test fun `HLS channels fail with a clear reason`() = runBlocking {
        val hls = load().first { it.name == "Hls Channel" }
        val id = (repo.recordNow(hls, null, minutes = 1) as ScheduleResult.Scheduled).recording.id
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            engine.tick(scope)
            withTimeout(10_000) { while (engine.active.value.isNotEmpty()) delay(10) }
        } finally {
            scope.cancel()
        }
        val row = db.recordingDao().get(id)!!
        assertThat(row.state).isEqualTo(RecordingState.FAILED.name)
        assertThat(row.error).isEqualTo(RecordingEngine.UNSUPPORTED)
    }

    @Test fun `HLS at an address that does not say so fails with the same reason, asked once`() = runBlocking<Unit> {
        val hls = load().first { it.name == "Hls Without Ending" }
        val id = (repo.recordNow(hls, null, minutes = 1) as ScheduleResult.Scheduled).recording.id
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            engine.tick(scope)
            withTimeout(10_000) { while (engine.active.value.isNotEmpty()) delay(10) }
        } finally {
            scope.cancel()
        }
        val row = db.recordingDao().get(id)!!
        assertThat(row.state).isEqualTo(RecordingState.FAILED.name)
        assertThat(row.error).isEqualTo(RecordingEngine.UNSUPPORTED)
        assertThat(liveRequests).isEqualTo(1)
    }

    @Test fun `rewind says why it cannot work on HLS at an address that does not say so`() = runBlocking<Unit> {
        val hls = load().first { it.name == "Hls Without Ending" }
        val session = TimeshiftSession(OkHttpClient(), StorageLocations(context), Dispatchers.IO)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            session.start(scope, channels.playbackRequest(hls.id), minutes = 5)
            val s = withTimeout(10_000) { session.state.first { it !is TimeshiftState.Off } }
            assertThat(s).isEqualTo(TimeshiftState.Unavailable("Timeshift needs a direct MPEG-TS stream"))
        } finally {
            session.stop()
            scope.cancel()
        }
    }

    @Test fun `a recording from the player's connection opens no request and measures the stream`() = runBlocking {
        val (one) = load()
        val requestsBefore = liveRequests
        val onAir = EpgProgramme("One.uk", now - 10 * 60_000, now + HOUR, "Quiz Night")
        var stopAsked = 0
        val start = repo.beginTap(one, onAir, minutes = 60) { stopAsked++ } as RecordingRepository.TapStart.Started
        val session = start.session
        val row = db.recordingDao().get(session.id)!!
        assertThat(row.mode).isEqualTo("TAP")
        assertThat(row.state).isEqualTo("RECORDING")
        assertThat(row.title).isEqualTo("Quiz Night")
        assertThat(row.stopMillis).isEqualTo(onAir.stopMillis)
        // The DVR engine never picks it up (it would open a connection) and it is not a connection conflict.
        assertThat(db.recordingDao().pending()).isEmpty()
        assertThat(repo.activeIds.first()).contains(session.id)

        // The player's reads, as the tap hands them over.
        var i = 0
        while (i < ts.size) { val n = minOf(32 * 1024, ts.size - i); assertThat(session.sink.accept(ts, i, n)).isTrue(); i += n }
        repo.stop(session.id) // from the Recordings screen: asks the player to stop
        assertThat(stopAsked).isEqualTo(1)
        val result = session.sink.close()
        repo.finishTap(session, result)
        repo.finishTap(session, result) // idempotent

        val done = db.recordingDao().get(session.id)!!
        assertThat(done.state).isEqualTo("COMPLETED")
        assertThat(done.error).isNull()
        assertThat(done.bytes).isEqualTo(ts.size.toLong())
        assertThat(done.recordedMs).isGreaterThan(5_000) // from the stream's PTS
        assertThat(File(done.filePath!!).readBytes()).isEqualTo(ts)
        assertThat(liveRequests).isEqualTo(requestsBefore)
        assertThat(repo.activeIds.first()).doesNotContain(session.id)
    }

    @Test fun `an incomplete tap recording keeps its file and says why, and one left by a stopped app is closed`() = runBlocking {
        val (one, two) = load()
        val a = (repo.beginTap(one, null, minutes = 30) {} as RecordingRepository.TapStart.Started).session
        assertThat(db.recordingDao().get(a.id)!!.title).isEqualTo("One HD") // no guide: the channel name
        assertThat(a.sink.accept(ts, 0, 188 * 100)).isTrue()
        repo.finishTap(a, a.sink.close("The recording could not keep up with the stream"))
        db.recordingDao().get(a.id)!!.let {
            assertThat(it.state).isEqualTo("COMPLETED")
            assertThat(it.error).startsWith("Incomplete:")
            assertThat(it.bytes).isEqualTo(188L * 100)
        }

        // The app stops while recording: the next start finds the row with no player writing it.
        val b = (repo.beginTap(two, null, minutes = 30) {} as RecordingRepository.TapStart.Started).session
        db.recordingDao().progress(b.id, 4_096, 1_000)
        taps.remove(b.id) // a new process: nothing writes it any more
        scheduler.sync(now = System.currentTimeMillis())
        db.recordingDao().get(b.id)!!.let {
            assertThat(it.state).isEqualTo("COMPLETED")
            assertThat(it.error).isEqualTo(RecordingRepository.INTERRUPTED)
        }
    }

    private companion object { const val HOUR = 3_600_000L }
}
