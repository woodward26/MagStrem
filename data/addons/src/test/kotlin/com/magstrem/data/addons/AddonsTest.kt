package com.magstrem.data.addons

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaType
import com.magstrem.data.mediaservers.MediaServerException
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class AddonsTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private val paths = mutableListOf<String>()

    // Shapes follow the add-on SDK docs (manifest.md, meta.md, stream.md, subtitles.md).
    private val catalogManifest = """{"id":"org.example.films","version":"1.2.0","name":"Example Films","description":"Public-domain films",
        "resources":["catalog","meta",{"name":"stream","types":["movie","series"],"idPrefixes":["ex"]}],
        "types":["movie","series"],"idPrefixes":["ex"],
        "catalogs":[{"type":"movie","id":"top","name":"Top films","extra":[{"name":"skip"},{"name":"search"}]},
                    {"type":"series","id":"shows","name":"Shows"},
                    {"type":"movie","id":"bygenre","name":"By genre","extra":[{"name":"genre","isRequired":true,"options":["Drama"]}]},
                    {"type":"movie","id":"searchonly","name":"Search","extra":[{"name":"search","isRequired":true}]}],
        "behaviorHints":{"adult":false,"p2p":false}}"""
    private val subsManifest = """{"id":"org.example.subs","version":"0.1.0","name":"Example Subs","resources":["subtitles"],"types":["movie","series"],"catalogs":[]}"""

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath
                paths += p
                fun ok(b: String) = MockResponse.Builder().body(b).build()
                return when (p) {
                    "/films/manifest.json" -> ok(catalogManifest)
                    "/subs/manifest.json" -> ok(subsManifest)
                    "/films/catalog/movie/top.json" -> ok("""{"metas":[{"id":"ex1","type":"movie","name":"Nosferatu","poster":"https://img/1.jpg","releaseInfo":"1922","imdbRating":"7.9","genres":["Horror"]},{"id":"ex2","type":"movie","name":"Metropolis","releaseInfo":"1927"}]}""")
                    "/films/catalog/movie/top/skip=2.json" -> ok("""{"metas":[]}""")
                    "/films/catalog/movie/top/search=metro.json" -> ok("""{"metas":[{"id":"ex2","type":"movie","name":"Metropolis"}]}""")
                    "/films/meta/series/exs1.json" -> ok("""{"meta":{"id":"exs1","type":"series","name":"Old Serial","videos":[
                        {"id":"exs1:1:2","title":"Chapter 2","season":1,"episode":2,"released":"1936-01-08T00:00:00.000Z"},
                        {"id":"exs1:1:1","title":"Chapter 1","season":1,"episode":1},{"id":"exs1:2:1","title":"Return","season":2,"episode":1}]}}""")
                    "/films/stream/movie/ex1.json" -> ok("""{"streams":[
                        {"infoHash":"abcdef0123456789abcdef0123456789abcdef01","name":"Torrent","title":"Nosferatu.1080p.mkv 3.2 GB"},
                        {"ytId":"xyz","name":"YouTube"},
                        {"externalUrl":"https://watch.example/nosferatu","name":"Web"},
                        {"url":"https://cdn.example/nosferatu.mp4","name":"HD","behaviorHints":{"notWebReady":true,"proxyHeaders":{"request":{"User-Agent":"Example","Host":"evil","Authorization":"Bearer x"}}},
                         "subtitles":[{"id":"1","url":"https://subs.example/n.vtt","lang":"eng"}]}]}""")
                    "/films/meta/movie/ex1.json" -> ok("""{"meta":{"id":"ex1","type":"movie","name":"Nosferatu",
                        "trailerStreams":[{"title":"Restored trailer","url":"https://cdn.example/t.mp4?token=SECRET"},{"title":"Teaser","ytId":"dQw4w9WgXcQ"},{"title":"Bad","url":"ftp://x/t.mp4"}],
                        "trailers":[{"source":"R6MlUcmOul8","type":"Trailer"}]}}""")
                    "/films/stream/movie/ex2.json" -> ok("""{"streams":[{"infoHash":"abcdef0123456789abcdef0123456789abcdef01"}]}""")
                    "/subs/subtitles/movie/ex1.json" -> ok("""{"subtitles":[{"id":"s1","url":"https://subs.example/download/123","lang":"fre"},{"id":"bad","url":"ftp://x/y.srt","lang":"ger"}]}""")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    @Test fun `urls are normalised and only http(s) accepted`() {
        assertThat(AddonManifests.normalizeUrl("stremio://addon.example/abc/manifest.json")).isEqualTo("https://addon.example/abc/manifest.json")
        assertThat(AddonManifests.normalizeUrl(" https://addon.example/abc/ ")).isEqualTo("https://addon.example/abc/manifest.json")
        assertThat(AddonManifests.baseOf("https://a.example/x/manifest.json")).isEqualTo("https://a.example/x")
        assertThrows(AddonException::class.java) { AddonManifests.normalizeUrl("file:///sdcard/manifest.json") }
        assertThrows(AddonException::class.java) { AddonManifests.normalizeUrl("javascript:alert(1)") }
    }

    @Test fun `manifest parsing, validation and permission summary`() {
        val m = AddonManifests.parse(catalogManifest)
        assertThat(m.name).isEqualTo("Example Films")
        // The required-genre catalogue is dropped (we never send genre); search-only is kept for search but not listed.
        assertThat(m.catalogs.map { it.id }).containsExactly("top", "shows", "searchonly").inOrder()
        assertThat(m.provides("stream", "movie", "ex1")).isTrue()
        assertThat(m.provides("stream", "movie", "tt0013442")).isFalse() // idPrefix mismatch
        val p = AddonManifests.permissions(m)
        assertThat(p.catalogs).isEqualTo(2)
        assertThat(p.summary).contains("Cannot run code on this TV and cannot read your other accounts")
        assertThrows(AddonException::class.java) { AddonManifests.parse("""{"id":"x","name":"y","version":"1","resources":[]}""") }
        assertThrows(AddonException::class.java) { AddonManifests.parse("not json") }
        assertThat(AddonManifests.permissions(AddonManifests.parse("""{"id":"t","name":"T","version":"1","resources":["stream"],"types":["movie"],"behaviorHints":{"p2p":true}}""")).summary)
            .contains("Declares peer-to-peer streams: those are not supported and will be ignored")
    }

    @Test fun `catalogues, series, search and streams through the media contract`() {
        val (url, m) = StremioAddonClient.fetchManifest(http, server.url("/films/").toString())
        val (subsUrl, subsM) = StremioAddonClient.fetchManifest(http, server.url("/subs/manifest.json").toString())
        lateinit var films: StremioAddonClient
        val subs = StremioAddonClient(http, 8, subsUrl, subsM) { listOf(films) }
        films = StremioAddonClient(http, 7, url, m) { listOf(films, subs) }

        assertThat(films.libraries().map { it.name to it.kind }).containsExactly("Top films" to MediaType.MOVIE, "Shows" to MediaType.SERIES).inOrder()
        val page = films.items("movie|top", 0, 50)
        val nosferatu = page.items.first()
        assertThat(nosferatu.title).isEqualTo("Nosferatu")
        assertThat(nosferatu.year).isEqualTo(1922)
        assertThat(nosferatu.serverRating).isEqualTo(7.9)
        assertThat(page.nextOffset).isEqualTo(2)
        assertThat(films.items("movie|top", 2, 50).nextOffset).isNull() // empty page ends paging
        assertThat(films.search("metro").map { it.title }).containsExactly("Metropolis")

        val show = com.magstrem.core.model.MediaItem(com.magstrem.core.model.MediaKey(7, "series|exs1"), MediaType.SERIES, "Old Serial")
        val seasons = films.children(show)
        assertThat(seasons.map { it.title }).containsExactly("Season 1", "Season 2").inOrder()
        val eps = films.children(seasons[0])
        assertThat(eps.map { it.displayTitle }).containsExactly("S1 E1\u2003Chapter 1", "S1 E2\u2003Chapter 2").inOrder()
        assertThat(eps[0].key.itemId).isEqualTo("series|exs1:1:1")

        // Torrent and YouTube entries are skipped; unsafe headers dropped; subtitles from the stream and the subtitle add-on.
        val stream = films.stream(nosferatu)
        assertThat(stream.url).isEqualTo("https://cdn.example/nosferatu.mp4")
        assertThat(stream.headers).containsExactly("User-Agent", "Example")
        assertThat(stream.subtitles.map { it.language to it.mimeType }).containsExactly("eng" to "text/vtt", "fre" to "application/x-subrip").inOrder()

        val e = assertThrows(MediaServerException::class.java) { films.stream(page.items[1]) }
        assertThat(e.message).contains("no playable web stream")
        assertThat(paths).contains("/subs/subtitles/movie/ex1.json")
    }

    @Test fun `every stream kind is classified - direct, torrent needing debrid, web page, YouTube left out`() {
        val url = server.url("/films/manifest.json").toString()
        val (_, m) = StremioAddonClient.fetchManifest(http, url)
        val films = StremioAddonClient(http, 7, url, m)
        val streams = films.streams("movie", "ex1")
        assertThat(streams.map { it.name to it.playability }).containsExactly("Torrent" to com.magstrem.core.model.StreamPlayability.DEBRID_REQUIRED, "Web" to com.magstrem.core.model.StreamPlayability.EXTERNAL_ONLY, "HD" to com.magstrem.core.model.StreamPlayability.DIRECT).inOrder()
        val hd = streams.single { it.playability == com.magstrem.core.model.StreamPlayability.DIRECT }
        assertThat(hd.addon).isEqualTo("Example Films")
        assertThat(hd.headers).containsExactly("User-Agent", "Example")
        assertThat(hd.subtitles.map { it.language }).containsExactly("eng")
        // No stream address or torrent hash in anything printed.
        streams.forEach { s -> assertThat(s.toString()).doesNotContain("cdn.example"); assertThat(s.toString()).doesNotContain("abcdef0123") }
        val torrent = streams.single { it.playability == com.magstrem.core.model.StreamPlayability.DEBRID_REQUIRED }
        assertThat(torrent.url).isEmpty() // nothing to play directly
        assertThat(torrent.infoHash).isEqualTo("abcdef0123456789abcdef0123456789abcdef01") // kept for the viewer's debrid service
        assertThat(torrent.toString()).doesNotContain("abcdef0123") // never printed
        assertThat(streams.single { it.playability == com.magstrem.core.model.StreamPlayability.EXTERNAL_ONLY }.externalUrl).isEqualTo("https://watch.example/nosferatu")
        assertThat(films.streams("movie", "ex2").map { it.playability }).containsExactly(com.magstrem.core.model.StreamPlayability.DEBRID_REQUIRED)
        assertThat(films.streams("tv", "ex1")).isEmpty() // not a type it serves
    }

    @Test fun `an add-on set up with debrid on its configure page keeps its settings in the address, and its links play directly`() {
        // Scrapers keep their settings (debrid service and key, sorting) in the address their configure page gives.
        val settings = "sort=qualitysize|realdebrid=KEY123"
        val seen = mutableListOf<String>()
        val scraper = MockWebServer()
        scraper.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = java.net.URLDecoder.decode(request.url.encodedPath, "UTF-8")
                seen += p
                fun ok(b: String) = MockResponse.Builder().body(b).build()
                return when (p) {
                    "/$settings/manifest.json" -> ok("""{"id":"org.example.scraper","version":"1.0.0","name":"Scraper","resources":["stream"],"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[]}""")
                    "/$settings/stream/movie/tt0013442.json" -> ok("""{"streams":[
                        {"name":"[RD+] Scraper\n1080p","title":"Nosferatu.1080p.mkv 3.2 GB","url":"https://scraper.example/resolve/realdebrid/KEY123/abc/0"},
                        {"name":"[RD download] Scraper\n720p","url":"https://scraper.example/resolve/realdebrid/KEY123/def/0"}]}""")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        scraper.start()
        try {
            val (url, m) = StremioAddonClient.fetchManifest(http, scraper.url("/").toString() + "$settings/manifest.json")
            val client = StremioAddonClient(http, 9, url, m)
            val streams = client.streams("movie", "tt0013442")
            // Ready web links, through the viewer's debrid account at the add-on: nothing needed in MagStrem.
            assertThat(streams.map { it.playability }).containsExactly(com.magstrem.core.model.StreamPlayability.DIRECT, com.magstrem.core.model.StreamPlayability.DIRECT)
            assertThat(streams.map { it.infoHash }).containsExactly(null, null)
            assertThat(streams[0].url).isEqualTo("https://scraper.example/resolve/realdebrid/KEY123/abc/0")
            // The settings went with every request.
            assertThat(seen).containsExactly("/$settings/manifest.json", "/$settings/stream/movie/tt0013442.json").inOrder()
        } finally { scraper.close() }
    }

    @Test fun `oversized add-on responses are refused while reading`() {
        val big = MockWebServer().apply { start() }
        big.enqueue(MockResponse.Builder().chunkedBody(okio.Buffer().write(ByteArray(9 * 1024 * 1024) { ' '.code.toByte() }), 64 * 1024).build())
        val e = assertThrows(AddonException::class.java) { StremioAddonClient.fetchManifest(http, big.url("/manifest.json").toString()) }
        assertThat(e.message).contains("too large")
        big.close()
    }

    @Test fun `trailers from the meta - direct files play here, YouTube ids go to YouTube, other links are dropped`() {
        val url = server.url("/films/manifest.json").toString()
        val (_, m) = StremioAddonClient.fetchManifest(http, url)
        val films = StremioAddonClient(http, 7, url, m)
        val item = com.magstrem.core.model.MediaItem(com.magstrem.core.model.MediaKey(7, "movie|ex1"), com.magstrem.core.model.MediaType.MOVIE, "Nosferatu")
        val t = films.trailers(item)
        assertThat(t.map { Triple(it.title, it.playsHere, it.youtubeId) }).containsExactly(
            Triple("Restored trailer", true, null), Triple("Teaser", false, "dQw4w9WgXcQ"), Triple("Trailer", false, "R6MlUcmOul8"),
        ).inOrder()
        assertThat(t.first().source).isEqualTo("Example Films")
        assertThat(t.joinToString()).doesNotContain("SECRET")
    }
}
