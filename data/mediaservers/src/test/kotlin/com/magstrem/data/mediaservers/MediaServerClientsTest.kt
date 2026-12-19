package com.magstrem.data.mediaservers

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaType
import com.magstrem.data.xtream.XtreamClient
import com.magstrem.data.xtream.XtreamCredentials
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue

class MediaServerClientsTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private val requests = LinkedBlockingQueue<RecordedRequest>()
    private var pinPolls = 0

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val p = request.url.encodedPath
                val q = request.url
                return when {
                    // ---- Jellyfin / Emby ----
                    p == "/System/Info/Public" -> ok("""{"ServerName":"NAS","Version":"10.10.0","ProductName":"Jellyfin Server"}""")
                    p == "/Users/AuthenticateByName" ->
                        if (request.body?.utf8()?.contains("\"Pw\":\"right\"") == true) ok("""{"AccessToken":"tok123","User":{"Id":"u1"}}""") else code(401)
                    p == "/Users/u1/Views" -> ok("""{"Items":[{"Id":"lib-m","Name":"Movies","CollectionType":"movies"},{"Id":"lib-tv","Name":"Shows","CollectionType":"tvshows"},{"Id":"lib-music","Name":"Music","CollectionType":"music"}]}""")
                    p == "/Users/u1/Items" && q.queryParameter("ParentId") == "lib-m" ->
                        if (q.queryParameter("StartIndex") == "0") ok(JF_MOVIES) else ok("""{"Items":[],"TotalRecordCount":2}""")
                    p == "/Shows/ser1/Seasons" -> ok("""{"Items":[{"Id":"sea1","Type":"Season","Name":"Season 1","IndexNumber":1,"SeriesId":"ser1","SeriesName":"Show"}]}""")
                    p == "/Shows/ser1/Episodes" && q.queryParameter("seasonId") == "sea1" ->
                        ok("""{"Items":[{"Id":"ep1","Type":"Episode","Name":"Pilot","IndexNumber":1,"ParentIndexNumber":1,"SeriesId":"ser1","SeasonId":"sea1","SeriesName":"Show","RunTimeTicks":27000000000}]}""")
                    p == "/Users/u1/Items/m1" -> ok(JF_MATRIX_SOURCES)
                    p == "/Shows/Upcoming" && q.queryParameter("UserId") == "u1" ->
                        ok("""{"Items":[{"Id":"ep9","Type":"Episode","Name":"Return","IndexNumber":9,"ParentIndexNumber":2,"SeriesId":"ser1","SeriesName":"Show","PremiereDate":"2026-11-12T02:00:00.0000000Z"}]}""")
                    p.startsWith("/Sessions/Playing") -> code(204)
                    // ---- plex.tv ----
                    p == "/api/v2/pins" && request.method == "POST" -> ok("""{"id":42,"code":"ABCD","expiresAt":"2026-11-06T20:00:00Z"}""")
                    p == "/api/v2/pins/42" -> if (pinPolls++ == 0) ok("""{"id":42,"code":"ABCD","authToken":null}""") else ok("""{"id":42,"authToken":"plexAccount"}""")
                    p == "/api/v2/resources" -> ok(PLEX_RESOURCES)
                    // ---- Plex server ----
                    p == "/plex/library/sections" -> ok("""{"MediaContainer":{"Directory":[{"key":"1","title":"Films","type":"movie"},{"key":"2","title":"Music","type":"artist"}]}}""")
                    p == "/plex/library/sections/1/all" -> ok(PLEX_MOVIES)
                    p == "/plex/library/metadata/101" -> ok(PLEX_MOVIE_DETAIL)
                    p == "/plex/:/timeline" -> ok("")
                    // ---- Xtream ----
                    p == "/player_api.php" -> ok(xtream(q.queryParameter("action"), q.queryParameter("series_id")))
                    else -> code(404)
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun ok(body: String) = MockResponse.Builder().body(body).build()
    private fun code(c: Int) = MockResponse.Builder().code(c).build()

    @Test fun `jellyfin login, browse, episodes, stream and progress`() {
        val anon = JellyfinClient(http, 7, server.url("/").toString(), JellyfinFlavor.JELLYFIN, "dev1")
        assertThat(anon.identity().flavor).isEqualTo(JellyfinFlavor.JELLYFIN)
        assertThat(assertThrows(MediaServerException::class.java) { anon.login("me", "wrong") }.kind).isEqualTo(MediaServerException.Kind.AUTH)
        val login = anon.login("me", "right")
        assertThat(login).isEqualTo(JellyfinLogin("tok123", "u1", null))

        val c = JellyfinClient(http, 7, server.url("/").toString(), JellyfinFlavor.JELLYFIN, "dev1", login.accessToken, login.userId)
        requests.clear()
        assertThat(c.libraries().map { it.name to it.kind }).containsExactly("Movies" to MediaType.MOVIE, "Shows" to MediaType.SERIES).inOrder()
        assertThat(requests.take().headers["Authorization"]).contains("Token=\"tok123\"")

        val page = c.items("lib-m", 0, 50)
        assertThat(page.total).isEqualTo(2)
        val matrix = page.items.first()
        assertThat(matrix.title).isEqualTo("The Matrix")
        assertThat(matrix.year).isEqualTo(1999)
        assertThat(matrix.tmdbId).isEqualTo(603)
        assertThat(matrix.imdbId).isEqualTo("tt0133093")
        assertThat(matrix.runtimeMs).isEqualTo(8_160_000)
        assertThat(matrix.serverPositionMs).isEqualTo(600_000)
        assertThat(matrix.posterUrl).contains("/Items/m1/Images/Primary?tag=p1")
        assertThat(page.nextOffset).isNull()

        val show = page.items[1]
        assertThat(show.type).isEqualTo(MediaType.SERIES)
        assertThat(show.contentType).isEqualTo(com.magstrem.core.model.VodContentType.SERIES) // Jellyfin Type=Series
        assertThat(matrix.contentType).isEqualTo(com.magstrem.core.model.VodContentType.MOVIE)
        val season = c.children(show).single()
        val ep = c.children(season).single()
        assertThat(ep.displayTitle).isEqualTo("S1 E1\u2003Pilot")
        assertThat(ep.runtimeMs).isEqualTo(2_700_000)

        val stream = c.stream(matrix)
        assertThat(stream.url).contains("/Videos/m1/stream?static=true&api_key=tok123")
        assertThat(stream.toString()).doesNotContain("tok123")
        // Text subtitles only (PGS skipped); the embedded one is marked as an AutoSync reference.
        assertThat(stream.subtitles.map { it.label to it.embeddedCopy }).containsExactly("French" to true, "English - SRT - External" to false).inOrder()
        assertThat(stream.subtitles[1].url).contains("/Videos/m1/ms1/Subtitles/3/Stream.vtt?api_key=tok123")
        assertThat(stream.subtitles[1].toString()).doesNotContain("tok123")
        val hls = c.transcode(matrix)
        assertThat(hls.url).contains("/Videos/m1/master.m3u8?")
        assertThat(hls.url).contains("VideoCodec=h264")
        assertThat(hls.url).contains("AudioCodec=aac")

        // Verified badges come from the file's stream analysis on the detail call.
        assertThat(c.item("m1").quality!!.badges).containsExactly("4K", "Dolby Vision", "Dolby Atmos").inOrder()
        // The "Ready" line on the title page: what the file is, from the same analysis (3840×1600 is still 2160p).
        assertThat(c.item("m1").quality!!.readyLine).isEqualTo("2160p HEVC\u2003Dolby Vision\u2003Dolby TrueHD 7.1\u2003Atmos\u200358.3 GB")
        assertThat(matrix.quality).isNull() // list calls carry no stream info: no badges rather than guesses
        val upcoming = c.upcoming().single()
        assertThat(upcoming.displayTitle).isEqualTo("S2 E9\u2003Return")
        assertThat(upcoming.premiereAt).isEqualTo(java.time.Instant.parse("2026-11-12T02:00:00Z").toEpochMilli())

        requests.clear()
        c.report(matrix, PlaybackState.PROGRESS, 120_000, 8_160_000)
        val r = requests.take()
        assertThat(r.url.encodedPath).isEqualTo("/Sessions/Playing/Progress")
        assertThat(r.body!!.utf8()).contains("\"PositionTicks\":1200000000")
    }

    @Test fun `emby uses its own auth headers`() {
        val c = JellyfinClient(http, 7, server.url("/").toString(), JellyfinFlavor.EMBY, "dev1", "tok", "u1")
        requests.clear()
        c.libraries()
        val r = requests.take()
        assertThat(r.headers["X-Emby-Token"]).isEqualTo("tok")
        assertThat(r.headers["X-Emby-Authorization"]).doesNotContain("tok")
        assertThat(r.headers["Authorization"]).isNull()
    }

    @Test fun `plex pin link, server discovery, browsing and direct play`() {
        val account = PlexAccountClient(http, "client-1", server.url("/api/v2/"))
        val pin = account.createPin()
        assertThat(pin.code).isEqualTo("ABCD")
        assertThat(account.pollPin(pin.pinId)).isNull() // user has not linked yet
        assertThat(account.pollPin(pin.pinId)).isEqualTo("plexAccount")

        val servers = account.servers("plexAccount")
        val srv = servers.single()
        assertThat(srv.accessToken).isEqualTo("serverToken")
        assertThat(srv.connections.map { it.uri }).containsExactly("http://192.168.1.5:32400", "https://remote.plex.direct:32400", "https://relay.plex.direct").inOrder()

        val c = PlexServerClient(http, 9, server.url("/plex/").toString(), srv.accessToken, "client-1")
        assertThat(c.libraries().map { it.name }).containsExactly("Films")
        val movie = c.items("1", 0, 50).items.single()
        assertThat(movie.tmdbId).isEqualTo(603)
        assertThat(movie.imdbId).isEqualTo("tt0133093")
        assertThat(movie.serverPositionMs).isEqualTo(300_000)
        assertThat(movie.genres).containsExactly("Action")
        val stream = c.stream(movie)
        assertThat(stream.url).contains("/plex/library/parts/555/file.mkv?X-Plex-Token=serverToken")
        assertThat(stream.durationMs).isEqualTo(8_160_000)
        assertThat(stream.subtitles.map { it.label to it.mimeType }).containsExactly("English (SRT External)" to "application/x-subrip")
        assertThat(stream.subtitles.single().url).contains("/plex/library/streams/77?X-Plex-Token=serverToken")
        assertThat(c.item("101").quality!!.badges).containsExactly("4K", "HDR10").inOrder() // EAC3 5.1 is not Atmos
        assertThat(c.item("101").quality!!.readyLine).isEqualTo("2160p HEVC\u2003HDR10\u2003Dolby Digital+ 5.1\u200321.4 GB")
        val hls = c.transcode(movie)
        assertThat(hls.url).contains("/plex/video/:/transcode/universal/start.m3u8?path=%2Flibrary%2Fmetadata%2F101")
        assertThat(hls.url).contains("protocol=hls")

        requests.clear()
        c.report(movie, PlaybackState.PAUSED, 1_000, 8_160_000)
        val t = requests.take()
        assertThat(t.url.queryParameter("state")).isEqualTo("paused")
        assertThat(t.headers["X-Plex-Token"]).isEqualTo("serverToken")
    }

    @Test fun `xtream vod and series through the media contract`() {
        val creds = XtreamCredentials(server.url("/").toString(), "u", "p")
        val c = XtreamVodClient(XtreamClient(http), 3, creds)
        val libs = c.libraries()
        assertThat(libs.map { it.id to it.kind }).containsExactly("vod:10" to MediaType.MOVIE, "series:20" to MediaType.SERIES).inOrder()

        val movies = c.items("vod:10", 0, 1)
        assertThat(movies.total).isEqualTo(2)
        assertThat(movies.nextOffset).isEqualTo(1)
        val m = movies.items.single()
        assertThat(m.key.itemId).isEqualTo("m501.mkv")
        assertThat(m.contentType).isEqualTo(com.magstrem.core.model.VodContentType.MOVIE) // get_vod_streams
        assertThat(c.stream(m).url).endsWith("/movie/u/p/501.mkv")
        val detail = c.item(m.key.itemId)
        assertThat(detail.tmdbId).isEqualTo(603)
        assertThat(detail.runtimeMs).isEqualTo(8_160_000)
        assertThat(detail.backdropUrl).isEqualTo("http://img/back.jpg")
        assertThat(c.search("matr").map { it.title }).containsExactly("EN - The Matrix (1999)")

        val show = c.items("series:20", 0, 10).items.single()
        val seasons = c.children(show)
        assertThat(seasons.map { it.seasonNumber }).containsExactly(1, 2).inOrder()
        val ep = c.children(seasons[1]).single()
        assertThat(ep.key.itemId).isEqualTo("e9002.mp4")
        assertThat(ep.displayTitle).isEqualTo("S2 E1\u2003Return")
        // get_series and get_series_info: the show and its episodes are TV Shows content.
        assertThat(show.contentType).isEqualTo(com.magstrem.core.model.VodContentType.SERIES)
        assertThat(ep.contentType).isEqualTo(com.magstrem.core.model.VodContentType.SERIES)
        assertThat(c.stream(ep).url).endsWith("/series/u/p/9002.mp4")

        // Recently added: newest first by the panel's "added" date, films and series apart.
        assertThat(c.recentlyAdded(10, MediaType.MOVIE).map { it.key.itemId }).containsExactly("m502.mp4", "m501.mkv").inOrder()
        assertThat(c.recentlyAdded(1, MediaType.MOVIE).map { it.title }).containsExactly("EN - Heat (1995)")
        assertThat(c.recentlyAdded(10, MediaType.SERIES).map { it.title }).containsExactly("Dark")
    }

    private fun xtream(action: String?, seriesId: String?) = when (action) {
        "get_vod_categories" -> """[{"category_id":"10","category_name":"Movies EN"}]"""
        "get_series_categories" -> """[{"category_id":"20","category_name":"Series EN"}]"""
        "get_vod_streams" -> """[{"stream_id":501,"name":"EN - The Matrix (1999)","stream_icon":"http://img/m.jpg","rating":"8.2","container_extension":"mkv","tmdb":"603","added":"1700000000"},
                                {"stream_id":502,"name":"EN - Heat (1995)","container_extension":"mp4","added":"1760000000"}]"""
        "get_vod_info" -> """{"info":{"tmdb_id":"603","plot":"A hacker...","duration_secs":"8160","releasedate":"1999-03-31","backdrop_path":["http://img/back.jpg"],"genre":"Action, Sci-Fi"},
                              "movie_data":{"stream_id":501,"name":"The Matrix","container_extension":"mkv"}}"""
        "get_series" -> """[{"series_id":77,"last_modified":"1750000000","name":"Dark","cover":"http://img/dark.jpg","plot":"Time...","releaseDate":"2017-12-01","backdrop_path":["http://img/dark-b.jpg"]}]"""
        "get_series_info" -> if (seriesId == "77") """{"info":{"name":"Dark","plot":"Time..."},
                              "episodes":{"1":[{"id":"9001","episode_num":1,"title":"Secrets","container_extension":"mkv","season":1}],
                                          "2":[{"id":"9002","episode_num":1,"title":"Return","container_extension":"mp4","season":2,"info":{"duration_secs":3000}}]}}""" else "[]"
        else -> """{"user_info":{"auth":1,"status":"Active"}}"""
    }

    private companion object {
        const val JF_MOVIES = """{"TotalRecordCount":2,"Items":[
            {"Id":"m1","Type":"Movie","Name":"The Matrix","ProductionYear":1999,"RunTimeTicks":81600000000,"ImageTags":{"Primary":"p1"},"BackdropImageTags":["b1"],
             "ProviderIds":{"Tmdb":"603","Imdb":"tt0133093"},"UserData":{"PlaybackPositionTicks":6000000000,"Played":false,"LastPlayedDate":"2026-11-01T10:00:00Z"},"Genres":["Action"]},
            {"Id":"ser1","Type":"Series","Name":"Show","ProductionYear":2020}]}"""
        const val PLEX_RESOURCES = """[
            {"name":"Living room","provides":"server","clientIdentifier":"mach1","accessToken":"serverToken","connections":[
              {"uri":"https://relay.plex.direct","local":false,"relay":true},
              {"uri":"https://remote.plex.direct:32400","local":false,"relay":false},
              {"uri":"http://192.168.1.5:32400","local":true,"relay":false}]},
            {"name":"Phone","provides":"player","clientIdentifier":"p1"}]"""
        const val PLEX_MOVIES = """{"MediaContainer":{"totalSize":1,"Metadata":[{"ratingKey":"101","type":"movie","title":"The Matrix","year":1999,
            "thumb":"/library/metadata/101/thumb/1","duration":8160000,"viewOffset":300000,"Genre":[{"tag":"Action"}],
            "Guid":[{"id":"imdb://tt0133093"},{"id":"tmdb://603"}]}]}}"""
        const val PLEX_MOVIE_DETAIL = """{"MediaContainer":{"Metadata":[{"ratingKey":"101","type":"movie","title":"The Matrix","duration":8160000,
            "Media":[{"videoResolution":"4k","width":3840,"height":2160,"videoCodec":"hevc","audioCodec":"eac3","audioChannels":6,"Part":[{"key":"/library/parts/555/file.mkv","size":21400000000,"Stream":[
              {"streamType":1,"codec":"hevc","colorTrc":"smpte2084"},
              {"streamType":2,"codec":"eac3","displayTitle":"English (EAC3 5.1)"},
              {"streamType":3,"codec":"subrip","displayTitle":"English (SubRip)","languageCode":"eng"},
              {"streamType":3,"codec":"srt","key":"/library/streams/77","displayTitle":"English (SRT External)","languageCode":"eng"}]}]}]}]}}"""
        const val JF_MATRIX_SOURCES = """{"Id":"m1","Name":"The Matrix","Type":"Movie","MediaSources":[{"Id":"ms1","Size":58300000000,"MediaStreams":[
            {"Type":"Video","Index":0,"Codec":"hevc","Width":3840,"Height":1600,"VideoRange":"HDR","VideoRangeType":"DOVIWithHDR10"},
            {"Type":"Audio","Index":1,"Codec":"truehd","Channels":8,"IsDefault":true,"DisplayTitle":"English - Dolby TrueHD + Dolby Atmos - 7.1 - Default"},
            {"Type":"Subtitle","Index":2,"Language":"fre","DisplayTitle":"French","IsExternal":false,"IsTextSubtitleStream":true},
            {"Type":"Subtitle","Index":3,"Language":"eng","DisplayTitle":"English - SRT - External","IsExternal":true,"IsTextSubtitleStream":true},
            {"Type":"Subtitle","Index":4,"Language":"eng","DisplayTitle":"English - PGS","IsExternal":false,"IsTextSubtitleStream":false}]}]}"""
    }

    @Test fun `smb finds sibling subtitle files with language tags`() {
        val found = SmbMediaClient.siblingSubtitles(
            "Movies\\Heat (1995).mkv",
            listOf("Movies\\Heat (1995).mkv", "Movies\\Heat (1995).srt", "Movies\\Heat (1995).en.srt", "Movies\\heat (1995).eng.forced.vtt",
                "Movies\\Heat (1995) extras.srt", "Movies\\Heat (1995).nfo", "Movies\\Other.srt"),
        )
        assertThat(found).containsExactly(
            "Movies\\Heat (1995).en.srt" to "en", "Movies\\Heat (1995).srt" to null, "Movies\\heat (1995).eng.forced.vtt" to "eng",
        ).inOrder()
    }
}
