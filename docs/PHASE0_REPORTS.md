# Phase 0 reports (no code changed) — waiting for GO

Three briefs, each audited read-only against the repository as of 0.51.0. Nothing below has been built.

---

## 1. Single-connection DVR & recording engine

| Area | Existing implementation | Problem | Recommended solution |
|---|---|---|---|
| Player architecture | `core/player/LivePlayerController`: one ExoPlayer per controller; `prepare()` builds `OkHttpDataSource.Factory(appOkHttp)` → `DefaultDataSource.Factory` → `DefaultMediaSourceFactory` (progressive TS) or `HlsMediaSource` (m3u8). Retries: own backoff (4 tries) + ExoPlayer loader retries; stall watchdog re-opens after 12 s. | — | Keep as is. |
| HTTP connections | One shared `OkHttpClient` (DI), DNS cache + switch; players use it through `OkHttpDataSource`. | Recording uses `forStreaming()` copy of the same client but its **own call**. | Recording must not call the provider at all while a player is on the channel. |
| DataSource pipeline | Factory created per `prepare()`; no hook for a second consumer. | Nothing can observe the bytes the player reads. | Wrap the upstream factory in a `RecordingTapDataSource` (decorator over the existing `DataSource`) or Media3 `TeeDataSource` + a custom `DataSink`. Both exist in media3 1.11.1 (`androidx/media3/datasource/TeeDataSource`, `DataSink`), marked `@UnstableApi` (the project already opts in elsewhere). The tap is installed at `prepare()` time but **inactive** until Record; activating it never re-prepares the player. |
| Recording engine | `core/data/recording/RecordingEngine`: for each job `channels.playbackRequest(...)` then `http.newCall(Request(url…))` and writes raw TS via `StreamRecorder`/`TsSegmenter`. Player's Record pill → `RecordingRepository.schedule/recordNow` → engine. The pill even warns "It uses a second connection". | **Root cause of the duplicate connection: `RecordingEngine` line ~56–64 opens an independent provider request.** | Two paths: (a) *record what is playing* → bytes from the player's tap, zero new requests; (b) *scheduled recording while nothing plays* → keeps its own single connection (it is then the only one). When a viewer tunes to a channel already being recorded in the background, the player should not open a second stream either (future step: feed the player from the recording; reported as a risk, not in scope of phase 1). |
| Timeshift | `TimeshiftSession` downloads TS on its own connection and the player switches to a **local HLS playlist** (the relay pattern this brief wants to avoid). | Same double-connection class of problem, solved by a relay. | Can later move onto the same tap (ring buffer fed by the player's reads); not required for DVR phase 1. |
| Storage | `StorageLocations`: internal `filesDir/recordings` + app-specific dirs on mounted removable volumes (`getExternalFilesDirs`). No SAF. targetSdk 37, minSdk 26. | No user-chosen folder; app-specific dirs on a USB drive are deleted with the app. | Add an optional SAF tree (`OpenDocumentTree`, persisted permission) as a storage location; write via `ContentResolver.openOutputStream`. exFAT support on SHIELD is the OS's mount; not verifiable here. |
| Connection guard | `ChannelRepository.connectionLimit(playlistId)` (Xtream `max_connections`), used by MultiView; `PlaybackGate` counts players (not connections). | No per-provider live connection accounting. | Small `ConnectionLedger` keyed by playlist: player and background recorder register/release; recording-from-tap registers nothing. |
| Media3 compatibility | media3 1.11.1 everywhere. | — | `TeeDataSource`, `DataSink`, `CacheDataSource`, `DefaultDataSource`, `OkHttpDataSource` all present in 1.11.1 (verified in the AAR). |

**Conclusions**
1. Duplicate connection: confirmed in `RecordingEngine` (independent `newCall` per job), triggered by the player's Record pill.
2. The pipeline supports a tee: the player's upstream factory is built in one place (`prepare()`), so a decorator can see every byte ExoPlayer reads, with no new request.
3. Recommended: decorator tap (`RecordingTapDataSource`) + bounded single-writer sink (64 KB chunks, ~2 MB queue, explicit overflow → recording stops and is marked incomplete, playback untouched). No local relay.
4. Files: `core/player/LivePlayerController.kt` (install tap), new `core/player/RecordingTap*.kt`, `core/data/recording/RecordingEngine.kt` (tap mode), `RecordingRepository.kt`, `StorageLocations.kt` (SAF), `feature/livetv/PlayerViewModel.kt` (Record uses tap), Room: recording state field for INCOMPLETE/INTERRUPTED (migration v13).
5. Risks: **HLS** — the tap sees playlists, init segments, keys and possibly several renditions; recording only media segments of the selected rendition (by `DataSpec` and the player's track) is possible but a recording of AES-encrypted segments needs the key too: phase 1 should record progressive TS only and say HLS recording is unavailable. **Reopens** (retries/seek) start new upstream requests that the tap appends to the same file (TS concatenates; gaps are recorded as gaps). Channel switch ends the session. Timeshift (local HLS) cannot be tapped as-is.
6. Tests: mock server counting requests (playback 1, record start/stop 0 extra), byte-for-byte file equality, bounded queue, disk-full, double-stop, channel switch, player release.

---

## 2. Debrid, Custom TV, D-pad keyboard, subtitle sync

| Module | Existing implementation | Missing capabilities | Files affected | Risk |
|---|---|---|---|---|
| Debrid | `data/addons/Addons.kt`: streams parsed; `StreamPlayability.of(url, infoHash, …)` marks infoHash streams `DEBRID_REQUIRED` and **refuses torrents by policy** (class doc: "no torrents/infoHash"); only direct http(s) play. Vault `ByokCredentialStore` (AES-GCM, Keystore) with typed getters/setters. | Provider clients (Real-Debrid, Torbox, Premiumize), availability/resolve flow, vault entries per provider, settings UI, user-confirmed "Add to debrid". | `data/addons/Addons.kt`, new `data/debrid/*`, `ByokCredentialStore.kt`, `MediaSourceRepository`/source resolver, `ApiKeysSettingsScreen.kt` | **Policy conflict:** the repo deliberately excludes torrents (and SecurityGuards/“no P2P” stance in docs). Debrid resolution sends infoHashes to a third-party account; needs your explicit decision. Provider APIs change; real-provider testing needs your keys. |
| Custom TV | VOD items: `MediaItem` has `runtimeMs`, `genres`, `tmdbId/imdbId`; add-on catalogs often lack runtime. Synthetic EPG exists for placeholders (`SyntheticEpgGenerator`). Live channels are playlist rows (`ChannelEntity`). | `custom_channel` table (Room v13), recipe engine (genre/folder/keyword), deterministic schedule (epoch + cycle), playback at offset via the VOD player, guide integration as a virtual playlist. | `core/database` (entity + migration), new `core/data/customtv/*`, `feature/epg` (virtual rows), `feature/vod` (start at offset, auto-advance) | Missing runtimes (fallback: probe duration once, cache); guide currently reads programmes from Room per playlist—virtual channels need a provider hook. |
| D-pad keyboard | All inputs use `TvTextField` (designsystem) → `BasicTextField` + system IME. No Wi-Fi screen exists (Android TV handles Wi-Fi; apps cannot set system Wi-Fi credentials on Android 10+). | `DpadKeyboard` + `DpadTextField`, IME suppression (`LocalSoftwareKeyboardController.hide()` + read-only field with app-driven edits), URL/password layouts. | `core/designsystem` (new keyboard, `TvTextField`), playlist setup screens (`AddSourceScreen.kt`, `Onboarding.kt`) | **"Wi-Fi Settings" target does not exist and cannot exist as described**; propose API-keys and add-source screens instead. Accessibility semantics must be kept by hand. |
| Subtitle sync | Manual offset already exists: `LivePlayerController.setSubtitleOffset(ms)` re-writes **external** subtitle files shifted and re-attaches them (short rebuffer, embedded tracks cannot move); VOD player has the control (±, reset). AutoSync/"sync by ear" (cue-timeline alignment) exists from an earlier release. No OpenSubtitles client. | OpenSubtitles search/download (needs the user's API key + their terms), cache, offset without rebuffer (render-side shift), live player OSD control. | `core/player` (offset path), new `data/subtitles/OpenSubtitles*`, vault, `VodPlayerScreen`/`PlayerScreen` OSD | Zero-rebuffer offset needs a custom `TextOutput`/cue-time shift in the renderer path — feasible but must be verified on Media3 1.11.1; embedded tracks stay unshiftable unless done render-side. |

**Database:** v13 for custom channels (+ recording states if DVR goes first). **Dependencies:** none needed. **Security:** debrid keys and OpenSubtitles key in the existing vault; never log infoHash or links (rule already in force). **Recommended order:** Subtitles (smallest, builds on existing offset) → Keyboard → Custom TV → Debrid (pending your policy decision).

---

## 3. Cinematic profiles & universal discovery

| Area | Existing implementation | Missing capabilities | Files affected | Risk |
|---|---|---|---|---|
| VOD Details | Dual-pane details; cast row opens `PersonRoute(personId, name)`. | Return-focus to exact cast/poster across the new profile. | `feature/details/DetailsScreen.kt` | Low |
| TMDB client | `data/metadata/TmdbClient`: `find/{imdb}`, movie/tv details with credits, `person/{id}/combined_credits` only. | `/person/{id}` (bio, birthday, place), `/person/{id}/images`, `/company/{id}`, `/discover/movie?with_companies|with_genres`, `/genre/*/list`. (TMDB has no verified badge, follow/notify or awards data.) | `TmdbClient.kt`, `MetadataRepository.kt` | Low; BYOK key already in place |
| Person repository | `MetadataRepository.personCredits()` → `MetadataTitle` list; no cache. | `PersonRepository` with Room cache (7 days), merged credits by department, library match. | new `core/data/media/PersonRepository.kt`, Room v13/14 tables | Medium (migration) |
| Library matching | `MediaItem.tmdbId/imdbId` on library items; typo search; no cross-reference service. | Batched matcher: TMDB id → IMDb id → normalized title+year; reactive to source refresh. | new matcher in `core/data/media` | Remakes/same-title films: title+year only as a "possible" match |
| Profile UI | `PersonScreen.kt` (102 lines): name + poster grid of credits. | Cinematic hero, pill tabs (Overview, Filmography, Media; Awards/Similar hidden—no data source), info/bio cards, filters/sort/grid-list, In-library badges. | `feature/details/PersonScreen.kt` → new `feature/details/profile/*` | Medium |
| D-pad navigation | Shared focus utilities (`requestWhenReady`, `tvRowGroup`, focus memory). | Zone routing (actions → tabs → content), stable-id restore after Details. | profile package | Medium |
| Reusable components | Hero billboard, `MagFocusSurface`, poster cards exist. | `CinematicProfileLayout` slots; Studio and Genre profiles on it; VOD tabs restyle. | `core/designsystem` + feature screens | Medium |

**Not available from TMDB and therefore not built unless you name a source:** verified badge, follow notifications for new releases (local "Follow" can be stored), awards. **Recommended order:** person data + cache + matcher → profile UI + focus → shared layout → studio/genre → VOD restyle.

---

Reply **GO** (or **auto-run**) per brief. For Debrid, please also say whether torrent/debrid resolution may be added despite the current "no torrents" policy.
