package com.magstrem.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.CaptionProviderKind
import com.magstrem.core.model.CaptionSettings
import com.magstrem.core.playback.AudioChunk
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CaptionProvidersTest {
    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsRepository
    private val secrets = object : SecretStore {
        val map = HashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String) = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    @Before fun setUp() = runBlocking {
        server = MockWebServer().apply { start() }
        settings = SettingsRepository(ApplicationProvider.getApplicationContext<Context>())
    }

    @After fun tearDown() = runBlocking { settings.setCaptions(CaptionSettings()); server.close() }

    @Test fun `no audio is sent without consent for exactly that host`() = runBlocking {
        val providers = CaptionProviders(settings, secrets, OkHttpClient())
        val url = server.url("/v1").toString()
        settings.setCaptions(CaptionSettings(provider = CaptionProviderKind.CLOUD, cloudBaseUrl = url))
        val e = runCatching { providers.current() }.exceptionOrNull()
        assertThat(e).isInstanceOf(CaptionConsentException::class.java)
        assertThat(server.requestCount).isEqualTo(0)

        settings.grantCaptionConsent(server.url("/").host)
        assertThat(providers.current()!!.remoteHost).isEqualTo(server.url("/").host)

        // Changing the address revokes consent.
        settings.setCaptions(settings.current().captions.copy(cloudBaseUrl = "https://other.example/v1"))
        assertThat(settings.current().captions.consentHost).isNull()
        assertThat(runCatching { providers.current() }.exceptionOrNull()).isInstanceOf(CaptionConsentException::class.java)
    }

    @Test fun `transcription request and segment timing`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"text":"Hello there. General Kenobi.","segments":[{"start":0.4,"end":1.6,"text":" Hello there."},{"start":2.0,"end":3.1,"text":" General Kenobi."}]}""").build())
        server.enqueue(MockResponse.Builder().body("""{"text":"Bonjour"}""").build())
        server.enqueue(MockResponse.Builder().code(401).build())
        val t = OpenAiCompatibleTranscriber(OkHttpClient(), CaptionProviders.cloudBase(server.url("/v1").toString())!!, "sk-test", "whisper-1")
        val chunk = AudioChunk(ShortArray(16_000 * 4), startMs = 60_000)
        val segs = t.transcribe(chunk, "en", translateToEnglish = false)
        assertThat(segs.map { it.startMs to it.text }).containsExactly(60_400L to "Hello there.", 62_000L to "General Kenobi.").inOrder()
        val req = server.takeRequest()
        assertThat(req.url.encodedPath).isEqualTo("/v1/audio/transcriptions")
        assertThat(req.headers["Authorization"]).isEqualTo("Bearer sk-test")
        val body = req.body!!.utf8()
        assertThat(body).contains("name=\"model\"")
        assertThat(body).contains("whisper-1")
        assertThat(body).contains("RIFF")

        val fr = t.transcribe(chunk, null, translateToEnglish = true)
        assertThat(fr.single().text).isEqualTo("Bonjour")
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/v1/audio/translations")
        assertThrows(java.io.IOException::class.java) { runBlocking { t.transcribe(chunk, null, false) } }
        Unit
    }
}
