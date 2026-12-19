package com.magstrem.core.data

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import com.magstrem.core.common.Breadcrumbs
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.SupportRedaction
import com.magstrem.core.data.onboarding.PlaylistProbe
import com.magstrem.core.data.onboarding.ProbeResult
import com.magstrem.core.database.PlaylistDao
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.model.PlaylistSourceType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Counts for one playlist, all from the database (no network). */
data class PlaylistHealth(val channels: Int, val withGuide: Int, val catchup: Int, val dead: Int) {
    val missingGuide: Int get() = (channels - withGuide).coerceAtLeast(0)
}

/** One diagnostics step: what was checked and what came back, with the real error when it failed. */
data class DiagnosticStep(val name: String, val ok: Boolean?, val detail: String)

/**
 * Provider Health: per-playlist counts from one cached query (60 s; opening the screen makes no network call),
 * the six-step "Run diagnostics", and the support bundle export. Nothing here shows or writes a login, an address
 * or a stream URL: details pass through [SupportRedaction].
 */
@Singleton
class ProviderHealthRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val playlistDao: PlaylistDao,
    private val playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val secrets: SecretStore,
    private val probe: PlaylistProbe,
    private val crashes: CrashRecorder,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val cache = ConcurrentHashMap<Long, Pair<Long, PlaylistHealth>>()
    private val catchupSample = ConcurrentHashMap<Long, String>()

    suspend fun health(playlistId: Long, now: Long = System.currentTimeMillis()): PlaylistHealth = withContext(io) {
        cache[playlistId]?.takeIf { now - it.first < CACHE_MS }?.second?.let { return@withContext it }
        val row = playlistDao.health(playlistId)
        row.catchupSample?.let { catchupSample[playlistId] = it } ?: catchupSample.remove(playlistId)
        PlaylistHealth(row.channels, row.withGuide, row.catchup, row.dead).also { cache[playlistId] = now to it }
    }

    fun invalidate(playlistId: Long? = null) { if (playlistId == null) cache.clear() else cache.remove(playlistId) }

    /** The six checks, in order; each reports the actual error. [onStep] sees each result as it arrives. */
    suspend fun runDiagnostics(playlistId: Long, onStep: (DiagnosticStep) -> Unit = {}): List<DiagnosticStep> = withContext(io) {
        val p = playlistDao.get(playlistId)
        val type = p?.type?.let { runCatching { PlaylistSourceType.valueOf(it) }.getOrNull() }
        val address = when (type) {
            PlaylistSourceType.XTREAM -> secrets.get(SecretKeys.xtreamServer(playlistId))
            else -> secrets.get(SecretKeys.m3uUrl(playlistId))
        }
        val steps = mutableListOf<DiagnosticStep>()
        fun add(s: DiagnosticStep) { val clean = s.copy(detail = SupportRedaction.line(s.detail)); steps += clean; onStep(clean) }

        // 1. Network: the provider's name resolves and its server answers.
        val url = address?.let { (if ("://" in it) it else "http://$it").toHttpUrlOrNull() }
        add(
            if (url == null) DiagnosticStep("Network", false, "No address stored for this playlist")
            else runCatching { InetAddress.getAllByName(url.host); probe.reachable(url.toString()) }.fold(
                { code -> DiagnosticStep("Network", true, "Server answered (HTTP $code)") },
                { DiagnosticStep("Network", false, com.magstrem.core.data.onboarding.PlaylistDetector.describe(it)) },
            ),
        )
        // 2. Playlist: signs in (Xtream) or reads the start of the list (M3U).
        add(
            when {
                address == null -> DiagnosticStep("Playlist", false, "No address stored for this playlist")
                type == PlaylistSourceType.XTREAM -> probe.xtream(address, secrets.get(SecretKeys.xtreamUser(playlistId)).orEmpty(), secrets.get(SecretKeys.xtreamPass(playlistId)).orEmpty()).toStep("Playlist")
                else -> probe.m3u(address, p?.userAgent).toStep("Playlist")
            },
        )
        // 3. Guide: the start of the guide file is XMLTV.
        add(epg.guideUrlFor(playlistId)?.let { probe.epg(it).toStep("Guide") } ?: DiagnosticStep("Guide", null, "No guide address for this playlist"))
        // 4. Catch-up: an archive address can be built for a programme an hour ago on a channel that has one.
        health(playlistId, now = 0) // fresh counts and sample
        val sample = catchupSample[playlistId]
        add(
            if (sample == null) DiagnosticStep("Catch-up", null, "No channel in this playlist offers catch-up")
            else runCatching { val now = System.currentTimeMillis(); channels.catchupStream(playlistId, sample, now - 2 * HOUR, now - HOUR) }.fold(
                { DiagnosticStep("Catch-up", true, "Archive address built for a programme an hour ago") },
                { DiagnosticStep("Catch-up", false, it.message ?: it.javaClass.simpleName) },
            ),
        )
        // 5. Storage: the app can write (recordings, timeshift, logs).
        add(
            runCatching { File(context.cacheDir, "diag-${System.nanoTime()}").apply { writeBytes(ByteArray(64 * 1024)); delete() } }.fold(
                { DiagnosticStep("Storage", true, "${context.filesDir.usableSpace / (1024 * 1024)} MB free") },
                { DiagnosticStep("Storage", false, "Cannot write: ${it.message}") },
            ),
        )
        // 6. Decoders: HEVC and AV1, as this TV reports them.
        add(runCatching { codecs() }.fold({ DiagnosticStep("Decoders", true, it) }, { DiagnosticStep("Decoders", false, it.message ?: "Could not read decoders") }))
        steps
    }

    private fun codecs(): String {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
        fun has(mime: String) = infos.any { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
        return "HEVC ${if (has("video/hevc")) "yes" else "no"}\u2003AV1 ${if (has("video/av01")) "yes" else "no"}"
    }

    private fun ProbeResult.toStep(name: String) = when (this) {
        is ProbeResult.Ok -> DiagnosticStep(name, true, summary)
        is ProbeResult.Failed -> DiagnosticStep(name, false, message)
    }

    /**
     * The support bundle: a zip with health.json, logs.txt and device.json, every value cleaned (no logins,
     * addresses, provider names or stream URLs). Saved in the app's own folder; the screen says where.
     */
    suspend fun exportBundle(now: Long = System.currentTimeMillis()): File = withContext(io) {
        val list = playlists.observe().first()
        val health = buildString {
            append("{\"generatedAt\":").append(now).append(",\"playlists\":[")
            list.forEachIndexed { i, p ->
                val h = health(p.id, now)
                if (i > 0) append(',')
                append("{\"index\":").append(i + 1).append(",\"type\":\"").append(p.type.name).append('"')
                append(",\"lastRefreshedAt\":").append(p.lastRefreshedAt ?: "null").append(",\"refreshHours\":").append(p.autoRefreshHours)
                append(",\"channels\":").append(h.channels).append(",\"withGuide\":").append(h.withGuide)
                append(",\"catchup\":").append(h.catchup).append(",\"flaggedDead\":").append(h.dead)
                append(",\"lastError\":").append(p.lastError?.let { json(SupportRedaction.line(it)) } ?: "null").append('}')
            }
            append("]}")
        }
        val logs = buildString {
            appendLine("== Recent events")
            Breadcrumbs.snapshot().forEach { appendLine(SupportRedaction.line(it)) }
            crashes.recentLogs().forEachIndexed { i, log -> appendLine(); appendLine("== Crash ${i + 1}"); log.lineSequence().forEach { appendLine(SupportRedaction.line(it)) } }
        }
        val device = "{\"manufacturer\":${json(Build.MANUFACTURER)},\"model\":${json(Build.MODEL)},\"android\":${json(Build.VERSION.RELEASE)},\"sdk\":${Build.VERSION.SDK_INT}}"
        val dir = (context.getExternalFilesDir("support") ?: File(context.filesDir, "support")).apply { mkdirs() }
        val file = File(dir, "magstrem-health-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))}.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, text) in listOf("health.json" to health, "logs.txt" to logs, "device.json" to device)) {
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
            }
        }
        file
    }

    private fun json(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    private companion object {
        const val CACHE_MS = 60_000L
        const val HOUR = 3_600_000L
    }
}
