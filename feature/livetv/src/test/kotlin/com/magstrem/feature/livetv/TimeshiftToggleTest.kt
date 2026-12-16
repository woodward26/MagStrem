package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TimeshiftToggleTest {
    @Test fun `without a press, Settings decides`() {
        assertThat(TimeshiftToggle.minutes(60, null)).isEqualTo(60)
        assertThat(TimeshiftToggle.minutes(0, null)).isEqualTo(0)
    }

    @Test fun `on in Settings - a press turns it off, a second back on with the Settings length`() {
        val off = TimeshiftToggle.toggled(60, null)
        assertThat(TimeshiftToggle.minutes(60, off)).isEqualTo(0)
        val on = TimeshiftToggle.toggled(60, off)
        assertThat(TimeshiftToggle.minutes(60, on)).isEqualTo(60)
    }

    @Test fun `off in Settings - a press turns it on with the default length, a second off`() {
        val on = TimeshiftToggle.toggled(0, null)
        assertThat(TimeshiftToggle.minutes(0, on)).isEqualTo(TimeshiftToggle.DEFAULT_MINUTES)
        assertThat(TimeshiftToggle.minutes(0, TimeshiftToggle.toggled(0, on))).isEqualTo(0)
    }
}
