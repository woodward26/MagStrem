# MagStrem AI — Feature Status

Labels: **[IMPLEMENTED]** code exists · **[TESTED]** automated tests pass · **[DEVICE VERIFIED]** run
on a named physical device · **[PARTIAL]** · **[BLOCKED]** · **[ESTIMATE]** expected, not measured.

**No feature is [DEVICE VERIFIED].** This build environment has no Android TV hardware and no KVM
(so no emulator). Everything about UI, focus, playback and notifications has compiled and passed
lint, but has not been run.

## Latest verification gate — Phase 4 (2026-11-06)

Run as separate steps: `test`, then `lintDebug`, then `:app:assembleRelease`. A single parallel run was killed by
the container's memory limit; the steps were re-run, and the results are fresh. All three steps were
**BUILD SUCCESSFUL**.

- **107 tests, 0 failures, 0 skipped.** The real-Samba SMB tests ran.
- **Lint on 15 Android library modules + app:** 0 errors.
- **Release APK (R8):** 4.8 MB, unsigned.
- **Still no TV hardware or emulator.** UI, playback, overlays and notifications are compiled and linted,
  not run.
- **No real call was made to football-data.org or TheSportsDB.** No keys were available and the hosts
  are not allowed in this environment. Endpoint shapes were confirmed against each provider's published
  documentation, then tested with MockWebServer.

| Module | Tests |
|---|---|
| core:matching (incl. fixture→channel matcher) | 21 |
| core:data (IPTV, media, sports integration; real SMB) | 15 |
| core:common | 10 |
| core:database (DAO + migrations 1→2→3→4) | 8 |
| data:metadata | 8 |
| data:mediaservers (real SMB) | 7 |
| data:playlists | 7 |
| data:sports (football-data.org, TheSportsDB, rate limiter) | 5 |
| data:xtream | 5 |
| core:player | 5 |
| data:xmltv | 4 |
| feature:epg | 3 |
| feature:livetv | 3 |
| core:datastore, core:model, core:designsystem | 2 each |

### Reproducing the SMB tests

Without the variable set, the real-server tests skip (they show as skipped, never as passed). To run them:

1. Run any Samba server with a `media` share containing:
   - `Movies/The Matrix (1999)/The.Matrix.1999.1080p.BluRay.mkv` (any bytes)
   - `TV/Dark/Season 1/Dark.S01E01.720p.mkv`
2. Export `MAGSTREM_SMB_TEST=host:port:share:user:password:<sha256 of the Matrix file>`.

## Phase 4 — Sports intelligence

| Feature | Status | Evidence / notes |
|---|---|---|
| Schema v4 (favourite teams, match reminders, sports cache) | [IMPLEMENTED] [TESTED] | 3→4 and full 1→4 chain validated against exported schemas |
| football-data.org v4 provider (fixtures by local date, live, standings, competitions) | [IMPLEMENTED] [TESTED] | `X-Auth-Token`; free plan has no live minute or statistics, so those stay empty, never estimated |
| TheSportsDB provider (multi-sport fixtures, event stats, possession, tables, team search with aliases) | [IMPLEMENTED] [TESTED] | v1 key-in-path; premium v2 livescore tried first, falls back to the schedule on a free key |
| Client-side rate limiting at the published quotas (10/min, 30/min) | [IMPLEMENTED] [TESTED] | `RateLimiter` test with an injected clock |
| Viewer-timezone day boundaries | [IMPLEMENTED] [TESTED] | 23:30 UTC lands on the next day in Berlin |
| Fixture → channel matching with evidence and confidence | [IMPLEMENTED] [TESTED] | Strong: guide names both teams (aliases included) at kick-off, or an event-channel name. Likely: one team + competition/sport category. Possible: competition only. **Never** from a channel brand alone; ambiguous 3-letter codes are not evidence; programmes must cover kick-off |
| Preferred feeds (country prefixes) rank first | [IMPLEMENTED] [TESTED] | |
| Where to watch over the user's real playlists and guide, versions collapsed | [IMPLEMENTED] [TESTED] | Integration test: M3U + XMLTV + both providers |
| Provider merge + de-duplication, Room cache (today 5 min, past 6 h, future 30 min, tables 6 h), stale data when offline | [IMPLEMENTED] [TESTED] | |
| Sports Hub: day navigation, sport filter, Live now, My teams, by competition; fixture page with scoreboard, stats, possession, where to watch; league tables | [IMPLEMENTED] | Not run on a device |
| Favourite teams per profile (recognised across providers by name) | [IMPLEMENTED] [TESTED] | |
| Kick-off reminders (5 min before, notification → opens the match) | [IMPLEMENTED] [TESTED] scheduling | Notification display is launcher-dependent → [PARTIAL] |
| Live score overlay on the player (non-focusable; shows only published fields; Hide/Show in the info bar; global setting) | [IMPLEMENTED] | Appears only with STRONG/LIKELY evidence. Down & distance is shown when a provider supplies it, and neither supported provider does → [PARTIAL] |
| Score alerts for favourite teams (goal / kick-off / full time) | [IMPLEMENTED] [TESTED] diff logic | Foreground only (polls once a minute while the app is open); no background push, by design |

### Phase 4 limitations (explicit)

- **No ESPN or other undocumented feeds.** American-football down & distance needs a licensed provider
  that publishes it; the overlay is ready for the field, and no supported source fills it today.
- **Live data is only as fresh as the plan:**
  - Free football-data.org: delayed scores, no minute.
  - TheSportsDB free key: no live endpoint; scores come from the schedule.
- **Score alerts need the app to be open.**

## Phase 3 — Media center

| Feature | Status | Evidence / notes |
|---|---|---|
| Schema v3 (media sources, per-profile watch progress, metadata cache), validated migrations | [IMPLEMENTED] [TESTED] | `MigrationTest`: 2→3 and the full 1→3 chain against exported schemas, plus FK cascade |
| TMDB client: search, details with credits/similar/external ids/certification; v3 key or v4 bearer token | [IMPLEMENTED] [TESTED] | `MetadataClientsTest` (MockWebServer). **No real TMDB call was made here** (no key; host not allowed) |
| OMDb ratings: IMDb, Rotten Tomatoes, Metacritic, shown only when OMDb returns them | [IMPLEMENTED] [TESTED] | Same. Invalid-key and not-found errors are typed |
| 4-source ratings on details (IMDb / RT / Metacritic / TMDB users) + library rating | [IMPLEMENTED] [TESTED] | Integration test checks the exact order and that ratings without a source are absent |
| Title cleaning for IPTV/scene names + conservative TMDB match scoring | [IMPLEMENTED] [TESTED] | Wrong-year and unrelated titles are refused; "no match" is cached for 2 days |
| Metadata cache (details 7 d, ratings 3 d, matches 30 d) | [IMPLEMENTED] [TESTED] | Second details call makes zero HTTP requests |
| Xtream Codes movies & series (categories, VOD info, series/seasons/episodes, both `episodes` JSON shapes) | [IMPLEMENTED] [TESTED] | Credentials only enter URLs at play time. No server-side search (panel limitation): search covers categories already opened |
| Jellyfin & Emby (auto-detected): login, views, paging, seasons/episodes, search, latest, direct stream, progress reporting | [IMPLEMENTED] [TESTED] | Only the access token is stored; the password is never stored |
| Plex: plex.tv/link PIN flow, server discovery, connection choice local→remote→relay, browse, direct play, timeline | [IMPLEMENTED] [TESTED] | The test proves an unreachable local address is skipped |
| SMB/NAS shares (smbj, SMB2/3, NTLM/guest): browse, video detection, random-access playback | [IMPLEMENTED] [TESTED against real Samba] | Kerberos auth is not supported |
| Media3 DataSource for custom protocols (seek = positional read) | [IMPLEMENTED] [TESTED] | `SeekableSourceDataSourceTest`: full, offset and bounded reads with short network reads; out-of-range errors |
| Watch progress per profile; Continue Watching; 92 % = watched; resume ≥ 1 min | [IMPLEMENTED] [TESTED] | Integration test |
| Cross-device sync with conflict resolution (newest update wins), offline queue + retry on launch | [IMPLEMENTED] [TESTED] | `ProgressMergeTest` + integration test (server down → queued → synced) |
| VOD player: seek ±10/30 s, resume / start over, audio & subtitle tracks, saves every 10 s / on pause / on exit, next-episode countdown | [IMPLEMENTED] | Not run on a device |
| Library browser (sources, libraries, paged poster grid, folder navigation for shares) | [IMPLEMENTED] | Not run |
| Rich details (backdrop, artwork-derived ambient accent, ratings, cast/crew, seasons/episodes, similar titles → search) | [IMPLEMENTED] | Accent legibility tested (`AccentColorTest`: WCAG AA ≥ 4.5:1 on the background) |
| Settings: media servers (add/remove), Plex link screen, metadata keys (masked, user-supplied) | [IMPLEMENTED] | |
| Search includes movies & series from every source (8 s timeout per source) | [IMPLEMENTED] | |
| Media-server tokens redacted from logs (`X-Plex-Token`, `api_key`, ...) | [IMPLEMENTED] [TESTED] | `RedactionTest` |

### Phase 3 limitations (explicit)

- **Direct play only.** Jellyfin/Emby/Plex files are streamed as-is. A codec the TV cannot decode fails
  with a clear error; server-side transcoding negotiation is Phase 5.
- **Trakt / Simkl scrobbling is not implemented.** Progress syncs with the media servers only. (Moved
  to Phase 6, together with cloud sync.)
- **External subtitle files** on shares (`.srt` next to `.mkv`) are not attached yet (Phase 5 subtitles).
- **Plex/Jellyfin image URLs embed the server token.** They are cached by Coil in app-private storage
  only; tokens are redacted from logs.
- **Similar titles** come from TMDB and may not exist in your sources; selecting one searches for it.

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
