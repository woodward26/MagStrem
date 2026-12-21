@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Build
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.FrameRatePrefs
import com.magstrem.core.model.SubtitleBackground
import com.magstrem.core.model.SubtitleStyle
import com.magstrem.core.playback.DisplayMode
import com.magstrem.core.playback.DisplayModeChooser

/**
 * Video surface + Media3's subtitle renderer, with all built-in controls disabled
 * (MagStrem draws its own Compose HUD). Keeps the screen on while attached.
 */
@Composable
fun PlayerVideoSurface(
    player: Player,
    modifier: Modifier = Modifier,
    subtitleStyle: SubtitleStyle = SubtitleStyle(),
    overlay: Boolean = false,
    pictureMode: com.magstrem.core.model.PictureMode = com.magstrem.core.model.PictureMode.FIT,
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx -> newPlayerView(ctx, overlay).apply { this.player = player } },
        update = { view ->
            view.player = player
            view.applyLook(VideoLook(subtitleStyle, pictureMode))
        },
        onRelease = { it.player = null },
    )
}

/** A video view with Media3's own controls off (MagStrem draws its HUD in Compose); keeps the screen on while attached. */
internal fun newPlayerView(ctx: Context, overlay: Boolean = false): PlayerView = PlayerView(ctx).apply {
    useController = false
    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    keepScreenOn = true
    // Zapping: the last picture of the old channel stays up until the new one draws its first frame,
    // instead of PlayerView closing its black shutter while the next stream prepares. (The video is
    // on a SurfaceView, PlayerView's default, so it stays on the hardware overlay plane.)
    setKeepContentOnPlayerReset(true)
    isFocusable = false
    isFocusableInTouchMode = false
    // A picture-in-picture window's surface must sit above the main one.
    if (overlay) (videoSurfaceView as? android.view.SurfaceView)?.setZOrderMediaOverlay(true)
}

/** Picture mode and the viewer's subtitle style. */
internal fun PlayerView.applyLook(look: VideoLook) {
    resizeMode = when (look.pictureMode) {
        com.magstrem.core.model.PictureMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        com.magstrem.core.model.PictureMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        com.magstrem.core.model.PictureMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }
    applySubtitleStyle(this, look.subtitleStyle)
}

private fun applySubtitleStyle(view: PlayerView, style: SubtitleStyle) {
    val sv = view.subtitleView ?: return
    val fg = style.color.argb.toInt()
    val caption = when (style.background) {
        SubtitleBackground.NONE -> CaptionStyleCompat(fg, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null)
        SubtitleBackground.OUTLINE -> CaptionStyleCompat(fg, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null)
        SubtitleBackground.SHADOW -> CaptionStyleCompat(fg, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Color.BLACK, null)
        SubtitleBackground.BOX -> CaptionStyleCompat(fg, Color.argb(235, 0, 0, 0), Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null)
        SubtitleBackground.SEMI_BOX -> CaptionStyleCompat(fg, Color.argb(130, 0, 0, 0), Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null)
    }
    // The user's style wins over colours/fonts embedded in the stream (positions are still respected).
    sv.setApplyEmbeddedStyles(false)
    sv.setApplyEmbeddedFontSizes(false)
    sv.setStyle(caption)
    sv.setFractionalTextSize(style.size.fraction)
    sv.setBottomPaddingFraction(style.bottomPaddingPercent / 100f)
}

/**
 * Refresh-rate matching in [FrameRateMode.ALWAYS]: asks the window for a display mode whose refresh rate
 * matches [frameRate] (Android may blank the screen briefly while switching). The switch waits for
 * [FrameRatePrefs.switchDelayMs] of unchanged video first, so zapping through channels does not blank the screen
 * at each one; the TV's own mode comes back when the player screen leaves. SEAMLESS is handled inside ExoPlayer
 * (Surface.setFrameRate, Android 11+), where the system decides and the delay and 50/60 options do not apply.
 */
@Composable
fun DisplayModeEffect(frameRate: Float?, prefs: FrameRatePrefs) {
    val activity = LocalContext.current.findActivity() ?: return
    val original = remember(activity) { activity.window.attributes.preferredDisplayModeId }
    LaunchedEffect(frameRate, prefs) {
        if (prefs.mode != FrameRateMode.ALWAYS || frameRate == null || frameRate <= 0) return@LaunchedEffect
        if (prefs.switchDelayMs > 0) kotlinx.coroutines.delay(prefs.switchDelayMs.toLong())
        val window = activity.window
        val display = (if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay) ?: return@LaunchedEffect
        DisplayModeChooser.choose(display.supportedModes.map { it.toModel() }, display.mode.toModel(), frameRate, prefs.only5060)?.let { target ->
            window.attributes = window.attributes.apply { preferredDisplayModeId = target.id }
        }
    }
    DisposableEffect(activity) {
        onDispose {
            val window = activity.window
            if (window.attributes.preferredDisplayModeId != original) window.attributes = window.attributes.apply { preferredDisplayModeId = original }
        }
    }
}

private fun Display.Mode.toModel() = DisplayMode(modeId, physicalWidth, physicalHeight, refreshRate)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
