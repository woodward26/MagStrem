package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Wrong-file check: file length against the listed runtime. */
class RuntimeCheckTest {
    @Test fun `runtime check asks only for clear mismatches on fresh starts`() {
        val min = 60_000L
        // The case that prompted it: a 23-minute episode arriving as a 64-minute file.
        val m = RuntimeCheck.evaluate(64 * min, 23 * min, resumed = false)!!
        assertThat(m.longer).isTrue()
        assertThat(RuntimeCheck.evaluate(88 * min, 120 * min, resumed = false)!!.longer).isFalse()
        // Within 10 %, or within a minute for short titles: fine.
        assertThat(RuntimeCheck.evaluate(126 * min, 120 * min, resumed = false)).isNull()
        assertThat(RuntimeCheck.evaluate(133 * min, 120 * min, resumed = false)).isNotNull()
        assertThat(RuntimeCheck.evaluate(23 * min + 50_000, 23 * min, resumed = false)).isNull()
        // Not judged: resumed playback, unknown lengths, clips shorter than five minutes.
        assertThat(RuntimeCheck.evaluate(64 * min, 23 * min, resumed = true)).isNull()
        assertThat(RuntimeCheck.evaluate(null, 23 * min, resumed = false)).isNull()
        assertThat(RuntimeCheck.evaluate(64 * min, null, resumed = false)).isNull()
        assertThat(RuntimeCheck.evaluate(30 * min, 3 * min, resumed = false)).isNull()
        assertThat(RuntimeCheck.label(23 * min)).isEqualTo("23 min")
        assertThat(RuntimeCheck.label(64 * min)).isEqualTo("1 h 04 min")
    }
}
