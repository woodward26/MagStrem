# Compose Performance Audit — 2026-11-14 — app (all UI modules)

Method from [skydoves/compose-performance-skills](https://github.com/skydoves/compose-performance-skills)
(`audit/auditing-compose-performance`), motion values checked against
[pbakaus/impeccable](https://github.com/pbakaus/impeccable) (`reference/animate.md`), and a smell pass in the
style of [mattpocock/skills code-review](https://github.com/mattpocock/skills/tree/main/skills/engineering/code-review).

## Environment
- Compose BOM 2026.09.00 (UI 1.12.1), Kotlin 2.4.21 (strong skipping on by default), AGP 9.5.1
- Device: **none**. This environment has no Android TV and no emulator.

## Baseline (Phase 1) — not measured
The audit asks for Macrobenchmark `FrameTimingMetric` and `StartupTimingMetric` on a real device, release + R8,
before and after each fix. That could not be done here. **No frame-time or startup numbers are claimed.**
What is in place for when a TV is available: release builds use R8 (`proguard-android-optimize.txt`, resource
shrinking), and `app/src/main/baseline-prof.txt` holds hand-written package rules (to be replaced by a generated
profile from real journeys).

## Diagnosis (Phase 2)
Compose compiler reports (`./gradlew :app:compileReleaseKotlin -PcomposeReports=true`, written to each module's
`build/compose-reports`):
- Restartable composables: 107, all skippable (0 restartable-not-skippable).
- Unstable UI state classes: 3 → 1 after fixes (HomeUiState, BrowserUiState fixed; VodUiState stays unstable
  because it carries a `Bitmap` seek preview, on one screen only).
- Phase-misplaced reads found by search (animated values read during composition):
  - `MagFocusSurface` (every focusable card, button and chip): fill and ring colours animated with
    `animateColorAsState` and passed as parameters, so each frame of a focus fade recomposed both the card that
    lost focus and the one that gained it. **Highest frequency × cost in the app**: it runs on every D-pad press.
  - Guide cells: per-cell fill animated the same way, inside rows of a 20k-channel grid; cells unkeyed inside
    their row, so moving the time window could hand one cell's animation state to another.
- Lists: keys present on all dynamic lists; no `contentType` anywhere.
- Flow collection: screens use `collectAsStateWithLifecycle`; the shell's `collectAsState` calls are on the
  activity-level composition (always visible), which is acceptable.

## Fixes applied (Phase 3)
| Skill | Change | Files | Measured delta |
| ----- | ------ | ----- | -------------- |
| recomposition/deferring-state-reads | Focus fill and ring drawn in the draw phase (state read inside `drawBehind` / `drawWithCache`), inside the surface so the focus glow stays underneath | core/designsystem/Components.kt | not measured (no device) |
| recomposition/deferring-state-reads + lists | Guide cell fill read in `drawBehind`; cells keyed by start time | feature/epg/GuideScreen.kt | not measured |
| stability/stabilizing-compose-types | Stability config widened to nested model classes (`**`) and three data-layer result types; `CategoryFilter` marked `@Immutable` | compose_stability_config.conf, ChannelBrowserViewModel.kt | 2 UI state classes now stable (compiler report) |
| lists/optimizing-lazy-layouts | `contentType` on Home shelves and billboard | feature/home/HomeScreen.kt | not measured |
| (impeccable motion) | Focus lift spring damping 0.7 → 0.8: no visible overshoot on every move; other timings (140/260/420 ms, decelerating curve) already inside the guidance | core/designsystem/Motion.kt | — |
| (code-review: Duplicated Code) | PIN error text defined once on `PinResult` instead of in the shell and the profiles screen | ProfileRepository.kt, MainActivity.kt, ProfilesViewModel.kt | — |

Visual check: the screenshot harness renders were compared before/after for the focused card (a first version drew
the fill under the focus glow and greyed the card; caught in the render and fixed).

## Verification (Phase 4) — open
- Run Macrobenchmark (startup, guide scroll, Home rows) on a TV, before (0.14.0) and after (0.15.0).
- Generate a real Baseline Profile from those journeys to replace the hand-written rules.
- Add a CI stability gate once a baseline is committed.

## Open items
- Code-review smells left for later: picture-mode and audio-sync handlers are duplicated between the live and
  on-demand player view models (small; extracting them would add indirection for two call sites).
