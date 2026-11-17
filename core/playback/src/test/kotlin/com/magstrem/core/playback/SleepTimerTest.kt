package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SleepTimerTest {
    private var now = 1_000_000L
    private val timer = SleepTimer { now }
    private fun minutes(n: Int) { now += n * 60_000L }
    private fun seconds(n: Int) { now += n * 1_000L }

    @Test fun `the sleep timer counts down, warns for the last minute, then stops what is playing`() {
        timer.set(30)
        assertThat(timer.status(true, 0)).isEqualTo(SleepStatus(timerMinutesLeft = 30))
        minutes(28); seconds(59)
        assertThat(timer.status(true, 0).warning).isNull()
        seconds(1)
        assertThat(timer.status(true, 0)).isEqualTo(SleepStatus(StopReason.SLEEP_TIMER, 60, timerMinutesLeft = 1))
        seconds(45)
        assertThat(timer.status(true, 0).secondsLeft).isEqualTo(15)
        seconds(15)
        assertThat(timer.status(true, 0).fire).isEqualTo(StopReason.SLEEP_TIMER)
        assertThat(timer.status(true, 0)).isEqualTo(SleepStatus()) // fired once, then it is off
        assertThat(timer.minutesLeft).isNull()
    }

    @Test fun `a button during the warning keeps things playing and is used up, any other press passes through`() {
        timer.set(15)
        minutes(5)
        assertThat(timer.keyPressed(true, 0)).isFalse() // ordinary press: zaps, pauses, whatever it does
        assertThat(timer.minutesLeft).isEqualTo(10)
        minutes(9); seconds(30)
        assertThat(timer.status(true, 0).warning).isEqualTo(StopReason.SLEEP_TIMER)
        assertThat(timer.keyPressed(true, 0)).isTrue()
        assertThat(timer.minutesLeft).isNull() // "still watching": the timer is off
        minutes(60)
        assertThat(timer.status(true, 0)).isEqualTo(SleepStatus())
    }

    @Test fun `with nothing playing a timer just runs out, and nobody-watching time is not counted`() {
        timer.set(15)
        minutes(16)
        assertThat(timer.status(false, 120)).isEqualTo(SleepStatus())
        minutes(600)
        assertThat(timer.status(false, 120)).isEqualTo(SleepStatus())
        // Playback starts after ten idle hours in the menus: the two hours start now.
        assertThat(timer.status(true, 120)).isEqualTo(SleepStatus())
        minutes(118); seconds(59)
        assertThat(timer.status(true, 120).warning).isNull()
    }

    @Test fun `no button for the chosen time while something plays - a warning, then a stop, and a press starts the count again`() {
        minutes(119)
        assertThat(timer.status(true, 120)).isEqualTo(SleepStatus(StopReason.NO_ACTIVITY, 60))
        assertThat(timer.keyPressed(true, 120)).isTrue() // the press that says "I am here"
        assertThat(timer.status(true, 120)).isEqualTo(SleepStatus())
        minutes(119); seconds(30)
        assertThat(timer.status(true, 120).secondsLeft).isEqualTo(30)
        seconds(30)
        assertThat(timer.status(true, 120).fire).isEqualTo(StopReason.NO_ACTIVITY)
        assertThat(timer.status(true, 120)).isEqualTo(SleepStatus()) // once
        // Switched off, nothing ever happens.
        minutes(10_000)
        assertThat(timer.status(true, 0)).isEqualTo(SleepStatus())
    }

    @Test fun `both set - whichever comes first speaks, and the sleep timer's own warning wins a tie`() {
        timer.set(60)
        minutes(59)
        val s = timer.status(true, 60)
        assertThat(s.warning).isEqualTo(StopReason.SLEEP_TIMER)
        assertThat(timer.keyPressed(true, 60)).isTrue()
        assertThat(timer.status(true, 60)).isEqualTo(SleepStatus()) // timer off, idle clock restarted
    }

    @Test fun `the button cycles off, 15, 30, 45, 60, 90, 120, off, from whatever is left`() {
        assertThat(SleepTimer.nextChoice(null)).isEqualTo(15)
        assertThat(SleepTimer.nextChoice(15)).isEqualTo(30)
        assertThat(SleepTimer.nextChoice(12)).isEqualTo(15) // twelve minutes left: up to the next step
        assertThat(SleepTimer.nextChoice(90)).isEqualTo(120)
        assertThat(SleepTimer.nextChoice(120)).isNull()
        timer.set(0)
        assertThat(timer.minutesLeft).isNull()
    }
}
