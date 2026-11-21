package com.magstrem.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.common.MemoryManager
import com.magstrem.core.common.TrimLevel
import com.magstrem.core.common.Trimmable
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoryDiagnosticsTest {
    @Test fun `a reading is measured, keeps RAM and storage apart, and Free memory trims what can be rebuilt`() {
        val trimmed = mutableListOf<TrimLevel>()
        val cache = object : Trimmable { override val trimName = "test cache"; override fun trim(level: TrimLevel) { trimmed += level } }
        val manager = MemoryManager(setOf(cache))
        val d = MemoryDiagnostics(ApplicationProvider.getApplicationContext<Context>(), manager)

        val s = d.snapshot(imageMemory = 12L * 1_048_576 to 48L * 1_048_576, imageDisk = 30L * 1_048_576, activePlayers = 1)
        assertThat(s.javaHeapUsedBytes).isGreaterThan(0)
        assertThat(s.javaHeapMaxBytes).isAtLeast(s.javaHeapUsedBytes)
        assertThat(s.pressure).isNull()
        val lines = s.lines().toMap()
        assertThat(lines["Image memory cache"]).isEqualTo("12.0 MB of 48.0 MB")
        assertThat(lines["Image disk cache (storage)"]).isEqualTo("30.0 MB")
        assertThat(lines["Active players"]).isEqualTo("1")
        assertThat(lines["Memory pressure"]).isEqualTo("normal (never asked)")
        assertThat(lines.keys).containsAtLeast("Java heap", "Native heap", "Total PSS", "Graphics", "Database (storage)")

        d.freeNow()
        assertThat(trimmed).containsExactly(TrimLevel.BACKGROUND)
        assertThat(d.snapshot(null, null, 0).lines().toMap()["Memory pressure"]).isEqualTo("background (asked 1 time)")
        assertThat(d.snapshot(null, null, 0).lines().toMap()["Image memory cache"]).isEqualTo("off")
    }
}
