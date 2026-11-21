package com.magstrem.tv

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okio.Buffer
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.zip.GZIPInputStream

/**
 * Demo playlist, guide and sports feed for screenshot tests. The channels and guide are generated around "now";
 * the sports feed replays ESPN responses recorded on 2026-11-08 (data:sports test resources), so scores, stats
 * and events are real data from that evening.
 */
object DemoContent {
    data class Ch(val id: String, val name: String, val group: String, val shows: List<Triple<String, Int, String>>)

    private const val SPORTS = "Sports"
    val channels = listOf(
        Ch("espn.us", "ESPN", SPORTS, listOf(
            Triple("NBA Countdown", 30, "Pre-game show ahead of tonight's NBA slate."),
            Triple("NBA Basketball: Los Angeles Lakers at Detroit Pistons", 150, "Luka Doncic and the Lakers visit Cade Cunningham's Pistons at Little Caesars Arena."),
            Triple("SportsCenter", 60, "The day's highlights, news and analysis."),
            Triple("NBA Basketball: New Orleans Pelicans at LA Clippers", 150, "Western Conference action from Intuit Dome."),
        )),
        Ch("skysportspl.uk", "Sky Sports Premier League", SPORTS, listOf(
            Triple("Premier League: Manchester United v Aston Villa", 120, "Matchweek 11 from Old Trafford."),
            Triple("Monday Night Football Preview", 60, "Build-up and analysis."),
            Triple("Goals Show", 30, "Every goal from the weekend."),
            Triple("Premier League Review", 60, "Highlights and reaction."),
        )),
        Ch("cbs.us", "CBS", SPORTS, listOf(
            Triple("NFL Today", 60, "Studio coverage and highlights."),
            Triple("60 Minutes", 60, "Investigative reports."),
            Triple("Tracker", 60, "Drama."),
            Triple("Local News", 30, "News, weather and sports."),
        )),
        Ch("tnt.us", "TNT", SPORTS, listOf(
            Triple("NHL Hockey: Tampa Bay Lightning at Winnipeg Jets", 180, "Live from Canada Life Centre."),
            Triple("NHL on TNT Postgame", 30, "Highlights and analysis."),
            Triple("Inside the NBA", 60, "Studio show."),
        )),
        Ch("espn2.us", "ESPN2", SPORTS, listOf(
            Triple("College Basketball: California vs. Houston", 120, "Non-conference matchup."),
            Triple("NBA Basketball: Boston Celtics at Milwaukee Bucks", 150, "Eastern Conference showdown."),
            Triple("SportsCenter", 60, "Highlights and news."),
        )),
        Ch("nbatv.us", "NBA TV", SPORTS, listOf(
            Triple("NBA Basketball: Utah Jazz at Minnesota Timberwolves", 150, "Live from Target Center."),
            Triple("NBA GameTime", 60, "Live look-ins and highlights."),
            Triple("NBA Basketball: Brooklyn Nets at Dallas Mavericks", 150, "Replay."),
        )),
        Ch("dazn1.es", "DAZN 1", SPORTS, listOf(
            Triple("LaLiga: Atletico Madrid v Barcelona", 120, "Replay of tonight's match at the Metropolitano."),
            Triple("LaLiga Show", 60, "Every goal of the matchday."),
            Triple("Boxing Classics", 90, "Archive fights."),
        )),
        Ch("nbc.us", "NBC", "Entertainment", listOf(
            Triple("Football Night in America", 60, "NFL studio show."),
            Triple("Sunday Night Football", 210, "Primetime NFL."),
            Triple("Local News", 30, "News."),
        )),
        Ch("hbo.us", "HBO", "Movies", listOf(
            Triple("Dune: Part Two", 165, "Paul Atreides unites with the Fremen."),
            Triple("The Last of Us", 60, "S2 E4."),
            Triple("Real Time with Bill Maher", 60, "Talk."),
        )),
        Ch("bbcone.uk", "BBC One", "News", listOf(
            Triple("Match of the Day 2", 80, "Sunday's Premier League action."),
            Triple("BBC News at Ten", 40, "National and international news."),
            Triple("Weather", 10, "Forecast."),
            Triple("Panorama", 60, "Current affairs."),
        )),
        Ch("cnn.us", "CNN", "News", listOf(
            Triple("CNN Newsroom", 60, "Breaking news."),
            Triple("Anderson Cooper 360", 60, "News and analysis."),
            Triple("CNN Tonight", 60, "News."),
        )),
        Ch("disney.us", "Disney Channel", "Kids", listOf(
            Triple("Bluey", 30, "Animated series."),
            Triple("Moana 2", 100, "Animated film."),
            Triple("Mickey Mouse Funhouse", 30, "Animated series."),
        )),
    )

    fun m3u(baseUrl: String): String = buildString {
        appendLine("#EXTM3U url-tvg=\"${baseUrl}guide.xml\"")
        channels.forEachIndexed { i, c ->
            // BBC One has a two-day catch-up archive (Kodi's "shift" rule), to exercise catch-up.
            val catchup = if (c.id == "bbcone.uk") " catchup=\"shift\" catchup-days=\"2\"" else ""
            appendLine("#EXTINF:-1 tvg-id=\"${c.id}\" tvg-chno=\"${101 + i}\" group-title=\"${c.group}\"$catchup,${c.name}")
            appendLine("${baseUrl}live/${c.id}.ts")
        }
    }

    /** Programme artwork (synthetic landscapes generated for the tests; no real artwork is bundled). */
    private val art = mapOf(
        "Premier League: Manchester United v Aston Villa" to "backdrop-night.jpg",
        "Dune: Part Two" to "backdrop-dune.jpg",
        "The Last of Us" to "backdrop-night.jpg",
        "Match of the Day 2" to "backdrop-dune.jpg",
    )

    fun xmltv(baseUrl: String, now: Instant = Instant.now()): String {
        val f = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(ZoneOffset.UTC)
        val start0 = now.truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS)
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?><tv>""")
            channels.forEach { c -> appendLine("""<channel id="${c.id}"><display-name>${esc(c.name)}</display-name></channel>""") }
            channels.forEachIndexed { ci, c ->
                var t = start0.minus((ci % 3) * 15L, ChronoUnit.MINUTES)
                val end = now.plus(10, ChronoUnit.HOURS)
                // The catch-up channel also has the afternoon that already aired.
                if (c.id == "bbcone.uk") {
                    var h = t.minus(6, ChronoUnit.HOURS)
                    val earlier = listOf("Homes Under the Hammer" to 60L, "Bargain Hunt" to 60L, "Escape to the Country" to 60L)
                    var k = 0
                    while (h.isBefore(t)) {
                        val (title, minutes) = earlier[k % earlier.size]
                        val stop = minOf(h.plus(minutes, ChronoUnit.MINUTES), t)
                        appendLine("""<programme start="${f.format(h)}" stop="${f.format(stop)}" channel="${c.id}"><title>${esc(title)}</title><desc>Daytime.</desc></programme>""")
                        h = stop; k++
                    }
                }
                var i = 0
                while (t.isBefore(end)) {
                    val (title, minutes, desc) = c.shows[i % c.shows.size]
                    val stop = t.plus(minutes.toLong(), ChronoUnit.MINUTES)
                    append("""<programme start="${f.format(t)}" stop="${f.format(stop)}" channel="${c.id}"><title>${esc(title)}</title><desc>${esc(desc)}</desc>""")
                    if (c.group == SPORTS || title.contains(":")) append("<category>Sports</category>")
                    art[title]?.let { append("<icon src=\"${baseUrl}art/$it\"/>") }
                    appendLine("</programme>")
                    t = stop; i++
                }
            }
            appendLine("</tv>")
        }
    }

    /** A declarative add-on with six open or public-domain films (names only; the artwork is synthetic). */
    private const val addonManifest = """{"id":"org.magstrem.demo","version":"1.0.0","name":"Demo Films","description":"Open movies for screenshots",
        "resources":["catalog","meta"],"types":["movie"],"idPrefixes":["demo"],
        "catalogs":[{"type":"movie","id":"featured","name":"Featured films"}]}"""

    /** A second add-on, added only by the tests that need TV shows: one made-up series, two seasons. */
    private const val sportsManifest = """{"id":"org.magstrem.demosports","version":"1.0.0","name":"Sports Replays","description":"Replays for screenshots",
        "resources":["catalog","meta"],"types":["movie"],"idPrefixes":["sr"],
        "catalogs":[{"type":"movie","id":"replays","name":"Sports Replays"}]}"""

    private const val showsManifest = """{"id":"org.magstrem.demoshows","version":"1.0.0","name":"Demo Shows","description":"A series for screenshots",
        "resources":["catalog","meta"],"types":["series"],"idPrefixes":["show"],
        "catalogs":[{"type":"series","id":"shows","name":"Featured shows"}]}"""

    private fun showJson(base: String, withVideos: Boolean): String {
        val videos = if (!withVideos) "" else ",\"videos\":[" + (1..2).flatMap { s -> (1..3).map { e ->
            """{"id":"show0:$s:$e","title":"Episode $e","season":$s,"episode":$e,"overview":"Night $e of the season.","thumbnail":"${base}art/back-${(s + e) % 6}.jpg"}"""
        } }.joinToString(",") + "]"
        return """{"id":"show0","type":"series","name":"The Lighthouse Keepers","poster":"${base}art/poster-2.jpg","background":"${base}art/back-2.jpg","releaseInfo":"2019","imdbRating":"7.7","genres":["Drama","Mystery"],"description":"Two keepers on a remote rock keep a light that nobody admits to building."$videos}"""
    }

    private data class Film(val title: String, val year: Int, val rating: String, val minutes: Int, val genres: String, val plot: String)
    private val films = listOf(
        Film("Sintel", 2010, "7.4", 14, "\"Animation\",\"Fantasy\"", "A wandering warrior finds an unlikely friend in a young dragon. When the dragon is snatched away, she sets out on a relentless quest to reclaim her friend."),
        Film("Tears of Steel", 2012, "5.5", 12, "\"Sci-Fi\",\"Short\"", "In a future Amsterdam, a group of warriors and scientists gather at the Oude Kerk to stage a crucial event from the past in a desperate attempt to rescue the world."),
        Film("Big Buck Bunny", 2008, "6.4", 10, "\"Animation\",\"Comedy\"", "A day in the life of a giant rabbit who meets three bullying rodents and decides it is time for some comical revenge."),
        Film("Metropolis", 1927, "8.3", 153, "\"Drama\",\"Sci-Fi\"", "In a futuristic city sharply divided between workers and planners, the son of the city's mastermind falls in love with a working-class prophet."),
        Film("Charade", 1963, "7.9", 113, "\"Mystery\",\"Romance\"", "Romance and suspense in Paris, as a woman is pursued by several men who want a fortune her murdered husband had stolen."),
        Film("Nosferatu", 1922, "7.8", 94, "\"Horror\"", "Vampire Count Orlok expresses interest in a new residence and in his estate agent's wife."),
    )

    private fun filmJson(i: Int, base: String): String = films[i].let { f ->
        // Sintel has a trailer file (it plays in the title page's panel); Tears of Steel only a YouTube one.
        val trailers = when (i) {
            0 -> ""","trailerStreams":[{"title":"Sintel - trailer","url":"${base}trailer/sintel.mp4"}]"""
            1 -> ""","trailers":[{"source":"R6MlUcmOul8","type":"Trailer"}]"""
            else -> ""
        }
        """{"id":"demo$i","type":"movie","name":"${f.title}","poster":"${base}art/poster-$i.jpg","background":"${base}art/back-$i.jpg","releaseInfo":"${f.year}","imdbRating":"${f.rating}","runtime":"${f.minutes} min","genres":[${f.genres}],"description":"${f.plot}"$trailers}"""
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Recorded ESPN payloads (gzipped JSON) from data:sports test resources. */
    private val espnDir = File("../data/sports/src/test/resources/espn/live-2026-11-08")

    private val recordedDay = java.time.LocalDate.of(2026, 11, 8)
    private val eastern = java.time.ZoneId.of("America/New_York")
    private val isoTime = Regex("""(20\d\d-\d\d-\d\d)T(\d\d:\d\d(?::\d\d)?(?:\.\d+)?Z)""")

    /**
     * Recorded payload with every timestamp moved by whole days so the recorded evening falls on the device's "today".
     * The hub lists games by the device's own date ([java.time.ZoneId.systemDefault]); shifting by the Eastern date
     * instead dropped the 23:00Z game from the hub whenever the two dates differed (00:00–05:00 UTC).
     */
    private fun gz(name: String): String? = File(espnDir, "$name.json.gz").takeIf { it.exists() }?.let { f ->
        val text = GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() }
        val shift = java.time.temporal.ChronoUnit.DAYS.between(recordedDay, java.time.LocalDate.now(java.time.ZoneId.systemDefault()))
        if (shift == 0L) text else isoTime.replace(text) { m -> java.time.LocalDate.parse(m.groupValues[1]).plusDays(shift).toString() + "T" + m.groupValues[2] }
    }

    /**
     * When set, the main playlist's live streams answer with an endless-looking MPEG-TS stream (the clip repeated,
     * chunked with no length, sent at about broadcast pace), for tests that need a channel actually playing.
     */
    @Volatile var serveLive = false
    private val liveStream: ByteArray by lazy {
        val clip = DemoContent::class.java.getResource("/ts/gop1s.ts")!!.readBytes()
        ByteArray(clip.size * 30).also { b -> repeat(30) { i -> clip.copyInto(b, i * clip.size) } }
    }

    /** Every path the demo server was asked for, in order (for tests that check which stream was opened). */
    val requested = java.util.concurrent.ConcurrentLinkedQueue<String>()

    fun dispatcher(baseUrl: () -> String) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.url.encodedPath
            requested += path
            fun ok(body: String, type: String = "application/json") = MockResponse.Builder().body(Buffer().writeUtf8(body)).addHeader("Content-Type", type).build()
            return when {
                path == "/playlist.m3u" -> ok(m3u(baseUrl()), "audio/x-mpegurl")
                // A backup provider with the same channels, whose streams answer (the main playlist's all answer 404).
                path == "/backup/playlist.m3u" -> ok(m3u(baseUrl() + "backup/"), "audio/x-mpegurl")
                serveLive && path.startsWith("/live/") -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp2t")
                    .chunkedBody(Buffer().write(liveStream), 16 * 1024).throttleBody(24 * 1024L, 100, java.util.concurrent.TimeUnit.MILLISECONDS).build()
                path.startsWith("/backup/live/") -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp2t")
                    .body(Buffer().write(ByteArray(188))).bodyDelay(60, java.util.concurrent.TimeUnit.SECONDS).build()
                path == "/guide.xml" -> ok(xmltv(baseUrl()), "application/xml")
                path == "/addon/manifest.json" -> ok(addonManifest)
                // A sports replays add-on and YouTube's search answer, for the Highlights test (made up for the demo).
                path == "/sports/manifest.json" -> ok(sportsManifest)
                path == "/sports/catalog/movie/replays.json" -> ok("""{"metas":[{"id":"sr1","type":"movie","name":"Lakers v Pistons: full game replay","poster":"${baseUrl()}art/sintel.jpg"},{"id":"sr2","type":"movie","name":"Arsenal v Chelsea: extended highlights"}]}""")
                path == "/youtube/v3/search" -> {
                    val q = request.url.queryParameter("q").orEmpty().removeSuffix(" highlights")
                    val vid = "dm" + (q.hashCode().toUInt() % 100000u).toString().padStart(9, '0')
                    ok("""{"items":[{"id":{"kind":"youtube#video","videoId":"$vid"},"snippet":{"publishedAt":"${java.time.Instant.now()}","channelTitle":"Demo Sports","title":"$q | Highlights"}}]}""")
                }
                path == "/shows/manifest.json" -> ok(showsManifest)
                path == "/shows/catalog/series/shows.json" -> ok("{\"metas\":[" + showJson(baseUrl(), false) + "]}")
                path == "/shows/meta/series/show0.json" -> ok("{\"meta\":" + showJson(baseUrl(), true) + "}")
                path == "/addon/catalog/movie/featured.json" -> ok("{\"metas\":[" + films.indices.joinToString(",") { filmJson(it, baseUrl()) } + "]}")
                path.startsWith("/addon/meta/movie/") -> films.indices.firstOrNull { path.endsWith("/demo$it.json") }?.let { ok("{\"meta\":" + filmJson(it, baseUrl()) + "}") }
                    ?: MockResponse.Builder().code(404).build()
                // The trailer file answers slowly (it stays loading), so the expanded panel can be looked at.
                path == "/trailer/sintel.mp4" -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp4")
                    .body(Buffer().write(ByteArray(4096))).bodyDelay(60, java.util.concurrent.TimeUnit.SECONDS).build()
                path.startsWith("/art/") -> javaClass.getResourceAsStream("/demo/" + path.removePrefix("/art/"))?.use { input ->
                    MockResponse.Builder().body(Buffer().readFrom(input)).addHeader("Content-Type", "image/jpeg").build()
                } ?: MockResponse.Builder().code(404).build()
                path.startsWith("/espn/site/v2/sports/") && path.endsWith("/scoreboard") -> {
                    val league = path.removePrefix("/espn/site/v2/sports/").removeSuffix("/scoreboard").replace('/', '_')
                    // Only "today" (no dates parameter, or today in Eastern or device time) has data.
                    val date = request.url.queryParameter("dates")
                    val today = setOf(eastern, java.time.ZoneId.systemDefault()).map { java.time.LocalDate.now(it).format(DateTimeFormatter.BASIC_ISO_DATE) }
                    ok(gz("sb_$league")?.takeIf { date == null || date in today } ?: """{"events":[]}""")
                }
                // Test-only headlines for the ticker render (made up for the demo; the app shows ESPN's own).
                path.startsWith("/espn/site/v2/sports/") && path.endsWith("/news") -> {
                    val league = path.removePrefix("/espn/site/v2/sports/").removeSuffix("/news").substringAfter('/').uppercase()
                    ok("""{"articles":[{"headline":"Demo headline one for $league"},{"headline":"Demo headline two for $league"}]}""")
                }
                path.startsWith("/espn/site/v2/sports/") && path.endsWith("/summary") -> {
                    val league = path.removePrefix("/espn/site/v2/sports/").removeSuffix("/summary").replace('/', '_')
                    gz("sum_$league")?.takeIf { it.contains("\"${request.url.queryParameter("event")}\"") }?.let { ok(it) }
                        ?: MockResponse.Builder().code(404).build()
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }
    }
}
