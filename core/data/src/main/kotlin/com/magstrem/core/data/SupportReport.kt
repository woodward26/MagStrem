package com.magstrem.core.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.SupportRedaction
import com.magstrem.core.datastore.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A text file the viewer can hand to someone helping them: what the app and the TV are, how the app is set up,
 * how the sources are doing, and the app's own recent log lines. Written to the app's folder on the TV's storage
 * (no permission needed); the app never sends it anywhere.
 *
 * Everything in it goes through [SupportRedaction]: no playlist or guide addresses, logins, tokens, provider host
 * names, home-network addresses, MAC or e-mail addresses. Playlists are numbered, not named. API keys appear only
 * as "set" or "not set".
 */
@Singleton
class SupportReport @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val playlists: PlaylistRepository,
    private val epg: EpgRepository,
    private val vault: ByokCredentialStore,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Writes the report; [deviceLines] are the decoder and display facts the Diagnostics screen already read. */
    suspend fun write(deviceLines: List<String>): File = withContext(io) {
        val now = System.currentTimeMillis()
        val s = settings.settings.first()
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        fun age(t: Long?) = t?.let { "${(now - it) / 60_000} min ago" } ?: "never"
        val sections = listOf(
            "App" to listOf("MagStrem ${pkg.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pkg)})"),
            "TV" to listOf(
                "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                "ABIs ${Build.SUPPORTED_ABIS.joinToString()}",
                "Memory ${mem.totalMem / (1024 * 1024)} MB, app heap ${am.memoryClass} MB, low-RAM device ${am.isLowRamDevice}",
                "Free app storage ${context.filesDir.usableSpace / (1024 * 1024)} MB",
            ) + deviceLines,
            "Settings" to listOf(
                "Buffer profile ${s.bufferProfile}", "Match refresh rate: live ${s.frameRateMode}, on demand ${s.frameRateModeVod}, 50/60 only ${s.frameRate5060Only}, delay ${s.frameRateSwitchDelayMs} ms",
                "Tunnelled playback ${s.tunneledPlayback}", "Timeshift ${s.timeshiftMinutes} min", "Player for films ${s.vodEngine}",
                "Automatic failover ${s.autoFailover}, group versions ${s.groupVariants}", "Guide days ${s.epgDaysAhead}, guide time correction ${s.epgTimeShiftMinutes} min",
                "SpatialPosters ${if (s.spatialPosters.enabled) "on" else "off"}", "Stop when nobody is watching ${s.autoStopMinutes} min",
            ),
            "Playlists" to playlists.observe().first().mapIndexed { i, p ->
                "Playlist ${i + 1}: ${p.type}, ${p.channelCount} channels, refreshed ${age(p.lastRefreshedAt)}" + (p.lastError?.let { ", last error: $it" } ?: "")
            }.ifEmpty { listOf("none") },
            "Guide sources" to epg.observeSourcesWithStats().first().mapIndexed { i, e ->
                "Guide ${i + 1}: ${if (e.enabled) "on" else "off"}, ${e.programmes ?: "?"} programmes, refreshed ${age(e.lastRefreshedAt)}" + (e.lastError?.let { ", last error: $it" } ?: "")
            }.ifEmpty { listOf("none") },
            "Keys" to vault.state.value.let { k -> listOf("TMDB ${if (k.isTmdbConfigured) "set" else "not set"}", "WeTrakr ${if (k.isWeTrakrConfigured) "set" else "not set"}") },
        )
        val dir = (context.getExternalFilesDir("support") ?: File(context.filesDir, "support")).apply { mkdirs() }
        File(dir, "magstrem-support-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))}.txt").apply { writeText(compose(sections, ownLog())) }
    }

    /** This app's own recent log lines (Android lets an app read only its own). Empty when the TV refuses. */
    private fun ownLog(): List<String> = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", LOG_LINES.toString(), "-v", "time").redirectErrorStream(true).start()
        p.inputStream.bufferedReader().use { it.readLines() }.also { p.destroy() }
    }.getOrDefault(emptyList())

    companion object {
        const val LOG_LINES = 400

        /** The report text: every line cleaned, the log cut to its last [LOG_LINES] lines. */
        fun compose(sections: List<Pair<String, List<String>>>, log: List<String>): String = buildString {
            appendLine("MagStrem support report")
            appendLine("Addresses, logins, provider names and home-network details are removed. Check it before you share it.")
            sections.forEach { (title, lines) ->
                appendLine()
                appendLine("== $title")
                lines.forEach { appendLine(SupportRedaction.line(it)) }
            }
            appendLine()
            appendLine("== Recent log (this app only)")
            if (log.isEmpty()) appendLine("not available on this TV") else log.takeLast(LOG_LINES).forEach { appendLine(SupportRedaction.line(it)) }
        }
    }
}
