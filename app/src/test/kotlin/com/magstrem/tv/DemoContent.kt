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

    /**
     * Promotional screenshots (ScreenshotTest's opt-in promo run): made-up channel names instead of real networks, so
     * the pictures do not look like a channel list. The games keep their teams (the sports feed names them anyway).
     */
    @Volatile var promo = false

    val channels: List<Ch> get() = if (promo) promoChannels else realChannels

    /** Channels with a two-day catch-up archive (Kodi's "shift" rule), to exercise catch-up. */
    private val CATCHUP = setOf("bbcone.uk", "metronews.demo")

    private val promoChannels = listOf(
        Ch("arena1.demo", "Arena Sports 1", SPORTS, listOf(
            Triple("Basketball Tonight", 30, "Build-up to tonight's games."),
            Triple("NBA Basketball: Los Angeles Lakers at Detroit Pistons", 150, "The Lakers visit the Pistons at Little Caesars Arena."),
            Triple("The Sports Desk", 60, "The day's results, news and analysis."),
            Triple("NBA Basketball: New Orleans Pelicans at LA Clippers", 150, "Western Conference action."),
        )),
        Ch("pitchside.demo", "Pitchside", SPORTS, listOf(
            Triple("Premier League: Manchester United v Aston Villa", 120, "Matchweek 11 from Old Trafford."),
            Triple("Monday Football Preview", 60, "Build-up and analysis."),
            Triple("Goals Round-up", 30, "Every goal from the weekend."),
            Triple("Football Review", 60, "Highlights and reaction."),
        )),
        Ch("gridiron.demo", "Gridiron Channel", SPORTS, listOf(
            Triple("Football Today", 60, "Studio coverage and highlights."),
            Triple("Primetime Football", 210, "The night's big game."),
            Triple("Postgame Live", 30, "Reaction and interviews."),
        )),
        Ch("rinkside.demo", "Rinkside", SPORTS, listOf(
            Triple("NHL Hockey: Tampa Bay Lightning at Winnipeg Jets", 180, "Live from Canada Life Centre."),
            Triple("Hockey Postgame", 30, "Highlights and analysis."),
            Triple("Around the League", 60, "Studio show."),
        )),
        Ch("arena2.demo", "Arena Sports 2", SPORTS, listOf(
            Triple("College Basketball: California vs. Houston", 120, "Non-conference matchup."),
            Triple("NBA Basketball: Boston Celtics at Milwaukee Bucks", 150, "Eastern Conference showdown."),
            Triple("The Sports Desk", 60, "Highlights and news."),
        )),
        Ch("courtside.demo", "Courtside", SPORTS, listOf(
            Triple("NBA Basketball: Utah Jazz at Minnesota Timberwolves", 150, "Live from Target Center."),
            Triple("Courtside Live", 60, "Live look-ins and highlights."),
            Triple("NBA Basketball: Brooklyn Nets at Dallas Mavericks", 150, "Replay."),
        )),
        Ch("pitchside2.demo", "Pitchside 2", SPORTS, listOf(
            Triple("LaLiga: Atletico Madrid v Barcelona", 120, "Replay of tonight's match at the Metropolitano."),
            Triple("European Football Show", 60, "Every goal of the matchday."),
            Triple("Boxing Classics", 90, "Archive fights."),
        )),
        Ch("northlight.demo", "Northlight", "Entertainment", listOf(
            Triple("Quiz Night", 60, "Four teams, one trophy."),
            Triple("Kitchen Heroes", 60, "Home cooks take on the pros."),
            Triple("The Late Show", 60, "Talk and music."),
        )),
        Ch("classiccinema.demo", "Classic Cinema", "Movies", listOf(
            Triple("Metropolis (1927)", 150, "A futuristic city sharply divided between workers and planners."),
            Triple("Nosferatu (1922)", 95, "The silent horror classic."),
            Triple("The General (1926)", 80, "A train chase through the Civil War."),
        )),
        Ch("metronews.demo", "Metro News 24", "News", listOf(
            Triple("Evening News", 40, "National and international news."),
            Triple("Weather", 10, "Forecast."),
            Triple("Business Hour", 60, "Markets and money."),
            Triple("World Report", 60, "Current affairs."),
        )),
        Ch("worldreport.demo", "World Report", "News", listOf(
            Triple("Newsroom", 60, "Breaking news."),
            Triple("The Briefing", 60, "News and analysis."),
            Triple("Night Desk", 60, "News."),
        )),
        Ch("openkids.demo", "Open Movie Kids", "Kids", listOf(
            Triple("Big Buck Bunny", 10, "Open movie (Blender Foundation)."),
            Triple("Sintel", 15, "Open movie (Blender Foundation)."),
            Triple("Elephants Dream", 11, "Open movie (Blender Foundation)."),
            Triple("Spring", 8, "Open movie (Blender Foundation)."),
        )),
    )

    private val realChannels = listOf(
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
            val catchup = if (c.id in CATCHUP) " catchup=\"shift\" catchup-days=\"2\"" else ""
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
        "Metropolis (1927)" to "backdrop-night.jpg",
        "Quiz Night" to "backdrop-dune.jpg",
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
                if (c.id in CATCHUP) {
                    var h = t.minus(6, ChronoUnit.HOURS)
                    val earlier = if (promo) listOf("Daytime Live" to 60L, "Market Watch" to 60L, "Country Walks" to 60L)
                        else listOf("Homes Under the Hammer" to 60L, "Bargain Hunt" to 60L, "Escape to the Country" to 60L)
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

    /** A film add-on whose one film has a stream (it keeps loading), for MultiView's film windows. */
    private const val nightManifest = """{"id":"org.magstrem.demonight","version":"1.0.0","name":"Demo Night","description":"A playable film for screenshots",
        "resources":["catalog","meta","stream"],"types":["movie"],"idPrefixes":["mv"],
        "catalogs":[{"type":"movie","id":"night","name":"Night films","extra":[{"name":"search"}],"extraSupported":["search"]}]}"""

    private fun nightJson(base: String) =
        """{"id":"mv1","type":"movie","name":"Night Train","releaseInfo":"2021","runtime":"95 min","poster":"${base}art/poster-3.jpg","background":"${base}art/back-3.jpg","description":"A sleeper train, a missing ticket and one long night across the Alps."}"""

    /**
     * A link-finding add-on (made up for the demo): its catalogue answers searches with IMDb ids (two films share the
     * name, years apart), and it lists three links for the newer one: 4K, 1080p and a torrent.
     */
    private const val linksManifest = """{"id":"org.magstrem.demolinks","version":"1.0.0","name":"Demo Links","description":"Links by IMDb id",
        "resources":["catalog","stream"],"types":["movie"],"idPrefixes":["tt"],
        "catalogs":[{"type":"movie","id":"links","name":"Link finder","extra":[{"name":"search","isRequired":true}],"extraSupported":["search"]}]}"""

    /** A link add-on (made up) with one 4K Dolby Vision stream for Sintel, for the title page's quality badges. */
    private const val openLinksManifest = """{"id":"org.magstrem.openlinks","version":"1.0.0","name":"Open Links","description":"Links for screenshots",
        "resources":["stream"],"types":["movie"],"idPrefixes":["tt"],"catalogs":[]}"""

    /** A scraper-style add-on (made up): streams by IMDb id only, no catalogue to search. */
    private const val scraperManifest = """{"id":"org.magstrem.demoscraper","version":"1.0.0","name":"Demo Scraper","description":"Torrent links by IMDb id",
        "resources":["stream"],"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[]}"""

    /** A link add-on that is broken today (made up): answers every stream request with HTTP 500. */
    private const val brokenManifest = """{"id":"org.magstrem.demobroken","version":"1.0.0","name":"Demo Broken","description":"Always fails",
        "resources":["stream"],"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[]}"""

    private fun linksStreams(base: String) = """{"streams":[
        {"name":"Demo Links","title":"Night Train 2160p HDR","url":"${base}film/links-4k.mp4"},
        {"name":"Demo Links","title":"Night Train 1080p WEB-DL","url":"${base}film/links-1080.mp4"},
        {"name":"Demo Torrents","title":"Night Train 1080p","infoHash":"0123456789abcdef0123456789abcdef01234567"}]}"""

    /**
     * A demo IPTV panel (Xtream API) whose account allows one stream at once, with one film on demand. Its name
     * carries a language tag, as providers' names often do; it has no IMDb id.
     */
    private fun xtream(action: String?, url: okhttp3.HttpUrl): String? = when (action) {
        null -> """{"user_info":{"username":"demo","auth":1,"status":"Active","max_connections":"1","active_cons":"0","allowed_output_formats":["ts"]},"server_info":{"timezone":"UTC"}}"""
        "get_vod_categories" -> """[{"category_id":"1","category_name":"Films","parent_id":0}]"""
        "get_vod_streams" -> """[{"stream_id":501,"name":"EN - Night Train","container_extension":"mkv","added":"1700000000","year":"2021"}]"""
        "get_vod_info" -> if (url.queryParameter("vod_id") == "501") """{"info":{"name":"EN - Night Train","releasedate":"2021-03-01","duration_secs":5700,"plot":"A sleeper train, a missing ticket and one long night across the Alps."},"movie_data":{"stream_id":501,"name":"EN - Night Train","container_extension":"mkv"}}""" else null
        "get_series_categories", "get_series", "get_live_categories", "get_live_streams" -> "[]"
        else -> null
    }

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

    /** TMDB ids of the demo films (9000 + their index). */
    private fun tmdbId(i: Int) = 9000L + i

    /**
     * A small stand-in for TMDB, for profile tests: the demo films' details (Sintel credits a made-up actor, a studio
     * and its genres), that actor's page, the studio, and discover lists. Only what the profile screens read.
     */
    private fun tmdb(path: String, url: okhttp3.HttpUrl): String? {
        fun film(i: Int) = films[i].let { f -> """{"id":${tmdbId(i)},"title":"${f.title}","release_date":"${f.year}-03-01","poster_path":"/poster-$i.jpg","backdrop_path":"/back-$i.jpg","popularity":${50 - i},"vote_average":${f.rating},"vote_count":${(6 - i) * 1000}}""" }
        return when {
            path == "configuration" -> "{}"
            // The IPTV provider's "EN - Night Train" (2021): TMDB knows it and its IMDb id.
            path == "search/movie" && url.queryParameter("query").equals("Night Train", ignoreCase = true) ->
                """{"results":[{"id":9100,"title":"Night Train","release_date":"2021-04-01","poster_path":"/poster-3.jpg","popularity":20,"vote_average":7.1,"vote_count":400}]}"""
            path == "movie/9100" -> """{"id":9100,"title":"Night Train","release_date":"2021-04-01","overview":"A sleeper train across the Alps.","runtime":95,
                "genres":[{"id":53,"name":"Thriller"}],"vote_average":7.1,"vote_count":400,"external_ids":{"imdb_id":"tt7000001"},"credits":{"cast":[],"crew":[]}}"""
            path == "search/movie" -> {
                val q = url.queryParameter("query").orEmpty()
                val i = films.indexOfFirst { it.title.equals(q, ignoreCase = true) }
                """{"results":[${if (i >= 0) film(i) else ""}]}"""
            }
            path.startsWith("movie/") -> {
                val i = (path.removePrefix("movie/").toLongOrNull() ?: return null).minus(9000).toInt().takeIf { it in films.indices } ?: return null
                val f = films[i]
                val genres = if (i == 0) """[{"id":16,"name":"Animation"},{"id":14,"name":"Fantasy"}]""" else """[{"id":18,"name":"Drama"}]"""
                // Sintel has a title logo and streams on a made-up service, for the title page's hero.
                val extras = if (i != 0) "" else (if (sintelImdb) """
                    "external_ids":{"imdb_id":"tt9000000"},""" else "") + """
                    "images":{"logos":[{"file_path":"/sintel-logo.png","iso_639_1":"en","vote_average":5.3}]},
                    "watch/providers":{"results":{"US":{"flatrate":[{"provider_name":"Lumen Plus","logo_path":"/lumen-plus.png","display_priority":1}]}}},"""
                """{"id":${tmdbId(i)},"title":"${f.title}","release_date":"${f.year}-03-01","overview":"${f.plot}","runtime":${f.minutes},"genres":$genres,
                    "poster_path":"/poster-$i.jpg","backdrop_path":"/back-$i.jpg","vote_average":${f.rating},"vote_count":900,
                    "production_companies":[{"id":41077,"name":"Lumen Open Pictures","logo_path":null}],$extras
                    "credits":{"cast":[{"id":6193,"name":"Mara Quill","character":"Sintel","profile_path":"/poster-4.jpg"}],"crew":[]}}"""
            }
            path == "person/6193" -> """{"id":6193,"name":"Mara Quill","known_for_department":"Acting","birthday":"1984-05-02","place_of_birth":"Utrecht, Netherlands",
                "biography":"Mara Quill is a made-up actor for MagStrem's tests. She began on stage in Utrecht before voicing animated shorts, and has since worked in front of and behind the camera on independent features. Her work in open films made her a familiar face for viewers of free cinema. She also directs, and in recent years has produced short films by new directors. ${"Her stage work continues every season. ".repeat(6)}",
                "profile_path":"/poster-4.jpg","images":{"profiles":[{"file_path":"/poster-4.jpg"},{"file_path":"/back-4.jpg"}]},"external_ids":{"imdb_id":"nm0000001"},
                "combined_credits":{"cast":[
                  {"id":9000,"media_type":"movie","title":"Sintel","release_date":"2010-03-01","poster_path":"/poster-0.jpg","backdrop_path":"/back-0.jpg","vote_average":7.4,"vote_count":6000,"popularity":40,"character":"Sintel"},
                  {"id":9001,"media_type":"movie","title":"Tears of Steel","release_date":"2012-03-01","poster_path":"/poster-1.jpg","backdrop_path":"/back-1.jpg","vote_average":5.5,"vote_count":5000,"popularity":30,"character":"Celia"},
                  {"id":7001,"media_type":"movie","title":"Elephants Dream","release_date":"2006-03-24","poster_path":"/poster-5.jpg","vote_average":6.1,"vote_count":800,"popularity":12,"character":"Emo"},
                  {"id":7002,"media_type":"tv","name":"Harbour Lights","first_air_date":"2019-09-01","poster_path":"/poster-3.jpg","vote_average":7.0,"vote_count":300,"popularity":8,"character":"Inspector Vos","genre_ids":[18]},
                  {"id":7003,"media_type":"tv","name":"Late Talk Tonight","first_air_date":"2015-01-01","genre_ids":[10767],"vote_count":4000,"popularity":90,"character":"Herself"}],
                "crew":[{"id":7004,"media_type":"movie","title":"Cosmos Laundromat","release_date":"2015-08-10","poster_path":"/poster-2.jpg","vote_average":6.8,"vote_count":400,"popularity":10,"department":"Directing","job":"Director"}]}}"""
            path == "company/41077" -> """{"id":41077,"name":"Lumen Open Pictures","description":"A made-up studio for MagStrem's tests that makes open films.","headquarters":"Amsterdam, Netherlands","origin_country":"NL","logo_path":null,"parent_company":null}"""
            path == "discover/movie" -> when {
                url.queryParameter("with_companies") == "41077" -> """{"results":[${film(0)},${film(1)},${film(2)}]}"""
                url.queryParameter("with_genres") == "16" -> """{"results":[${film(0)},${film(2)},{"id":7005,"title":"Spring","release_date":"2019-04-04","poster_path":"/poster-5.jpg","popularity":5}]}"""
                else -> """{"results":[]}"""
            }
            path == "discover/tv" -> """{"results":[]}"""
            else -> null
        }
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

    /**
     * When set, the main playlist's live streams answer at once but hold back the picture (a channel still opening),
     * so a window keeps a player on its way to playing on a host without video decoders.
     */
    @Volatile var stallLive = false

    /** When set, live streams are a minute of sound without a picture: they really play on a host that draws no video. */
    @Volatile var radioLive = false
    private val radio: ByteArray by lazy { DemoContent::class.java.getResource("/ts/radio60s.ts")!!.readBytes() }

    /** When set, TMDB gives Sintel an IMDb id, so link add-ons are asked for it (the title page hero test). */
    @Volatile var sintelImdb = false

    /** When set, the first answer to TMDB's page for Sintel waits for this to open; later ones come at once. */
    @Volatile var holdFirstDetails: java.util.concurrent.CountDownLatch? = null

    /** When set, the add-on's links answer with a real film: 4K HEVC in 10 bits, Dolby Digital+ 5.1, five chapters (made with ffmpeg). */
    @Volatile var playFilm = false
    private val film: ByteArray by lazy { DemoContent::class.java.getResource("/film/night-train.mkv")!!.readBytes() }
    private val liveStream: ByteArray by lazy {
        val clip = DemoContent::class.java.getResource("/ts/gop1s.ts")!!.readBytes()
        ByteArray(clip.size * 30).also { b -> repeat(30) { i -> clip.copyInto(b, i * clip.size) } }
    }

    /** Every path the demo server was asked for, in order (for tests that check which stream was opened). */
    val requested = java.util.concurrent.ConcurrentLinkedQueue<String>()

    /** TMDB paths asked with the viewer's key attached (api_key), to show the key is really used. */
    val tmdbKeyed = java.util.concurrent.ConcurrentLinkedQueue<String>()

    fun dispatcher(baseUrl: () -> String) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.url.encodedPath
            requested += path
            if (path == "/tmdb/3/movie/${tmdbId(0)}") {
                val hold = synchronized(this) { holdFirstDetails.also { holdFirstDetails = null } }
                hold?.await(30, java.util.concurrent.TimeUnit.SECONDS)
            }
            if (path.startsWith("/tmdb/3/") && request.url.queryParameter("api_key") != null) tmdbKeyed += path.removePrefix("/tmdb/3/")
            fun ok(body: String, type: String = "application/json") = MockResponse.Builder().body(Buffer().writeUtf8(body)).addHeader("Content-Type", type).build()
            return when {
                path == "/playlist.m3u" -> ok(m3u(baseUrl()), "audio/x-mpegurl")
                // A backup provider with the same channels, whose streams answer (the main playlist's all answer 404).
                path == "/backup/playlist.m3u" -> ok(m3u(baseUrl() + "backup/"), "audio/x-mpegurl")
                stallLive && path.startsWith("/live/") -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp2t")
                    .body(Buffer().write(ByteArray(188))).bodyDelay(60, java.util.concurrent.TimeUnit.SECONDS).build()
                radioLive && path.startsWith("/live/") -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp2t")
                    .chunkedBody(Buffer().write(radio), 16 * 1024).throttleBody(24 * 1024L, 100, java.util.concurrent.TimeUnit.MILLISECONDS).build()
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
                path == "/night/manifest.json" -> ok(nightManifest)
                path.startsWith("/night/catalog/movie/night") -> ok("{\"metas\":[" + nightJson(baseUrl()) + "]}")
                path == "/night/meta/movie/mv1.json" -> ok("{\"meta\":" + nightJson(baseUrl()) + "}")
                path == "/night/stream/movie/mv1.json" -> ok("""{"streams":[{"name":"Demo","title":"Night Train 1080p","url":"${baseUrl()}film/night.mp4"}]}""")
                // The film answers slowly (it stays loading), so its window keeps the place it was opened at.
                path == "/film/night.mp4" -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp4")
                    .body(Buffer().write(ByteArray(4096))).bodyDelay(60, java.util.concurrent.TimeUnit.SECONDS).build()
                path == "/player_api.php" -> xtream(request.url.queryParameter("action"), request.url)?.let { ok(it) } ?: MockResponse.Builder().code(404).build()
                path == "/links/manifest.json" -> ok(linksManifest)
                path == "/openlinks/manifest.json" -> ok(openLinksManifest)
                path == "/openlinks/stream/movie/tt9000000.json" -> ok("""{"streams":[{"name":"Open Links\n4K","title":"Sintel 2160p DV Atmos DDP5.1 WEB-DL\n💾 1.2 GB","url":"${baseUrl()}film/night.mp4"}]}""")
                path.startsWith("/openlinks/stream/") -> ok("""{"streams":[]}""")
                path == "/scraper/manifest.json" -> ok(scraperManifest)
                // Debrid-style links by IMDb id: what a scraper set up with a debrid service sends.
                path == "/scraper/stream/movie/tt7000001.json" -> ok("""{"streams":[
                    {"name":"Demo Scraper\n[RD+] 2160p","title":"Night.Train.2021.2160p.WEB-DL.mkv","url":"${baseUrl()}film/links-4k.mp4"},
                    {"name":"Demo Scraper\n[RD+] 1080p","title":"Night.Train.2021.1080p.BluRay.mkv","url":"${baseUrl()}film/links-1080.mp4"}]}""")
                path == "/broken/manifest.json" -> ok(brokenManifest)
                path.startsWith("/broken/stream/") -> MockResponse.Builder().code(500).body("oops").build()
                path.startsWith("/links/catalog/movie/links") ->
                    ok("""{"metas":[{"id":"tt7000002","type":"movie","name":"Night Train","releaseInfo":"1959"},{"id":"tt7000001","type":"movie","name":"Night Train","releaseInfo":"2021"}]}""")
                path == "/links/stream/movie/tt7000001.json" -> ok(linksStreams(baseUrl()))
                playFilm && path.startsWith("/film/links-") -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/x-matroska").body(Buffer().write(film)).build()
                // The links and the provider's copy answer slowly (they stay loading), so the window can be looked at.
                path == "/film/links-1080.mp4" || path == "/film/links-4k.mp4" || path == "/movie/demo/demo/501.mkv" ->
                    MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp4")
                        .body(Buffer().write(ByteArray(4096))).bodyDelay(60, java.util.concurrent.TimeUnit.SECONDS).build()
                path == "/shows/manifest.json" -> ok(showsManifest)
                path == "/shows/catalog/series/shows.json" -> ok("{\"metas\":[" + showJson(baseUrl(), false) + "]}")
                path == "/shows/meta/series/show0.json" -> ok("{\"meta\":" + showJson(baseUrl(), true) + "}")
                path == "/addon/catalog/movie/featured.json" -> ok("{\"metas\":[" + films.indices.joinToString(",") { filmJson(it, baseUrl()) } + "]}")
                path.startsWith("/addon/meta/movie/") -> films.indices.firstOrNull { path.endsWith("/demo$it.json") }?.let { ok("{\"meta\":" + filmJson(it, baseUrl()) + "}") }
                    ?: MockResponse.Builder().code(404).build()
                // The trailer file answers slowly (it stays loading), so the expanded panel can be looked at.
                path == "/trailer/sintel.mp4" -> MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp4")
                    .body(Buffer().write(ByteArray(4096))).bodyDelay(60, java.util.concurrent.TimeUnit.SECONDS).build()
                path.startsWith("/tmdb/3/") -> tmdb(path.removePrefix("/tmdb/3/"), request.url)?.let { ok(it) } ?: MockResponse.Builder().code(404).build()
                // TMDB image URLs ("/tmdbimg/w342/poster-1.jpg") served from the demo artwork.
                path.startsWith("/tmdbimg/") -> javaClass.getResourceAsStream("/demo/" + path.substringAfterLast('/'))?.use { input ->
                    MockResponse.Builder().body(Buffer().readFrom(input)).addHeader("Content-Type", "image/jpeg").build()
                } ?: MockResponse.Builder().code(404).build()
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
