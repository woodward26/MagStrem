package com.magstrem.core.playback

/** What a MultiView window plays: a live channel, or a film or episode from the viewer's sources. */
enum class WindowKind { LIVE, TITLE }

/**
 * Rules for films and episodes in MultiView windows. A title window seeks, pauses and keeps its place (saved to
 * Continue Watching as it plays, and again when the window is changed, closed or left); a live window does none of
 * that and is the only kind "Refresh live" reopens.
 */
object MultiViewTitles {
    /** One press of −10 s / +10 s in the window menu, or Rewind / Fast-forward on the remote. */
    const val SEEK_STEP_MS = 10_000L

    /** A playing title's place is saved this often (and on pause, change, close and exit). */
    const val SAVE_EVERY_MS = 10_000L

    /** A refreshed title picks up this much before where it was, so nothing is missed while it reopens. */
    const val REFRESH_REWIND_MS = 2_000L

    /**
     * Where a seek lands: never before the start and, when the length is known, never past one second before the
     * end (a seek onto the very end would finish the title by accident).
     */
    fun seekTarget(positionMs: Long, deltaMs: Long, durationMs: Long?): Long {
        val target = (positionMs + deltaMs).coerceAtLeast(0)
        return if (durationMs != null && durationMs > 0) target.coerceAtMost((durationMs - 1_000).coerceAtLeast(0)) else target
    }

    /** How far through the title the playhead is, 0..1; 0 while the length is unknown. */
    fun fraction(positionMs: Long, durationMs: Long?): Float =
        if (durationMs == null || durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    /** "42:18", or "1:36:40" from an hour on. */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** Where a refreshed title starts again. */
    fun refreshAt(positionMs: Long): Long = (positionMs - REFRESH_REWIND_MS).coerceAtLeast(0)

    /** True when a playing title has gone [SAVE_EVERY_MS] since its place was last saved. */
    fun dueForSave(lastSavedAtMs: Long, nowMs: Long): Boolean = nowMs - lastSavedAtMs >= SAVE_EVERY_MS

    /** The windows "Refresh live" reopens: the live ones, in order. Titles and empty windows are left alone. */
    fun liveToRefresh(kinds: List<WindowKind?>): List<Int> = kinds.indices.filter { kinds[it] == WindowKind.LIVE }
}
