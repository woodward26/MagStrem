# MagStrem AI — Phase 0: Architecture, Research & Plan

Status date: 2026-11-06. Everything below marked as a finding was checked in this session; anything
not checked says so.

## 1. Architecture overview

MagStrem AI is a local-first Android TV app. Clean Architecture + MVVM, split into modules by feature:

- **Pure Kotlin/JVM modules** (`core:model`, `core:common`, `core:matching`, `data:playlists`,
  `data:xmltv`, `data:xtream`) hold the domain model, parsers, matching algorithms and protocol
  clients. They have no Android dependency and are unit-tested on the host JVM in milliseconds.
- **Android core modules** handle the platform side: `core:database` (Room), `core:datastore`
  (settings + Keystore-encrypted secrets), `core:data` (repositories, ingestion, WorkManager jobs),
  `core:player` (Media3), `core:designsystem` (Compose for TV theme and components).
- **Feature modules** (`feature:home`, `feature:livetv`, `feature:settings`) each own their routes
  (type-safe Navigation), ViewModels and screens. They depend only on `core:*`.
- **`app`** wires it together: Hilt graph, WorkManager config, Coil, navigation drawer, manifest.

Key decisions:

| Decision | Why |
|---|---|
| Streaming parsers that push entries to a sink, connected to Room by a bounded channel (`pipeBatched`) | 100k-channel playlists and 50 MB XMLTV files never sit in memory; the parser blocks when the DB writer is behind |
| "Generation swap" refresh | Rows are written under a new generation and activated in one transaction. A failed or cancelled refresh leaves the previous list untouched |
| Stable `remoteId` + separate `channel_pref` table | Favourites, hidden flags and history survive provider token rotation and refreshes |
| Credentials never stored in Room | Xtream channels store `xtream:<streamId>`; the URL with credentials is built at play time from the encrypted SecretStore |
| AES-256-GCM with an Android Keystore key | Replaces the deprecated `EncryptedSharedPreferences`; Robolectric tests use a fake cipher through the `SecretCipher` interface |
| EPG matches carry confidence + status | `EXACT`/`AUTO` are applied, `SUGGESTED` waits for the user, `REJECTED` is never re-suggested, `CONFIRMED`/`MANUAL` are never overwritten |
| One `LivePlayerController` per player screen | Decoders and network are released with the screen and on `ON_STOP` (TV apps must not play in the background) |

## 2. Repository research findings

All 11 GitHub repositories exist and were shallow-cloned and inspected (file inventory, license,
languages, and targeted greps for the features the spec attributes to them). The two websites were
fetched. Feature counts are "number of source files matching", a rough signal only.

| # | Reference | Exists | License | Stack found | Spec claim vs. what is actually there |
|---|---|---|---|---|---|
| 1 | tivratv.com (TIVRA) | yes (website) | proprietary, closed | n/a | Site advertises a Sports Hub ("72 leagues, 13 sports") with scores matched to channels, Jellyfin/Emby libraries, Multi-View, web dashboard/mobile app, 2 simultaneous recordings, add-ons. **No source**, so architecture can only be inferred |
| 2 | aradhyas8/Alder | yes | GPL-3.0 | Kotlin, Android TV | **Mismatch.** It is a Stremio add-on client (`Addon.kt`, `Stremio.kt`, `StreamsResolver.kt`, `WatchNext.kt`, `Qr.kt`). 0 matches for XSPF, `#EXTINF`, PLS, XMLTV or fuzzy matching. Useful: `DialogueAudioProcessor.kt` is a Media3 `BaseAudioProcessor`, which shows a PCM tap is viable for AI captions |
| 3 | tubplayer.com | yes (website) | proprietary, free app | n/a | Site advertises EPG, metadata, Google Drive backup, parental controls and themes. **No 6-digit cloud sync is mentioned** on the homepage |
| 4 | NoXqc/VesperTV | yes | GPL-3.0 | **Flutter/Dart** (502 .dart files) + Kotlin platform code | ESPN (57 files), Jellyfin/Plex, pairing and crypto code present. Kotlin side: `RecorderService`, `DisplayModes`, `SportsNotifications`. Not Compose, so only patterns carry over |
| 5 | Davidona/StreamVault-IPTV | yes | **Source-Available Non-Commercial** | Kotlin (≈2k files) | `TvInputService` (TIF), Watch Next, numeric keys, stream variants, plugin system, Stalker/MAG and timeshift all present. **Its license forbids reuse in a commercial product** |
| 6 | trenntl/SportioTV (OwnTV) | yes | GPL-3.0 | Kotlin (`tv.own.owntv`) | Fixture matching, QR pairing, language filtering and a local HTTP server are all present |
| 7 | TheAceOfficials/SpatialPosters | yes | **AGPL-3.0** | **JS/TS web project**, not Android | Focal-point/saliency logic (127 files), palette extraction, quality badges. Algorithms are portable as ideas only |
| 8 | homelessbrian/NuvioPlusIPTV | yes | GPL-3.0 | Kotlin | DVR/recording (168 files), timeshift, XMLTV present |
| 9 | ysosrs123/NuvioTV-Fork | yes | GPL-3.0 | Kotlin | libmpv backend, audio passthrough, refresh rate via `preferredDisplayModeId` plus Media3 `VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS`, Jellyfin. dav1d is mentioned in 13 source files, but no dav1d dependency was found in the Gradle files |
| 10 | ProdigyV21/ARVIO | yes | **Apache-2.0** (the only permissive one) | Kotlin + `androidx.tv` | Trakt (244 files), Simkl (138), Compose for TV catalog. Plus a JS/TS part |
| 11 | deepaksp/OpenStrm | yes | **none** | **No source published**: README, screenshots and a release APK only | MultiView/Stremio claims cannot be inspected. The APK was not decompiled (no license grants that) |
| 12 | Emrodev/IPVIO-Stream | yes | GPL-3.0 | Jetpack Compose, **but not Compose for TV** (0 `androidx.tv` imports) | Stalker API, OMDb, variants and MultiView logic present |
| 14 | luqmanfadlli/NuvioMobile-Enhanced (added in Phase 5) | yes | GPL-3.0 | Kotlin Multiplatform (Compose MP, mobile) | Feature list used as ideas: sync subtitles by ear, subtitle styling, stall auto-resume, private viewing, episode navigator, pinned sources. Reimplemented clean-room |
| 15 | DavidVamaiotu/NuvioMobile-Reshaped (added in Phase 5) | yes | GPL-3.0 | Kotlin Multiplatform (Compose MP, mobile) | Ideas used: subtitle AutoSync, on-device seek previews, volume boost, VOD disk seek cache, connection-speed stream ranking, library calendar. Its AutoSync falls back to audio analysis; MagStrem's aligns cue timelines only, so no audio leaves the device or is analysed |
| 13 | Stremio/stremio-shell | yes | GPL-3.0 | Qt/C++ + mpv desktop shell | **Mismatch.** Add-on manifest parsing is not in the shell; it lives in stremio-core / the published add-on protocol. Implement from the protocol spec, not from the shell |

**Licensing conclusion (critical).** 8 references are GPL/AGPL, one forbids commercial use, one has
no license, and two are closed. Copying code from any of them would force GPL/AGPL on MagStrem, or
would infringe. **No reference code was copied.** All MagStrem code was written clean-room from
documented formats (M3U conventions, XSPF, PLS, XMLTV DTD, Xtream `player_api.php`) and public
platform APIs. ARVIO (Apache-2.0) could be reused with attribution, but nothing from it has been
needed so far.

**Update (Phase 5): MagStrem AI is licensed GPL-3.0.** The user chose GPL-3.0 in order to ship the
NextLib FFmpeg/dav1d decoders (`nextlib-media3ext`, GPL-3.0 wrapper; FFmpeg built as LGPL-3.0; dav1d is
BSD-2).
- GPL-3.0 is compatible with GPL-3.0 references. Code from them could now be reused, with attribution
  and licence notices.
- AGPL-3.0 code (SpatialPosters) would add the AGPL network-use clause. StreamVault's non-commercial
  licence stays incompatible.
- So far nothing has been copied from any reference; the clean-room record above still holds.

## 3. Technical feasibility assessment

| Spec item | Verdict | Notes / chosen approach |
|---|---|---|
| Compose for TV, no Leanback | Feasible, done | `androidx.tv:tv-material:1.1.0` |
| M3U/M3U8/XSPF/PLS/TXT + encoding detection | Feasible, done | Streaming, BOM, strict UTF-8 check, Windows-1252 fallback |
| Fuzzy EPG with confidence | Feasible, done | Logo signal is the file-name stem only; image similarity is deferred (cost vs. benefit) |
| Xtream Codes | Feasible, done | Live TV only in Phase 1. VOD/series come in Phase 3 |
| MAG / Stalker portals | Feasible with caveats | Only for portals the user is authorised to use. MAC spoofing for someone else's subscription is out of scope |
| Sub-300 ms zap | **[ESTIMATE]** | Dominated by provider/CDN and GOP length. We measure (`Start NNNms` badge) and do not promise |
| dav1d AV1 | Done in Phase 5 via NextLib (prebuilt FFmpeg 9.0.1 + dav1d for Media3 1.11.1) | No NDK needed. Cost: GPL-3.0 for the app, plus ~15 MB of native libraries |
| TrueHD / Atmos / DTS-HD passthrough | Device-dependent | Media3 passes these through when `AudioCapabilities` reports support; Diagnostics shows the live result. DTS:X has no separate Android encoding flag, so it is never advertised |
| QMS / refresh-rate match | Device-dependent | The app can only request a rate (`Surface.setFrameRate` / display mode). Seamless-only is the Phase 1 default. QMS needs HDMI 2.1 hardware |
| AI live captions | **[ESTIMATE]**, Phase 6 | PCM tap via a Media3 `AudioProcessor` inside `DefaultAudioSink`. **Impossible while passthrough is active**, because the audio is never decoded. On-device engines: whisper.cpp via NDK (MIT), or `SpeechRecognizer` with `EXTRA_AUDIO_SOURCE` (API 33+). External APIs only with explicit consent |
| 8-stream MultiView | Mostly impractical | Most TV SoCs expose 2–4 decoder instances (`getMaxSupportedInstances`). Phase 6 gates on measured capability; 8 stays experimental |
| TIF provider | Feasible, limited value | Google TV surfaces third-party TIF inputs inconsistently. Watch Next (`androidx.tvprovider`) is more valuable |
| "Zero-key ESPN" sports data | **Rejected as specified** | Undocumented private endpoints break the "legitimate, documented sources" rule. A `SportsProvider` interface will sit over a licensed API (e.g. API-Sports, TheSportsDB) |
| IMDb / RT / Metacritic ratings | Feasible via OMDb | OMDb's `Ratings` array legitimately carries all three (user supplies an OMDb key). The community score comes from TMDB |
| Plex / Jellyfin / Emby | Feasible | Plex PIN flow (`plex.tv/link`); Jellyfin/Emby documented REST |
| SMB/NAS | Feasible | Needs smbj (Apache-2.0) |
| Phone ↔ TV provisioning | Feasible | Local-first: the TV hosts a LAN endpoint behind a QR code and a short-lived 6-digit code. Cloud relay is optional (Phase 6) |
| DVR / timeshift | Feasible with caveats | MPEG-TS capture via a foreground service. Timeshift via a bounded on-disk cache `DataSource`. Provider ToS and connection limits apply |

## 4. Project directory structure

```
magstrem-ai/
├── build-logic/convention/      # Gradle convention plugins (android app/library/compose/feature, jvm, hilt)
├── gradle/libs.versions.toml    # single version catalog
├── app/                         # Application, MainActivity, nav host, manifest, resources
├── core/
│   ├── model/        (JVM)      # domain models
│   ├── common/       (JVM)      # redaction, numeric entry, zapping, dispatcher qualifiers
│   ├── matching/     (JVM)      # name normalisation, similarity, variants, EpgMatcher, fixture matcher
│   ├── playback/     (JVM)      # subtitles, refresh-rate choice, gain, stall watchdog, throughput ranking, MultiView planner, caption pipeline
│   ├── recommendations/ (JVM)   # local recommender (time of day, recency, taste) + RecommendationProvider
│   ├── database/                # Room entities/DAOs (generation swap)
│   ├── datastore/               # settings + Keystore SecretStore
│   ├── data/                    # repositories, ingestion pipeline, WorkManager jobs
│   ├── player/                  # Media3 controller, diagnostics, video surface
│   └── designsystem/            # theme, focus surfaces, glass panels, text fields
├── data/
│   ├── playlists/    (JVM)      # M3U/XSPF/PLS/TXT parsers + charset detection
│   ├── xmltv/        (JVM)      # streaming XMLTV parser
│   ├── xtream/       (JVM)      # Xtream Codes client
│   ├── metadata/     (JVM)      # TMDB, OMDb, title cleaning, match scoring
│   ├── mediaservers/ (JVM)      # Jellyfin/Emby, Plex, Xtream VOD, SMB (smbj) behind MediaServerClient
│   ├── sports/       (JVM)      # football-data.org v4, TheSportsDB, ESPN (unofficial) behind SportsProvider; rate limiting
│   ├── recording/    (JVM)      # TS segmenter, packet aligner, rolling HLS ring (timeshift), recording planner, series matcher
│   ├── addons/       (JVM)      # Stremio add-on protocol client (declarative, no code execution)
│   └── companion/    (JVM)      # LAN pairing (DH + HKDF), encrypted RPC, mini HTTP server, dashboard page
├── feature/
│   ├── home/  livetv/  settings/  profiles/  epg/  search/  library/  details/  vod/  sports/
└── docs/
```

The Recordings screen lives in `feature:epg` (recordings start from the guide).

Planned later: `feature:{multiview,companion}`,
`data:{metadata,media_servers,sports,recommendations,synchronization}`, `core:{security,extensions,navigation}`.

## 5. Module dependency diagram

```mermaid
graph TD
  app --> feature_home[feature:home] & feature_livetv[feature:livetv] & feature_settings[feature:settings]
  app --> feature_epg[feature:epg] & feature_search[feature:search] & feature_profiles[feature:profiles]
  feature_epg --> core_data
  feature_search --> core_data
  feature_profiles --> core_data
  app --> core_data & core_player & core_designsystem
  feature_home --> core_data[core:data] & core_designsystem[core:designsystem]
  feature_livetv --> core_data & core_player[core:player] & core_designsystem
  feature_settings --> core_data & core_player & core_designsystem
  core_data --> core_database[core:database] & core_datastore[core:datastore] & core_matching[core:matching]
  core_data --> data_playlists[data:playlists] & data_xmltv[data:xmltv] & data_xtream[data:xtream]
  data_playlists --> core_matching & core_common[core:common]
  data_xmltv --> core_common
  data_xtream --> core_common
  core_matching --> core_model[core:model]
  core_database --> core_model
  core_datastore --> core_model
  core_player --> core_model & core_common & core_playback[core:playback]
  core_data --> core_playback & data_recording[data:recording]
  core_playback --> core_model
  data_recording --> core_common
```

Rules: features never depend on other features, on `core:matching`, or on `core:database` directly (enforced: a leaked
Room type, `SuggestionRow`, failed to compile in `feature:settings` and was replaced by the domain
model `EpgSuggestion`).

## 6. Development roadmap

| Phase | Scope | State |
|---|---|---|
| 0 | Audit, research, architecture, toolchain | done (this doc) |
| 1 | IPTV foundation: shell, design system, nav, D-pad, playlists (M3U family + Xtream), XMLTV, Room, Media3, groups, favourites, zapping, HUD, settings | **implemented; see STATUS.md** |
| 2 | Full-grid EPG, variant switcher UI, stream health probe, multiple profiles, search, customisable home rows, manual EPG assignment, reminders | **implemented; see STATUS.md** |
| 3 | TMDB/OMDb metadata, VOD/series, posters, Continue Watching for VOD, Jellyfin/Emby/Plex, SMB | **implemented; see STATUS.md** |
| 4 | Sports hub (licensed provider), fixture↔channel matcher (reuses `core:matching`), overlay, reminders | **implemented; see STATUS.md** |
| 5 | Refresh-rate switching, dav1d, track/subtitle delay, external subtitles, timeshift, DVR (+ ESPN feed, Nuvio-fork ideas) | **implemented (dav1d/FFmpeg via NextLib); see STATUS.md** |
| 6 | MultiView, AI recommendations, artwork compositor/Palette accents, companion pairing, extensions (Stremio protocol), AI captions | **implemented; see STATUS.md (not device verified)** |
| 7 | Hardening: profiling on real devices, stress, network-fault, security review, release | **done for everything that runs without a TV (see STATUS.md, PERFORMANCE.md, SECURITY.md, RELEASE.md); device profiling BLOCKED (no hardware)** |

## 7. Dependency and version strategy

- One catalog (`gradle/libs.versions.toml`). Every version was read from the live Maven metadata on
  2026-11-06 and is the newest stable release.
- The toolchain was forced by the libraries: `androidx.core 1.19.1` declares `minCompileSdk=37` and
  `minAndroidGradlePluginVersion=9.1.0` (read from its AAR metadata), and AGP 9.5.1 requires Gradle
  ≥ 9.6.0 (read from AGP's `VersionCheckPlugin`). Hence AGP 9.5.1, Gradle 9.6.1, compileSdk 37,
  AGP built-in Kotlin with KGP 2.4.21, KSP 2.3.13, Hilt 2.60.1.
- Retrofit is deliberately not used: Xtream needs tolerant, field-by-field JSON coercion and
  streaming array decoding, which OkHttp + kotlinx.serialization do directly. That is one less
  dependency.
- `androidx.security:security-crypto` is not used (deprecated); see SecretStore.
- Updates: bump via the catalog. CI (`.github/workflows/ci.yml`) runs `test`, `lintDebug`, both APK builds and `scripts/verify-release.sh` on the signed APK; GitHub Actions are pinned to commit SHAs.

## 8. Device compatibility considerations

- `minSdk 26` (Android 8.0): needed for Watch Next, `java.time` and adaptive icons. This covers
  practically all certified Android TV / Google TV devices in use.
- Low-end devices (1–1.5 GB RAM, Amlogic S905X-class): streaming ingestion, crossfade disabled,
  plain gradients instead of real-time blur, and a Low-latency vs. Stable buffer choice.
- Decoder limits differ widely. The Diagnostics screen reports this device's real HW/SW decoders,
  HDR types, refresh rates and passthrough encodings.
- Cleartext HTTP is allowed (most IPTV providers are HTTP-only); user-installed CAs are not trusted.

## 9. Risk assessment

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Reference code licenses (GPL/AGPL/NC) | high | high | Clean-room only; documented above |
| Zap time target unattainable on slow providers | high | medium | Measure and show it; Low-latency profile; Phase 2 pre-resolution of neighbouring channels |
| Bleeding-edge toolchain (AGP 9 / Kotlin 2.4) regressions | medium | medium | Catalog pins; one KSP incremental glitch already seen (fixed by clearing KSP caches) |
| No physical TV or emulator in CI | certain (here) | high | Logic is JVM/Robolectric-tested; device test matrix is mandatory in Phase 7 |
| Provider connection limits break MultiView/DVR | high | medium | Respect `max_connections` from the Xtream login; warn before opening extra streams |
| Sports data licensing | medium | high | Licensed provider behind an interface; no scraping |
| AI captions unavailable during passthrough | certain | low | Document it; captions force PCM decode when enabled |

## 10. Initial implementation plan (Phase 1), as executed

1. Toolchain + convention plugins + 15 modules. Done.
2. JVM engine: parsers, XMLTV, Xtream, matcher, variants, redaction, numeric entry, zapper, with tests. Done.
3. Room schema with generation swap; Keystore SecretStore; repositories; WorkManager refresh. Done, tested with Robolectric.
4. Media3 live controller (buffer profiles, recovery, startup timing, tracks), diagnostics. Done, compiled; helpers tested.
5. Compose for TV UI: home, channel browser, player HUD with numeric entry, settings, add source, EPG review, diagnostics. Done, compiled and linted; **not run on a device**.

## Phase 2 design notes

- **Profiles** scope every preference through a `:profileId` join on `channel_pref`. Playlists,
  guides and stream health are shared across profiles. `ProfileRepository.activeProfileId` always
  resolves to an existing profile.
- **Schema v2** ships with a hand-written `MIGRATION_1_2`. Its CREATE statements are copied
  verbatim from Room's exported `2.json` and validated by `MigrationTestHelper`.
- **Logical channels** are computed at read time (`LogicalChannels.group`), never stored, so the
  grouping setting can be toggled instantly.
- **Failover** keeps a per-tune set of tried variant ids, so it cannot loop.
- **Guide grid** uses one focusable container and a pure `GuideLayout` model instead of thousands
  of focusable cells. Compose's 2-D focus search across clipped, horizontally offset cells is
  unreliable, and a single focus target keeps recomposition cheap on low-end TVs.
- **Probe safety**: `PlaybackGate` is held by every open player. The probe waits on it, because
  many IPTV accounts allow one connection and a probe would otherwise kill the stream being watched.
- **Reminders** use WorkManager rather than exact alarms (`SCHEDULE_EXACT_ALARM` needs user
  approval). Delivery can be a few minutes late on idle devices: [ESTIMATE].

## Phase 3 design notes

- **One contract for all on-demand sources** (`MediaServerClient`): Xtream VOD, Jellyfin/Emby, Plex and
  SMB are interchangeable to the UI. Servers stay the source of truth; nothing is mirrored into Room
  except watch progress and metadata cache.
- **Custom protocols in the player**: `SeekableSource`/`SeekableSourceOpener` live in `core:model`. The
  player exposes a Hilt multibinding set, and `core:data` contributes the SMB opener, so `core:player`
  never depends on data modules.
- **Progress** is written locally first, then pushed. `ProgressMerge` (newest wins) resolves conflicts
  with positions written by other devices to the same server.
- **Metadata** is optional and key-driven (user-supplied TMDB/OMDb keys in the SecretStore). Matching is
  deliberately strict and caches negative results; a wrong poster is worse than none.
- **Endpoints are injectable** (`MetadataEndpoints`, `MediaEndpoints`), so every external API is tested
  against MockWebServer without code changes.

## Phase 4 design notes

- **Providers** (`SportsProvider`) are documented APIs only: football-data.org v4 and TheSportsDB. The
  endpoint shapes were checked against each provider's published docs before implementation. Keys are
  user-supplied; TheSportsDB's documented public key "123" is offered as an explicit opt-in button,
  never embedded silently.
- **Evidence-based matching** (`FixtureChannelMatcher`) is pure and unit-tested. Its inputs are guide
  programmes airing at kick-off and channel names. Team forms come from provider names and aliases, with
  generic tokens (FC, AC...) stripped; matching is whole-token phrase matching. Brand-only guesses are
  impossible by construction.
- **The overlay** asks the repository which live fixture is on the current channel (STRONG/LIKELY only),
  then refreshes that fixture's detail every 30 s. It is non-focusable, so remote handling is untouched.
- **Rate limits** are enforced client-side and shared across screens, because providers are long-lived
  per key.

## Phase 5 design notes

- **Timeshift keeps one upstream connection.** IPTV accounts often allow a single stream, so a recorder
  beside normal playback would kill one of them. The live stream is downloaded once, split at keyframes
  by `TsSegmenter` into a rolling `HlsRing` (an atomic `live.m3u8` in the cache directory), and the player
  is switched onto that local playlist. If the ring fails, the player falls back to the upstream URL.
- **The DVR is split into pure rules and Android plumbing.** `RecordingPlanner` (due, conflicts, next
  wake, file names) and `SeriesMatcher` are JVM code with unit tests. `RecordingEngine` holds the job loop
  and is tested end to end with a real TS clip over HTTP. `RecordingScheduler` (exact alarms, fallbacks)
  and `RecordingService` (dataSync foreground service) host the engine. Jobs append whole TS packets
  (`TsPacketAligner`) and reconnect until the padded window ends. A recording interrupted by process
  death resumes into the same file on the next tick.
- **Recordings are a reserved media source** (`MediaKey.RECORDINGS_SOURCE = -2`), so they reuse the VOD
  player rather than a second player screen.
- **Pure playback logic lives in `core:playback`** (JVM), which `core:player` and `core:data` depend on.
  Android-specific pieces sit in `core:player`: `GainAudioProcessor`, `VodCache`, `SubtitleLoader`,
  `SeekPreviews`, `DisplayModeEffect`.
- **Subtitle time shifts** re-write external subtitle files as WebVTT in the cache and re-attach them at
  the current position. Media3 has no per-track offset, and the files are small.
- **Transcode fallback** is decided by error class (`PlaybackErrorKind.UNSUPPORTED_FORMAT`) and tried once.
  Network errors keep the normal retry path.
- **Version choice** (`StreamChoice`) is the order: pinned version → learned throughput → grouping order.
  Throughput samples come only from bursty downloads (HLS/DASH, on-demand). This avoids the trap of paced
  live TS reporting the stream bitrate as the link speed.
- **ESPN** is unofficial. It is behind the same `SportsProvider` interface and rate limiter as the
  documented providers, can be switched off, and is preferred in de-duplication because it carries the
  richest live fields.
- **Software decoders** come from NextLib's `NextRenderersFactory`, which `MagRenderersFactory` extends
  so that the gain processor stays in the audio sink. The policy is hardware first. After a decoder error,
  the controller switches only the failing track type (audio or video) to FFmpeg, once. On-demand items
  can then still fall back to server transcoding. Keep `nextlib` in the version catalog in lock-step with
  `media3`: its version string encodes the Media3 version it was compiled against.

## Phase 6 design notes

- **Add-ons reuse `MediaServerClient`.** An installed add-on is a media source. Its catalogues become
  libraries, and streams/subtitles are gathered from every installed add-on that declares them for the
  item's type and id prefix, as Stremio does. Only declarative JSON crosses the boundary.
- **Recommendations are a pure function of local history.** `core:recommendations` has no Android or
  network code. The app only stores sessions (`watch_event`) and resolves keys back to channels and titles.
- **MultiView plans before it opens anything.** `MultiViewPlanner` is pure and takes a `DeviceProfile` read
  from MediaCodecList/ActivityManager/PowerManager. `MultiViewFallback` is a small state machine fed once
  a second with each window's frame counters and error state.
- **Poster analysis runs off the main thread on a tiny copy.** The result is cached per URL; the artwork
  itself is in Coil's disk cache.
- **Captions tap PCM before the gain stage.** The tap (`AudioTapProcessor`) sits first in the audio
  processor chain, so captions hear the original level, and it costs nothing when off. Providers sit
  behind `TranscriptionProvider`. The consent check lives in exactly one place, `CaptionProviders.current()`.
- **Companion crypto without WebCrypto.** Plain-HTTP pages cannot use `crypto.subtle`, and a TV cannot
  hold a certificate a phone trusts. The page therefore ships two widely used, unaudited MIT libraries (aes-js, js-sha256)
  and BigInt DH. Kotlin and JS implement the same derivation byte for byte; a test proves it by running
  the page's JS in Node against the Kotlin server.

## Phase 7 design notes

- **Two HTTP client shapes, one base.** API calls keep the shared client's total-call timeout. Long reads (live
  streams, timeshift, recordings) use `forStreaming()`: no total-call limit, a 30 s read timeout so a dead stream
  still fails. The 10-minute call timeout had been cutting live TV, which no earlier test held a stream long
  enough to see.
- **Size limits are checked while reading.** Untrusted bodies (subtitles, add-on JSON) are read through
  `source.request(max + 1)`. A `Content-Length` check alone misses chunked or lying responses.
- **Tests that hold on JVM CI.** Playback stress runs the real ExoPlayer pipeline over Robolectric's emulated codec
  and drives the looper in real time: Robolectric's fast-forwarding clock trips ExoPlayer's stuck-player detector.
  App navigation tests start the real `MainActivity` with Hilt and send key events only.
- **Guards instead of reviews that age.** `SecurityGuardsTest` scans all main sources on every test run, the
  query-plan test pins the guide index, and the bounded-heap tests fail if a parser starts buffering.
- **Release checks that cannot pass by accident.** `scripts/verify-release.sh` fails when it cannot find what it is
  meant to check (the exported launcher, the native libraries), after its first version passed vacuously.
