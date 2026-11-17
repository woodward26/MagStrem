package com.magstrem.core.common

import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The last [MAX] things the app did (screens opened, playback started), kept in memory only, for the crash log.
 * Entries are short event names and ids; [CrashLog.format] still cleans every line. Never a URL, login or title.
 */
object Breadcrumbs {
    const val MAX = 50
    private val lines = ArrayDeque<String>()

    /** The channel playing right now (id and name), so a crash during playback can offer to resume it. */
    @Volatile var playing: Pair<Long, String>? = null

    @Synchronized fun add(event: String) {
        lines.addLast("${System.currentTimeMillis()} $event")
        while (lines.size > MAX) lines.removeFirst()
    }

    @Synchronized fun snapshot(): List<String> = lines.toList()

    @Synchronized fun clear() { lines.clear(); playing = null }
}

/** What a crash file holds: when, the exception and its causes, then the breadcrumbs, every line cleaned. */
object CrashLog {
    fun format(e: Throwable, crumbs: List<String>, now: Long, playing: Pair<Long, String>?): String = buildString {
        appendLine("MagStrem crash ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(now))}")
        appendLine("playing=" + (playing?.first?.toString() ?: "none"))
        val trace = StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString()
        trace.lineSequence().forEach { appendLine(SupportRedaction.line(Redaction.text(it))) }
        appendLine("-- last ${crumbs.size} events")
        crumbs.forEach { appendLine(SupportRedaction.line(Redaction.text(it))) }
    }

    /** The channel to offer after a crash: only when the log says something was playing. */
    fun playingChannel(log: String): Long? = log.lineSequence().firstOrNull { it.startsWith("playing=") }?.removePrefix("playing=")?.toLongOrNull()
}
