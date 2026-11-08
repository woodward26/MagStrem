package com.magstrem.core.data

import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.CaptionProviderKind
import com.magstrem.core.playback.AudioChunk
import com.magstrem.core.playback.CaptionSegment
import com.magstrem.core.playback.TranscriptionProvider
import com.magstrem.core.playback.WavEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

class CaptionConsentException(val host: String) : SecurityException("Captions would send audio to $host; consent is required first")

/**
 * OpenAI-compatible speech-to-text (`POST {base}/audio/transcriptions`, or `/audio/translations` for English
 * output): works with OpenAI, Groq and self-hosted Whisper servers (faster-whisper-server, LocalAI…).
 * Each speech chunk is sent as a 16 kHz mono WAV. Never constructed without consent (see [CaptionProviders]).
 */
class OpenAiCompatibleTranscriber(
    private val http: OkHttpClient,
    private val base: HttpUrl,
    private val apiKey: String?,
    private val model: String,
) : TranscriptionProvider {
    override val name = "Transcription service (${base.host})"
    override val remoteHost: String = base.host
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun transcribe(chunk: AudioChunk, language: String?, translateToEnglish: Boolean): List<CaptionSegment> {
        val path = if (translateToEnglish) "audio/translations" else "audio/transcriptions"
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "chunk.wav", WavEncoder.encode(chunk.samples).toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("timestamp_granularities[]", "segment")
            .apply { if (!language.isNullOrBlank() && !translateToEnglish) addFormDataPart("language", language) }
            .build()
        val req = Request.Builder().url(base.newBuilder().addPathSegments(path).build()).post(body)
            .apply { apiKey?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }.build()
        val text = http.newCall(req).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw IOException("The transcription service rejected the API key (HTTP ${r.code})")
            if (!r.isSuccessful) throw IOException("Transcription service returned HTTP ${r.code}")
            r.body.string()
        }
        return parse(text, chunk)
    }

    internal fun parse(text: String, chunk: AudioChunk): List<CaptionSegment> {
        val o = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw IOException("Unexpected transcription response")
        val segs = (o["segments"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty().mapNotNull { s ->
            val t = (s["text"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val start = (s["start"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val end = (s["end"] as? JsonPrimitive)?.doubleOrNull ?: start
            CaptionSegment(chunk.startMs + (start * 1000).toLong(), chunk.startMs + (end * 1000).toLong().coerceAtMost(chunk.durationMs), t)
        }
        if (segs.isNotEmpty()) return segs
        val whole = (o["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return if (whole.isEmpty()) emptyList() else listOf(CaptionSegment(chunk.startMs, chunk.startMs + chunk.durationMs, whole))
    }
}

/**
 * Builds the caption provider the user configured. The consent rule is enforced here, in one place: a
 * cloud provider is only created when the recorded consent host equals the configured service's host.
 */
@Singleton
class CaptionProviders @Inject constructor(
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val http: OkHttpClient,
) {
    /** On-device provider factory supplied by the player layer (it needs Android's recogniser). */
    var onDevice: (() -> TranscriptionProvider?)? = null

    suspend fun current(): TranscriptionProvider? {
        val c = settings.current().captions
        return when (c.provider) {
            CaptionProviderKind.OFF -> null
            CaptionProviderKind.ON_DEVICE -> onDevice?.invoke()
            CaptionProviderKind.CLOUD -> {
                val base = cloudBase(c.cloudBaseUrl) ?: throw IOException("Set the transcription service address in Settings")
                if (c.consentHost != base.host) throw CaptionConsentException(base.host)
                OpenAiCompatibleTranscriber(http, base, secrets.get(KEY), c.cloudModel.ifBlank { "whisper-1" })
            }
        }
    }

    suspend fun setApiKey(key: String?) { if (key.isNullOrBlank()) secrets.remove(KEY) else secrets.put(KEY, key.trim()) }
    suspend fun hasApiKey(): Boolean = secrets.get(KEY) != null

    companion object {
        private const val KEY = "captions:apikey"

        /** Host audio would be sent to for [url], or null when the address is not a valid http(s) URL. */
        fun hostOf(url: String): String? = cloudBase(url)?.host

        /** "https://api.openai.com/v1", "http://192.168.1.20:8000/v1"; http(s) only. */
        fun cloudBase(url: String): HttpUrl? = url.trim().trimEnd('/').toHttpUrlOrNull()?.takeIf { it.scheme == "https" || it.scheme == "http" }
            ?.let { u -> u.newBuilder().build().let { if (it.encodedPath.endsWith("/")) it else it.newBuilder().addPathSegment("").build() } }
    }
}
