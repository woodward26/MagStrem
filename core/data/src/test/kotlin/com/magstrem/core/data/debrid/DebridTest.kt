package com.magstrem.core.data.debrid

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class DebridTest {
    private val hash = "0123456789abcdef0123456789abcdef01234567"
    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile private var handler: (RecordedRequest) -> MockResponse = { MockResponse.Builder().code(404).build() }
    private val http = OkHttpClient()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return handler(request) }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun ok(body: String) = MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build()
    private fun path(r: RecordedRequest) = r.url.encodedPath

    @Test fun `hashes are validated and the right file is picked`() {
        assertThat(Debrid.normalizeHash(hash.uppercase())).isEqualTo(hash)
        assertThat(Debrid.normalizeHash("not-a-hash")).isNull()
        assertThat(Debrid.normalizeHash("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567")).isEqualTo("abcdefghijklmnopqrstuvwxyz234567")
        val files = listOf(DebridFile("1", "/Show/sample.mkv", 50), DebridFile("2", "/Show/S01E02.mkv", 900), DebridFile("3", "/Show/S01E03.mkv", 950), DebridFile("4", "/Show/info.nfo", 5_000))
        assertThat(Debrid.pick(files, null, "S01E02.mkv")!!.id).isEqualTo("2") // the add-on's file name
        assertThat(Debrid.pick(files, 2, null)!!.id).isEqualTo("3") // Stremio's 0-based file index
        assertThat(Debrid.pick(files, 3, null)!!.id).isEqualTo("3") // an index on a non-video file: largest video
        assertThat(Debrid.pick(files, null, null)!!.id).isEqualTo("3")
        assertThat(Debrid.pick(emptyList(), 0, null)).isNull()
    }

    @Test fun `Real-Debrid - add, select the file, wait for it, unrestrict - with the token in the header only`() = runBlocking {
        var infoCalls = 0
        handler = { r ->
            when {
                path(r).endsWith("/torrents/addMagnet") -> ok("""{"id":"T1","uri":"x"}""")
                path(r).endsWith("/torrents/info/T1") -> {
                    infoCalls++
                    if (infoCalls == 1) ok("""{"id":"T1","status":"waiting_files_selection","files":[{"id":1,"path":"/a/sample.mkv","bytes":10,"selected":0},{"id":2,"path":"/a/film.mkv","bytes":900,"selected":0}],"links":[]}""")
                    else ok("""{"id":"T1","status":"downloaded","progress":100,"files":[],"links":["https://real-debrid.com/d/abc"]}""")
                }
                path(r).endsWith("/torrents/selectFiles/T1") -> MockResponse.Builder().code(204).build()
                path(r).endsWith("/unrestrict/link") -> ok("""{"id":"U","download":"https://cdn.example/film.mkv","streamable":1}""")
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val c = RealDebridClient(http, "rd-token", server.url("/rest/1.0/"))
        assertThat(c.cached(listOf(hash))).isNull() // Real-Debrid cannot say in advance
        assertThat(c.resolve(hash, null, null)).isEqualTo("https://cdn.example/film.mkv")
        val add = seen.first { path(it).endsWith("addMagnet") }
        assertThat(add.body!!.utf8()).contains("magnet=magnet%3A%3Fxt%3Durn%3Abtih%3A$hash")
        assertThat(seen.first { path(it).endsWith("selectFiles/T1") }.body!!.utf8()).isEqualTo("files=2")
        assertThat(seen.all { it.headers["Authorization"] == "Bearer rd-token" }).isTrue()
        assertThat(seen.none { it.url.toString().contains("rd-token") }).isTrue()
    }

    @Test fun `Real-Debrid - not cached is reported as fetching, a bad token says so`() = runBlocking {
        handler = { r ->
            when {
                path(r).endsWith("/torrents/addMagnet") -> ok("""{"id":"T2"}""")
                path(r).contains("/torrents/info/") -> ok("""{"id":"T2","status":"downloading","progress":12}""")
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val slow = runCatching { RealDebridClient(http, "t", server.url("/rest/1.0/")).resolve(hash, null, null) }.exceptionOrNull()
        assertThat(slow).isInstanceOf(DebridException::class.java)
        assertThat(slow).hasMessageThat().contains("12%")
        handler = { MockResponse.Builder().code(401).body("""{"error":"bad_token","error_code":8}""").build() }
        assertThat(runCatching { RealDebridClient(http, "t", server.url("/rest/1.0/")).resolve(hash, null, null) }.exceptionOrNull()).hasMessageThat().contains("did not accept")
    }

    @Test fun `TorBox - cache check in batches, create, find the file, request the link`() = runBlocking {
        val other = "fedcba9876543210fedcba9876543210fedcba98"
        handler = { r ->
            when {
                path(r).endsWith("/torrents/checkcached") -> ok("""{"success":true,"error":null,"detail":"ok","data":{"$hash":{"name":"Film","size":900,"hash":"$hash"}}}""")
                path(r).endsWith("/torrents/createtorrent") -> ok("""{"success":true,"detail":"added","data":{"torrent_id":77,"hash":"$hash"}}""")
                path(r).endsWith("/torrents/mylist") -> ok("""{"success":true,"data":{"id":77,"download_present":true,"files":[{"id":0,"name":"Film/sample.mp4","size":10},{"id":1,"name":"Film/Film.2019.mkv","size":900}]}}""")
                path(r).endsWith("/torrents/requestdl") -> ok("""{"success":true,"data":"https://store.torbox.example/dl/Film.mkv"}""")
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val c = TorBoxClient(http, "tb-key", server.url("/v1/api/"))
        assertThat(c.cached(listOf(hash, other))).containsExactly(hash, true, other, false)
        assertThat(c.resolve(hash, null, null)).isEqualTo("https://store.torbox.example/dl/Film.mkv")
        val dl = seen.first { path(it).endsWith("requestdl") }
        assertThat(dl.url.queryParameter("torrent_id")).isEqualTo("77")
        assertThat(dl.url.queryParameter("file_id")).isEqualTo("1")
        assertThat(seen.first { path(it).endsWith("checkcached") }.headers["Authorization"]).isEqualTo("Bearer tb-key")
    }

    @Test fun `TorBox - a refused key and an unready torrent are explained`() = runBlocking {
        handler = { MockResponse.Builder().code(403).body("""{"success":false,"error":"BAD_TOKEN","detail":"The provided token is invalid."}""").build() }
        assertThat(runCatching { TorBoxClient(http, "x", server.url("/v1/api/")).resolve(hash, null, null) }.exceptionOrNull()).hasMessageThat().contains("did not accept")
        handler = { r ->
            when {
                path(r).endsWith("/torrents/createtorrent") -> ok("""{"success":true,"data":{"torrent_id":5}}""")
                path(r).endsWith("/torrents/mylist") -> ok("""{"success":true,"data":{"id":5,"download_present":false,"download_finished":false,"files":[]}}""")
                else -> MockResponse.Builder().code(404).build()
            }
        }
        assertThat(runCatching { TorBoxClient(http, "x", server.url("/v1/api/")).resolve(hash, null, null) }.exceptionOrNull()).hasMessageThat().contains("not ready")
    }

    @Test fun `Premiumize - cache check, direct links when cached, transfer added when not`() = runBlocking {
        var cached = true
        handler = { r ->
            when {
                path(r).endsWith("/cache/check") -> ok("""{"status":"success","response":[true,false],"filename":["Film",null],"filesize":["900",0]}""")
                path(r).endsWith("/transfer/directdl") -> if (cached) ok("""{"status":"success","content":[{"path":"Film/sample.mkv","size":10,"link":"https://pm.example/s"},{"path":"Film/Film.mkv","size":900,"link":"https://pm.example/f"}]}""")
                    else ok("""{"status":"error","message":"content not in cache"}""")
                path(r).endsWith("/transfer/create") -> ok("""{"status":"success","id":"X","name":"Film","type":"torrent"}""")
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val other = "fedcba9876543210fedcba9876543210fedcba98"
        val c = PremiumizeClient(http, "pm-key", server.url("/api/"))
        assertThat(c.cached(listOf(hash, other))).containsExactly(hash, true, other, false)
        assertThat(c.resolve(hash, null, null)).isEqualTo("https://pm.example/f")
        cached = false
        assertThat(runCatching { c.resolve(hash, null, null) }.exceptionOrNull()).hasMessageThat().contains("added to your transfers")
        assertThat(seen.any { path(it).endsWith("/transfer/create") }).isTrue()
    }

    private class Secrets : com.magstrem.core.datastore.SecretStore {
        val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String): String? = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    @Test fun `the repository uses the viewer's key, says what to do without one, and checks the hash`() = runBlocking {
        val secrets = Secrets()
        val vault = com.magstrem.core.data.ByokCredentialStore(secrets, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO), kotlinx.coroutines.Dispatchers.IO)
        vault.awaitLoaded()
        val repo = DebridRepository(vault, http, kotlinx.coroutines.Dispatchers.IO)
        repo.bases = mapOf(DebridProvider.TORBOX to server.url("/v1/api/"))
        assertThat(repo.active()).isNull()
        assertThat(repo.cached(listOf(hash))).isNull()
        assertThat(runCatching { repo.resolve(hash, null, null) }.exceptionOrNull()).hasMessageThat().contains("Settings → API keys")
        assertThat(seen).isEmpty() // nothing sent without a key

        vault.setDebrid(DebridProvider.TORBOX, "tb-key")
        assertThat(repo.active()).isEqualTo(DebridProvider.TORBOX)
        assertThat(vault.state.value.debridMasks[DebridProvider.TORBOX]).isEqualTo("••••-key")
        assertThat(vault.state.value.toString()).doesNotContain("tb-key")
        handler = { r ->
            when {
                path(r).endsWith("/torrents/checkcached") -> ok("""{"success":true,"data":{"$hash":{"name":"Film"}}}""")
                path(r).endsWith("/torrents/createtorrent") -> ok("""{"success":true,"data":{"torrent_id":9}}""")
                path(r).endsWith("/torrents/mylist") -> ok("""{"success":true,"data":{"id":9,"download_finished":true,"files":[{"id":3,"name":"Film.mkv","size":900}]}}""")
                path(r).endsWith("/torrents/requestdl") -> ok("""{"success":true,"data":"https://cdn.torbox.example/Film.mkv"}""")
                else -> MockResponse.Builder().code(404).build()
            }
        }
        assertThat(repo.cached(listOf(hash.uppercase(), "junk"))).containsExactly(hash, true)
        assertThat(repo.resolve(hash, null, null)).isEqualTo("https://cdn.torbox.example/Film.mkv")
        assertThat(runCatching { repo.resolve("nothash", null, null) }.exceptionOrNull()).hasMessageThat().contains("no valid torrent hash")
        // Real-Debrid first when several keys are set.
        vault.setDebrid(DebridProvider.REAL_DEBRID, "rd")
        assertThat(repo.active()).isEqualTo(DebridProvider.REAL_DEBRID)
        Unit
    }
}
