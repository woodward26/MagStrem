package com.magstrem.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The on-device performance check, at a small size: the made-up playlist and guide are read in full by the app's own
 * readers and written through its own batching into a scratch database, the report adds up, and nothing is left
 * behind but the report file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PerformanceCheckTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val check = PerformanceCheck(
        context,
        com.magstrem.data.playlists.PlaylistParser { android.util.Xml.newPullParser() },
        com.magstrem.data.xmltv.XmltvParser { android.util.Xml.newPullParser() },
        kotlinx.coroutines.Dispatchers.IO,
    )

    @Test fun `reads and stores every made-up entry, reports each stage, cleans up`() {
        val steps = java.util.Collections.synchronizedList(mutableListOf<String>())
        // As in the app, the check runs off the main thread and asks the main thread for frames: here the test thread
        // is the main thread, so it keeps the main looper turning while the check runs on another.
        val result = java.util.concurrent.CompletableFuture.supplyAsync { runBlocking { check.run("Test", channelCount = 2_000, programmeCount = 4_800) { steps += it } } }
        val deadline = System.currentTimeMillis() + 240_000
        while (!result.isDone && System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        val r = result.get(1, java.util.concurrent.TimeUnit.SECONDS)
        val byName = r.stages.associateBy { it.name }
        // Robolectric runs without the native library: the Kotlin readers only (the native stages appear on a TV).
        assertThat(byName.keys).containsExactly(PerformanceCheck.M3U_PARSE, PerformanceCheck.M3U_REFRESH, PerformanceCheck.XMLTV_PARSE, PerformanceCheck.XMLTV_REFRESH).inOrder()
        assertThat(r.device.toMap()["Native readers"]).startsWith("not in use")
        assertThat(byName.getValue(PerformanceCheck.M3U_PARSE).items).isEqualTo(2_000)
        assertThat(byName.getValue(PerformanceCheck.M3U_REFRESH).items).isEqualTo(2_000)
        assertThat(byName.getValue(PerformanceCheck.XMLTV_PARSE).items).isEqualTo(4_800) // every programme falls inside the window
        assertThat(byName.getValue(PerformanceCheck.XMLTV_REFRESH).items).isEqualTo(4_800)
        assertThat(r.stages.all { it.millis >= 0 && it.peakHeapMb >= 0.0 }).isTrue()
        assertThat(r.playlistParseShare).isNotNull()
        assertThat(r.guideParseShare).isNotNull()
        assertThat(r.inputs.map { it.first }).containsExactly("Playlist", "Guide")
        assertThat(r.inputs.first().second).contains("4,001 lines")
        assertThat(r.device.map { it.first }).containsAtLeast("Device", "Android", "CPU cores", "RAM", "App heap limit")
        assertThat(steps.last()).isEqualTo("Done.")
        // The report is saved; the made-up files and the scratch database are gone; the app's own database was not used.
        assertThat(r.file!!.readText()).contains("playlist: read + database")
        assertThat(File(context.cacheDir, "perf-check").exists()).isFalse()
        assertThat(context.getDatabasePath("perf-check.db").exists()).isFalse()
        assertThat(context.databaseList().toList()).doesNotContain("perf-check.db")
    }
}
