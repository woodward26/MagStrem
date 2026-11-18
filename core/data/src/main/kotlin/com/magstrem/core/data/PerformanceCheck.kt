package com.magstrem.core.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.view.Choreographer
import androidx.room.Room
import androidx.room.RoomDatabase
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.CategoryEntity
import com.magstrem.core.database.EpgChannelEntity
import com.magstrem.core.database.EpgSourceEntity
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.database.PlaylistEntity
import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.PlaylistEntry
import com.magstrem.core.nativecore.NativeBridge
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Measures, on this TV, how long reading a large playlist and a large guide takes, and what share of a refresh the
 * reading is (against writing the result to the database), with the heap used and how smooth the screen stayed.
 *
 * Everything is made up and stays on the TV: a playlist and an XMLTV guide are generated into the app's cache, read by
 * the app's own parsers, and written through the app's own batching and row mapping into a scratch copy of the app's
 * database (deleted afterwards; the viewer's playlists and guide are never touched). The report is shown on screen and
 * saved as a text file in the app's files folder. Nothing is sent anywhere.
 */
@Singleton
class PerformanceCheck @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val playlistParser: PlaylistParser,
    private val xmltvParser: XmltvParser,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    // The Kotlin readers, measured against the app's (native when the library loaded, see NativeBridge).
    private val kotlinPlaylists = PlaylistParser(useNative = false) { android.util.Xml.newPullParser() }
    private val kotlinGuides = XmltvParser(useNative = false) { android.util.Xml.newPullParser() }

    enum class Size(val label: String, val channels: Int, val programmes: Int) {
        /** About 20,000 M3U lines and a 10 MB guide: a minute or so on a slow TV. */
        QUICK("Quick", 10_000, 30_000),
        /** The sizes in question: a 100,000-line M3U (50,000 channels) and a ~50 MB guide. */
        FULL("Full", 50_000, 150_000),
    }

    data class Stage(
        val name: String,
        val items: Int,
        val millis: Long,
        /** Most heap in use during the stage, above what was in use when it started. */
        val peakHeapMb: Double,
        val gcCount: Long?,
        val gcBlockingMs: Long?,
        val frames: Int,
        /** Frames that took longer than 1.5 refresh periods to come (the screen visibly stuttered). */
        val slowFrames: Int,
        val worstFrameMs: Double,
    ) {
        val perSecond: Long get() = if (millis > 0) items * 1000L / millis else 0
    }

    data class Report(
        val label: String,
        val device: List<Pair<String, String>>,
        val inputs: List<Pair<String, String>>,
        val stages: List<Stage>,
        val idle: Stage,
        val file: File?,
    ) {
        private fun stage(n: String) = stages.firstOrNull { it.name == n }

        /** Reading's share of a whole playlist / guide refresh (read + database), in percent. */
        val playlistParseShare: Int? get() = share(stage(M3U_NATIVE) ?: stage(M3U_PARSE), stage(M3U_REFRESH))
        val guideParseShare: Int? get() = share(stage(XMLTV_NATIVE) ?: stage(XMLTV_PARSE), stage(XMLTV_REFRESH))

        /** How many times faster the native reader is than the Kotlin one (null when native did not run). */
        val playlistSpeedup: Double? get() = speedup(stage(M3U_PARSE), stage(M3U_NATIVE))
        val guideSpeedup: Double? get() = speedup(stage(XMLTV_PARSE), stage(XMLTV_NATIVE))
        private fun speedup(kotlin: Stage?, native: Stage?) = if (kotlin != null && native != null && native.millis > 0) kotlin.millis.toDouble() / native.millis else null
        private fun share(parse: Stage?, all: Stage?) = if (parse != null && all != null && all.millis > 0) (parse.millis * 100 / all.millis).toInt().coerceAtMost(100) else null

        fun text(): String = buildString {
            appendLine("MagStrem AI performance check ($label)")
            appendLine("Generated ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())}")
            appendLine()
            device.forEach { (k, v) -> appendLine("$k: $v") }
            appendLine()
            inputs.forEach { (k, v) -> appendLine("$k: $v") }
            appendLine()
            appendLine("stage | items | time | per second | peak heap | GCs (blocking ms) | frames (slow, worst)")
            (listOf(idle) + stages).forEach { s ->
                appendLine("${s.name} | ${s.items} | ${s.millis} ms | ${s.perSecond}/s | ${"%.1f".format(Locale.US, s.peakHeapMb)} MB | ${s.gcCount ?: "?"} (${s.gcBlockingMs ?: "?"}) | ${s.frames} (${s.slowFrames}, ${"%.0f".format(Locale.US, s.worstFrameMs)} ms)")
            }
            appendLine()
            playlistParseShare?.let { appendLine("Reading is $it% of a playlist refresh (the rest is writing to the database).") }
            guideParseShare?.let { appendLine("Reading is $it% of a guide refresh (the rest is writing to the database).") }
            playlistSpeedup?.let { appendLine("The native playlist reader is ${"%.1f".format(Locale.US, it)}x the Kotlin one.") }
            guideSpeedup?.let { appendLine("The native guide reader is ${"%.1f".format(Locale.US, it)}x the Kotlin one.") }
        }
    }

    /** Runs the check; [progress] gets one line per step. Takes from seconds (Quick, fast TV) to minutes. */
    suspend fun run(size: Size, progress: (String) -> Unit = {}): Report = run(size.label, size.channels, size.programmes, progress)

    internal suspend fun run(label: String, channelCount: Int, programmeCount: Int, progress: (String) -> Unit = {}): Report = withContext(io) {
        val dir = File(context.cacheDir, "perf-check").apply { deleteRecursively(); mkdirs() }
        val dbName = "perf-check.db"
        context.deleteDatabase(dbName)
        try {
            progress("Making a ${"%,d".format(channelCount)}-channel playlist and a ${"%,d".format(programmeCount)}-programme guide…")
            val now = System.currentTimeMillis()
            val m3u = File(dir, "playlist.m3u").also { writeM3u(it, channelCount) }
            val xml = File(dir, "guide.xml").also { writeXmltv(it, programmeCount, now) }
            val window = XmltvParser.Window(now - DAY_MS, now + 7 * DAY_MS)
            val inputs = listOf(
                "Playlist" to "${"%,d".format(channelCount)} channels, ${"%,d".format(lines(channelCount))} lines, ${mb(m3u.length())} MB",
                "Guide" to "${"%,d".format(programmeCount)} programmes on ${"%,d".format(guideChannels(programmeCount))} channels, ${mb(xml.length())} MB",
            )

            progress("Measuring the screen at rest…")
            val idle = measure("idle (screen only)", { 0 }) { delay(2_000); 0 }

            val stages = ArrayList<Stage>()
            val native = NativeBridge.available
            progress("Reading the playlist with the Kotlin reader…")
            stages += measure(M3U_PARSE, { it }) {
                var n = 0
                m3u.inputStream().buffered(BUFFER).use { kotlinPlaylists.parse(it, "perf.m3u") { n++ } }
                n
            }
            if (native) {
                progress("Reading the playlist with the native reader…")
                stages += measure(M3U_NATIVE, { it }) {
                    var n = 0
                    m3u.inputStream().buffered(BUFFER).use { playlistParser.parse(it, "perf.m3u") { n++ } }
                    n
                }
            }
            val db = Room.databaseBuilder(context, MagStremDatabase::class.java, dbName)
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
            try {
                progress("Reading the playlist and writing it to a scratch database (as a refresh does)…")
                stages += measure(M3U_REFRESH, { it }) { ingestPlaylist(db, m3u) }
                progress("Reading the guide with the Kotlin reader…")
                stages += measure(XMLTV_PARSE, { it }) {
                    var n = 0
                    xml.inputStream().buffered(BUFFER).use { kotlinGuides.parse(it, window, onChannel = {}, onProgramme = { n++ }) }
                    n
                }
                if (native) {
                    progress("Reading the guide with the native reader…")
                    stages += measure(XMLTV_NATIVE, { it }) {
                        var n = 0
                        xml.inputStream().buffered(BUFFER).use { xmltvParser.parse(it, window, onChannel = {}, onProgramme = { n++ }) }
                        n
                    }
                }
                progress("Reading the guide and writing it to a scratch database (as a refresh does)…")
                stages += measure(XMLTV_REFRESH, { it }) { ingestGuide(db, xml, window) }
            } finally {
                db.close()
                context.deleteDatabase(dbName)
            }
            val report = Report(label, deviceInfo(), inputs, stages, idle, null)
            val out = runCatching {
                val folder = File(context.getExternalFilesDir(null) ?: context.filesDir, "perf-check").apply { mkdirs() }
                File(folder, "report-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.txt").apply { writeText(report.text()) }
            }.getOrNull()
            progress("Done.")
            report.copy(file = out)
        } finally {
            dir.deleteRecursively()
            context.deleteDatabase(dbName)
        }
    }

    // ---------------- the work, as the app's refresh does it ----------------

    private suspend fun ingestPlaylist(db: MagStremDatabase, m3u: File): Int {
        val playlistId = db.playlistDao().insert(PlaylistEntity(name = "perf", type = "M3U", epgUrlHint = null, userAgent = null, autoRefreshHours = 0, lastRefreshedAt = null, lastError = null, createdAt = 0))
        val dao = db.channelDao()
        val categories = HashMap<String, Long>()
        val seen = HashMap<String, Int>()
        var index = 0
        val report = m3u.inputStream().buffered(BUFFER).use { stream ->
            pipeBatched<PlaylistEntry, com.magstrem.core.model.ParseReport>(
                produce = { emit -> playlistParser.parse(stream, "perf.m3u", emit) },
                consume = { batch ->
                    val rows = batch.map { e ->
                        val group = e.group?.trim()?.ifEmpty { null } ?: "Uncategorised"
                        val categoryId = categories[group] ?: dao.insertCategory(CategoryEntity(playlistId = playlistId, generation = 1, remoteId = group, name = group, sortOrder = categories.size)).also { categories[group] = it }
                        index++
                        val key = "${e.tvgId.orEmpty()}|${e.title}|$group"
                        val occurrence = seen.merge(key, 1, Int::plus)!!
                        e.toEntity(playlistId, 1, if (occurrence == 1) key else "$key#$occurrence", categoryId, index)
                    }
                    dao.insertChannels(rows)
                },
            )
        }
        return report.entryCount
    }

    private suspend fun ingestGuide(db: MagStremDatabase, xml: File, window: XmltvParser.Window): Int {
        val dao = db.epgDao()
        val sourceId = dao.insertSource(EpgSourceEntity(name = "perf", url = null, playlistId = null))
        val report = xml.inputStream().buffered(BUFFER).use { stream ->
            pipeBatched<Any, XmltvParser.Report>(
                batchSize = 1_000,
                produce = { emit -> xmltvParser.parse(stream, window, 0, null, emit, emit) },
                consume = { batch ->
                    val channels = batch.filterIsInstance<EpgChannel>()
                    val programmes = batch.filterIsInstance<EpgProgramme>()
                    if (channels.isNotEmpty()) dao.insertChannels(channels.distinctBy { it.id }.map { EpgChannelEntity(sourceId, it.id, 1, it.displayNames.joinToString("\n"), it.iconUrl) })
                    if (programmes.isNotEmpty()) dao.insertProgrammes(programmes.map { it.toEntity(sourceId, 1) })
                },
            )
        }
        return report.programmes
    }

    // ---------------- measuring ----------------

    /**
     * Times [work] (on this dispatcher, off the main thread, like a refresh) while sampling the heap every 20 ms and
     * counting the frames the main thread produced (an animation is on screen while the check runs).
     */
    private suspend fun measure(name: String, items: (Int) -> Int, work: suspend () -> Int): Stage = coroutineScope {
        System.gc()
        delay(150)
        val rt = Runtime.getRuntime()
        val base = rt.totalMemory() - rt.freeMemory()
        val peak = AtomicLong(base)
        val sampler = launch(Dispatchers.Default) {
            while (isActive) {
                peak.accumulateAndGet(rt.totalMemory() - rt.freeMemory(), ::maxOf)
                delay(20)
            }
        }
        val frames = FrameWatch.start(framePeriodNanos())
        val gc0 = runtimeStat("art.gc.gc-count")
        val gcMs0 = runtimeStat("art.gc.blocking-gc-time")
        val t0 = System.nanoTime()
        val n = work()
        val ms = (System.nanoTime() - t0) / 1_000_000
        val f = frames.stop()
        sampler.cancel()
        peak.accumulateAndGet(rt.totalMemory() - rt.freeMemory(), ::maxOf)
        val gc1 = runtimeStat("art.gc.gc-count")
        val gcMs1 = runtimeStat("art.gc.blocking-gc-time")
        Stage(
            name, items(n), ms, (peak.get() - base).coerceAtLeast(0) / 1_048_576.0,
            if (gc0 != null && gc1 != null) gc1 - gc0 else null, if (gcMs0 != null && gcMs1 != null) gcMs1 - gcMs0 else null,
            f.frames, f.slow, f.worstMs,
        )
    }

    /** The screen's frame period (TVs often run at 50 Hz); 60 Hz when it cannot be read. */
    private fun framePeriodNanos(): Long {
        val hz = runCatching {
            context.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate
        }.getOrNull()?.takeIf { it in 20f..240f } ?: 60f
        return (1_000_000_000L / hz).toLong()
    }

    private fun runtimeStat(key: String): Long? = runCatching { Debug.getRuntimeStat(key)?.toLongOrNull() }.getOrNull()

    /** Frame intervals on the main thread, from Choreographer, between [start] and [stop]. */
    private class FrameWatch private constructor(private val periodNanos: Long) : Choreographer.FrameCallback {
        data class Frames(val frames: Int, val slow: Int, val worstMs: Double)

        @Volatile private var running = true
        private var last = 0L
        private var count = 0
        private var slow = 0
        private var worst = 0L

        override fun doFrame(frameTimeNanos: Long) {
            // Only frames that moved time on count (a test clock can fire several callbacks at one instant).
            if (last != 0L && frameTimeNanos > last) {
                val d = frameTimeNanos - last
                count++
                if (d > periodNanos * 3 / 2) slow++
                if (d > worst) worst = d
            }
            last = frameTimeNanos
            if (running) Choreographer.getInstance().postFrameCallback(this)
        }

        suspend fun stop(): Frames = withContext(Dispatchers.Main) {
            running = false
            Frames(count, slow, worst / 1_000_000.0)
        }

        companion object {
            suspend fun start(periodNanos: Long): FrameWatch = withContext(Dispatchers.Main) {
                FrameWatch(periodNanos).also { Choreographer.getInstance().postFrameCallback(it) }
            }
        }
    }

    private fun deviceInfo(): List<Pair<String, String>> {
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        return listOfNotNull(
            "Device" to "${Build.MANUFACTURER} ${Build.MODEL}",
            if (Build.VERSION.SDK_INT >= 31) "Chip" to "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else null,
            "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "CPU cores" to Runtime.getRuntime().availableProcessors().toString(),
            "ABIs" to Build.SUPPORTED_ABIS.joinToString(", "),
            "RAM" to "${mb(mem.totalMem)} MB" + (if (am?.isLowRamDevice == true) " (low-RAM device)" else ""),
            "Native readers" to (NativeBridge.unavailableReason?.let { "not in use: $it" } ?: "in use"),
            "Screen" to "${"%.0f".format(Locale.US, 1_000_000_000.0 / framePeriodNanos())} Hz",
            "App heap limit" to "${mb(Runtime.getRuntime().maxMemory())} MB (memory class ${am?.memoryClass ?: "?"} MB, large ${am?.largeMemoryClass ?: "?"} MB)",
        )
    }

    // ---------------- made-up inputs ----------------

    private fun writeM3u(f: File, channels: Int) = f.bufferedWriter(Charsets.UTF_8, BUFFER).use { w ->
        w.write("#EXTM3U url-tvg=\"http://example.invalid/guide.xml\"\n")
        for (i in 0 until channels) {
            val group = GROUPS[i % GROUPS.size]
            w.write("#EXTINF:-1 tvg-id=\"ch$i.example\" tvg-name=\"Channel $i\" tvg-logo=\"http://example.invalid/logos/$i.png\" group-title=\"$group\",Channel $i ${QUALITIES[i % QUALITIES.size]}\n")
            w.write("http://example.invalid/live/user/pass/$i.ts\n")
        }
    }

    private fun writeXmltv(f: File, programmes: Int, now: Long) = f.bufferedWriter(Charsets.UTF_8, BUFFER).use { w ->
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val channels = guideChannels(programmes)
        val perChannel = (programmes + channels - 1) / channels
        val start = now - now % (30 * 60_000L) - 6 * 3_600_000L
        w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"perf-check\">\n")
        for (c in 0 until channels) w.write("  <channel id=\"ch$c.example\"><display-name>Channel $c</display-name><icon src=\"http://example.invalid/logos/$c.png\"/></channel>\n")
        var written = 0
        for (c in 0 until channels) {
            for (p in 0 until perChannel) {
                if (written == programmes) break
                val s = start + p * 30 * 60_000L
                w.write("  <programme start=\"${fmt.format(Date(s))}\" stop=\"${fmt.format(Date(s + 30 * 60_000L))}\" channel=\"ch$c.example\">")
                w.write("<title lang=\"en\">Programme $p on channel $c</title>")
                w.write("<desc lang=\"en\">A made-up programme for measuring how fast this TV reads a guide. It has a description of a usual length, with a few sentences about the episode, its guests and what happens in it.</desc>")
                w.write("<category lang=\"en\">${GROUPS[p % GROUPS.size]}</category></programme>\n")
                written++
            }
        }
        w.write("</tv>\n")
    }

    companion object {
        const val M3U_PARSE = "playlist: read (Kotlin)"
        const val M3U_NATIVE = "playlist: read (native)"
        const val XMLTV_NATIVE = "guide: read (native)"
        const val M3U_REFRESH = "playlist: read + database"
        const val XMLTV_PARSE = "guide: read (Kotlin)"
        const val XMLTV_REFRESH = "guide: read + database"
        private const val BUFFER = 64 * 1024
        private const val DAY_MS = 86_400_000L
        private val GROUPS = listOf("News", "Sports", "Movies", "Kids", "Music", "Documentary", "Entertainment", "Regional")
        private val QUALITIES = listOf("HD", "FHD", "SD", "4K", "")

        fun lines(channels: Int) = channels * 2 + 1
        /** One guide channel per 48 programmes (a day of half-hour slots), as in a usual provider guide. */
        fun guideChannels(programmes: Int) = maxOf(1, programmes / 48)
        private fun mb(bytes: Long) = "%.1f".format(Locale.US, bytes / 1_048_576.0)
    }
}
