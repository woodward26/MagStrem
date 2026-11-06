# MagStrem AI — Feature Status

Labels: **[IMPLEMENTED]** code exists · **[TESTED]** automated tests pass · **[DEVICE VERIFIED]** run
on a named physical device · **[PARTIAL]** · **[BLOCKED]** · **[ESTIMATE]** expected, not measured.

**No feature is [DEVICE VERIFIED].** This build environment has no Android TV hardware and no KVM
(so no emulator). Everything about UI, focus, playback and notifications has compiled and passed
lint, but has not been run.

## Latest verification gate — Phase 2 (2026-11-06)

`./gradlew test lintDebug :app:assembleRelease` → **BUILD SUCCESSFUL**

- **65 unit tests, 0 failures**: JVM tests plus Robolectric tests with a real in-memory Room DB,
  MockWebServer and the WorkManager test harness.
- **Lint now runs on every Android module** (app + 11 libraries): 0 errors.
  - **Correction to the Phase 1 report:** Phase 1 linted only `:app`. Linting the library modules
    found 44 real errors, all fixed in Phase 2:
    - Media3 `@UnstableApi` was opted in with Kotlin's `OptIn`, which lint does not accept.
    - Literal BOM characters were in parser sources.
- **Release APK** (R8): 3.2 MB, unsigned.

| Module | Tests |
|---|---|
| core:matching | 17 |
| core:common | 9 |
| data:playlists | 7 |
| core:data (integration: Room + HTTP + WorkManager) | 5 |
| core:database (DAO + migration) | 5 |
| data:xtream | 5 |
| data:xmltv | 4 |
| core:player | 3 |
| feature:epg | 3 |
| feature:livetv | 3 |
| core:datastore | 2 |
| core:model | 2 |

## Phase 2 — Premium IPTV experience

| Feature | Status | Evidence / notes |
|---|---|---|
| Room schema v2 with a real migration (profiles, reminders, stream health, per-profile prefs) | [IMPLEMENTED] [TESTED] | `MigrationTest` runs `MigrationTestHelper.runMigrationsAndValidate` against the exported schemas. v1 favourites move to the default profile |
| Profiles: create / rename / colour / delete (two-step), "Who's watching?" at launch, switch from Home | [IMPLEMENTED] [TESTED] logic | Isolation of favourites, hidden and history per profile, plus cascade on delete, tested in DAO and integration tests. UI not run |
| Per-profile customisable Home rows (order + visibility) with On now and Reminders rows | [IMPLEMENTED] [TESTED] encoding | `ModelTest` covers layout encode/decode (forward compatible). UI not run |
| Stream variants as one logical channel ("+2 versions"), best-version choice | [IMPLEMENTED] [TESTED] | `LogicalChannelsTest`. A stream seen offline is never chosen as primary |
| In-player Versions panel; automatic failover to the next version on error | [IMPLEMENTED] | Failover never loops (tracks tried versions). Not run on a device |
| Zap path: neighbouring channels' playback requests pre-resolved (60 s TTL) | [IMPLEMENTED] | Removes a DB read and credential decrypt from channel up/down. Effect on zap time is **[ESTIMATE]**: no measurement yet |
| Remote key map extracted as a pure function | [IMPLEMENTED] [TESTED] | `PlayerKeyMapTest`. Adds the Guide key → TV guide |
| TV guide grid (timeline, now line, lazy per-chunk loading, group filter, jump to now, details) | [IMPLEMENTED] [TESTED] geometry/navigation | `GuideLayoutTest` covers gap filling, overlap clipping and scrolling. Grid focus behaviour is custom, so on-device D-pad testing is essential |
| Programme reminders (WorkManager, 1 min lead, survives reboot; notification + in-app banner) | [IMPLEMENTED] [TESTED] scheduling | `ReminderRepositoryTest`: stored, scheduled, idempotent, cancellable, refused once started. Notification display on TV launchers is device-dependent → [PARTIAL] |
| Search channels + programmes (debounced, respects hidden channels) | [IMPLEMENTED] [TESTED] queries | Integration test. Uses SQL `LIKE`: fine at the tested scale; FTS is a later optimisation, and device speed is [ESTIMATE] |
| Manual guide assignment (searchable picker; kept across re-matching) | [IMPLEMENTED] [TESTED] | Integration test: MANUAL survives `rematchAll` |
| Channel action menu: favourite, reorder favourites, hide, assign guide, play a specific version | [IMPLEMENTED] | Favourite/hide logic tested. Menu UI not run |
| Hidden channels management (unhide) | [IMPLEMENTED] | |
| Stream health probe (sequential, waits while anything is playing, TTFB + HTTP status, HLS validation) | [IMPLEMENTED] [TESTED] | Integration test with reachable / 404 / bogus-HLS / valid-HLS streams plus the playback gate. **The probe cannot know resolution/fps**; those come from real playback (`lastVideo`) |
| Health badges `[1080p50 • 140ms]` in channel lists | [IMPLEMENTED] [TESTED] label | Only measured facts are shown (`ModelTest`) |
| In-player stream statistics (format, declared bitrate, bandwidth estimate, buffer, dropped frames, rebuffers, first-frame time) | [IMPLEMENTED] | Values come from Media3 `AnalyticsListener` / player state. Not run |

### Phase 2 items not done

- Custom user-defined channel groups (beyond favourites ordering).
- Profile PIN / parental lock.
- Catch-up playback from the guide (catch-up days are stored; there is no playback path yet).
- Voice search.
- EPG grid quick-zap preview pane (TiviMate-style mini player).

## Phase 1 — Functional IPTV foundation

| Area | Status | Evidence / notes |
|---|---|---|
| Toolchain: AGP 9.5.1, Gradle 9.6.1, Kotlin 2.4.21, compileSdk 37, convention plugins | [IMPLEMENTED] [TESTED] | Full build |
| M3U/M3U8, XSPF, PLS, TXT; encoding detection | [IMPLEMENTED] [TESTED] | 100k entries streamed in ~0.6 s on the host JVM. Device speed is [ESTIMATE] |
| XMLTV streaming parser | [IMPLEMENTED] [TESTED] | |
| Fuzzy EPG matcher with confidence tiers + review | [IMPLEMENTED] [TESTED] | 2,857 lookups against a 20k guide in 44 ms (host) |
| Xtream Codes (live) | [IMPLEMENTED] [TESTED] | |
| Generation-swap refresh; prefs survive refresh | [IMPLEMENTED] [TESTED] | |
| Keystore-encrypted credentials; log redaction | [IMPLEMENTED] [TESTED] (fake cipher) | |
| Media3 live player, buffer profiles, recovery, first-frame timing, tracks, MediaSession | [IMPLEMENTED] | Not run |
| Numeric entry, zapping, HUD, browser, settings, diagnostics | [IMPLEMENTED] [TESTED] logic | UI not run |
| Local playlist file import (`M3U_FILE`) | [PARTIAL] | No picker UI. A LAN upload via the companion is planned (Phase 6) |

## Lint warnings kept on purpose

| Warning | Reason |
|---|---|
| `InsecureBaseConfiguration` | Cleartext is allowed for HTTP-only IPTV providers |
| `VectorRaster` (banner) | The TV banner must be 320×180 dp |
| `MonochromeLauncherIcon` | A monochrome layer is provided in `mipmap-anydpi-v33` |
| `GradleDependency` kxml2 | Test-only dependency |
| Lifecycle lint jar "invalid APIs" (2 library modules) | A mismatch between AndroidX Lifecycle's bundled lint checks and lint in AGP 9.5; not project code |

## Must happen before Phase 3

1. Device test matrix (S905X-class box, Chromecast with Google TV, NVIDIA Shield, a TV with limited
   decoders). Cover: the guide grid D-pad paths, the profile picker, the action menu, reminder
   notification + banner, first-frame and zap medians with and without prefetch, and memory with a
   20k-channel playlist.
2. Compose UI tests (Robolectric + `ui-test-junit4`) for focus restoration in the browser and guide.
