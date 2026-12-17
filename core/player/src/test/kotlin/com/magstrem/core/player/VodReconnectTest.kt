package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.SeekableSource
import com.magstrem.core.model.SeekableSourceOpener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * A film whose connection fails part-way: once the app has reconnected, the film carries on from where the viewer
 * was, not from where it was first opened, and a subtitle the viewer added while watching is still there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VodReconnectTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val film = javaClass.getResource("/ts/gop1s.ts")!!.readBytes() // 12 s
    private val srt = "1\n00:00:00,500 --> 00:01:00,000\nFound while watching\n".toByteArray()

    /** The connection is down: nothing of the film can be read. */
    @Volatile private var down = false

    /** Serves `test://` addresses from memory, so the test decides exactly when the film can be read. */
    private val opener = object : SeekableSourceOpener {
        override fun canOpen(uri: String) = uri.startsWith("test://")
        override fun open(uri: String): SeekableSource {
            val bytes = if (uri.endsWith(".srt")) srt else film
            return object : SeekableSource {
                override val length = bytes.size.toLong()
                override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                    if (down && bytes === film) throw IOException("connection lost")
                    if (position >= bytes.size) return -1
                    val n = minOf(length.toLong(), bytes.size - position).toInt()
                    System.arraycopy(bytes, position.toInt(), buffer, offset, n)
                    return n
                }
                override fun close() = Unit
            }
        }
    }
    private lateinit var scope: CoroutineScope

    @Before fun setUp() { scope = CoroutineScope(SupervisorJob() + Dispatchers.Main) }

    @After fun tearDown() { scope.cancel() }

    private fun until(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw java.util.concurrent.TimeoutException("$what: not met in $timeoutMs ms")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }

    @Test fun `after the connection fails part-way the film carries on from where the viewer was, with the subtitle they added`() {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED, openers = setOf(opener))
        try {
            c.play(PlaybackRequest(1, "test://films/film.ts", emptyMap(), null, isLive = false, startPositionMs = 0))
            until(30_000, "playing") { c.state.value.phase == PlaybackPhase.PLAYING && c.positionMs > 300 }
            c.addSubtitle(ExternalSubtitle("test://subs/found.srt", ExternalSubtitle.MIME_SRT, "en", "Found"))
            until(30_000, "watching with the subtitle") { c.state.value.phase == PlaybackPhase.PLAYING && c.positionMs > 8_000 }
            // The connection drops just as the viewer skips back a little: the player must read the film again, and cannot.
            down = true
            c.seekTo(6_000)
            until(60_000, "the reconnect") { c.state.value.phase == PlaybackPhase.RECOVERING }
            val failedAt = c.positionMs
            assertWithMessage("the failure should come part-way into the film").that(failedAt).isAtLeast(5_000L)
            down = false
            until(60_000, "playing again after reconnecting") { c.state.value.phase == PlaybackPhase.PLAYING && c.isPlaying }
            val resumedAt = c.positionMs
            assertWithMessage("reconnected at $resumedAt ms after failing at $failedAt ms").that(resumedAt).isAtLeast(failedAt - 1_500)
            assertWithMessage("the added subtitle should still be there").that(
                c.player.currentTracks.groups.any { g -> g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { g.getTrackFormat(it).label == "Found" } },
            ).isTrue()
        } finally { c.release() }
    }
}
