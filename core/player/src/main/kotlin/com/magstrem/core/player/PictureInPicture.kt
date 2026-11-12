package com.magstrem.core.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Picture-in-picture state shared between the activity (which can enter it, and is told when it does) and the
 * player screens (which say when there is a picture worth keeping, and hide their controls while it is small).
 */
class PipHost {
    /** A player screen is showing video that is playing. */
    var eligible by mutableStateOf(false)
    /** The activity is in picture-in-picture mode now. */
    var active by mutableStateOf(false)
}

val LocalPipHost = staticCompositionLocalOf<PipHost?> { null }

/** Marks the current screen's video as worth keeping in a corner window while [playing]. */
@Composable
fun PipEligibleEffect(playing: Boolean) {
    val host = LocalPipHost.current ?: return
    DisposableEffect(host, playing) {
        host.eligible = playing
        onDispose { host.eligible = false }
    }
}

/** True while the app is shrunk into a picture-in-picture window: show the video only. */
@Composable
fun inPictureInPicture(): Boolean = LocalPipHost.current?.active == true
