@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toRect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.magstrem.core.model.PictureMode
import com.magstrem.core.model.SubtitleStyle
import kotlin.math.roundToInt

/**
 * The place on a screen where the channel's picture shows. With the app's [VideoStage] it claims the stage for this
 * place and clears its own area, so the one shared picture beneath the screens shows through ([SharedVideoLayer]).
 * Without a stage (a screen rendered on its own) it draws its own view, as [PlayerVideoSurface].
 */
@Composable
fun StageVideo(
    player: Player,
    modifier: Modifier = Modifier,
    subtitleStyle: SubtitleStyle = SubtitleStyle(),
    pictureMode: PictureMode = PictureMode.FIT,
) {
    val stage = LocalVideoStage.current
    if (stage == null) {
        PlayerVideoSurface(player, modifier, subtitleStyle, pictureMode = pictureMode)
    } else {
        val owner = remember { Any() }
        val look = VideoLook(subtitleStyle, pictureMode)
        val latest by rememberUpdatedState(player to look)
        // First claim on the first frame (its order among screens), then each new player or look.
        SideEffect { stage.claim(owner, player, look) }
        DisposableEffect(stage, owner) { onDispose { stage.release(owner) } }
        Box(
            modifier
                .onGloballyPositioned { c ->
                    val (p, l) = latest
                    // The whole box, also where a parent clips it: the hole below shows only the visible part.
                    stage.claim(owner, p, l, IntRect(c.positionInWindow().round(), c.size))
                }
                // A hole down to the shared picture. Every screen holding a claim clears its area, also while it fades
                // out under the next one, so the moving picture shows through instead of a black box.
                .drawBehind { drawRect(Color.Black, blendMode = BlendMode.Clear) },
        )
    }
}

/**
 * The app's one video view, beneath every screen. It shows the [VideoStage.active] claim's player at that claim's
 * place; when another screen takes the picture (the guide's window going full screen, Back into the window), the view
 * moves and resizes there with [animationSpec]. The view and its surface stay the same as long as any screen claims the
 * picture, so a player handed from one screen to the next keeps drawing into the very same surface.
 */
@Composable
fun SharedVideoLayer(stage: VideoStage, animationSpec: FiniteAnimationSpec<Rect>, modifier: Modifier = Modifier) {
    val shown = stage.active ?: return
    val target = shown.bounds?.toRect() ?: return
    // Starts at the first place (no animation when the picture first appears).
    val place = remember { Animatable(target, Rect.VectorConverter) }
    val move = remember { MoveState(shown.owner) }
    LaunchedEffect(target, shown.owner) {
        // Another screen took the picture: grow or shrink to its place. The screen arriving settles into position
        // while that runs (its entry transition), and those steps carry the same movement on. Otherwise the picture
        // follows its screen at once (Home's preview scrolling with the page, Fan View).
        if (shown.owner !== move.owner) {
            move.owner = shown.owner
            move.changingScreens = true
        }
        if (move.changingScreens) {
            place.animateTo(target, animationSpec)
            move.changingScreens = false // not reached when a newer place interrupts the movement: that one carries it on
        } else if (place.targetValue != target) {
            place.snapTo(target)
        }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        AndroidView(
            modifier = Modifier.layout { measurable, constraints ->
                // Read here, in layout: the animation moves the view without recomposing anything.
                val r = place.value
                val w = r.width.roundToInt().coerceAtLeast(1)
                val h = r.height.roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place((r.left - origin.x).roundToInt(), (r.top - origin.y).roundToInt())
                }
            },
            factory = { ctx -> newPlayerView(ctx).apply { player = shown.player } },
            update = { view ->
                view.player = shown.player
                view.applyLook(shown.look)
            },
            onRelease = { it.player = null },
        )
    }
}

/** Which screen the picture was last placed for, and whether it is on its way from one screen's place to another's. */
private class MoveState(var owner: Any) {
    var changingScreens = false
}
