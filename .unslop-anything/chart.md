# Chart

Standing context for UI/UX reviews with the unslop-anything method (https://github.com/erkamyaman/unslop-anything).

- **Platform:** Android TV only (Compose for TV, D-pad remote, 10-foot viewing). No touch, no phone layout.
- **Stack:** Kotlin, Compose for TV (tv-material3), Hilt, Room, Media3. Detector run with `--platform mobile`.
- **Top tasks:** watch a live channel (guide → OK), follow a live game (sports hub / ticker → channel), resume a film or
  series (home / on demand → title page → play).
- **Brand:** dark night palette (`MagColors` tokens), `MagType` scale, `MagIcons` outline set (one stroke, one style).
  Text never below 12 sp (DesignRulesTest). No other product's name in UI.

## Accepted

- `back-gesture` (`android:enableOnBackInvokedCallback="false"`): TV remotes have a Back key, not a back gesture; the
  layered Back handling (overlays, guide, player) is covered by the back-layer permutation tests.
- `unvirtualized-list` in Settings panes: short, fixed lists of settings; a lazy list would not change anything.
- `status-dot`: every dot is a status with a text or label backup (LIVE, REC, key status labels, map legend, the
  "Playing" description) or a second cue (selected group also has a tinted row). The guide's sport dot is an opt-in
  look setting.
- `glow-shadow` on the rail's orb: the app's mark in the rail. Open question for the owner (see the 2026-11-30 visit).
- Tracked capitals in sports tags, the ticker label and card headers: scoreboard convention, part of the sports look.
