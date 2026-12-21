package com.magstrem.core.player

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntRect
import androidx.media3.common.Player
import com.magstrem.core.model.PictureMode
import com.magstrem.core.model.SubtitleStyle

/**
 * Where the app's one video picture goes. Screens that show a channel (the guide's window, Home's preview, the Live TV
 * list, the sports hub's window, full screen) claim it with [StageVideo]; [SharedVideoLayer] draws the picture in the
 * place of the [active] claim. Handing the player from the window to full screen then only moves and resizes the
 * picture: the surface the decoder draws into never changes, so there is no moment where the picture can be lost.
 * Main thread only (Compose state).
 */
@Stable
class VideoStage {
    /** One screen's wish for the picture: which player, where on the window (pixels, null until laid out) and how. */
    @Immutable
    data class Claim(val owner: Any, val player: Player, val bounds: IntRect?, val look: VideoLook)

    private val claims = mutableStateListOf<Claim>()

    /** The claim shown: the most recent one whose place is known, or null when no screen shows a picture. */
    val active: Claim? get() = claims.lastOrNull { it.bounds != null }

    /**
     * [owner] wants [player] shown with [look], at [bounds] when given (null keeps the place it has). The first call
     * for an owner puts it on top; later calls only update it, so a screen leaving underneath (still laid out while
     * the next one fades in) never takes the picture back.
     */
    fun claim(owner: Any, player: Player, look: VideoLook = VideoLook(), bounds: IntRect? = null) {
        val i = claims.indexOfFirst { it.owner === owner }
        if (i < 0) {
            claims += Claim(owner, player, bounds, look)
            return
        }
        val old = claims[i]
        val new = old.copy(player = player, look = look, bounds = bounds ?: old.bounds)
        if (new != old) claims[i] = new
    }

    /** [owner] no longer shows the picture; the claim under it, if any, is shown again. */
    fun release(owner: Any) {
        claims.removeAll { it.owner === owner }
    }
}

/** How the picture is drawn for a claim: the viewer's subtitle style and picture mode (full screen), defaults elsewhere. */
@Immutable
data class VideoLook(val subtitleStyle: SubtitleStyle = SubtitleStyle(), val pictureMode: PictureMode = PictureMode.FIT)

/** The app's [VideoStage]; null where there is none (a screen rendered on its own), and [StageVideo] then draws its own view. */
val LocalVideoStage = staticCompositionLocalOf<VideoStage?> { null }
