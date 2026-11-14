package com.magstrem.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProfileLockTest {
    @Test fun `pin is stored as a salted hash and only the same presses match`() {
        val a = ProfilePin.hash("UUDD")
        val b = ProfilePin.hash("UUDD")
        assertThat(a.hash).doesNotContain("UUDD")
        assertThat(a.hash).isNotEqualTo(b.hash) // different salt, different hash
        assertThat(ProfilePin.matches("UUDD", a)).isTrue()
        assertThat(ProfilePin.matches("UUDL", a)).isFalse()
        assertThat(ProfilePin.matches("UUD", a)).isFalse()
        assertThat(ProfilePin.matches("LR12", ProfilePin.hash("LR12"))).isTrue()
    }

    @Test fun `only 4 to 8 remote presses are accepted`() {
        assertThat(ProfilePin.valid("UDL")).isFalse()
        assertThat(ProfilePin.valid("UDLRUDLRU")).isFalse()
        assertThat(ProfilePin.valid("UDXR")).isFalse()
        assertThat(ProfilePin.valid("UDLR")).isTrue()
        assertThat(ProfilePin.valid("1234")).isTrue()
    }

    @Test fun `wrong attempts back off and a correct pin resets`() {
        var now = 0L
        val attempts = PinAttempts { now }
        repeat(PinAttempts.FREE) { attempts.failed(7) }
        assertThat(attempts.waitMs(7)).isEqualTo(0)
        attempts.failed(7)
        assertThat(attempts.waitMs(7)).isEqualTo(30_000)
        assertThat(attempts.waitMs(8)).isEqualTo(0) // other profiles unaffected
        now = 30_000
        attempts.failed(7)
        assertThat(attempts.waitMs(7)).isEqualTo(60_000)
        repeat(20) { attempts.failed(7) }
        assertThat(attempts.waitMs(7)).isEqualTo(PinAttempts.MAX_MS)
        attempts.succeeded(7)
        assertThat(attempts.waitMs(7)).isEqualTo(0)
    }
}
