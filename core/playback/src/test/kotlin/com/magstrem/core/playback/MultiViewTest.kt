package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MultiViewTest {
    private val shield = DeviceProfile(hwAvcInstances = 16, hwHevcInstances = 16, memoryClassMb = 512, totalRamMb = 3_072, isLowRamDevice = false, cpuCores = 8, maxDecodeHeight = 2160, throughputKbps = null, connectionLimit = null)
    private val stick = DeviceProfile(hwAvcInstances = 4, hwHevcInstances = 2, memoryClassMb = 192, totalRamMb = 2_048, isLowRamDevice = false, cpuCores = 4, maxDecodeHeight = 2160, throughputKbps = null, connectionLimit = null)
    private val lowEnd = stick.copy(memoryClassMb = 128, totalRamMb = 1_024, isLowRamDevice = true, hwAvcInstances = 3)

    @Test fun `high-end device gets 8 experimental windows at 540p`() {
        val p = MultiViewPlanner.plan(8, shield)
        assertThat(p.windows).isEqualTo(8)
        assertThat(p.maxHeightPerWindow).isEqualTo(540)
        assertThat(p.limits).isEmpty()
    }

    @Test fun `weaker devices are capped with reasons`() {
        val stickPlan = MultiViewPlanner.plan(8, stick)
        assertThat(stickPlan.windows).isEqualTo(3) // 4 decoder instances minus the spare
        assertThat(stickPlan.limits.first()).contains("3 extra simultaneous streams")
        assertThat(MultiViewPlanner.plan(4, lowEnd).windows).isEqualTo(2)
        assertThat(MultiViewPlanner.plan(4, shield.copy(thermalThrottling = true)).windows).isEqualTo(2)
        assertThat(MultiViewPlanner.plan(4, shield.copy(cpuCores = 6)).windows).isEqualTo(4)
        assertThat(MultiViewPlanner.plan(8, shield.copy(cpuCores = 6)).limits).contains("8 windows need an 8-core processor")
    }

    @Test fun `connection limit and bandwidth`() {
        val one = MultiViewPlanner.plan(4, shield.copy(connectionLimit = 1))
        assertThat(one.windows).isEqualTo(1)
        assertThat(one.limits.single()).isEqualTo("Your IPTV account allows 1 simultaneous stream")
        // 10 Mbit/s: 4 windows do not fit at 720p (14 Mbit/s) → resolution drops to 540p (8 Mbit/s fits).
        val slow = MultiViewPlanner.plan(4, shield.copy(throughputKbps = 10_000))
        assertThat(slow.windows).isEqualTo(4)
        assertThat(slow.maxHeightPerWindow).isEqualTo(540)
        val verySlow = MultiViewPlanner.plan(4, shield.copy(throughputKbps = 5_000))
        assertThat(verySlow.windows).isEqualTo(2)
        assertThat(MultiViewPlanner.plan(2, shield.copy(maxDecodeHeight = 720)).maxHeightPerWindow).isEqualTo(720)
    }

    @Test fun `layouts stay on screen and only PiP overlaps`() {
        for (layout in MultiViewLayout.entries) {
            val cells = layout.cells()
            assertThat(cells.size).isEqualTo(layout.windows)
            cells.forEach { c -> assertThat(c.x >= 0 && c.y >= 0 && c.x + c.w <= 1.0001f && c.y + c.h <= 1.0001f).isTrue() }
            if (layout == MultiViewLayout.PIP_2) continue
            for (i in cells.indices) for (j in i + 1 until cells.size) {
                val a = cells[i]; val b = cells[j]
                val overlap = a.x < b.x + b.w - 0.0001f && b.x < a.x + a.w - 0.0001f && a.y < b.y + b.h - 0.0001f && b.y < a.y + a.h - 0.0001f
                assertThat(overlap).isFalse()
            }
        }
        assertThat(MultiViewLayout.forWindows(2)).containsExactly(MultiViewLayout.SPLIT_2, MultiViewLayout.PIP_2)
        assertThat(MultiViewLayout.forWindows(4)).contains(MultiViewLayout.FOCUS_1_3)
        assertThat(MultiViewLayout.forWindows(4)).doesNotContain(MultiViewLayout.GRID_9)
    }

    @Test fun `runtime fallback lowers resolution, then closes, never the primary`() {
        val f = MultiViewFallback(sustainSeconds = 3)
        fun tick(window: Int, dropped: Int, cap: Int, failed: Boolean = false) = f.onTick(listOf(MultiViewFallback.WindowStats(window, failed, dropped, 25 - dropped, cap)))
        assertThat(tick(2, 10, 720)).isEmpty()
        assertThat(tick(2, 10, 720)).isEmpty()
        assertThat(tick(2, 10, 720)).containsExactly(MultiViewFallback.Action.LowerResolution(2, 540))
        assertThat(tick(2, 0, 540)).isEmpty() // recovered
        repeat(2) { tick(1, 12, 360) }
        assertThat(tick(1, 12, 360).single()).isInstanceOf(MultiViewFallback.Action.CloseWindow::class.java)
        assertThat(tick(3, 0, 540, failed = true).single()).isInstanceOf(MultiViewFallback.Action.CloseWindow::class.java)
        assertThat(tick(0, 0, 720, failed = true)).isEmpty() // primary is never closed automatically
    }
}
