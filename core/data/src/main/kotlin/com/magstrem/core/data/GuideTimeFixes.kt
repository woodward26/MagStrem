package com.magstrem.core.data

import com.magstrem.core.database.ProgrammeAroundRow
import com.magstrem.core.model.GuideFixes

/** The largest correction in [this], in milliseconds: how far a raw read window must widen to stay complete. */
internal fun GuideFixes.widestMillis(): Long =
    ((playlistOffsets.values + channelOffsets.values).maxOfOrNull { kotlin.math.abs(it) } ?: 0) * 60_000L

/** A raw guide row moved by its playlist's (or channel's own) correction. */
internal fun ProgrammeAroundRow.corrected(fixes: GuideFixes): ProgrammeAroundRow {
    val ms = fixes.offsetMillis(playlistId, remoteId)
    return if (ms == 0L) this else copy(startMillis = startMillis + ms, stopMillis = stopMillis + ms)
}

/** Raw rows read for [from, to) (widened by [GuideFixes.widestMillis]), corrected and trimmed back to the window. */
internal fun List<ProgrammeAroundRow>.correctedWithin(fixes: GuideFixes, from: Long, to: Long): List<ProgrammeAroundRow> =
    if (fixes.widestMillis() == 0L) this else map { it.corrected(fixes) }.filter { it.stopMillis > from && it.startMillis < to }
