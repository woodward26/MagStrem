package com.magstrem.core.data

import com.magstrem.core.model.EpgProgramme
import java.time.Instant
import java.time.ZoneId
import com.magstrem.core.model.metaLine

/**
 * Placeholder guide blocks for channels the guide has nothing for, so a new playlist whose guide address is
 * missing, unreachable or invalid never shows an empty grid: every row gets continuous two-hour blocks across
 * the window on screen, on even hours of the viewer's clock.
 *
 * The blocks describe the *channel*, never a programme: their title is the channel's own name (cleaned of
 * country prefixes and quality tags, with a "24/7" tag kept when the name has one), their second line its
 * group from the playlist, and they say plainly that there is no guide data. They are marked [EpgProgramme.synthetic]
 * and live in memory only, in the guide grid: written to the programme table they would show up in search,
 * "On now", reminders, series recordings and sports matching as if they were real listings.
 *
 * Pure and cheap (a few dozen objects per row): generated on demand for the rows near the cursor.
 */
object SyntheticEpgGenerator {
    const val BLOCK_MS = 2 * 60 * 60_000L
    /** Never more than this many days of placeholders in one go, whatever window is asked for. */
    private const val MAX_SPAN_MS = 8 * 86_400_000L

    const val DESCRIPTION = "There is no guide information for this channel. These blocks are placeholders made by " +
        "MagStrem so the guide stays complete; they do not say what is on. Check the guide source to get real listings."

    /** Blocks for channel [channelId] (named [channelName], in playlist group [group]) covering [fromMs]–[toMs]. */
    fun blocks(channelId: String, channelName: String, group: String?, fromMs: Long, toMs: Long, zone: ZoneId = ZoneId.systemDefault()): List<EpgProgramme> {
        if (toMs <= fromMs) return emptyList()
        val end = minOf(toMs, fromMs + MAX_SPAN_MS)
        val title = titleFor(channelName)
        val subTitle = listOfNotNull(group?.trim()?.takeIf { it.isNotEmpty() }, "No guide data").metaLine()
        val out = ArrayList<EpgProgramme>(((end - fromMs) / BLOCK_MS + 2).toInt())
        var start = blockStart(fromMs, zone)
        while (start < end) {
            val stop = nextBoundary(start, zone)
            out += EpgProgramme(
                channelId = channelId, startMillis = start, stopMillis = stop, title = title,
                subTitle = subTitle, description = DESCRIPTION, synthetic = true,
            )
            start = stop
        }
        return out
    }

    /** The channel's name as a block title: "UK: Sky Sports Main Event FHD" → "Sky Sports Main Event"; "24/7 Friends HD" → "24/7  Friends". */
    fun titleFor(channelName: String): String {
        val raw = channelName.trim()
        val is247 = TWENTY_FOUR_SEVEN.containsMatchIn(raw)
        var name = raw
        // Leading "UK:", "US |", "[DE]", "FR -" and similar provider/country prefixes.
        name = PREFIX.replace(name, "")
        name = BRACKETED_TAG.replace(name, " ")
        name = QUALITY.replace(name, " ")
        if (is247) name = TWENTY_FOUR_SEVEN.replace(name, " ")
        name = name.replace(SEPARATORS, " ").replace(Regex("""\s{2,}"""), " ").trim(' ', '-', '|', ':', '·')
        if (name.isEmpty()) name = raw
        return if (is247) "24/7\u2003$name" else name
    }

    /** Start of the two-hour block (on an even hour of the local clock) that contains [ms]. */
    internal fun blockStart(ms: Long, zone: ZoneId): Long {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val hour = t.hour - t.hour % 2
        return t.withHour(hour).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
    }

    /** The next even-hour boundary after [blockStart] (two hours later, or less across a clock change). */
    private fun nextBoundary(blockStart: Long, zone: ZoneId): Long {
        val next = blockStart(blockStart + BLOCK_MS, zone)
        // Across a daylight-saving change the even hour can come round sooner or later; never stand still.
        return if (next > blockStart) next else blockStart + BLOCK_MS
    }

    private val TWENTY_FOUR_SEVEN = Regex("""(?i)\b24\s*/\s*7\b|\b24-7\b""")
    private val PREFIX = Regex("""^(?:\[[A-Za-z]{2,4}]|[A-Za-z]{2,3}\s*[:|-])\s*""")
    private val BRACKETED_TAG = Regex("""(?i)[\[(](?:f?hd|uhd|sd|4k|8k|hevc|h\.?26[45]|\d{3,4}p|\d{2}\s?fps|backup|multi|vip|raw)[])]""")
    private val QUALITY = Regex("""(?i)(?<![\p{L}\d])(?:f?hd|uhd|sd|4k|8k|hevc|h\.?26[45]|\d{3,4}p|\d{2}\s?fps|ᴴᴰ|ᵁᴴᴰ|ˢᴰ)(?![\p{L}\d])""")
    private val SEPARATORS = Regex("""\s*[|]\s*""")
}
