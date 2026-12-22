package com.magstrem.core.data.sports

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.HttpFetcher
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.MatchEvidence
import com.magstrem.core.model.Sport
import com.magstrem.core.model.SportsProviderId
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import java.time.Instant
import java.time.ZoneOffset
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
class SportsRepositoryTest {
    private lateinit var db: MagStremDatabase
    private lateinit var server: MockWebServer
    private lateinit var sports: SportsRepository
    private lateinit var playlists: PlaylistRepository
    private lateinit var channels: ChannelRepository
    private lateinit var epg: EpgRepository
    private lateinit var context: Context
    // 20 min ago, kept 5 min clear of UTC midnight so the NBA game a minute later falls on the same UTC date.
    private val kickoff = (System.currentTimeMillis() - 20 * 60_000).let { k -> if (k % 86_400_000 > 86_400_000 - 5 * 60_000) k - 5 * 60_000 else k }
    private var fdCalls = 0
    /** ESPN requests by path and query; [slowEspn] holds each answer back so callers overlap. */
    private val espnCalls = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var slowEspn = false

    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()
    private fun xmltv(ms: Long) = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath
                if (p.startsWith("/espn/")) {
                    espnCalls.merge(p + "?" + request.url.encodedQuery.orEmpty(), 1, Int::plus)
                    if (slowEspn) Thread.sleep(40)
                }
                return when {
                    p == "/fd/matches" -> { fdCalls++; ok("""{"matches":[${fdMatch()}]}""") }
                    p == "/espn/site/v2/sports/soccer/eng.1/scoreboard" -> ok("""{"events":[${espnArsenal()}]}""")
                    p == "/espn/site/v2/sports/hockey/nhl/scoreboard" -> ok("""{"events":[${espnBruins()}]}""")
                    p.startsWith("/espn/") -> ok("""{"events":[]}""")
                    // The league feeds: one NHL evening; nothing else on.
                    p == "/nhl/schedule/2026-11-16" -> ok(nhlWeek())
                    p.startsWith("/nhl/schedule/") -> ok("""{"gameWeek":[]}""")
                    p.startsWith("/nhl/score/") -> ok("""{"games":[]}""")
                    p == "/mlb/v1/schedule" -> ok("""{"dates":[]}""")
                    p == "/fd/competitions/2021/standings" -> ok("""{"standings":[{"type":"TOTAL","table":[{"position":1,"team":{"id":57,"name":"Arsenal FC"},"playedGames":10,"won":8,"draw":1,"lost":1,"points":25}]}]}""")
                    p.endsWith("/eventsday.php") -> ok("""{"events":[${tsdbArsenal()},${tsdbNba()}]}""")
                    p.endsWith("/searchteams.php") -> ok("""{"teams":[{"idTeam":"133604","strTeam":"Arsenal","strTeamAlternate":"Gunners"}]}""")
                    p.startsWith("/v2/") -> MockResponse.Builder().code(401).build()
                    p == "/list.m3u" -> ok(
                        "#EXTM3U\n" +
                            "#EXTINF:-1 tvg-id=\"SN1.uk\",UK: Sports Network 1 HD\nhttp://s/1.ts\n" +
                            "#EXTINF:-1 tvg-id=\"SN1.uk\",UK: Sports Network 1 FHD\nhttp://s/1b.ts\n" +
                            "#EXTINF:-1,EPL 02: Arsenal vs Chelsea\nhttp://s/2.ts\n" +
                            "#EXTINF:-1 tvg-id=\"News.uk\",UK: News\nhttp://s/3.ts\n",
                    )
                    p == "/guide.xml" -> ok(
                        """<tv><channel id="SN1.uk"><display-name>Sports Network 1</display-name></channel><channel id="News.uk"><display-name>News</display-name></channel>
                        <programme start="${xmltv(kickoff - 30 * 60_000)}" stop="${xmltv(kickoff + 120 * 60_000)}" channel="SN1.uk"><title>Premier League Live</title><desc>Arsenal v Chelsea</desc><category>Sports</category></programme>
                        <programme start="${xmltv(kickoff - 30 * 60_000)}" stop="${xmltv(kickoff + 120 * 60_000)}" channel="News.uk"><title>Evening News</title></programme></tv>""",
                    )
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val secrets = Secrets()
        val settings = SettingsRepository(context)
        val profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        val xtream = XtreamClient(http)
        playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, HttpFetcher(http), PlaylistParser { Xml.newPullParser() }, xtream, Dispatchers.IO)
        channels = ChannelRepository(db.channelDao(), db.playlistDao(), secrets, xtream, profiles, Dispatchers.IO)
        epg = EpgRepository(db.epgDao(), db.playlistDao(), db.channelDao(), secrets, settings, HttpFetcher(http), XmltvParser { Xml.newPullParser() }, xtream, profiles, Dispatchers.IO)
        sports = SportsRepository(
            context, http, secrets, settings, db.sportsDao(), db.epgDao(), playlists, channels, profiles,
            SportsEndpoints(server.url("/fd/"), server.url("/v1/"), server.url("/v2/"), server.url("/espn/"), server.url("/mlb/"), server.url("/nhl/")), Dispatchers.IO,
        )
    }

    @After fun tearDown() { db.close(); server.close() }

    private fun ok(b: String) = MockResponse.Builder().body(b).build()

    private fun fdMatch() = """{"id":500,"utcDate":"${iso(kickoff)}","status":"IN_PLAY","competition":{"id":2021,"name":"Premier League"},
        "homeTeam":{"id":57,"name":"Arsenal FC","shortName":"Arsenal","tla":"ARS"},"awayTeam":{"id":61,"name":"Chelsea FC","shortName":"Chelsea","tla":"CHE"},
        "score":{"fullTime":{"home":1,"away":0}}}"""
    private fun espnArsenal() = """{"id":"55","date":"${iso(kickoff).replace(":00Z", "Z")}","status":{"type":{"name":"STATUS_SECOND_HALF","state":"in","shortDetail":"63'"}},
        "competitions":[{"broadcasts":[{"market":"national","names":["NBC"]}],"competitors":[
          {"homeAway":"home","score":"1","team":{"id":"359","displayName":"Arsenal","abbreviation":"ARS"}},
          {"homeAway":"away","score":"0","team":{"id":"363","displayName":"Chelsea","abbreviation":"CHE"}}]}]}"""
    private fun tsdbArsenal() = """{"idEvent":"999","strSport":"Soccer","idLeague":"4328","strLeague":"English Premier League","strHomeTeam":"Arsenal","strAwayTeam":"Chelsea",
        "idHomeTeam":"133604","idAwayTeam":"133610","intHomeScore":"1","intAwayScore":"0","strTimestamp":"${iso(kickoff).removeSuffix("Z")}","strStatus":"2H"}"""
    private fun tsdbNba() = """{"idEvent":"1000","strSport":"Basketball","idLeague":"4387","strLeague":"NBA","strHomeTeam":"Lakers","strAwayTeam":"Celtics",
        "strTimestamp":"${iso(kickoff + 60_000).removeSuffix("Z")}","strStatus":"NS"}"""

    @Test fun `providers merge, dedupe, cache and match to channels`() = runBlocking<Unit> {
        val date = Instant.ofEpochMilli(kickoff).atZone(ZoneOffset.UTC).toLocalDate()
        sports.setEspnEnabled(false)
        sports.setLeagueFeedsEnabled(false)
        assertThat(sports.isConfigured()).isFalse()
        assertThat(sports.fixtures(date, ZoneOffset.UTC)).isEmpty()

        sports.setKey(SportsProviderId.FOOTBALL_DATA, "fd")
        sports.setKey(SportsProviderId.THESPORTSDB, "free")
        val fixtures = sports.fixtures(date, ZoneOffset.UTC)
        // Arsenal–Chelsea came from both providers: kept once (football-data wins for football).
        assertThat(fixtures.map { it.id.substringBefore(':') to it.sport }).containsExactly(
            "FOOTBALL_DATA" to Sport.SOCCER, "THESPORTSDB" to Sport.BASKETBALL,
        ).inOrder()
        val calls = fdCalls
        sports.fixtures(date, ZoneOffset.UTC)
        assertThat(fdCalls).isEqualTo(calls) // served from the Room cache

        // Channels + guide.
        val pid = playlists.addM3u("P", server.url("/list.m3u").toString(), server.url("/guide.xml").toString(), null)
        playlists.refresh(pid)
        epg.refreshAll()
        val match = fixtures.first()
        val where = sports.whereToWatch(match)
        assertThat(where.map { it.channelName to it.evidence }).containsExactly(
            "UK: Sports Network 1 FHD" to MatchEvidence.STRONG, // primary of the HD/FHD group; guide names both teams (0.95)
            "EPL 02: Arsenal vs Chelsea" to MatchEvidence.STRONG, // event channel name (0.90)
        ).inOrder()
        assertThat(where.first().reason).contains("Premier League Live")
        assertThat(where.none { it.channelName.contains("News") }).isTrue()

        // "Fix channel": the viewer says Arsenal's games are on the news channel. It is saved in Room and, on the
        // next load (a new repository over the same database), replaces the matcher's guesses outright.
        val news = channels.zapList(pid).first { it.name.contains("News") }
        sports.fixChannel(match, match.home.name, news)
        assertThat(db.sportsDao().overrides(com.magstrem.core.database.DEFAULT_PROFILE_ID).single().channelKey).isEqualTo("${news.playlistId}:${news.remoteId}")
        val again = newRepository()
        val fixed = again.whereToWatch(match)
        assertThat(fixed.map { it.channelName to it.evidence }).containsExactly(news.name to MatchEvidence.STRONG)
        assertThat(fixed.single().reason).contains("Your choice")
        // The player overlay follows the fix too, and forgetting it brings the matcher back.
        assertThat(sports.liveFixtureOn(news)?.id).isEqualTo(match.id) // (the first repository holds the provider keys)
        again.clearFix(match, match.home.name)
        assertThat(again.whereToWatch(match).map { it.channelName }).isEqualTo(where.map { it.channelName })
    }

    /** One game in the shape api-web.nhle.com sends (see data/sports test resources for the real sample it is cut from). */
    @Test fun `a game remembers the channel that worked for it last time`() = runBlocking<Unit> {
        sports.setEspnEnabled(true)
        val pid = playlists.addM3u("P", server.url("/list.m3u").toString(), server.url("/guide.xml").toString(), null)
        playlists.refresh(pid)
        epg.refreshAll()
        val date = Instant.ofEpochMilli(kickoff).atZone(ZoneOffset.UTC).toLocalDate()
        val match = sports.fixtures(date, ZoneOffset.UTC).first { it.home.name == "Arsenal" }
        val before = sports.whereToWatch(match).map { it.channelName }
        val list = channels.zapList(pid)
        val event = list.first { it.name.startsWith("EPL 02") }
        val other = list.first { it.name.contains("News") }

        // Chosen but never played: nothing is remembered. A channel that played for no game: neither.
        sports.chosenFor(match, event.id)
        sports.played(other.id)
        assertThat(sports.whereToWatch(match).map { it.channelName }).isEqualTo(before)

        // It played: first from now on, the others after it, also in a new session and under another provider's id.
        sports.played(event.id)
        val again = newRepository()
        val where = again.whereToWatch(match.copy(id = "THESPORTSDB:999"))
        assertThat(where.map { it.channelName }).containsExactlyElementsIn(listOf(event.name) + before.filter { it != event.name }).inOrder()
        assertThat(where.first().reason).isEqualTo("Worked last time")
        assertThat(where.first().evidence).isEqualTo(MatchEvidence.STRONG) // what the channel's name says still counts
        // Another game of the same teams starts fresh.
        assertThat(again.whereToWatch(match.copy(startMillis = match.startMillis + 7 * 86_400_000L)).none { it.reason == "Worked last time" }).isTrue()

        // The one that worked last wins. Its guide shows the news, so it is a likely channel, not a certain one.
        sports.chosenFor(match, other.id)
        sports.played(other.id)
        assertThat(sports.whereToWatch(match).first().channelName).isEqualTo(other.name)
        assertThat(sports.whereToWatch(match).first().evidence).isEqualTo(MatchEvidence.LIKELY)

        // A channel fixed by hand still comes first, and forgetting the fixes forgets this too.
        sports.fixChannel(match, match.home.name, event)
        assertThat(sports.whereToWatch(match).map { it.channelName }).containsExactly(event.name)
        sports.clearFix(match, match.home.name)
        assertThat(sports.whereToWatch(match).map { it.channelName }).isEqualTo(before)

        // Private viewing leaves no trace.
        val settings = SettingsRepository(context)
        settings.setPrivateViewing(true)
        try {
            sports.chosenFor(match, event.id)
            sports.played(event.id)
        } finally { settings.setPrivateViewing(false) }
        assertThat(sports.whereToWatch(match).map { it.channelName }).isEqualTo(before)
    }

    /** The app started again: another repository over the same database. */
    private fun newRepository() = SportsRepository(
        context, OkHttpClient(), Secrets(), SettingsRepository(context), db.sportsDao(), db.epgDao(), playlists, channels,
        ProfileRepository(db.profileDao(), SettingsRepository(context), Dispatchers.IO),
        SportsEndpoints(server.url("/fd/"), server.url("/v1/"), server.url("/v2/"), server.url("/espn/"), server.url("/mlb/"), server.url("/nhl/")), Dispatchers.IO,
    )

    private fun nhlWeek() = """{"gameWeek":[{"date":"2026-11-17","games":[{"id":2026020333,"season":20262027,"gameType":2,"venue":{"default":"TD Garden"},
        "startTimeUTC":"2026-11-18T00:00:00Z","gameState":"FUT","gameScheduleState":"OK",
        "tvBroadcasts":[{"id":651,"market":"A","countryCode":"US","network":"ABTV ","sequenceNumber":202},{"id":31,"market":"H","countryCode":"US","network":"NESN","sequenceNumber":115}],
        "awayTeam":{"id":26,"commonName":{"default":"Kings"},"placeName":{"default":"Los Angeles"},"abbrev":"LAK"},
        "homeTeam":{"id":6,"commonName":{"default":"Bruins"},"placeName":{"default":"Boston"},"abbrev":"BOS"}}]}]}"""
    private fun espnBruins() = """{"id":"77","date":"2026-11-18T00:00Z","status":{"type":{"name":"STATUS_SCHEDULED","state":"pre","shortDetail":"11/17 - 7:00 PM EST"}},
        "competitions":[{"broadcasts":[{"market":"national","names":["ESPN+"]},{"market":"home","names":["NESN"]}],"competitors":[
          {"homeAway":"home","team":{"id":"1","displayName":"Boston Bruins","abbreviation":"BOS"}},
          {"homeAway":"away","team":{"id":"8","displayName":"Los Angeles Kings","abbreviation":"LA"}}]}]}"""

    @Test fun `a league's own feed joins ESPN's copy of a game, adds its networks, and carries the game alone when ESPN is off`() = runBlocking<Unit> {
        val day = java.time.LocalDate.parse("2026-11-17")
        val eastern = java.time.ZoneId.of("America/New_York")
        val both = sports.fixtures(day, eastern).filter { it.sport == Sport.ICE_HOCKEY }
        // One game, not two: ESPN's copy leads (its page has the stats), the league's networks are listed first.
        assertThat(both.map { it.id.substringBefore(':') }).containsExactly("ESPN")
        assertThat(both.single().broadcasts.map { it.name }).containsExactly("NESN", "ABTV", "ESPN+").inOrder()

        sports.setEspnEnabled(false)
        val alone = sports.fixtures(day, eastern).single { it.sport == Sport.ICE_HOCKEY }
        assertThat(alone.id).isEqualTo("NHL_WEB:2026020333")
        assertThat(alone.title).isEqualTo("Boston Bruins vs Los Angeles Kings")
        assertThat(alone.broadcasts.map { it.name to it.region }).containsExactly("NESN" to "us", "ABTV" to "us").inOrder()
        assertThat(sports.isConfigured()).isTrue() // no key needed

        // Switched off, the leagues' hosts are not asked at all.
        sports.setLeagueFeedsEnabled(false)
        assertThat(sports.fixtures(day, eastern)).isEmpty()
        assertThat(sports.isConfigured()).isFalse()
    }

    @Test fun `espn is on by default and its copy of a match wins, keeping broadcasters`() = runBlocking<Unit> {
        sports.setEspnEnabled(true)
        sports.setKey(SportsProviderId.FOOTBALL_DATA, "fd")
        val date = Instant.ofEpochMilli(kickoff).atZone(ZoneOffset.UTC).toLocalDate()
        val list = sports.fixtures(date, ZoneOffset.UTC)
        val match = list.single { it.home.name.startsWith("Arsenal") }
        assertThat(match.id).startsWith("ESPN:")
        assertThat(match.broadcasts.map { it.name }).containsExactly("NBC")
        assertThat(match.clock).isEqualTo("63'")
    }

    @Test fun `screens asking at the same moment share one fetch of each ESPN scoreboard`() = runBlocking<Unit> {
        // Home, the guide's sports header and the Sports hub all ask for today's games and the live scores as they
        // open. Each scoreboard must be fetched once: the app keeps ESPN to 60 requests a minute, and duplicates
        // queued behind that limit left the hub empty for minutes.
        sports.setEspnEnabled(true)
        slowEspn = true
        val date = Instant.ofEpochMilli(kickoff).atZone(ZoneOffset.UTC).toLocalDate()
        val results = kotlinx.coroutines.coroutineScope {
            val fx = List(3) { async(Dispatchers.IO) { sports.fixtures(date, ZoneOffset.UTC) } }
            val live = List(3) { async(Dispatchers.IO) { sports.live() } }
            fx.awaitAll() to live.awaitAll()
        }
        assertThat(results.first.map { l -> l.map { it.id } }.distinct()).hasSize(1)
        assertThat(results.first.first().map { it.home.name }).contains("Arsenal")
        assertThat(results.second.map { l -> l.map { it.id } }.distinct()).hasSize(1)
        assertThat(espnCalls).isNotEmpty()
        assertThat(espnCalls.filterValues { it > 1 }).isEmpty()
    }

    @Test fun `overlay detection, favourites across providers and kick-off reminders`() = runBlocking<Unit> {
        sports.setEspnEnabled(false)
        sports.setKey(SportsProviderId.FOOTBALL_DATA, "fd")
        val pid = playlists.addM3u("P", server.url("/list.m3u").toString(), server.url("/guide.xml").toString(), null)
        playlists.refresh(pid)
        epg.refreshAll()
        val list = channels.zapList(pid)
        val event = list.first { it.name.startsWith("EPL") }
        val news = list.first { it.name.contains("News") }
        assertThat(sports.liveFixtureOn(event)?.title).isEqualTo("Arsenal FC vs Chelsea FC")
        assertThat(sports.liveFixtureOn(news)).isNull()

        val arsenal = sports.searchTeams("arsenal").ifEmpty { sports.live().first().let { listOf(it.home) } }.first()
        assertThat(sports.toggleFavorite(arsenal)).isTrue()
        val favs = sports.observeFavorites().first()
        // A favourite from one provider is recognised on the other provider's fixture by name.
        assertThat(sports.isFavorite(sports.live().first().home, favs)).isTrue()

        val future = sports.live().first().copy(id = "FOOTBALL_DATA:777", startMillis = System.currentTimeMillis() + 3_600_000)
        assertThat(sports.toggleReminder(future)).isTrue()
        assertThat(sports.observeReminderIds().first()).containsExactly("FOOTBALL_DATA:777")
        val r = db.sportsDao().reminder(1, "FOOTBALL_DATA:777")!!
        assertThat(WorkManager.getInstance(context).getWorkInfosForUniqueWork(SportsRepository.workName(r.id)).get().single().state).isEqualTo(WorkInfo.State.ENQUEUED)
        assertThat(sports.toggleReminder(future)).isFalse()
        assertThat(sports.toggleReminder(future.copy(startMillis = 0))).isFalse() // past kick-off: no reminder

        assertThat(sports.standings("FOOTBALL_DATA:2021").single().points).isEqualTo(25)
    }

}
