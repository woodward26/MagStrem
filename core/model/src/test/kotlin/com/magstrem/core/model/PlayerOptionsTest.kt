package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerOptionsTest {
    @Test fun `skip lengths are as today until chosen, and read as a person would say them`() {
        val s = AppSettings().skip
        assertThat(s.shortMs).isEqualTo(10_000)
        assertThat(s.longMs).isEqualTo(30_000)
        assertThat(SkipSteps.label(5)).isEqualTo("5 s")
        assertThat(SkipSteps.label(60)).isEqualTo("1 min")
        assertThat(SkipSteps.label(300)).isEqualTo("5 min")
        assertThat(SkipSteps.spoken(1)).isEqualTo("1 second")
        assertThat(SkipSteps.spoken(30)).isEqualTo("30 seconds")
        assertThat(SkipSteps.spoken(120)).isEqualTo("2 minutes")
    }

    @Test fun `a reminder's switch is announced fifteen seconds before the programme starts, at once when it is late`() {
        assertThat(ReminderSwitch.waitMs(now = 0, startMillis = 60_000)).isEqualTo(45_000)
        assertThat(ReminderSwitch.waitMs(now = 50_000, startMillis = 60_000)).isEqualTo(0)
        assertThat(ReminderSwitch.waitMs(now = 90_000, startMillis = 60_000)).isEqualTo(0)
        assertThat(AppSettings().reminderSwitches).isFalse()
    }
}
