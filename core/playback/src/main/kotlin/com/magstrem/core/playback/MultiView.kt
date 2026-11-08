package com.magstrem.core.playback

/** What the device reports, read on the TV by `MultiViewCapabilities`. */
data class DeviceProfile(
    /** Concurrent instances the platform reports for its hardware H.264 decoder (MediaCodecInfo maxSupportedInstances). */
    val hwAvcInstances: Int,
    /** Same for HEVC; 0 when there is no hardware HEVC decoder. */
    val hwHevcInstances: Int,
    /** ActivityManager.memoryClass (MB of heap per app). */
    val memoryClassMb: Int,
    val totalRamMb: Long,
    val isLowRamDevice: Boolean,
    val cpuCores: Int,
    /** Highest video height the hardware decoder handles (e.g. 2160). */
    val maxDecodeHeight: Int,
    /** Learned throughput for the current network kind (kbit/s), null when unknown. */
    val throughputKbps: Long?,
    /** Simultaneous streams the IPTV account allows (Xtream max_connections), null when unknown. */
    val connectionLimit: Int?,
    /** The device is thermally throttling (PowerManager thermal status ≥ moderate). */
    val thermalThrottling: Boolean = false,
)

data class MultiViewPlan(
    val windows: Int,
    /** Video height cap per window (track selection picks the best rendition ≤ this). */
    val maxHeightPerWindow: Int,
    /** Why the plan is smaller than requested; empty when granted. */
    val limits: List<String>,
)

/**
 * Decides how many MultiView windows this device can sustain, before any stream is opened. The weakest
 * signal wins: decoder instances, memory, CPU, thermal state, bandwidth and the account's connection limit.
 * Eight windows is experimental and only offered on clearly high-end hardware. The plan is a ceiling; the
 * runtime [MultiViewFallback] lowers it further if the device struggles anyway.
 */
object MultiViewPlanner {
    const val MAX_EXPERIMENTAL = 8

    fun heightFor(windows: Int): Int = when {
        windows <= 1 -> 1080
        windows == 2 -> 1080
        windows <= 4 -> 720
        else -> 540
    }

    /** Typical IPTV bitrate per window at a height cap (kbit/s). */
    fun kbpsFor(height: Int): Long = when {
        height >= 1080 -> 6_000
        height >= 720 -> 3_500
        else -> 2_000
    }

    fun plan(requested: Int, d: DeviceProfile): MultiViewPlan {
        val limits = ArrayList<String>()
        var max = requested.coerceIn(1, MAX_EXPERIMENTAL)
        fun cap(value: Int, why: String) {
            if (value < max) { max = value.coerceAtLeast(1); limits += why }
        }
        // Hardware decoders: one instance per window. Platforms often over-report instances, so leave one spare
        // for the main player and never trust more than 8.
        val decoders = (d.hwAvcInstances - 1).coerceIn(0, 8)
        cap(decoders.coerceAtLeast(1), "The TV's video decoder supports $decoders extra simultaneous streams")
        if (d.isLowRamDevice || d.memoryClassMb < 192 || d.totalRamMb < 1_536) cap(2, "Low memory device: at most 2 windows")
        else if (d.memoryClassMb < 384 || d.totalRamMb < 3_072) cap(4, "Memory allows at most 4 windows")
        if (d.cpuCores < 4) cap(2, "Fewer than 4 CPU cores: at most 2 windows")
        else if (d.cpuCores < 8) cap(4, "8 windows need an 8-core processor")
        if (d.thermalThrottling) cap(2, "The TV is running hot: limited to 2 windows")
        d.connectionLimit?.let { cap(it, "Your IPTV account allows $it simultaneous stream${if (it == 1) "" else "s"}") }
        // Bandwidth: shrink resolution first, then windows.
        var height = heightFor(max)
        d.throughputKbps?.let { kbps ->
            val budget = kbps * 0.8
            while (max * kbpsFor(height) > budget && height > 540) height = if (height > 720) 720 else 540
            val byBandwidth = (budget / kbpsFor(height)).toInt()
            cap(byBandwidth.coerceAtLeast(1), "Your connection (about ${kbps / 1000} Mbit/s) carries $byBandwidth window${if (byBandwidth == 1) "" else "s"}")
        }
        height = minOf(height, d.maxDecodeHeight.coerceAtLeast(480))
        return MultiViewPlan(max, height, limits)
    }
}

/** Normalised rectangle (0..1) of one window on screen. */
data class Cell(val x: Float, val y: Float, val w: Float, val h: Float)

enum class MultiViewLayout(val label: String, val windows: Int) {
    SPLIT_2("Side by side", 2),
    PIP_2("Picture in picture", 2),
    GRID_4("2 × 2 grid", 4),
    FOCUS_1_3("One large, three small", 4),
    GRID_9("3 × 3 grid (up to 8)", 8);

    /** Cells in window order; window 0 is the primary (largest) one. */
    fun cells(): List<Cell> = when (this) {
        SPLIT_2 -> listOf(Cell(0f, 0.25f, 0.5f, 0.5f), Cell(0.5f, 0.25f, 0.5f, 0.5f))
        PIP_2 -> listOf(Cell(0f, 0f, 1f, 1f), Cell(0.68f, 0.66f, 0.3f, 0.3f))
        GRID_4 -> listOf(Cell(0f, 0f, 0.5f, 0.5f), Cell(0.5f, 0f, 0.5f, 0.5f), Cell(0f, 0.5f, 0.5f, 0.5f), Cell(0.5f, 0.5f, 0.5f, 0.5f))
        FOCUS_1_3 -> listOf(Cell(0f, 0f, 0.75f, 0.75f), Cell(0.75f, 0f, 0.25f, 0.25f), Cell(0.75f, 0.25f, 0.25f, 0.25f), Cell(0.75f, 0.5f, 0.25f, 0.25f))
        GRID_9 -> (0 until 8).map { i -> Cell((i % 3) / 3f, (i / 3) / 3f, 1 / 3f, 1 / 3f) }
    }

    companion object {
        /** Layouts usable with [windows] windows (PiP overlaps by design). */
        fun forWindows(windows: Int): List<MultiViewLayout> = entries.filter { it.windows <= maxOf(windows, 2) && (windows >= 2 || it.windows == 2) }
            .filter { it.windows <= windows || (it == SPLIT_2 || it == PIP_2) }
    }
}

/**
 * Runtime fallback. Fed once per second with each window's state; returns what to do when the device cannot
 * keep up even within the plan: lower a struggling window's resolution first, then close windows whose
 * decoder could not start (after the player's own FFmpeg retry), never touching window 0 (the primary).
 */
class MultiViewFallback(private val dropRateLimit: Double = 0.15, private val sustainSeconds: Int = 8) {
    sealed interface Action {
        data class LowerResolution(val window: Int, val height: Int) : Action
        data class CloseWindow(val window: Int, val reason: String) : Action
    }

    data class WindowStats(val window: Int, val failedToDecode: Boolean, val droppedFramesDelta: Int, val framesDelta: Int, val heightCap: Int)

    private val struggling = HashMap<Int, Int>()

    fun onTick(stats: List<WindowStats>): List<Action> {
        val actions = ArrayList<Action>()
        for (s in stats) {
            if (s.failedToDecode && s.window != 0) {
                actions += Action.CloseWindow(s.window, "This TV ran out of video decoders; window ${s.window + 1} was closed")
                struggling.remove(s.window)
                continue
            }
            val total = s.framesDelta + s.droppedFramesDelta
            val rate = if (total > 0) s.droppedFramesDelta.toDouble() / total else 0.0
            if (rate > dropRateLimit) struggling[s.window] = (struggling[s.window] ?: 0) + 1 else struggling.remove(s.window)
            if ((struggling[s.window] ?: 0) >= sustainSeconds) {
                struggling.remove(s.window)
                val lower = when { s.heightCap > 720 -> 720; s.heightCap > 540 -> 540; s.heightCap > 360 -> 360; else -> null }
                if (lower != null) actions += Action.LowerResolution(s.window, lower)
                else if (s.window != 0) actions += Action.CloseWindow(s.window, "Window ${s.window + 1} could not play smoothly and was closed")
            }
        }
        return actions
    }
}
