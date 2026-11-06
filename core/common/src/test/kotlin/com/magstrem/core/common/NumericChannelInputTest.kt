package com.magstrem.core.common

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.common.NumericChannelInput.Result
import org.junit.Test

class NumericChannelInputTest {
    @Test fun `accumulates digits and commits on timeout`() {
        val input = NumericChannelInput()
        assertThat(input.onDigit(1)).isEqualTo(Result.Pending("1"))
        assertThat(input.onDigit(0)).isEqualTo(Result.Pending("10"))
        assertThat(input.onDigit(5)).isEqualTo(Result.Pending("105"))
        assertThat(input.onTimeout()).isEqualTo(Result.Commit(105))
        assertThat(input.isActive).isFalse()
    }

    @Test fun `commits immediately at max digits`() {
        val input = NumericChannelInput(maxDigits = 3)
        input.onDigit(1); input.onDigit(2)
        assertThat(input.onDigit(3)).isEqualTo(Result.Commit(123))
    }

    @Test fun `leading zero ignored and backspace works`() {
        val input = NumericChannelInput()
        assertThat(input.onDigit(0)).isEqualTo(Result.Ignored)
        input.onDigit(4); input.onDigit(2)
        assertThat(input.onBackspace()).isEqualTo(Result.Pending("4"))
        assertThat(input.onConfirm()).isEqualTo(Result.Commit(4))
        assertThat(input.onTimeout()).isEqualTo(Result.Ignored)
    }
}
