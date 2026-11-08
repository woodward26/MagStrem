package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.BufferProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The host JVM cannot load NextLib's Android (bionic) FFmpeg libraries, which is exactly the situation of a
 * device where loading fails: the player must still build with NextLib's renderers factory and treat FFmpeg
 * as unavailable instead of crashing. Real decoding can only be verified on an ARM TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FfmpegIntegrationTest {
    @Test fun `player builds with NextLib renderers and survives missing native libraries`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val c = LivePlayerController(context, OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            assertThat(c.ffmpegAvailable).isFalse()
            assertThat(c.player.rendererCount).isGreaterThan(0) // platform renderers still present
            c.setVideoDecoder(DecoderChoice.HARDWARE)
            c.setAudioDecoder(DecoderChoice.FFMPEG)
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(c.state.value.videoDecoder).isEqualTo(DecoderChoice.HARDWARE)
            assertThat(c.state.value.audioDecoder).isEqualTo(DecoderChoice.FFMPEG)
            assertThat(MagRenderersFactory::class.java.superclass.name).isEqualTo("io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory")
        } finally {
            c.release()
            scope.cancel()
        }
    }
}
