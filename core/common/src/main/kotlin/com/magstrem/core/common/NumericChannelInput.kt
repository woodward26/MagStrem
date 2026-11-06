package com.magstrem.core.common

/**
 * Pure state machine for direct numeric channel entry from a remote keypad.
 *
 * Digits accumulate until either [maxDigits] is reached (commit immediately) or the caller
 * reports that the inter-digit timeout elapsed via [onTimeout]. Time is supplied by the caller
 * so the logic is deterministic and unit-testable; the UI layer owns the actual timer.
 */
class NumericChannelInput(private val maxDigits: Int = 4) {
    init {
        require(maxDigits in 1..6) { "maxDigits must be 1..6" }
    }

    private val buffer = StringBuilder()

    val pending: String get() = buffer.toString()
    val isActive: Boolean get() = buffer.isNotEmpty()

    sealed interface Result {
        /** Keep waiting for more digits; show [display] to the user. */
        data class Pending(val display: String) : Result
        /** Tune to this channel number. */
        data class Commit(val number: Int) : Result
        data object Ignored : Result
    }

    fun onDigit(digit: Int): Result {
        if (digit !in 0..9) return Result.Ignored
        // A leading zero alone means nothing on most remotes; ignore it to avoid "0" commits.
        if (buffer.isEmpty() && digit == 0) return Result.Ignored
        buffer.append(digit)
        return if (buffer.length >= maxDigits) commit() else Result.Pending(buffer.toString())
    }

    fun onTimeout(): Result = if (buffer.isEmpty()) Result.Ignored else commit()

    /** OK/Enter pressed while digits are pending: commit right away. */
    fun onConfirm(): Result = onTimeout()

    fun onBackspace(): Result {
        if (buffer.isEmpty()) return Result.Ignored
        buffer.setLength(buffer.length - 1)
        return if (buffer.isEmpty()) Result.Ignored else Result.Pending(buffer.toString())
    }

    fun cancel() = buffer.setLength(0)

    private fun commit(): Result {
        val number = buffer.toString().toInt()
        buffer.setLength(0)
        return Result.Commit(number)
    }
}
