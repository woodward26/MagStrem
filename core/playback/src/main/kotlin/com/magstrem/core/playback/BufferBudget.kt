package com.magstrem.core.playback

/**
 * How many bytes of media one player may hold, from the memory the app is given.
 *
 * Media3 keeps its buffer as Java byte arrays, so it counts against the app's heap limit (`memoryClass`,
 * typically 192–256 MB on a 2 GB TV, as little as 96–128 MB on low-RAM devices). Left at Media3's default the
 * video buffer alone may grow to about 128 MB per player, and a preview plus the full-screen player, or the
 * windows of a MultiView, each get that much. Here every player gets a share of a quarter of the heap
 * (an eighth on devices Android marks as low-RAM), never less than [MIN_BYTES] so a high-bitrate stream still
 * reaches its minimum buffer, and never more than [MAX_BYTES].
 *
 * Time thresholds still decide most of the time: the player is told to prefer them over the byte cap, so a
 * stream always buffers at least the profile's minimum duration even when that is more than its share.
 */
object BufferBudget {
    const val MIN_BYTES = 12 * 1024 * 1024
    const val MAX_BYTES = 96 * 1024 * 1024

    /**
     * @param heapMb the app's heap limit in MB (ActivityManager.memoryClass, or largeMemoryClass with largeHeap).
     * @param lowRam ActivityManager.isLowRamDevice.
     * @param players how many players share the memory at the same time (MultiView windows, preview + full screen).
     */
    fun targetBytes(heapMb: Int, lowRam: Boolean, players: Int = 1): Int {
        val heap = heapMb.coerceAtLeast(64).toLong() * 1024 * 1024
        val pool = if (lowRam) heap / 8 else heap / 4
        return (pool / players.coerceAtLeast(1)).coerceIn(MIN_BYTES.toLong(), MAX_BYTES.toLong()).toInt()
    }
}
