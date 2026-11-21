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

---

## 4. Memory management & resource optimization (Phase 0, 2026-11-21) — waiting for GO

Read-only audit of the repository at 0.53.0. Nothing below has been built; no measurements were taken on a TV (none
here). "Estimated impact" is a judgement from the code, not a measurement.

**What already exists (keep):** streaming parsers with bounded heap (`PlaylistParser`, `XmltvParser`, `pipeBatched`,
PERFORMANCE.md "Parsing"); Room as the store for channels and programmes, with indexes checked by `DatabaseScaleTest`;
a per-window guide query (`EpgRepository.storedGuide(pid, ids, from, to)`) instead of a whole-guide map; player buffer
caps by heap share (`BufferBudget.targetBytes`, `memoryShare` per MultiView window) and buffer trim on stop (0.31);
one parked preview at most (`PlayerHandoff` releases any other); `PlaybackGate` counting players; LeakCanary in debug
builds only; Coil 3 with a 25 %-of-heap memory cache (24 MB on low-RAM TVs) and Coil's own bounded disk cache.

| Subsystem | Current implementation | Identified risk | Estimated impact | Recommended fix |
|---|---|---|---|---|
| IPTV channels | `ChannelRepository.observeChannels/observeAllChannels` emit whole `List<Channel>` per category; "All channels" on a 15k playlist is the whole list; re-emitted on any table change | 15k `Channel` objects rebuilt on each emission (favourite toggle, health update), plus the guide's row models | Medium (a few MB, GC churn while zapping) | Keep Room; for "All channels" use a lightweight row projection (id, number, name, logo, flags) and `distinctUntilChanged`; don't re-emit on unrelated column changes (separate health flow) |
| EPG | Windowed `storedGuide` + `panelCache` (TTL map, no size bound) + synthetic blocks in memory only | `panelCache` grows with every channel the side panel visits during a long session | Low–medium | Bound `panelCache` (LRU by entries), drop on trim |
| Channel logos | `AsyncImage` sized by layout (Coil resolves the composable's size); `LogoResolver` disk cache | Fine for size; no prefetch storm seen | Low | Keep; add `memoryCacheKey` reuse check only if duplicates show up in profiling |
| VOD posters / backdrops | TMDB URLs at w185/w300/w342 for posters; hero/backdrops larger; `ComposedPoster` decodes 54×81 software bitmaps for its own analysis (`allowHardware(false)`) | Software bitmaps for poster analysis bypass hardware bitmaps (Java heap); hero images at full width are large but single | Low–medium | Keep sizes; cap concurrent analysis decodes; ensure hero uses one size bucket across Home/Details |
| In-memory VOD caches | `LibraryRepository.pools` (every item of each type), `catalogPages` (TTL, no size bound), `VodShelves.rows`, `SourceResolver.chosen`, `SkipSegmentsRepository.cache`, `SportsRepository.memory` | Several process-lifetime maps with TTL but no entry bound; `pools` holds whole catalogues (thousands of `MediaItem`) for the app's life | Medium on big Stremio/Xtream catalogues | Size-bound them (LRU), and release on `TRIM_MEMORY_UI_HIDDEN` / background (they are reconstructable from Room/network) |
| ExoPlayer | One player per controller; Live VM releases in `onCleared`; preview handoff parks ≤1; MultiView windows each own a player with a heap share; trailers own a player | No central count of live players across screens (Gate counts "acquired" screens, not players); trailer player lifetime tied to composition | Medium if a trailer and a preview overlap on a 1–1.5 GB TV | A small `PlayerRegistry` (created/released counts) for diagnostics and a policy: trailer/preview yield when a full-screen player starts |
| Compose UI | Lazy lists with keys in guide/VOD; focus memory maps per screen | Focus/scroll memory maps keyed by id are unbounded per session (small) | Low | Leave; measure first |
| Room database | WAL, chunked inserts, indexes; DB size grows with guide days | Not RAM; disk | — (disk) | Already trims old programmes; report size in diagnostics |
| Coroutines | `ApplicationScope` (SupervisorJob + Default) used for fire-and-forget writes; VM scopes elsewhere | Fine; no unbounded `launch` loops found in this pass | Low | Count in diagnostics where practical |
| Navigation | Compose Navigation back stack; players released when the screen's VM clears | A deep Details → Person → Details chain keeps every Details VM (with its trailer/backdrop state) | Low–medium | Cap with `launchSingleTop`/popUpTo for repeated Details hops |
| Background services | Recording service, WorkManager EPG/playlist refresh, companion server (only while its screen is open) | — | Low | — |

**Not present at all:** no `onTrimMemory` / `onLowMemory` / `ComponentCallbacks2` handling anywhere (grep: 0 hits);
no in-app view of heap/native/PSS; no explicit Coil `memoryCache.clear()` / trim on background.

**Likely leaks:** none confirmed (no heap dump possible here). Candidates to check on a TV with LeakCanary: the parked
preview if navigation fails and nothing calls `take` (PlayerHandoff has a timeout — verify it fires); `onTapEnded`
callbacks holding the old VM after a guide hand-off (0.52 app-scoped recorder holds the controller until the recording
ends — by design, bounded by the programme end).

**Largest allocations (by code reading):** ExoPlayer buffers (up to `BufferBudget` per player, capped by heap), Coil
memory cache (25 % heap), VOD `pools`, the guide's visible window of programmes, XMLTV ingestion (bounded, batched).

**OOM scenarios to test on hardware:** 4-window MultiView on a 1 GB low-RAM TV; trailer playing on Details while the
guide preview is parked; a 100k-item Stremio catalogue pool; repeated Details → Person → Details hops.

**Prioritized plan (on GO):** M1 `onTrimMemory` handling (Coil trim, LRU caches, VOD pools release on UI hidden;
never touch the active player) → M2 bound the TTL maps and slim the "All channels" row model → M3 image policy checks
(analysis decodes, hero size bucket) → M4 `PlayerRegistry` + preview/trailer yield rule → M5 Details hop cap → M6
developer "Memory" panel with real `Debug.MemoryInfo` / `Runtime` / `ActivityManager` numbers (heap, native, PSS,
graphics where the API reports it, Coil memory/disk cache sizes, player count, pressure level) → M7 tests (trim
callbacks clear the right caches and keep the player; LRU bounds; registry counts) + gate. On-device profiling
(Android Studio Profiler, heap dumps) cannot be done here; the report will say so.

---

## 5. Cinematic profiles v2 (revised brief, Phase 0, 2026-11-21) — waiting for GO

Supersedes section 3's plan (the earlier GO for profiles is treated as replaced by this brief's Phase-0-first
instruction). Findings at 0.53.0:

| Area | Existing implementation | Missing capabilities | Files affected | Risk |
|---|---|---|---|---|
| VOD Details | `feature/details/DetailsScreen.kt`: dual pane; cast row → `PersonRoute(personId, name)`; trailers, sources, "More like this" | Return focus to the exact cast card / poster after a profile → details → back chain | `DetailsScreen.kt`, nav in `MainActivity.kt` | Low |
| TMDB client | `data/metadata/TmdbClient.kt`: `find/{imdb}`, movie/tv details (+credits, videos, certification, studio), `person/{id}/combined_credits` (`personCredits`), trending, search | `person/{id}` (bio, birthday, deathday, place, known_for_department), `person/{id}/images`, `person/{id}/external_ids`, `company/{id}`, `discover/movie|tv?with_companies=`, `with_genres=`, `genre/movie|tv/list` | `TmdbClient.kt` (+ DTOs), `MetadataRepository.kt` | Low (BYOK key exists) |
| Person repository | `MetadataRepository.personCredits()` → flat `MetadataTitle`s, no cache, no merge, no departments kept | `PersonRepository`: profile + credits (merged by id, cast + crew departments kept), images, Room cache (7 days, separate timestamps, stale-while-revalidate) | new `core/data/media/PersonRepository.kt`, `core/database` (Room v14+: `person_profile`, `person_credit`; non-destructive), `MigrationTest` | Medium (migration) |
| Library matching | `MediaItem.tmdbId / imdbId` on library items; typo search; no index of library ids | Batched matcher: TMDB id → IMDb id → normalised title + year (exact) with a confidence; built once per library snapshot (map lookups, no per-item queries); refreshed when sources refresh | new `core/data/media/LibraryMatcher.kt`, `LibraryRepository` (snapshot hook) | Medium: remakes / same title-year → "possible match", never "in library" |
| Profile UI | `feature/details/PersonScreen.kt` (102 lines): name + credits grid | Cinematic hero (backdrop chosen from the person's best-known *credit* backdrop, else portrait, else gradient), 120 dp headshot, name/role, Follow (local), Share (Android share sheet), pill tabs, overview split (info card + biography Read more), filmography grid/list with filters (media type, department), sort, In-library badges | new `feature/details/profile/*` | Medium |
| D-pad navigation | Shared `requestWhenReady`, `tvRowGroup`, focus memory | Zones (actions → tabs → content; info ↔ grid), stable-id restore (tab, filter, sort, scroll, poster id) across Details round-trips | profile package + `ActorFocusManager` (as a small state holder, not a framework) | Medium |
| Reusable components | Hero billboard, `MagFocusSurface`, poster cards, glass panels | `CinematicProfileLayout` (slots: hero, actions, tabs, split, content), `MediaPosterCard`, `LibraryAvailabilityBadge`, `ProfileInfoCard`, `ProfileBiographyCard`, loading/empty/error | `core/designsystem` + feature | Medium |

**Compose / TV APIs available:** Compose BOM 2026.09.00, tv-material 1.1.0, Coil 3.6.3, Room 2.8.5, Kotlin 2.4.21. No
`tv-foundation` (its `TvLazyVerticalGrid` is deprecated upstream anyway): use foundation `LazyVerticalGrid` (already used
in 7 places) with the app's focus utilities.

**Not available from TMDB, so not built unless you name a source:** verified badge, release notifications for a
followed person (a local Follow list is fine; a "Notifications" button would be nonfunctional → omitted), awards.
"Similar" people: TMDB has no person-similarity endpoint → the tab is omitted (or later: people who share the most
credits, computed from data we have, labelled as such). Studio description/founded/HQ: `company/{id}` gives
description, headquarters, origin country, logo, parent company — shown only when present. Genre profiles: no genre
biography or statistics source → hero + grids only (TMDB discover by genre + library items), no invented text.

**Recommended sequence (on GO):** S2 TMDB person/company/discover endpoints + DTO tests → PersonRepository + Room cache
(v14, migration + chain test) → LibraryMatcher (+ tests: id, imdb, title/year, remake rejection, duplicates, refresh)
→ S3 profile UI → S4 focus zones + restore (Robolectric D-pad tests) → S5 extract `CinematicProfileLayout` → S6 Studio
and Genre profiles on it; VOD tabs restyle (Featured / Movies / TV Shows) reusing poster cards and filters without the
sidebar → S7 screenshots (actor overview, filmography, expanded bio, studio, genre, VOD) + gate; one commit per stage.
Database: v14 (two cache tables + follow table), no destructive migration. Dependencies: none.
