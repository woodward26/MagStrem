package com.magstrem.core.data.wetrakr

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.data.KeyStatus
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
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
import java.util.concurrent.CopyOnWriteArrayList

private class Secrets : SecretStore {
    val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    override suspend fun put(key: String, value: String) { map[key] = value }
    override suspend fun get(key: String): String? = map[key]
    override suspend fun remove(key: String) { map.remove(key) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WeTrakrRepositoryTest {
    private lateinit var db: MagStremDatabase
    private val server = MockWebServer()
    private val received = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile private var scrobbleCode = 201
    private val secrets = Secrets()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var vault: ByokCredentialStore
    private lateinit var repo: WeTrakrRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), MagStremDatabase::class.java).allowMainThreadQueries().build()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                received += request
                val path = request.url.encodedPath
                return when {
                    path == "/movies/126" -> if (request.headers["wetrakr-api-key"] == "good-key") MockResponse.Builder().body("{}").build() else MockResponse.Builder().code(401).body("{}").build()
                    path.startsWith("/scrobble/") -> MockResponse.Builder().code(scrobbleCode).body("{}").build()
                    path == "/oauth/device/code" -> MockResponse.Builder().body("""{"device_code":"d","user_code":"ABC123","verification_url":"https://wetrakr.com/activate","expires_in":600,"interval":5}""").build()
                    path == "/oauth/device/token" -> MockResponse.Builder().body("""{"access_token":"acc","refresh_token":"ref","expires_in":604800}""").build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        vault = ByokCredentialStore(secrets, scope, Dispatchers.IO)
        repo = WeTrakrRepository(ApplicationProvider.getApplicationContext(), OkHttpClient(), vault, db.weTrakrDao(), WeTrakrEndpoints(server.url("/")), scope, Dispatchers.IO)
    }

    @After fun tearDown() { db.close(); server.close() }

    private val film = MediaItem(MediaKey(1, "f1"), MediaType.MOVIE, "Dune", year = 2021, tmdbId = 438631, imdbId = "tt1160419")

    /** Plays the film long enough to start, then stops: one start and one stop in the queue. */
    private fun watch(session: WeTrakrRepository.ScrobbleSession) {
        repeat(12) { session.tick(true, it * 1000L, 3_600_000, nowMs = it * 1000L) }
        session.stop(3_000_000, 3_600_000)
    }

    private suspend fun queued(n: Int) { repeat(500) { if (repo.queued.first() == n) return; delay(20) }; assertThat(repo.queued.first()).isEqualTo(n) }

    @Test fun `scrobbles wait in the queue until WeTrakr is set up, then go in order`() = runBlocking<Unit> {
        val session = repo.session(film, null)!!
        watch(session)
        queued(2)
        // No app key, no account: nothing is sent and the queue stays.
        assertThat(repo.flush()).isEqualTo(FlushResult.PAUSED)
        assertThat(received.none { it.url.encodedPath.startsWith("/scrobble") }).isTrue()

        // An app key WeTrakr does not know is not saved.
        assertThat(repo.testAppKey("bad-key").let { it.ok to it.invalid }).isEqualTo(false to true)
        assertThat(vault.state.value.hasWeTrakrAppKey).isFalse()
        // A good one is, and the TV signs in with the device code.
        assertThat(repo.testAppKey("good-key").ok).isTrue()
        assertThat(vault.state.value.weTrakrAppKeyMask).isEqualTo("••••-key")
        val code = repo.startSignIn()
        assertThat(code.userCode).isEqualTo("ABC123")
        assertThat(repo.pollSignIn(code)).isEqualTo(SignInStep.SignedIn)
        assertThat(vault.state.value.isWeTrakrConfigured).isTrue()
        assertThat(vault.state.value.weTrakrStatus).isEqualTo(KeyStatus.CONNECTED)

        assertThat(repo.flush()).isEqualTo(FlushResult.DONE)
        val sent = received.filter { it.url.encodedPath.startsWith("/scrobble") }
        assertThat(sent.map { it.url.encodedPath }).containsExactly("/scrobble/start", "/scrobble/stop").inOrder()
        assertThat(sent.first().headers["Authorization"]).isEqualTo("Bearer acc")
        assertThat(sent.first().headers["wetrakr-api-key"]).isEqualTo("good-key")
        assertThat(sent.last().body!!.utf8()).contains("\"imdb\":\"tt1160419\"")
        queued(0)
    }

    @Test fun `server trouble keeps the event for later, and clearing forgets everything`() = runBlocking<Unit> {
        repo.testAppKey("good-key")
        repo.pollSignIn(repo.startSignIn())
        scrobbleCode = 503
        watch(repo.session(film, null)!!)
        queued(2)
        assertThat(repo.flush()).isEqualTo(FlushResult.RETRY_LATER)
        queued(2)
        scrobbleCode = 201
        assertThat(repo.flush()).isEqualTo(FlushResult.DONE)
        queued(0)

        watch(repo.session(film, null)!!)
        queued(2)
        repo.clearAll()
        assertThat(vault.state.value.hasWeTrakrAppKey).isFalse()
        assertThat(secrets.map.keys.none { it.startsWith("byok:wetrakr") }).isTrue()
        queued(0)
    }

    @Test fun `offline evening - events wait, then one start and one stop go out, and a retry sends nothing twice`() = runBlocking<Unit> {
        repo.testAppKey("good-key")
        repo.pollSignIn(repo.startSignIn())
        // The network is down while the film is watched, paused twice and finished.
        scrobbleCode = 503
        val session = repo.session(film, null)!!
        repeat(12) { session.tick(true, it * 1000L, 3_600_000, nowMs = it * 1000L) }                 // start
        session.tick(false, 600_000, 3_600_000, nowMs = 600_000)                                      // pause
        repeat(3) { session.tick(true, 600_000 + it * 1000L, 3_600_000, nowMs = 700_000 + it * 1000L) } // resume
        session.tick(false, 1_800_000, 3_600_000, nowMs = 1_900_000)                                  // pause
        repeat(3) { session.tick(true, 1_800_000 + it * 1000L, 3_600_000, nowMs = 2_000_000 + it * 1000L) }
        session.stop(3_500_000, 3_600_000)
        session.stop(3_500_000, 3_600_000) // leaving the screen after the end: no second stop
        queued(6)
        assertThat(repo.flush()).isEqualTo(FlushResult.RETRY_LATER)
        val refused = received.count { it.url.encodedPath.startsWith("/scrobble") }
        assertThat(refused).isEqualTo(1) // the first event was tried, the queue waits behind it
        queued(2) // what was between the first and the last event is no longer worth sending

        // Back online: the worker and an in-app flush may run at the same moment; each event still goes once.
        scrobbleCode = 201
        val results = listOf(async { repo.flush() }, async { repo.flush() }).awaitAll()
        assertThat(results.toSet()).containsExactly(FlushResult.DONE)
        val sent = received.filter { it.url.encodedPath.startsWith("/scrobble") }.drop(refused)
        assertThat(sent.map { it.url.encodedPath }).containsExactly("/scrobble/start", "/scrobble/stop").inOrder()
        queued(0)
        assertThat(repo.flush()).isEqualTo(FlushResult.DONE)
        assertThat(received.count { it.url.encodedPath.startsWith("/scrobble") }).isEqualTo(refused + 2)
    }

    @Test fun `live TV, catch-up and recordings are never scrobbled`() {
        assertThat(repo.session(MediaItem(MediaKey(MediaKey.CATCHUP_SOURCE, "1:0:1:x"), MediaType.VIDEO, "News"), null)).isNull()
        val episodeNoNumbers = MediaItem(MediaKey(1, "e"), MediaType.EPISODE, "Pilot", seriesTitle = "Show")
        assertThat(repo.session(episodeNoNumbers, null)).isNull()
        assertThat(repo.session(episodeNoNumbers.copy(seasonNumber = 1, episodeNumber = 1), null)).isNotNull()
    }
}
