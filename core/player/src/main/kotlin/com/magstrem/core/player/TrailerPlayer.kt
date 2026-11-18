@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.magstrem.core.model.Trailer
import com.magstrem.core.playback.TrailerFocus

/**
 * Audio focus for a trailer: transient, and other players may duck (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK), so the film
 * or channel underneath keeps playing quietly. [onLost] runs when another app takes the sound.
 */
class AndroidTrailerFocus(context: Context, onLost: () -> Unit) : TrailerFocus {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build(),
        )
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost()
        }
        .build()

    override fun request(): Boolean = audio?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    override fun abandon() { audio?.abandonAudioFocusRequest(request) }
}

private val trailerHttp: okhttp3.OkHttpClient by lazy { okhttp3.OkHttpClient.Builder().followSslRedirects(true).build() }

/**
 * A trailer file playing in a panel: its own small player that never takes audio focus itself (the panel's
 * TrailerAudio does that), muted unless [volume] says otherwise, stopped and released when it leaves the screen.
 * [onEnded] runs at the end of the file or when it cannot be played (the panel then closes).
 */
@Composable
fun TrailerVideo(trailer: Trailer, volume: Float, modifier: Modifier = Modifier, onEnded: () -> Unit = {}) {
    val context = LocalContext.current
    val ended = rememberUpdatedState(onEnded)
    val url = trailer.url ?: return
    val player = remember(url) {
        // OkHttp like the app's other players: trailers on a home server are often plain http.
        val http = OkHttpDataSource.Factory(trailerHttp).setUserAgent("MagStremAI/0.1 (Android TV)").setDefaultRequestProperties(trailer.headers)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false)
            .build().apply {
                this.volume = 0f
                setMediaItem(MediaItem.fromUri(url))
                playWhenReady = true
                prepare()
            }
    }
    LaunchedEffect(player, volume) { player.volume = volume.coerceIn(0f, 1f) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.value() }
            override fun onPlayerError(error: PlaybackException) { ended.value() }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                this.player = player
            }
        },
        update = { it.player = player },
        modifier = modifier,
    )
}
