# Shared video layer: one picture from the guide window to full screen

Date: 2026-12-21. Status: approved.

## Problem

Today each screen draws its own video view. OK on the channel in the guide's window hands the running player to the
full-screen player, which then draws it into a second, new surface. The decoder has to move surfaces at the exact
moment two screens swap. 0.98.2 made this recover when it goes wrong (a stopped window is not taken over; a picture
check reopens the channel), but the move itself is still there and is the riskiest part of the hand-off.

## Goal

One video surface for the whole app. The guide window and full screen are only two sizes of it. OK on the channel in
the window grows the picture to full screen; Back shrinks it back into the window. The player, its connection and its
surface never change, so there is nothing to lose.

Success: pressing OK on the playing window and Back again never creates a new surface, never reconnects, and never
shows black. Proven by a test that checks the very same SurfaceView and holder before and after both moves.

## Approaches considered

1. **App-level video layer under the screens (chosen).** One `PlayerView` (SurfaceView) lives in the app's root,
   beneath the navigation host. Screens say where the picture goes; the layer moves and resizes to that place. Keeps
   SurfaceView (hardware overlay, tunnelling, HDR, lowest power), which matters on TV boxes.
2. Guide drawn as an overlay inside the player screen. The player would always own the video, but navigation and
   Back from the guide would have to be rebuilt. Much larger change for the same result.
3. TextureView with its texture carried between views. Seamless moves, but costs GPU composition, drops
   tunnelling and HDR, and is slower on weak boxes. Rejected.

## Design

### Units

- **`VideoStage`** (core:player, plain Kotlin state holder, one per activity). Holds the claims: who wants the
  picture, which player, where (bounds in window pixels) and how (subtitle style, picture mode).
  - `claim(owner, player, bounds, look)`: the first claim by an owner goes on top; later calls by the same owner
    update its player, bounds or look without changing the order.
  - `release(owner)`: removes that claim; the one under it becomes active again.
  - `active`: the top claim, or null. Only the active claim is shown.
  - No Android types besides `Player`, so the ordering rules are unit-tested on the JVM.
- **`StageVideo(player, modifier, look)`** (core:player composable), a drop-in for `PlayerVideoSurface`.
  - With a `LocalVideoStage` present: claims the stage with its own bounds (`onGloballyPositioned`, window
    coordinates) and clears its area to transparent so the layer beneath shows through. A screen keeps clearing
    while it fades out under the next one, so the moving picture shows through it rather than a black box; where
    the layer is not (its place has moved on) the hole shows the dark window beneath.
  - Without a stage (isolated previews, tests that render one screen): falls back to `PlayerVideoSurface`, exactly as
    today.
  - Releases its claim when it leaves the composition.
- **`SharedVideoLayer(stage)`** (core:player composable), placed once in `MainActivity`'s root box, before the
  padded content box and the navigation host.
  - One `PlayerView`, created once and kept while any claim exists. `player` is set to the active claim's player; the
    same player handed between screens is the same object, so the view does nothing and the surface stays.
  - Its offset and size follow the active claim's bounds. When the active owner changes (window to full screen and
    back), the bounds animate with `MagMotion.glide()` (a spring without overshoot, so the arriving screen settling
    into place during its entry transition carries the same movement on); the first claim snaps into place.
    Same-owner bound changes (Home's preview scrolling with the page, Fan View) follow at once, never lagging behind.
  - Never focusable, never takes input. Keeps the screen on while it shows a picture.

### Screens

- **Guide window** (`GuideScreen`): `PlayerVideoSurface` in the window becomes `StageVideo`. Its rounded window frame
  stays; the hole is clipped to the same shape, so the corners stay rounded (the backdrop covers the video's square
  corners). In picture-in-picture the guide claims the whole window.
- **Live player** (`PlayerScreen`): `StageVideo` replaces `PlayerVideoSurface`; its hole clears the root's black
  background where the picture is. Fan View passes its narrowed box, so the picture moves into the corner.
- **Same drop-in at the other windows that hand off to full screen:** Home's preview, the Live TV channel browser's
  preview and the sports hub's corner window. Each is a one-line change.
- Unchanged: MultiView (several surfaces at once), the film/series player, catch-up and mpv. They keep their own views.

### Hand-off and the 0.98.2 checks

- `PlayerHandoff` keeps its job (who owns the player, release on timeout, never adopt a stopped window).
- The picture check after a move (`expectPictureOnNewSurface`) is only armed when the surface really changes. With
  the stage the surface does not change, so `useFullScreen` and `takeAny` get a `newSurface` flag; the stage path
  passes false. Without this, the check would wait for a first frame that never comes again and reopen a healthy
  channel after 4 seconds.
- A channel opened fresh full screen (nothing in the window) claims the stage with its new player; the layer switches
  player once, as today.

### Transitions

Forward (OK on the window): the player screen claims on top, the layer grows from the window rect to full screen
while the guide fades out over it. Back: the guide claims on top again as it comes back, the layer shrinks into the
window while the player screen fades out. Screen fades are the existing navigation transitions; nothing new to tune.

### Error handling

- Two claims visible at once (only during a screen change): the top one decides where the picture is; the other's
  hole shows the dark window until it is gone.
- No claim: the layer is removed and frees its view.
- A claim whose bounds are not known yet (first frame): the layer waits for bounds before showing.
- Hand-back refused (timeshift, an error): the guide has no player, so it makes no claim; the layer goes when the
  player screen leaves.

## Testing

- JVM: `VideoStage` ordering (first claim on top, updates keep order, release reveals the one under, active bounds).
- Robolectric app test: guide window playing, OK, Back. The layer's SurfaceView and its holder are the same object
  before OK, in full screen and after Back; the layer's bounds equal the window rect, then the full screen, then the
  window rect again; no new live request is made. The 0.98.2 test (a stopped window is not taken over) keeps passing.
- `expectPictureOnNewSurface` is not armed on the stage path (no reopen after 4 s on a healthy adopted player).
- Screenshots of the guide and the player in all six theme presets; full app suite, security guards, lint.
- Not testable here: real decoders and the hardware overlay. Will be marked "not tested on a TV".

## Out of scope

MultiView, film/series, catch-up and mpv players; a single shared player across everything; any change to how
channels open, buffer or reconnect.
