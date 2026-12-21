# Shared video layer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One video surface for the whole app, so the guide window (and Home, Live TV, sports windows) and full screen
are two sizes of the same picture: no surface move, no reconnect, no black frame.

**Architecture:** `VideoStage` (state: who wants the picture, which player, where, how) is provided to every screen
through `LocalVideoStage`. Screens draw `StageVideo` where the picture goes: it claims the stage with its bounds and
clears its own area to transparent. `SharedVideoLayer`, placed once in `MainActivity` beneath the navigation host,
holds the one `PlayerView` and moves/resizes it to the active claim's bounds, animating between owners.

**Tech Stack:** Kotlin, Jetpack Compose for TV, Media3 1.11.1 (`PlayerView`, SurfaceView), Robolectric, Truth.

Spec: `docs/superpowers/specs/2026-12-21-shared-video-layer-design.md`.

## Global Constraints

- No new dependencies (third-party or new module edges). core:player must not depend on core:designsystem: the
  animation spec is passed in by the app.
- Security guards (core:common SecurityGuardsTest): no println/printStackTrace/System.err in main code; no stream URLs
  or tokens in logs or breadcrumbs (channel ids only).
- Design rules: MagColors tokens only; text ≥12 sp; no font weight below Medium; sentence case; no em dash or " · " in
  string literals; one-pixel strokes only in hairlineDivider. Check visual changes in all six theme presets.
- Commits: one module per commit, author "MagStrem Dev" <279850432+woodward26@users.noreply.github.com>, trailers
  `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` and
  `Claude-Session: https://claude.ai/code/session_0176vji4oAXraYGQKX4VBTnD`.
- Never claim it works on a TV: "not tested on a TV".

---

### Task 1: VideoStage state holder

**Files:**
- Create: `core/player/src/main/kotlin/com/magstrem/core/player/VideoStage.kt`
- Test: `core/player/src/test/kotlin/com/magstrem/core/player/VideoStageTest.kt`

**Interfaces:**
- Produces:
  - `class VideoStage { val active: Claim?; fun claim(owner: Any, player: Player, look: VideoLook = VideoLook(), bounds: IntRect? = null); fun release(owner: Any) }`
  - `data class VideoStage.Claim(val owner: Any, val player: Player, val bounds: IntRect?, val look: VideoLook)`
  - `data class VideoLook(val subtitleStyle: SubtitleStyle = SubtitleStyle(), val pictureMode: PictureMode = PictureMode.FIT)`
  - `val LocalVideoStage: ProvidableCompositionLocal<VideoStage?>` (default null)

- [ ] **Step 1: Write the failing test**

```kotlin
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.magstrem.core.player

import androidx.compose.ui.unit.IntRect
import androidx.media3.test.utils.StubPlayer
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.PictureMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which screen's place the app's one picture goes to, as screens come and go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoStageTest {
    private val window = IntRect(40, 60, 680, 420)
    private val full = IntRect(0, 0, 1920, 1080)
    private val player = object : StubPlayer() {}

    @Test fun `nothing is shown until a claim knows its place`() {
        val stage = VideoStage()
        val guide = Any()
        stage.claim(guide, player)
        assertThat(stage.active).isNull()
        stage.claim(guide, player, bounds = window)
        assertThat(stage.active?.owner).isSameInstanceAs(guide)
        assertThat(stage.active?.bounds).isEqualTo(window)
    }

    @Test fun `the newest screen gets the picture and keeps it while the one underneath still moves`() {
        val stage = VideoStage()
        val guide = Any(); val full = Any()
        stage.claim(guide, player, bounds = window)
        stage.claim(full, player, bounds = this.full)
        assertThat(stage.active?.owner).isSameInstanceAs(full)
        // The guide, fading out under the player, is laid out again: it must not take the picture back.
        stage.claim(guide, player, bounds = IntRect(41, 60, 681, 420))
        assertThat(stage.active?.owner).isSameInstanceAs(full)
    }

    @Test fun `a screen that is not laid out yet leaves the picture where it is`() {
        val stage = VideoStage()
        val guide = Any(); val full = Any()
        stage.claim(guide, player, bounds = window)
        stage.claim(full, player)
        assertThat(stage.active?.owner).isSameInstanceAs(guide)
    }

    @Test fun `leaving gives the picture back to the screen underneath`() {
        val stage = VideoStage()
        val guide = Any(); val full = Any()
        stage.claim(guide, player, bounds = window)
        stage.claim(full, player, bounds = this.full)
        stage.release(full)
        assertThat(stage.active?.owner).isSameInstanceAs(guide)
        assertThat(stage.active?.bounds).isEqualTo(window)
        stage.release(guide)
        assertThat(stage.active).isNull()
    }

    @Test fun `a new player or look changes the claim in place, and a place given once is kept`() {
        val stage = VideoStage()
        val guide = Any()
        val other = object : StubPlayer() {}
        stage.claim(guide, player, bounds = window)
        stage.claim(guide, other, VideoLook(pictureMode = PictureMode.ZOOM))
        assertThat(stage.active?.player).isSameInstanceAs(other)
        assertThat(stage.active?.look?.pictureMode).isEqualTo(PictureMode.ZOOM)
        assertThat(stage.active?.bounds).isEqualTo(window)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :core:player:testDebugUnitTest --tests 'com.magstrem.core.player.VideoStageTest'`
Expected: FAIL, compilation error "Unresolved reference: VideoStage".

- [ ] **Step 3: Write minimal implementation**

```kotlin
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
        if (i < 0) { claims += Claim(owner, player, bounds, look); return }
        val old = claims[i]
        val new = old.copy(player = player, look = look, bounds = bounds ?: old.bounds)
        if (new != old) claims[i] = new
    }

    /** [owner] no longer shows the picture; the claim under it, if any, is shown again. */
    fun release(owner: Any) { claims.removeAll { it.owner === owner } }
}

/** How the picture is drawn for a claim: the viewer's subtitle style and picture mode (full screen), defaults elsewhere. */
@Immutable
data class VideoLook(val subtitleStyle: SubtitleStyle = SubtitleStyle(), val pictureMode: PictureMode = PictureMode.FIT)

/** The app's [VideoStage]; null where there is none (a screen rendered on its own), and [StageVideo] then draws its own view. */
val LocalVideoStage = staticCompositionLocalOf<VideoStage?> { null }
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :core:player:testDebugUnitTest --tests 'com.magstrem.core.player.VideoStageTest'`
Expected: PASS, 5 tests.

- [ ] **Step 5: Commit** (together with Tasks 2 and 3, one core:player commit)

---

### Task 2: StageVideo and SharedVideoLayer composables

**Files:**
- Create: `core/player/src/main/kotlin/com/magstrem/core/player/StageVideo.kt`
- Modify: `core/player/src/main/kotlin/com/magstrem/core/player/PlayerVideoSurface.kt` (extract the PlayerView setup
  and the look so both views share them)

**Interfaces:**
- Consumes: `VideoStage`, `VideoLook`, `LocalVideoStage` (Task 1).
- Produces:
  - `@Composable fun StageVideo(player: Player, modifier: Modifier = Modifier, subtitleStyle: SubtitleStyle = SubtitleStyle(), pictureMode: PictureMode = PictureMode.FIT)`
    (same parameters as `PlayerVideoSurface` minus `overlay`: a drop-in).
  - `@Composable fun SharedVideoLayer(stage: VideoStage, animationSpec: FiniteAnimationSpec<Rect>, modifier: Modifier = Modifier)`
  - `internal fun newPlayerView(ctx: Context, overlay: Boolean = false): PlayerView`
  - `internal fun PlayerView.applyLook(look: VideoLook)`

- [ ] **Step 1: Refactor PlayerVideoSurface.kt.** Replace the factory body and the `update` block with the shared
  helpers; keep behaviour identical:

```kotlin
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
```

- [ ] **Step 2: Create StageVideo.kt**

```kotlin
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
    // Starts at the first place (no animation when the picture first appears); any later place, another screen's
    // or Fan View's, is animated to.
    val place = remember { Animatable(target, Rect.VectorConverter) }
    LaunchedEffect(target) { if (place.targetValue != target) place.animateTo(target, animationSpec) }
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
```

- [ ] **Step 3: Compile**

Run: `./gradlew :core:player:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit** (with Tasks 1 and 3)

---

### Task 3: Picture check only when the surface really changes

**Files:**
- Modify: `core/player/src/main/kotlin/com/magstrem/core/player/PlayerHandoff.kt` (`sharedSurface`, `takeAny`)
- Modify: `core/player/src/main/kotlin/com/magstrem/core/player/LivePlayerController.kt` (`useFullScreen`, `pictureCheckArmed`)
- Test: `core/player/src/test/kotlin/com/magstrem/core/player/HandoffRecoveryTest.kt`

**Interfaces:**
- Produces:
  - `PlayerHandoff.sharedSurface: Boolean` (var, default false; the app sets it true when it installs the stage)
  - `LivePlayerController.useFullScreen(frameRateMode: FrameRateMode, newSurface: Boolean = true)`
  - `LivePlayerController.pictureCheckArmed: Boolean` (read-only, for tests)

- [ ] **Step 1: Write the failing test** (append to HandoffRecoveryTest)

```kotlin
    @Test fun `with one shared surface a hand-over does not wait for a new first picture`() {
        val handoff = PlayerHandoff()
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            c.play(PlaybackRequest(1, server.url("/ch1.ts").toString(), emptyMap(), null))
            step()
            // The player goes to the shared picture's next place: same surface, so no first frame comes again.
            handoff.sharedSurface = true
            handoff.park(c)
            assertThat(handoff.takeAny()).isSameInstanceAs(c)
            assertWithMessage("back into the window on the shared surface").that(c.pictureCheckArmed).isFalse()
            c.useFullScreen(com.magstrem.core.model.FrameRateMode.OFF, newSurface = false)
            assertWithMessage("full screen on the shared surface").that(c.pictureCheckArmed).isFalse()
            // Separate views (no stage): the move is a new surface and the check waits for its first picture.
            handoff.sharedSurface = false
            handoff.park(c)
            assertThat(handoff.takeAny()).isSameInstanceAs(c)
            assertWithMessage("back into the window on a new surface").that(c.pictureCheckArmed).isTrue()
        } finally { c.release() }
    }
```

  (Check `FrameRateMode`'s constant names in core:model before running; use whichever "off" value it has.)

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :core:player:testDebugUnitTest --tests 'com.magstrem.core.player.HandoffRecoveryTest'`
Expected: FAIL to compile: "Unresolved reference: sharedSurface / pictureCheckArmed / newSurface".

- [ ] **Step 3: Implement**

PlayerHandoff:

```kotlin
    /**
     * The app shows every preview and full screen in one shared picture ([VideoStage]): a player handed over keeps
     * drawing into the same surface, so the first-picture check after a move ([LivePlayerController.expectPictureOnNewSurface])
     * is not armed (it would wait for a first frame that never comes again and re-open a healthy channel).
     */
    var sharedSurface = false
```

and in `takeAny()` replace the arming line:

```kotlin
        // Its picture moves back into a small window: re-opened if it does not draw there (only a new surface draws a
        // first frame again).
        if (!sharedSurface) c.expectPictureOnNewSurface()
```

LivePlayerController:

```kotlin
    /** The first-picture check after a move is waiting (tests). */
    val pictureCheckArmed: Boolean get() = handoverArmed

    fun useFullScreen(frameRateMode: FrameRateMode, newSurface: Boolean = true) {
        if (newSurface) expectPictureOnNewSurface()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearVideoSizeConstraints().build()
        applyFrameRateMode(frameRateMode)
        setMuted(false)
        player.setAudioAttributes(MEDIA_AUDIO, true)
    }
```

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew :core:player:testDebugUnitTest --rerun`
Expected: all core:player tests pass (81 + 5 + 1).

- [ ] **Step 5: Commit core:player**

```bash
git add core/player
git commit -q -F - <<'EOF'
player: one shared video picture for previews and full screen

VideoStage holds which screen shows the picture and where; StageVideo claims it and
clears its area; SharedVideoLayer keeps the one PlayerView and moves it between
places. The first-picture check after a move is armed only when the surface changes.

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_0176vji4oAXraYGQKX4VBTnD
EOF
```

---

### Task 4: Install the stage; guide window and full screen use it

**Files:**
- Modify: `app/src/main/kotlin/com/magstrem/tv/MainActivity.kt` (inject `PlayerHandoff`, set `sharedSurface`; create
  the stage; `SharedVideoLayer` first in the root box; provide `LocalVideoStage`)
- Modify: `feature/epg/src/main/kotlin/com/magstrem/feature/epg/GuideScreen.kt:307,426` (`StageVideo`)
- Modify: `feature/livetv/src/main/kotlin/com/magstrem/feature/livetv/PlayerScreen.kt:424` (`StageVideo`)
- Modify: `feature/livetv/src/main/kotlin/com/magstrem/feature/livetv/PlayerViewModel.kt:218` (`newSurface`)
- Test: `app/src/test/kotlin/com/magstrem/tv/ScreenshotTest.kt` (hand-off test)

**Interfaces:**
- Consumes: `VideoStage`, `LocalVideoStage`, `StageVideo`, `SharedVideoLayer`, `PlayerHandoff.sharedSurface`,
  `useFullScreen(mode, newSurface)`.

- [ ] **Step 1: Change the app test first.** In `guide hand-off - …` replace the last assertion block with:

```kotlin
        val (view, full) = players().single()
        assertWithMessage("full screen's player").that(full).isNotSameInstanceAs(window)
        assertWithMessage("the stopped window's player is let go").that((window as androidx.media3.exoplayer.ExoPlayer).isReleased).isTrue()
        assertWithMessage("full screen opens the channel itself (requests before: $before)").that(after.size).isEqualTo(before.size + 1)
        // One picture for the whole app: the window's view and surface are full screen's, only bigger.
        assertWithMessage("the same video view").that(view).isSameInstanceAs(windowView)
        assertWithMessage("the same surface").that((view.videoSurfaceView as android.view.SurfaceView).holder).isSameInstanceAs(windowHolder)
        assertWithMessage("full screen draws into it").that(boundHolder(full)).isSameInstanceAs(windowHolder)
        assertWithMessage("it fills the screen").that(view.width to view.height).isEqualTo(screen)
```

  with, before the second OK:

```kotlin
        val (windowView, _) = players().single()
        val windowHolder = (windowView.videoSurfaceView as android.view.SurfaceView).holder
        val frame = compose.onNodeWithTag("guide-picture").fetchSemanticsNode().boundsInWindow
        assertWithMessage("the picture sits in the guide's window").that(windowView.width).isEqualTo(frame.width.roundToInt())
        var screen = 0 to 0
        compose.activityRule.scenario.onActivity { a -> screen = a.window.decorView.width to a.window.decorView.height }
```

  and in `guide - Back from full screen keeps the picture in the window…` add after the first Back settles: the single
  PlayerView is the same instance as in full screen and its width equals the `guide-picture` node's width.

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.magstrem.tv.ScreenshotTest' --tests '*guide*'`
Expected: FAIL on "the same video view" (today full screen has its own view).

- [ ] **Step 3: Implement**

MainActivity (fields and onCreate, before `setContent`):

```kotlin
    @Inject lateinit var handoff: com.magstrem.core.player.PlayerHandoff
    ...
        // Previews and full screen share one picture (SharedVideoLayer): a hand-over never changes the surface.
        handoff.sharedSurface = true
```

In `MagStremApp`, next to `playerOverlay`:

```kotlin
    // The app's one video picture: screens claim it with StageVideo, the layer below them draws it.
    val videoStage = remember { com.magstrem.core.player.VideoStage() }
```

First child of the root `Box` (before the padded content box):

```kotlin
        com.magstrem.core.player.SharedVideoLayer(videoStage, MagMotion.standard())
```

In the `CompositionLocalProvider` around `NavHost`, add:

```kotlin
                com.magstrem.core.player.LocalVideoStage provides videoStage,
```

GuideScreen: both `PlayerVideoSurface(c.player, Modifier.fillMaxSize())` become
`com.magstrem.core.player.StageVideo(c.player, Modifier.fillMaxSize())`; drop the unused import.

PlayerScreen line 424:

```kotlin
        (controller ?: handedBack)?.let { com.magstrem.core.player.StageVideo(it.player, videoModifier, ui.subtitleStyle, pictureMode = ui.pictureMode) }
```

PlayerViewModel line 218:

```kotlin
                taken?.also { it.useFullScreen(prefs.frameRateMode, newSurface = !handoff.sharedSurface) }
```

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.magstrem.tv.ScreenshotTest' --tests '*guide*'`
Expected: PASS.

- [ ] **Step 5: Commit** one commit per module: feature:epg, feature:livetv, app.

---

### Task 5: Home, Live TV and sports windows on the stage

**Files:**
- Modify: `feature/home/src/main/kotlin/com/magstrem/feature/home/HomeScreen.kt:499`
- Modify: `feature/livetv/src/main/kotlin/com/magstrem/feature/livetv/ChannelBrowserScreen.kt:141`
- Modify: `feature/sports/src/main/kotlin/com/magstrem/feature/sports/SportsHub.kt:229,419`

- [ ] **Step 1:** Replace each `com.magstrem.core.player.PlayerVideoSurface(X.player, Modifier.fillMaxSize())` with
  `com.magstrem.core.player.StageVideo(X.player, Modifier.fillMaxSize())`.
- [ ] **Step 2:** Run `./gradlew :feature:home:testDebugUnitTest :feature:livetv:testDebugUnitTest :feature:sports:testDebugUnitTest :feature:epg:testDebugUnitTest --rerun`; expected PASS.
- [ ] **Step 3:** Run the full app suite `./gradlew :app:testDebugUnitTest`; expected 0 failed. Look at the guide,
  player, Home and sports hub screenshots in all six theme presets (holes render as empty black on the host; nothing
  else may change).
- [ ] **Step 4:** Commit per module (feature:home, feature:livetv, feature:sports).

---

### Task 6: Gate, STATUS, release 0.99.0

- [ ] core:common security guards and design rules: `./gradlew :core:common:testDebugUnitTest --rerun` (and the
  design rules test wherever it lives), lint on core:player, feature:epg, feature:livetv, app.
- [ ] docs/STATUS.md entry "## 0.99.0 (2026-12-21): one picture from the guide window to full screen" with what
  changed, "Not tested on a TV", and the Gate (local) line.
- [ ] app/build.gradle.kts: versionCode 122, versionName "0.99.0".
- [ ] Push both branches when main CI is idle; wait for the run; download, verify (sha256, aapt2 badging, apksigner);
  send the APK; add the Gate (CI) line.
