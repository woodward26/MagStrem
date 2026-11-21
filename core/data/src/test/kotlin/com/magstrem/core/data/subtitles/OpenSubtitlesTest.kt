package com.magstrem.core.data.subtitles

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenSubtitlesTest {
    private class Secrets : SecretStore {
        val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String): String? = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    private val film = MediaItem(MediaKey(1, "f"), MediaType.MOVIE, "Sintel", year = 2010, tmdbId = 45745, imdbId = "tt1727587")
    private val episode = MediaItem(MediaKey(1, "e"), MediaType.EPISODE, "Pilot", seriesTitle = "Space Patrol", seasonNumber = 1, episodeNumber = 2)
    private val searchBody = """{"total_count":3,"data":[
        {"id":"1","type":"subtitle","attributes":{"language":"en","download_count":120,"hearing_impaired":false,"fps":24.0,"from_trusted":true,"release":"Sintel.2010.1080p","files":[{"file_id":901,"cd_number":1,"file_name":"sintel.en.srt"}]}},
        {"id":"2","type":"subtitle","attributes":{"language":"fr","download_count":900,"hearing_impaired":true,"release":"","files":[{"file_id":902,"file_name":"sintel.fr.srt"}]}},
        {"id":"3","type":"subtitle","attributes":{"language":"de","files":[]}}]}"""
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"
    private lateinit var server: MockWebServer
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile private var downloadCode = 200

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath
                return when {
                    path.endsWith("/subtitles") -> MockResponse.Builder().body(searchBody).build()
                    path.endsWith("/download") && downloadCode != 200 ->
                        MockResponse.Builder().code(downloadCode).body("""{"message":"You have downloaded your allowed 5 subtitles for 24h","remaining":0,"reset_time":"7 hours"}""").build()
                    path.endsWith("/download") -> MockResponse.Builder().body("""{"link":"${server.url("/file/abc.srt").toString().replace("http://", "https://")}","remaining":4,"file_name":"sintel.en.srt"}""").build()
                    else -> MockResponse.Builder().body(srt).build()
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun repo(key: String?): OpenSubtitlesRepository = runBlocking {
        val vault = ByokCredentialStore(Secrets(), CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO)
        vault.awaitLoaded()
        if (key != null) vault.setOpenSubtitles(key)
        // The temporary link is https; the test server answers plain http on the same path.
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            chain.proceed(if (r.url.scheme == "https") r.newBuilder().url(r.url.newBuilder().scheme("http").build()).build() else r)
        }.build()
        OpenSubtitlesRepository(ApplicationProvider.getApplicationContext<Context>(), client, vault, Dispatchers.IO).apply {
            baseUrl = server.url("/api/v1/")
            cacheDir = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "os-test-${System.nanoTime()}")
        }
    }

    @Test fun `search parameters - films by id, episodes by show and numbers, sorted lower-case names`() {
        assertThat(OpenSubtitles.searchParams(film, listOf("FR", "en")).toList()).containsExactly("languages" to "en,fr", "tmdb_id" to "45745", "type" to "movie").inOrder()
        assertThat(OpenSubtitles.searchParams(film.copy(tmdbId = null), emptyList())).containsExactly("imdb_id", "1727587", "type", "movie")
        assertThat(OpenSubtitles.searchParams(film.copy(tmdbId = null, imdbId = null), emptyList())).containsExactly("query", "sintel", "year", "2010")
        assertThat(OpenSubtitles.searchParams(episode, listOf("en"))).containsExactly("languages", "en", "query", "space patrol", "season_number", "1", "episode_number", "2", "type", "episode")
    }

    @Test fun `results are one per file, most downloaded first, entries without files are skipped`() {
        val r = OpenSubtitles.parseSearch(searchBody)
        assertThat(r.map { it.fileId }).containsExactly(902L, 901L).inOrder()
        assertThat(r[0].release).isEqualTo("sintel.fr.srt") // no release name: the file name
        assertThat(r[0].hearingImpaired).isTrue()
        assertThat(r[1].fromTrusted).isTrue()
        assertThat(OpenSubtitles.parseSearch("not json")).isEmpty()
        assertThat(OpenSubtitles.parseDownload("""{"link":"http://insecure/x"}""").link).isNull() // only https links
    }

    @Test fun `search and download send the viewer's key, and a file fetched once comes from the cache after`() = runBlocking {
        val repo = repo("os-key-1234")
        val results = repo.search(film, listOf("en"))
        assertThat(results).hasSize(2)
        val search = requests.first { it.url.encodedPath.endsWith("/subtitles") }
        assertThat(search.headers["Api-Key"]).isEqualTo("os-key-1234")
        assertThat(search.headers["User-Agent"]).startsWith("MagStrem v")
        assertThat(search.url.queryParameter("tmdb_id")).isEqualTo("45745")

        val en = results.first { it.language == "en" }
        val sub = repo.fetch(en)
        assertThat(sub.language).isEqualTo("en")
        assertThat(File(java.net.URI(sub.url)).readText()).isEqualTo(srt)
        val download = requests.first { it.url.encodedPath.endsWith("/download") }
        assertThat(download.body!!.utf8()).isEqualTo("""{"file_id":901}""")
        // The file link itself is fetched without the API key.
        assertThat(requests.first { it.url.encodedPath.startsWith("/file/") }.headers["Api-Key"]).isNull()

        val before = requests.size
        repo.fetch(en) // cached: no download used
        assertThat(requests.size).isEqualTo(before)
    }

    @Test fun `no key, a refused key and the daily limit each say what to do`() = runBlocking {
        val none = runCatching { repo(null).search(film, emptyList()) }.exceptionOrNull()
        assertThat(none).hasMessageThat().contains("API key")
        assertThat(requests).isEmpty() // nothing sent without a key

        val repo = repo("k")
        downloadCode = 406
        val limit = runCatching { repo.fetch(OpenSubtitles.parseSearch(searchBody).first()) }.exceptionOrNull()
        assertThat(limit).isInstanceOf(SubtitleException::class.java)
        assertThat(limit).hasMessageThat().contains("download limit")
        assertThat(limit).hasMessageThat().contains("7 hours")
        downloadCode = 401
        assertThat(runCatching { repo.fetch(OpenSubtitles.parseSearch(searchBody).first()) }.exceptionOrNull()).hasMessageThat().contains("did not accept")
    }
}
