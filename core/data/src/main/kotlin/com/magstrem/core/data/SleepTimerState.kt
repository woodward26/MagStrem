package com.magstrem.core.data

import android.os.SystemClock
import com.magstrem.core.playback.SleepStatus
import com.magstrem.core.playback.SleepTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's one sleep timer and "nobody is watching" clock ([SleepTimer]), shared by Settings (which sets it), the
 * remote button that cycles it, and the app shell (which asks it once a second and acts). Counts on the time since
 * boot, so changing the TV's clock or time zone does not move it. Nothing is saved: a restart is a fresh start.
 */
@Singleton
class SleepTimerState @Inject constructor() {
    private val timer = SleepTimer(SystemClock::elapsedRealtime)

    private val _minutesLeft = MutableStateFlow<Int?>(null)
    /** Minutes left on the sleep timer, null when it is off (for showing in Settings). */
    val minutesLeft: StateFlow<Int?> = _minutesLeft.asStateFlow()

    fun set(minutes: Int?) { timer.set(minutes); _minutesLeft.value = timer.minutesLeft }

    /** Off → 15 → 30 → 45 → 60 → 90 → 120 → off. Returns the new setting in minutes, null for off. */
    fun cycle(): Int? = SleepTimer.nextChoice(timer.minutesLeft).also(::set)

    fun keyPressed(watching: Boolean, inactivityLimitMinutes: Int): Boolean =
        timer.keyPressed(watching, inactivityLimitMinutes).also { _minutesLeft.value = timer.minutesLeft }

    fun status(watching: Boolean, inactivityLimitMinutes: Int): SleepStatus =
        timer.status(watching, inactivityLimitMinutes).also { _minutesLeft.value = it.timerMinutesLeft }
}
