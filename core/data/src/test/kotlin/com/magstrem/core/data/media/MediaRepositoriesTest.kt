package com.magstrem.core.data.media

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.RatingSource
import com.magstrem.data.mediaservers.PlaybackState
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
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

private class Secrets : SecretStore {
    val map = HashMap<String, String>()
    override suspend fun put(key: String, value: String) { map[key] = value }
    override suspend fun get(key: String) = map[key]
    override suspend fun remove(key: String) { map.remove(key) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaRepositoriesTest {
    private lateinit var db: MagStremDatabase
    private lateinit var server: MockWebServer
    private val secrets = Secrets()
    private lateinit var sources: MediaSourceRepository
    private lateinit var progress: ProgressRepository
    private lateinit var library: LibraryRepository
    private lateinit var metadata: MetadataRepository
    private lateinit var typed: LibraryRepository
    private lateinit var settings: SettingsRepository
    private val progressReports = CopyOnWriteArrayList<String>()
    @Volatile private var serverDown = false
    @Volatile private var catalogDown = false
    private var pinPolls = 0

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath
                if (serverDown && p.startsWith("/jf/")) return MockResponse.Builder().code(503).build()
                if (catalogDown && p.startsWith("/two/catalog/")) return MockResponse.Builder().code(503).build()
                return when (p) {
                    "/jf/System/Info/Public" -> ok("""{"ServerName":"NAS","ProductName":"Jellyfin Server"}""")
                    "/jf/Users/AuthenticateByName" -> ok("""{"AccessToken":"jtok","User":{"Id":"u1"}}""")
                    "/jf/Users/u1/Views" -> ok("""{"Items":[{"Id":"lib","Name":"Movies","CollectionType":"movies"}]}""")
                    "/jf/Users/u1/Items" -> ok("""{"TotalRecordCount":1,"Items":[$JF_MATRIX]}""")
                    "/jf/Users/u1/Items/m1" -> ok(JF_MATRIX)
                    "/jf/Sessions/Playing/Progress", "/jf/Sessions/Playing/Stopped", "/jf/Sessions/Playing" -> {
                        progressReports += request.body!!.utf8(); MockResponse.Builder().code(204).build()
                    }
                    "/3/movie/603" -> ok(TMDB_MATRIX)
                    "/omdb/" -> ok("""{"Response":"True","Ratings":[{"Source":"Internet Movie Database","Value":"8.7/10"},{"Source":"Rotten Tomatoes","Value":"83%"}]}""")
                    "/plextv/pins" -> ok("""{"id":7,"code":"WXYZ"}""")
                    "/plextv/pins/7" -> if (pinPolls++ == 0) ok("""{"id":7}""") else ok("""{"id":7,"authToken":"acct"}""")
                    "/plextv/resources" -> ok("""[{"name":"Den","provides":"server","clientIdentifier":"mach9","accessToken":"stok",
                        "connections":[{"uri":"http://10.255.255.1:1","local":true,"relay":false},{"uri":"${server.url("/pms")}","local":false,"relay":false}]}]""")
                    "/addon/cfg-SECRET/manifest.json" -> ok("""{"id":"org.example.pd","version":"1.0.0","name":"Public Domain","resources":["catalog","stream"],"types":["movie"],"catalogs":[{"type":"movie","id":"pd","name":"Classics"}]}""")
                    "/addon/cfg-SECRET/catalog/movie/pd.json" -> ok("""{"metas":[{"id":"pd1","type":"movie","name":"The General"}]}""")
                    "/addon/cfg-SECRET/stream/movie/pd1.json" -> ok("""{"streams":[{"url":"https://cdn.example/general.mp4"}]}""")
                    "/two/manifest.json" -> ok("""{"id":"org.two","version":"1.0.0","name":"Two","resources":["catalog"],"types":["movie","series","channel"],"catalogs":[{"type":"movie","id":"m","name":"Movie picks","extra":[{"name":"skip"}]},{"type":"series","id":"s","name":"Show picks"},{"type":"channel","id":"c","name":"Channels"}]}""")
                    "/two/catalog/movie/m.json" -> ok("""{"metas":[""" + (1..30).joinToString(",") { "{\"id\":\"m$it\",\"type\":\"movie\",\"name\":\"Movie $it\"}" } + "]}")
                    "/two/catalog/movie/m/skip=30.json" -> ok("""{"metas":[{"id":"m31","type":"movie","name":"Movie 31"}]}""")
                    "/two/catalog/series/s.json" -> ok("""{"metas":[{"id":"s1","type":"series","name":"Show 1"}]}""")
                    "/int/cat/manifest.json" -> ok("""{"id":"org.int.cat","version":"1.0.0","name":"Cat","resources":["catalog"],"types":["movie","series"],"catalogs":[{"type":"movie","id":"a","name":"A"},{"type":"series","id":"b","name":"B"}]}""")
                    "/int/str/manifest.json" -> ok("""{"id":"org.int.str","version":"1.0.0","name":"Str","resources":["stream"],"types":["movie"],"catalogs":[]}""")
                    "/int/unconf/manifest.json" -> ok("""{"id":"org.int.unconf","version":"1.0.0","name":"Needs setup","resources":["stream"],"types":["movie"],"catalogs":[],"behaviorHints":{"configurable":true,"configurationRequired":true}}""")
                    "/int/bare/manifest.json" -> ok("""{"id":"org.int.bare","version":"1.0.0","name":"Bare","resources":[],"types":[],"catalogs":[]}""")
                    "/3/trending/movie/week" -> ok("""{"results":[{"id":77,"title":"Space Three","release_date":"2019-05-01"},{"id":78,"title":"Not In The Library","release_date":"2020-01-01"},{"id":79,"title":"Laughs"}]}""")
                    "/addon/rel/manifest.json" -> ok("""{"id":"org.example.rel","version":"1.0.0","name":"Shelf","resources":["catalog","stream"],"types":["movie"],"catalogs":[{"type":"movie","id":"all","name":"All"}]}""")
                    "/addon/rel/catalog/movie/all.json" -> ok("""{"metas":[
                        {"id":"a","type":"movie","name":"Space One","genres":["Sci-Fi","Drama"],"imdbRating":"7.0"},
                        {"id":"b","type":"movie","name":"Laughs","genres":["Comedy"],"imdbRating":"9.0"},
                        {"id":"c","type":"movie","name":"Space Two","genres":["Sci-Fi","Drama"],"imdbRating":"6.0"},
                        {"id":"d","type":"movie","name":"Space Three","genres":["Sci-Fi"],"imdbRating":"8.5"}]}""")
                    "/pms/identity" -> ok("""{"MediaContainer":{"machineIdentifier":"mach9"}}""")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        val http = OkHttpClient.Builder().connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS).build()
        val profiles = ProfileRepository(db.profileDao(), SettingsRepository(context), Dispatchers.IO)
        sources = MediaSourceRepository(db.mediaSourceDao(), db.playlistDao(), secrets, http, XtreamClient(http), MediaEndpoints(server.url("/plextv/")), Dispatchers.IO)
        progress = ProgressRepository(db.watchProgressDao(), profiles, sources, Dispatchers.IO)
        val channelRepo = com.magstrem.core.data.ChannelRepository(db.channelDao(), db.playlistDao(), secrets, XtreamClient(http), profiles, Dispatchers.IO)
        val epgRepo = com.magstrem.core.data.EpgRepository(
            db.epgDao(), db.playlistDao(), db.channelDao(), secrets, SettingsRepository(context), com.magstrem.core.data.HttpFetcher(http),
            com.magstrem.data.xmltv.XmltvParser { android.util.Xml.newPullParser() }, XtreamClient(http), profiles, Dispatchers.IO,
        )
        library = LibraryRepository(sources, progress, db.recordingDao(), channelRepo, epgRepo, Dispatchers.IO)
        metadata = MetadataRepository(http, com.magstrem.core.data.ByokCredentialStore(secrets, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO), Dispatchers.IO), db.metadataCacheDao(), MetadataEndpoints(server.url("/3/"), "https://img/", server.url("/omdb/")), Dispatchers.IO)
        settings = SettingsRepository(context)
        typed = LibraryRepository(sources, progress, db.recordingDao(), channelRepo, epgRepo, Dispatchers.IO, metadata, settings)
    }

    @After fun tearDown() {
        db.close()
        server.close()
    }

    private fun ok(body: String) = MockResponse.Builder().body(body).build()

    @Test fun `jellyfin end to end - browse, details, resume, progress sync`() = runBlocking {
        val id = sources.addJellyfin("", server.url("/jf").toString(), "me", "pw")
        assertThat(secrets.map["media:$id:token"]).isEqualTo("jtok")
        assertThat(db.mediaSourceDao().get(id)!!.baseUrl).doesNotContain("jtok")
        val lib = library.libraries(id).single()
        val movie = library.page(id, lib.id, 0).items.single()

        // Details without keys: source data only, server rating only.
        assertThat(metadata.details(movie).ratings.map { it.source }).containsExactly(RatingSource.SERVER)
        metadata.setKeys("tmdbkey", "omdbkey")
        val d = metadata.details(movie)
        assertThat(d.metadataSource).isEqualTo("TMDB")
        assertThat(d.ratings.map { it.source }).containsExactly(RatingSource.IMDB, RatingSource.ROTTEN_TOMATOES, RatingSource.TMDB, RatingSource.SERVER).inOrder()
        assertThat(d.cast.first().name).isEqualTo("Keanu Reeves")
        assertThat(d.tagline).isEqualTo("Free your mind")
        // Second call is served from the Room cache (no new TMDB request).
        val before = server.requestCount
        metadata.details(movie)
        assertThat(server.requestCount).isEqualTo(before)

        // Server says 10 min watched (2026-11-01); no local data → resume from the server position.
        val req = library.playback(library.item(movie.key), fromStart = false)
        assertThat(req.isLive).isFalse()
        assertThat(req.startPositionMs).isEqualTo(600_000)
        assertThat(req.url).contains("api_key=jtok")

        // Watching locally is newer and wins; it is pushed to the server.
        progress.save(movie, 1_800_000, 8_160_000, PlaybackState.PROGRESS)
        assertThat(progressReports.last()).contains("\"PositionTicks\":18000000000")
        assertThat(library.playback(library.item(movie.key), fromStart = false).startPositionMs).isEqualTo(1_800_000)
        assertThat(progress.observeContinueWatching().first().single().title).isEqualTo("The Matrix")

        // Offline: saved locally, synced later.
        serverDown = true
        progress.save(movie, 2_400_000, 8_160_000, PlaybackState.PAUSED)
        assertThat(db.watchProgressDao().unsynced()).hasSize(1)
        serverDown = false
        assertThat(progress.syncPending()).isEqualTo(1)
        assertThat(db.watchProgressDao().unsynced()).isEmpty()

        // Clear Continue watching: the unfinished film leaves the row.
        assertThat(progress.clearContinueWatching()).isEqualTo(1)
        assertThat(progress.observeContinueWatching().first()).isEmpty()

        // Crossing 92 % marks it watched and removes it from Continue Watching.
        progress.save(movie, 7_600_000, 8_160_000, PlaybackState.STOPPED)
        assertThat(progress.observeContinueWatching().first()).isEmpty()
        // Clearing Continue watching forgets unfinished positions only; a finished title stays watched.
        assertThat(progress.clearContinueWatching()).isEqualTo(0)
        assertThat(progress.resolve(movie)?.completed).isTrue()
        // History keeps the finished film (Continue watching drops it), marked as watched.
        val history = progress.observeHistory().first()
        assertThat(history.map { it.title }).containsExactly("The Matrix")
        assertThat(history.single().progress.completed).isTrue()
        assertThat(library.playback(library.item(movie.key), fromStart = false).startPositionMs).isEqualTo(0)

        // Deleting the source removes its secrets and progress.
        sources.delete(id)
        assertThat(secrets.map.keys.filter { it.startsWith("media:$id:") }).isEmpty()
    }

    @Test fun `plex link picks the first reachable connection`() = runBlocking {
        val pin = sources.startPlexLink()
        assertThat(pin.code).isEqualTo("WXYZ")
        assertThat(sources.completePlexLink(pin)).isNull()
        val id = sources.completePlexLink(pin)!!
        val src = db.mediaSourceDao().get(id)!!
        assertThat(src.baseUrl).isEqualTo(server.url("/pms").toString()) // the unreachable local address was skipped
        assertThat(secrets.map["media:$id:token"]).isEqualTo("stok")
    }

    @Test fun `smb share through the repository and the player opener (real Samba)`() = runBlocking<Unit> {
        val cfg = System.getenv("MAGSTREM_SMB_TEST")?.split(':')
        assumeTrue("MAGSTREM_SMB_TEST not set", cfg != null)
        val id = sources.addSmb("NAS", "smb://${cfg!![0]}:${cfg[1]}/${cfg[2]}", cfg[3], cfg[4])
        assertThat(db.mediaSourceDao().get(id)!!.baseUrl).isEqualTo("smb://${cfg[0]}:${cfg[1]}/${cfg[2]}")
        val movies = library.libraries(id).first { it.name == "Movies" }
        val folder = library.page(id, movies.id, 0).items.single()
        val file = library.children(folder).single()
        assertThat(file.type).isEqualTo(MediaType.VIDEO)
        val req = library.playback(file, fromStart = true)
        val opener = SmbSourceOpener(sources)
        assertThat(opener.canOpen(req.url)).isTrue()
        opener.open(req.url).use { src ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 16)
            var pos = 0L
            while (true) { val n = src.read(pos, buf, 0, buf.size); if (n < 0) break; md.update(buf, 0, n); pos += n }
            assertThat(md.digest().joinToString("") { "%02x".format(it) }).isEqualTo(cfg[5])
        }
        // Wrong credentials are rejected before anything is saved.
        val err = runCatching { sources.addSmb("x", "smb://${cfg[0]}:${cfg[1]}/${cfg[2]}", cfg[3], "wrong") }.exceptionOrNull()
        assertThat(err).isNotNull()
        assertThat(sources.all().map { it.id }).containsExactly(id)
    }

    private fun film(source: Long, id: String, title: String, year: Int? = null) =
        com.magstrem.core.model.MediaItem(com.magstrem.core.model.MediaKey(source, id), MediaType.MOVIE, title, year = year)
    private fun episode(source: Long, id: String, show: String, season: Int, number: Int, title: String = "Pilot") =
        com.magstrem.core.model.MediaItem(com.magstrem.core.model.MediaKey(source, id), MediaType.EPISODE, title, seriesTitle = show, seasonNumber = season, episodeNumber = number)
    /** Three servers (they answer nothing here), so positions can be kept for ids 1 to 3. */
    private suspend fun threeSources() = repeat(3) { i ->
        db.mediaSourceDao().insert(com.magstrem.core.database.MediaSourceEntity(id = i + 1L, type = "JELLYFIN", name = "S$i", baseUrl = server.url("/none/").toString(), userId = "u", playlistId = null, createdAt = i.toLong()))
    }
    private suspend fun watching() = progress.observeContinueWatching().first().map { it.key.sourceId to it.title }

    @Test fun `the same film from two sources is once in Continue watching, where it was watched last`() = runBlocking<Unit> {
        threeSources()
        val hour = 3_600_000L
        progress.save(film(1, "m1", "The Matrix"), 20 * 60_000L, 2 * hour + 16 * 60_000, PlaybackState.STOPPED)
        Thread.sleep(5)
        progress.save(film(2, "77", "EN - The Matrix (1999) 4K"), 40 * 60_000L, 2 * hour + 15 * 60_000, PlaybackState.STOPPED)
        assertThat(watching()).containsExactly(2L to "EN - The Matrix (1999) 4K")
        // Other films stay: another title, another year, or the same name with a clearly different length.
        Thread.sleep(5)
        progress.save(film(1, "m2", "The Matrix Reloaded"), 20 * 60_000L, 2 * hour + 18 * 60_000, PlaybackState.STOPPED)
        progress.save(film(1, "d1", "Dune (1984)"), 20 * 60_000L, 2 * hour + 17 * 60_000, PlaybackState.STOPPED)
        progress.save(film(2, "d2", "Dune (2021)"), 20 * 60_000L, 2 * hour + 16 * 60_000, PlaybackState.STOPPED)
        progress.save(film(2, "d3", "Dune"), 20 * 60_000L, 2 * hour + 35 * 60_000, PlaybackState.STOPPED)
        progress.save(film(1, "r1", "\u041c\u0430\u0442\u0440\u0438\u0446\u0430"), 20 * 60_000L, 2 * hour, PlaybackState.STOPPED)
        progress.save(film(2, "r2", "\u0421\u0442\u0430\u043b\u043a\u0435\u0440"), 20 * 60_000L, 2 * hour, PlaybackState.STOPPED)
        assertThat(watching()).hasSize(7)
        // Asking for fewer still fills the row with different titles.
        progress.save(film(3, "d2b", "Dune (2021)"), 25 * 60_000L, 2 * hour + 16 * 60_000, PlaybackState.STOPPED)
        assertThat(progress.observeContinueWatching(3).first()).hasSize(3)
    }

    @Test fun `episodes are the same by series, season and number`() = runBlocking<Unit> {
        threeSources()
        progress.save(episode(1, "e1", "Lost", 1, 2), 5 * 60_000L, 42 * 60_000, PlaybackState.STOPPED)
        Thread.sleep(5)
        progress.save(episode(2, "tt1:1:2", "Lost (2004)", 1, 2, "Tabula Rasa"), 9 * 60_000L, 42 * 60_000, PlaybackState.STOPPED)
        progress.save(episode(2, "tt1:1:3", "Lost (2004)", 1, 3, "Tabula Rasa"), 9 * 60_000L, 42 * 60_000, PlaybackState.STOPPED)
        assertThat(progress.observeContinueWatching().first().map { it.key.itemId }).containsExactly("tt1:1:2", "tt1:1:3")
    }

    @Test fun `a film finished or removed does not come back from its other source`() = runBlocking<Unit> {
        threeSources()
        val length = 136 * 60_000L
        val here = film(1, "m1", "The Matrix")
        val there = film(2, "77", "The Matrix (1999)")
        suspend fun bothStarted() {
            progress.save(there, 20 * 60_000L, length, PlaybackState.STOPPED); Thread.sleep(5)
            progress.save(here, 40 * 60_000L, length, PlaybackState.STOPPED); Thread.sleep(5)
        }
        bothStarted()
        progress.remove(here.key)
        assertThat(watching()).isEmpty()
        bothStarted()
        progress.save(here, length - 60_000, length, PlaybackState.STOPPED) // watched to the end
        assertThat(watching()).isEmpty()
        assertThat(progress.resolve(here)?.completed).isTrue()
        bothStarted()
        progress.markWatched(here.copy(runtimeMs = length), watched = true)
        assertThat(watching()).isEmpty()
    }

    private companion object {
        const val JF_MATRIX = """{"Id":"m1","Type":"Movie","Name":"The Matrix","ProductionYear":1999,"RunTimeTicks":81600000000,"CommunityRating":8.1,
            "ProviderIds":{"Tmdb":"603","Imdb":"tt0133093"},"UserData":{"PlaybackPositionTicks":6000000000,"LastPlayedDate":"2026-11-01T10:00:00Z"}}"""
        const val TMDB_MATRIX = """{"id":603,"title":"The Matrix","release_date":"1999-03-30","runtime":136,"tagline":"Free your mind","vote_average":8.2,"vote_count":100,
            "genres":[{"name":"Action"}],"external_ids":{"imdb_id":"tt0133093"},"credits":{"cast":[{"id":1,"name":"Keanu Reeves","character":"Neo"}],"crew":[]},"similar":{"results":[]}}"""
    }

    @Test fun `add-on install keeps the configured url secret and plays through the library`() = runBlocking {
        val input = server.url("/addon/cfg-SECRET/").toString()
        val preview = sources.previewAddon(input)
        assertThat(preview.name).isEqualTo("Public Domain")
        assertThat(preview.permissions.first()).contains("1 catalogue")
        val id = sources.addAddon(input)
        val info = sources.all().single { it.id == id }
        assertThat(info.type).isEqualTo(com.magstrem.core.model.MediaSourceType.ADDON)
        assertThat(info.address).doesNotContain("SECRET") // only the host is stored in Room
        assertThat(secrets.map.values.any { it.contains("cfg-SECRET/manifest.json") }).isTrue()
        assertThat(runCatching { sources.addAddon(input) }.exceptionOrNull()?.message).contains("already installed")

        val lib = library.libraries(id).single()
        val film = library.page(id, lib.id, 0).items.single()
        val req = library.playback(film, fromStart = true)
        assertThat(req.url).isEqualTo("https://cdn.example/general.mp4")
        assertThat(req.isLive).isFalse()

        sources.delete(id)
        assertThat(secrets.map.keys).doesNotContain("media:$id:addon")
    }

    @Test fun `typed accessors - movies only, trending only with a TMDB key, a source switched off for a tab gives nothing`() = runBlocking<Unit> {
        val id = sources.addAddon(server.url("/addon/rel/").toString())
        val movie = com.magstrem.core.model.VodContentType.MOVIE
        val series = com.magstrem.core.model.VodContentType.SERIES
        assertThat(typed.getTopRated(movie).map { it.title }).containsExactly("Laughs", "Space Three", "Space One", "Space Two").inOrder()
        assertThat(typed.getTopRated(series)).isEmpty() // the add-on has no series: TV Shows gets none of its films
        assertThat(typed.getGenres(movie)).containsExactly("Sci-Fi", "Drama", "Comedy").inOrder()
        assertThat(typed.getByGenre(movie, "Comedy").map { it.title }).containsExactly("Laughs")
        // No TMDB key: no Trending row, and nothing is sent to TMDB.
        val before = server.requestCount
        assertThat(typed.getTrending(movie)).isEmpty()
        assertThat(server.requestCount).isEqualTo(before)
        metadata.setKeys("tmdbkey", null)
        assertThat(typed.getTrending(movie).map { it.title }).containsExactly("Space Three", "Laughs").inOrder()
        // Random: the same order every time this session.
        val r = typed.getRandomBatch(movie, 3)
        assertThat(r).hasSize(3)
        assertThat(typed.getRandomBatch(movie, 3)).isEqualTo(r)
        // Switched off for Movies: the tab gathers again and gets nothing from it; back on, the titles return.
        settings.setVodSourceEnabled(id, movie, false)
        assertThat(typed.vodPool(movie).all).isEmpty()
        assertThat(settings.vodExcludedSources(series)).isEmpty()
        settings.setVodSourceEnabled(id, movie, true)
        assertThat(typed.vodPool(movie).all).hasSize(4)
    }

    @Test fun `landing tab - Movies by default, TV Shows, or the last tab, which is kept on disk`() = runBlocking<Unit> {
        assertThat(settings.vodLanding.first()).isEqualTo("MOVIE")
        settings.setVodLanding("LAST")
        settings.setVodLastTab("SERIES")
        // A new repository over the same file, as after the app was killed: the choice and the last tab are still there.
        val reopened = SettingsRepository(ApplicationProvider.getApplicationContext())
        assertThat(reopened.vodLanding.first()).isEqualTo("LAST")
        assertThat(reopened.vodLastTab.first()).isEqualTo("SERIES")
        settings.setVodLanding("MOVIE")
    }

    @Test fun `related titles come from the same source, closest in genre first, never the title itself`() = runBlocking {
        val id = sources.addAddon(server.url("/addon/rel/").toString())
        val lib = library.libraries(id).single()
        val items = library.page(id, lib.id, 0).items
        val one = items.single { it.title == "Space One" }
        // Two shared genres beats one; a higher rating only breaks ties; no overlap comes last.
        assertThat(library.related(one).map { it.title }).containsExactly("Space Two", "Space Three", "Laughs").inOrder()
        assertThat(library.related(one, limit = 1).map { it.title }).containsExactly("Space Two")
        // An unreachable source gives no row rather than an error on the title page.
        sources.delete(id)
        assertThat(library.related(one)).isEmpty()
    }

    @Test fun `stremio add-on addresses are checked before saving - catalog, stream-only, unconfigured, unreachable`() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
        val vault = com.magstrem.core.data.ByokCredentialStore(secrets, scope, Dispatchers.IO)
        val posters = com.magstrem.core.data.artwork.SpatialPosters(settings, OkHttpClient(), vault, scope)
        val integrations = com.magstrem.core.data.integrations.IntegrationSecrets(metadata, vault, posters, sources, settings, Dispatchers.IO)
        val kind = com.magstrem.core.data.integrations.SecretKind.STREMIO_MANIFEST_URL
        fun installed() = runBlocking { sources.all().filter { it.type == com.magstrem.core.model.MediaSourceType.ADDON }.map { it.name } }
        // Unconfigured add-on: refused with the configure-first message, nothing saved.
        val unconf = integrations.validateAndSave(kind, server.url("/int/unconf/manifest.json").toString())
        assertThat((unconf as com.magstrem.core.data.integrations.ValidationResult.Invalid).reason).contains("configure it")
        assertThat((integrations.validateAndSave(kind, server.url("/int/bare/manifest.json").toString()) as com.magstrem.core.data.integrations.ValidationResult.Invalid).reason).contains("unconfigured")
        // Not reachable: kept for Retry, nothing saved.
        assertThat(integrations.validateAndSave(kind, "https://no-such-host.invalid/manifest.json")).isInstanceOf(com.magstrem.core.data.integrations.ValidationResult.Unreachable::class.java)
        assertThat(installed()).isEmpty()
        // A catalog add-on and a stream-only add-on are both accepted, and say what they bring.
        val cat = integrations.validateAndSave(kind, server.url("/int/cat/manifest.json").toString() + "\n")
        assertThat((cat as com.magstrem.core.data.integrations.ValidationResult.Valid).summary).isEqualTo("Cat: 2 catalog rows")
        val str = integrations.validateAndSave(kind, server.url("/int/str/manifest.json").toString())
        assertThat((str as com.magstrem.core.data.integrations.ValidationResult.Valid).summary).contains("stream sources")
        assertThat(installed()).containsExactly("Cat", "Str")
        // The same add-on twice is refused, not duplicated.
        assertThat(integrations.validateAndSave(kind, server.url("/int/cat/manifest.json").toString())).isInstanceOf(com.magstrem.core.data.integrations.ValidationResult.Invalid::class.java)
        assertThat(integrations.isSaved(kind)).isTrue()
    }

    @Test fun `add-on catalogs become one row each in the right tab, page on, and can be hidden`() = runBlocking<Unit> {
        val id = sources.addAddon(server.url("/two/manifest.json").toString())
        val movie = com.magstrem.core.model.VodContentType.MOVIE
        val shelves = typed.catalogShelves(movie)
        assertThat(shelves.map { it.title }).containsExactly("Movie picks") // the series catalog is on TV Shows; channels are skipped
        val row = shelves.single()
        assertThat(row.items).hasSize(30)
        assertThat(row.nextOffset).isNotNull()
        val next = typed.catalogPage(id, row.libraryId, row.nextOffset!!)
        assertThat(next.items.map { it.title }).containsExactly("Movie 31")
        assertThat(typed.catalogShelves(com.magstrem.core.model.VodContentType.SERIES).map { it.title }).containsExactly("Show picks")
        // Hidden rows stay out; nothing else changes.
        assertThat(typed.catalogShelves(movie, hidden = setOf(row.id))).isEmpty()
        // A second read within the hour comes from memory, not the add-on.
        val before = server.requestCount
        typed.catalogPage(id, row.libraryId, 0)
        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test fun `catalog pages are kept on the TV - shown at once after a restart, and kept when the add-on is down`() = runBlocking<Unit> {
        val id = sources.addAddon(server.url("/two/manifest.json").toString())
        val dao = db.catalogPageDao()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        val http = OkHttpClient()
        val channelRepo = com.magstrem.core.data.ChannelRepository(db.channelDao(), db.playlistDao(), secrets, XtreamClient(http), profiles, Dispatchers.IO)
        val epgRepo = com.magstrem.core.data.EpgRepository(
            db.epgDao(), db.playlistDao(), db.channelDao(), secrets, SettingsRepository(context), com.magstrem.core.data.HttpFetcher(http),
            com.magstrem.data.xmltv.XmltvParser { android.util.Xml.newPullParser() }, XtreamClient(http), profiles, Dispatchers.IO,
        )
        fun fresh() = LibraryRepository(sources, progress, db.recordingDao(), channelRepo, epgRepo, Dispatchers.IO, metadata, settings, dao)
        val t0 = 1_800_000_000_000L
        val first = fresh().catalogPage(id, "movie|m", 0, now = t0)
        assertThat(first.items).hasSize(30)
        val stored = dao.get(id, "movie|m", 0)!!
        // Titles only: no add-on address (it can carry the viewer's configuration), no watch progress.
        assertThat(stored.json).doesNotContain("/two/")
        assertThat(stored.json).doesNotContain("manifest")
        // "Restart" (a new repository, empty memory) an hour later: the stored page, without asking the add-on.
        val before = server.requestCount
        val again = fresh().catalogPage(id, "movie|m", 0, now = t0 + 60 * 60_000L)
        assertThat(server.requestCount).isEqualTo(before)
        assertThat(again.items.map { it.title }).isEqualTo(first.items.map { it.title })
        assertThat(again.nextOffset).isEqualTo(first.nextOffset)
        assertThat(again.items.first().contentType).isEqualTo(com.magstrem.core.model.VodContentType.MOVIE)
        // Older than 6 hours: asked again; the add-on is down, so the stored copy is shown rather than nothing.
        catalogDown = true
        val stale = fresh().catalogPage(id, "movie|m", 0, now = t0 + 7 * 60 * 60_000L)
        assertThat(server.requestCount).isGreaterThan(before)
        assertThat(stale.items).hasSize(30)
        // Older than a week and the add-on still down: the row fails (Retry), it does not show week-old titles.
        val failed = runCatching { fresh().catalogPage(id, "movie|m", 0, now = t0 + 8L * 24 * 60 * 60_000L) }
        assertThat(failed.isFailure).isTrue()
        // Back up: the new page replaces the stored one; removing the add-on forgets its pages.
        catalogDown = false
        fresh().catalogPage(id, "movie|m", 0, now = t0 + 8L * 24 * 60 * 60_000L)
        assertThat(dao.get(id, "movie|m", 0)!!.fetchedAt).isEqualTo(t0 + 8L * 24 * 60 * 60_000L)
        fresh().forgetCatalogs(id)
        assertThat(dao.get(id, "movie|m", 0)).isNull()
    }

    @Test fun `stored catalog pages decode to what was stored, and broken text to nothing`() {
        val key = com.magstrem.core.model.MediaKey(3, "movie|tt1")
        val item = com.magstrem.core.model.MediaItem(
            key, com.magstrem.core.model.MediaType.MOVIE, "Film", year = 2024, overview = "O",
            posterUrl = "https://p/1.jpg", genres = listOf("Drama", "Crime"), serverRating = 7.5, imdbId = "tt1", tmdbId = 9,
            progress = com.magstrem.core.model.WatchProgress(key, 10, 100, 1, false),
        )
        val page = com.magstrem.data.mediaservers.MediaPage(listOf(item), 40, 30)
        val back = CatalogPageCodec.decode(CatalogPageCodec.encode(page))!!
        assertThat(back.items.single()).isEqualTo(item.copy(progress = null))
        assertThat(back.total).isEqualTo(40)
        assertThat(back.nextOffset).isEqualTo(30)
        assertThat(CatalogPageCodec.decode("{not json")).isNull()
        assertThat(CatalogPageCodec.decode("""{"v":99,"items":[]}""")).isNull()
    }

    @Test fun `title page and row choices are kept - only playable, add-on order, row order and merged rows`() = runBlocking<Unit> {
        try {
            assertThat(settings.onlyPlayable.first()).isTrue() // on by default
            settings.setOnlyPlayable(false)
            assertThat(settings.onlyPlayable.first()).isFalse()
            settings.setAddonOrder(listOf(7L, 3L))
            assertThat(settings.addonOrder.first()).containsExactly(7L, 3L).inOrder()
            settings.setRowOrder(com.magstrem.core.model.VodContentType.SERIES, listOf("catalog:3:a", "top"))
            assertThat(settings.rowOrder(com.magstrem.core.model.VodContentType.SERIES).first()).containsExactly("catalog:3:a", "top").inOrder()
            assertThat(settings.rowOrder(com.magstrem.core.model.VodContentType.MOVIE).first()).isEmpty() // each tab has its own
            val row = com.magstrem.core.model.CustomRow("custom:1", com.magstrem.core.model.VodContentType.MOVIE, "Mine", listOf("catalog:3:a", "catalog:7:b"))
            settings.setCustomRows(listOf(row))
            assertThat(settings.customRows.first()).containsExactly(row)
            // Add-ons in the viewer's order (unordered ones after, as added).
            val a = sources.addAddon(server.url("/two/manifest.json").toString())
            val b = sources.addAddon(server.url("/addon/rel/").toString())
            assertThat(typed.orderedAddons().map { it.id }).containsExactly(a, b).inOrder()
            settings.setAddonOrder(listOf(b))
            assertThat(typed.orderedAddons().map { it.id }).containsExactly(b, a).inOrder()
        } finally {
            settings.setOnlyPlayable(true); settings.setAddonOrder(emptyList()); settings.setCustomRows(emptyList())
            settings.setRowOrder(com.magstrem.core.model.VodContentType.SERIES, emptyList())
        }
    }
}
