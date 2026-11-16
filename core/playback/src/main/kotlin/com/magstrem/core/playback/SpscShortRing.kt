package com.magstrem.core.playback

/**
 * Single-producer, single-consumer ring of 16-bit samples with no locks and no allocation after construction.
 *
 * Classic release/acquire hand-off: the producer fills slots and then publishes [written]; the consumer copies
 * slots and then publishes [readPosition]. Neither side ever touches a slot the other may be using, so no
 * memory fences beyond the two volatile counters are needed (Android 8 has no fence API).
 *
 * The producer (the player's audio thread) never waits: when the ring is full the incoming samples are
 * dropped and counted in [dropped]. With captions that only happens if the reader thread is starved for
 * seconds; slow speech recognition is handled further on, where the oldest whole chunks are dropped.
 * Positions are absolute sample counts (they never wrap), so "sample n" means the same sample to both sides.
 *
 * Exactly one thread may call [write]; exactly one other thread may call [read], [skipTo] and [reset].
 */
class SpscShortRing(capacity: Int) {
    private val size = Integer.highestOneBit((capacity - 1).coerceAtLeast(1)) shl 1
    private val mask = (size - 1).toLong()
    private val buffer = ShortArray(size)

    /** Samples accepted so far (producer-owned, published after the samples are in place). */
    @Volatile var written: Long = 0
        private set

    /** Next sample the consumer will read (consumer-owned, published after the samples are copied out). */
    @Volatile var readPosition: Long = 0
        private set

    /** Samples refused because the ring was full (producer-owned). */
    @Volatile var dropped: Long = 0
        private set

    val capacity: Int get() = size

    /** Producer: appends [length] samples of [src] from [offset], as many as fit. Never blocks or allocates. */
    fun write(src: ShortArray, offset: Int = 0, length: Int = src.size) {
        val w = written
        val n = minOf(length.toLong(), size - (w - readPosition)).toInt().coerceAtLeast(0)
        for (i in 0 until n) buffer[((w + i) and mask).toInt()] = src[offset + i]
        if (n < length) dropped += length - n
        written = w + n
    }

    /** Producer: appends one sample if there is room. */
    fun write(sample: Short) {
        val w = written
        if (w - readPosition >= size) { dropped++; return }
        buffer[(w and mask).toInt()] = sample
        written = w + 1
    }

    /**
     * Consumer: copies up to `dst.size` of the oldest unread samples into [dst] and returns how many. The first
     * of them is sample number `readPosition` as it was before the call.
     */
    fun read(dst: ShortArray): Int {
        val r = readPosition
        val n = minOf(written - r, dst.size.toLong()).toInt()
        for (i in 0 until n) dst[i] = buffer[((r + i) and mask).toInt()]
        readPosition = r + n
        return n
    }

    /** Consumer: moves the read position to sample [position], within what has been written. */
    fun skipTo(position: Long) {
        readPosition = position.coerceIn(readPosition, written)
    }

    /** Consumer: discards everything written so far. */
    fun reset() { readPosition = written }
}
