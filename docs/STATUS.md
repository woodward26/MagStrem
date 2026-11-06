# MagStrem AI — Feature Status

Labels: **[IMPLEMENTED]** code exists · **[TESTED]** automated tests pass · **[DEVICE VERIFIED]** run
on a named physical device · **[PARTIAL]** · **[BLOCKED]** · **[ESTIMATE]** expected, not measured.

**No feature is [DEVICE VERIFIED].** This build environment has no Android TV hardware and no KVM,
so no emulator can run. Everything UI or playback related has compiled and passed lint but has not
yet been run.

Verification gate run on 2026-11-06 (`./gradlew test :app:assembleRelease :app:lintDebug`):
**BUILD SUCCESSFUL**. 50 unit tests passed, 0 failed. Release APK (R8) built, 3.1 MB unsigned.
Lint: 0 errors, 4 warnings (explained below).

## Phase 1 — Functional IPTV foundation

| Area | Status | Evidence / notes |
|---|---|---|
| Gradle: AGP 9.5.1, Gradle 9.6.1, Kotlin 2.4.21, compileSdk 37, convention plugins, version catalog | [IMPLEMENTED] [TESTED] | Full build passes |
| M3U/M3U8 parser (attributes, commas in titles, EXTVLCOPT, EXTHTTP, KODIPROP, EXTGRP, url-tvg) | [IMPLEMENTED] [TESTED] | `PlaylistParserTest`; 100k entries streamed in ~0.6 s on the host JVM. Device speed is [ESTIMATE] |
| XSPF / PLS / TXT (`#genre#`, multi-source lines) | [IMPLEMENTED] [TESTED] | `PlaylistParserTest` |
| Encoding detection (BOM, UTF-16, strict UTF-8, Windows-1252 fallback) | [IMPLEMENTED] [TESTED] | Latin-1 and BOM tests |
| Stream variant grouping key + quality traits | [IMPLEMENTED] [TESTED] | `StreamVariantsTest`. Stored per channel. **Switcher UI is Phase 2** → [PARTIAL] |
| XMLTV streaming parser (gzip, offsets, missing stop, window filter, time correction) | [IMPLEMENTED] [TESTED] | `XmltvParserTest` |
| Fuzzy EPG matcher with confidence tiers | [IMPLEMENTED] [TESTED] | `EpgMatcherTest`; 2,857 lookups against a 20k-channel guide in 44 ms (host) |
| Uncertain-match review (confirm / reject, never auto-applied) | [IMPLEMENTED] [TESTED] logic / UI compiled | Reject persistence covered by `RepositoryIntegrationTest` |
| Manual EPG assignment (pick any guide channel) | [PARTIAL] | `MANUAL` status exists in the model and is respected; picker UI is Phase 2 |
| Xtream Codes (login validation, categories, streaming live list, URL building) | [IMPLEMENTED] [TESTED] | `XtreamClientTest` (MockWebServer), integration test |
| Room storage, generation-swap refresh, prefs survive refresh, cascade delete | [IMPLEMENTED] [TESTED] | `ChannelDaoTest`, `RepositoryIntegrationTest` |
| Credentials encrypted (Keystore AES-GCM), never in Room or logs | [IMPLEMENTED] [TESTED] storage wiring | Keystore itself is not testable under Robolectric (a fake cipher is used) |
| URL/credential redaction in logs and errors | [IMPLEMENTED] [TESTED] | `RedactionTest` |
| Background refresh (WorkManager, periodic + on demand, retry/backoff) | [IMPLEMENTED] | Compiled; scheduling not exercised on a device |
| Media3 live player: buffer profiles, live offset, retry/backoff, behind-live-window resync, decoder fallback | [IMPLEMENTED] | Helpers tested (`PlayerHelpersTest`); playback not run |
| Startup / zap time measurement | [IMPLEMENTED] | Shown in the HUD as `Start NNNms`. **Sub-300 ms is [ESTIMATE]**: no measurement exists yet |
| Audio / subtitle track selection | [IMPLEMENTED] | Not run |
| MediaSession | [IMPLEMENTED] | Not run |
| Channel up/down (D-pad, CH±, PageUp/Down), wrap-around | [IMPLEMENTED] [TESTED] logic | `ChannelZapperTest` |
| Numeric channel entry with configurable timeout, OK-to-commit, "not found" feedback | [IMPLEMENTED] [TESTED] logic | `NumericChannelInputTest` |
| Player HUD (number, logo, now/next + progress, stream info, favourite, audio/subs panels, auto-hide, zap banner) | [IMPLEMENTED] | Compiled. Focus behaviour not verified on device |
| Home (continue watching, favourites, categories, onboarding) | [IMPLEMENTED] | Compiled |
| Channel browser (playlists, All/Favourites/categories, now playing, long-press favourite) | [IMPLEMENTED] | Compiled |
| Settings (playlists, EPG sources, buffer profile, timeouts, guide days/offset, two-step delete) | [IMPLEMENTED] | Compiled |
| Device diagnostics (HW/SW decoders, HDR, refresh rates, passthrough) | [IMPLEMENTED] | Reads live device APIs; not run |
| Lifecycle: stop playback on ON_STOP, retune on ON_START, release on screen exit | [IMPLEMENTED] | Not run |
| Hidden channels | [PARTIAL] | Storage + query filtering done and tested; no UI to hide/unhide yet |
| Custom channel ordering / custom groups | [BLOCKED → Phase 2] | Not started |
| Local playlist file import (`M3U_FILE`) | [PARTIAL] | Enum and refresh path exist; no file picker UI (SAF on TV is awkward, so a LAN upload via the companion is planned) |

## Lint warnings kept on purpose

| Warning | Reason |
|---|---|
| `InsecureBaseConfiguration` | Cleartext allowed for HTTP-only IPTV providers (documented in `network_security_config.xml`) |
| `VectorRaster` (banner) | The TV banner must be 320×180 dp |
| `MonochromeLauncherIcon` | A monochrome layer is provided in `mipmap-anydpi-v33`; the warning refers to the pre-33 base icon |
| `GradleDependency` kxml2 | Test-only dependency |

## Known gaps before Phase 2

1. Run the device matrix (low-end S905X-class, Chromecast with Google TV, NVIDIA Shield, a TV with
   limited decoders): measure cold start, first-frame time, zap median, memory, and the D-pad focus paths.
2. Compose UI tests (Robolectric + `ui-test-junit4`) for the player key map and focus restoration.
3. `ksp.incremental` produced one stale-state failure. Consider disabling it on CI.
