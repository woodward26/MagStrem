# MagStrem AI — v1 scope

What has to be true for v1 to ship, what is in it, and what is deliberately left for later. Status labels and test
evidence live in [`STATUS.md`](STATUS.md); this file is the scope decision.

## In v1

Everything a first-time viewer needs to get from "installed" to "watching", plus the features promoted for v1.

| Area | What it means for v1 |
|---|---|
| Setup wizard | First launch with no playlist opens it: Xtream Codes or M3U (or "I'm not sure", which works it out from a pasted address), a real connection test with the actual error, optional guide, import that survives a failure (Retry). |
| Live playback | Player with the decoder pool, channel up/down, last channel, info banner, failover between versions of a channel. |
| EPG grid | Guide with catch-up, reminders, search, stale-guide hint. |
| Movies / TV Shows | Two tabs, typed rows (trending with a TMDB key, new, top rated, genres, random), per-source type switches. |
| Unified search | Channels, programmes and on-demand titles, with All / Movies / TV Shows chips. |
| Voice search | Search-screen mic and in-player voice commands, only when the TV has a speech recogniser; no microphone permission, no transcripts stored or logged. |
| Catch-up | Archive playback for Xtream and M3U catch-up rules. |
| Refresh | Per-playlist interval (default 6 h), guide downloads skipped when the server says "not modified", "Updated … ago" / Stale. |
| Provider Health | Per-playlist counts from the database, six-step diagnostics, sanitised support bundle. |
| Crash recovery | Crash log with the last 50 events (cleaned), "Resume last playback?" after a crash during playback. |
| Parallax | On by default for layered artwork only; off on low-memory TVs (< 2 GB or Android low-RAM). |
| Trailer audio on expand | **Not in this build** — there is no trailer panel to unmute (see "Not built"). Kept in scope; blocked on a playable trailer source. |

## Deferred to v1.1+

| Item | Why it waits |
|---|---|
| Cross-device sync | Needs an account service; v1 must work fully without any account. |
| Web companion (as a v1 feature) | Pairing exists, but v1's definition of done does not depend on a phone. |
| Cloud backup | Needs a hosted store; the local encrypted backup covers moving to a new TV. |
| Scheduled recording | Needs storage policy and conflict handling tested on real hardware first. |
| Picture-in-picture | Android TV support varies by device; it stays opt-in and outside the v1 gate. |
| Live timeshift buffer | Uses local storage heavily; needs measurement on low-end TVs first. |

Note: earlier releases already contain working code for several deferred items (the LAN companion, local
recordings, timeshift, opt-in picture-in-picture). They are kept and stay off by default where they were opt-in,
but they are **not** part of the v1 definition of done and are not promised in v1 notes.

## Definition of v1 done

1. A fresh install reaches a playing channel through the setup wizard, with no other help.
2. Every wizard failure says what actually went wrong (HTTP status, timeout, DNS, missing #EXTM3U, not XMLTV).
3. Playlists and guides refresh on their own and say when they are stale.
4. Provider Health and Run diagnostics explain a broken provider without network calls on open, and the export holds
   no logins, addresses or stream links.
5. A crash leaves a cleaned log and never auto-tunes on restart.
6. Debug build, unit/Robolectric tests, lint and the signed release verification all pass.
7. Run on at least one physical Android TV (not yet done: no device in this build environment).

## Startup

Before the first frame: the crash handler and one memory check (`@StartupCritical`, grep for it), DataStore's first
read, the theme and navigation host. Everything else is lazy or in the background: WorkManager scheduling (lazy
instance), the guide freshness check, OkHttp and Coil (created on first use), Room (opened on its first query),
progress sync. Home calls `reportFullyDrawn()` once its content shows. No macrobenchmark number exists yet: the
benchmark library is not a dependency and there is no device here.

## State contract

Screen state is an immutable `UiState` (data class; sealed where a screen has distinct modes) exposed as a
`StateFlow` from its ViewModel; ViewModels hold no Compose state (scan: 0 of the app's ViewModels use
`mutableStateOf`). One-shot effects are delivered as `Channel`/`SharedFlow` or as a field the screen consumes.

## Not built

- **Trailer audio unmute (brief 6g):** the app has no expandable trailer panel. TMDB trailers are YouTube videos, which
  Media3 cannot play without extracting streams from YouTube (against its terms) or a WebView player. Needs a decision
  on a trailer source before the ducking work (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, 15 % duck) has anything to act on.
- **Per-codec zap timings (6b) and macrobenchmarks:** need a physical TV and the benchmark dependency.
- **Stalker / MAC portals:** recognised and explained by the wizard, not supported (they need a spoofed device identity).
- **M3U from a local file:** the wizard takes addresses; most TVs have no document picker.
