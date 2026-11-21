package com.magstrem.feature.details

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate

class ProfileTextTest {
    @Test fun `born line shows the age, or the age at death`() {
        val today = LocalDate.of(2026, 11, 21)
        assertThat(bornLine("1974-11-11", null, today)).contains("(age 52)")
        assertThat(bornLine("1974-11-30", null, today)).contains("(age 51)") // birthday not reached yet this year
        assertThat(bornLine("1937-08-08", "2014-08-11", today)).contains("(aged 77)")
        assertThat(bornLine("not a date", null, today)).isEqualTo("not a date")
        assertThat(bornLine(null, null, today)).isNull()
    }
}
