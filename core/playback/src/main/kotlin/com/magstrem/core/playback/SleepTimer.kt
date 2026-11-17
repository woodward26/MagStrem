package com.magstrem.core.playback

/** Why playback is being stopped on the viewer's behalf. */
enum class StopReason { SLEEP_TIMER, NO_ACTIVITY }

/**
 * What the sleep logic says right now. [warning] with [secondsLeft]: about to stop, ask the viewer. [fire]: stop
 * now. [timerMinutesLeft]: a sleep timer is counting (for showing it), whether or not anything is playing.
 */
data class SleepStatus(val warning: StopReason? = null, val secondsLeft: Int = 0, val fire: StopReason? = null, val timerMinutesLeft: Int? = null)

/**
 * Two ways playback ends by itself, both the viewer's choice:
 *  - a sleep timer ("stop in 30 minutes");
 *  - "nobody is watching": no button pressed for a set time while something plays.
 *
 * Each gives a minute's warning; a button press during the warning keeps things playing (and is used up, so it
 * does not also change the channel). Nothing stops while nothing is playing: a timer that runs out then just ends.
 * Pure: the caller passes the clock and asks [status] about once a second.
 */
class SleepTimer(private val now: () -> Long) {
    private var endsAt: Long? = null
    private var lastActivity: Long = now()

    /** Starts (or replaces) the sleep timer; null switches it off. */
    @Synchronized fun set(minutes: Int?) { endsAt = minutes?.takeIf { it > 0 }?.let { now() + it * 60_000L } }

    @get:Synchronized val minutesLeft: Int? get() = endsAt?.let { ((it - now() + 59_999) / 60_000).toInt().coerceAtLeast(0) }

    /**
     * A button was pressed. True when that press answered a warning ("still watching"): the sleep timer is then
     * off, the idle clock starts again, and the press should do nothing else.
     */
    @Synchronized fun keyPressed(watching: Boolean, inactivityLimitMinutes: Int): Boolean {
        val warned = if (watching) warningNow(inactivityLimitMinutes) else null
        lastActivity = now()
        if (warned == StopReason.SLEEP_TIMER) endsAt = null
        return warned != null
    }

    @Synchronized fun status(watching: Boolean, inactivityLimitMinutes: Int): SleepStatus {
        val t = now()
        val end = endsAt
        if (end != null && t >= end) {
            endsAt = null
            lastActivity = t
            return if (watching) SleepStatus(fire = StopReason.SLEEP_TIMER) else SleepStatus()
        }
        val minutes = minutesLeft
        if (!watching) { lastActivity = t; return SleepStatus(timerMinutesLeft = minutes) } // idle time counts only while something plays
        val limitMs = inactivityLimitMinutes * 60_000L
        if (limitMs > 0 && t - lastActivity >= limitMs) {
            lastActivity = t
            return SleepStatus(fire = StopReason.NO_ACTIVITY, timerMinutesLeft = minutes)
        }
        return when (warningNow(inactivityLimitMinutes)) {
            StopReason.SLEEP_TIMER -> SleepStatus(StopReason.SLEEP_TIMER, secondsLeft(end!! - t), timerMinutesLeft = minutes)
            StopReason.NO_ACTIVITY -> SleepStatus(StopReason.NO_ACTIVITY, secondsLeft(lastActivity + limitMs - t), timerMinutesLeft = minutes)
            null -> SleepStatus(timerMinutesLeft = minutes)
        }
    }

    private fun warningNow(inactivityLimitMinutes: Int): StopReason? {
        val t = now()
        endsAt?.let { if (it - t <= WARNING_MS) return StopReason.SLEEP_TIMER }
        val limitMs = inactivityLimitMinutes * 60_000L
        if (limitMs > 0 && lastActivity + limitMs - t <= WARNING_MS) return StopReason.NO_ACTIVITY
        return null
    }

    private fun secondsLeft(ms: Long) = ((ms + 999) / 1000).toInt().coerceAtLeast(0)

    companion object {
        const val WARNING_MS = 60_000L
        /** The choices offered for the sleep timer, in minutes. */
        val CHOICES = listOf(15, 30, 45, 60, 90, 120)
        /** The choices offered for "nobody is watching", in minutes (0 = off). */
        val IDLE_CHOICES = listOf(0, 120, 180, 240, 360)

        /** The next sleep-timer choice after what is left now: off → 15 → 30 … → 120 → off. */
        fun nextChoice(minutesLeft: Int?): Int? = if (minutesLeft == null) CHOICES.first() else CHOICES.firstOrNull { it > minutesLeft }
    }
}
