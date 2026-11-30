# MagStrem AI

An IPTV player and media centre (Jellyfin, Emby, Plex, SMB shares, Xtream movies & series) with a sports hub for Android TV / Google TV, built with Jetpack Compose for TV and
Media3. It is local-first: it works with your own M3U/Xtream playlist and XMLTV guide, with no
account or cloud. MagStrem provides **no** channels or content.

- Architecture, research and roadmap: [`docs/PHASE0_ARCHITECTURE.md`](docs/PHASE0_ARCHITECTURE.md)
- What actually works, and how it was verified: [`docs/STATUS.md`](docs/STATUS.md)
- What v1 includes, what waits, and what "done" means: [`docs/V1_SCOPE.md`](docs/V1_SCOPE.md)
- Keys, Stremio add-ons (rows and streams) and the sources list: [`docs/INTEGRATIONS.md`](docs/INTEGRATIONS.md)
- Fan View (live game stats beside the picture): [`docs/FAN_VIEW.md`](docs/FAN_VIEW.md)
- Performance and memory baselines: [`docs/PERFORMANCE.md`](docs/PERFORMANCE.md)
- Security and privacy review: [`docs/SECURITY.md`](docs/SECURITY.md)
- Release signing, verification and the on-device checklist: [`docs/RELEASE.md`](docs/RELEASE.md)

## Build

Requirements: JDK 17+ (21 tested), Android SDK with `platforms;android-37.0` and `build-tools;37.0.0`.
`local.properties` must point `sdk.dir` at the SDK.

```bash
./gradlew test                 # 209 JVM + Robolectric tests (real-SMB: MAGSTREM_SMB_TEST; live ESPN: MAGSTREM_ESPN_LIVE=1; see docs/STATUS.md)
./gradlew :app:assembleDebug   # debug APK
./gradlew :app:assembleRelease # R8-minified; signed only when MAGSTREM_KEYSTORE etc. are set (see docs/RELEASE.md)
scripts/verify-release.sh app/build/outputs/apk/release/app-release.apk
./gradlew lintDebug            # all Android modules
```

Install on a TV over adb: `adb connect <tv-ip>` then `adb install app/build/outputs/apk/debug/app-debug.apk`.

CI (`.github/workflows/ci.yml`) runs the tests, lint and both builds on every push to `main` and every pull request.
The APKs from each run are attached to that run under **apks**. Pushing a `v<version>` tag publishes a signed GitHub Release.
Signing secrets and the release steps are in [`docs/RELEASE.md`](docs/RELEASE.md).

### Restricted networks

If Maven Central rate-limits you (HTTP 429), you can point Robolectric's own downloader at a mirror
without changing the repo: put `robolectric.repoUrl=<mirror>` in `~/.gradle/gradle.properties`.

## Module map

`core:{model,common,matching,playback,recommendations}` and `data:{playlists,xmltv,xtream,metadata,mediaservers,sports,recording,addons,companion}`
are pure Kotlin/JVM. `core:{database,datastore,data,player,designsystem}`, the `feature:*` modules
(home, livetv, settings, profiles, epg incl. recordings, search, library, details, vod, sports) and `app`
are Android. See the dependency diagram in the architecture doc.

## Remote control

| Key | Live player |
|---|---|
| Up / Down, CH+ / CH− | Previous / next channel |
| 0–9 | Direct channel number (commits after the timeout or on OK) |
| OK, Left, Right, Info | Show the info bar and actions |
| Menu | Audio tracks |
| Guide | TV guide |
| Play/Pause | Pause; resuming returns to the live edge |
| Left / Right, ◀◀ / ▶▶ | With timeshift on: −/+10 s and −/+30 s |
| Back | Close panel → hide info bar → leave the player |

The info bar also has **MultiView**, **AI captions**, **Record** (the programme on air, or the next hour), **Boost** (+6/+12 dB) and,
with timeshift, Pause / −30 s / +30 s / Go live.

| Key | Movies, series, recordings |
|---|---|
| Left / Right (controls hidden), ◀◀ / ▶▶ | Scrub ±10 s / ±30 s with a thumbnail; seeks when you stop |
| Play/Pause | Pause / resume |
| Back | Close panel → hide controls → leave |

In channel lists, long-press OK opens the channel menu (favourite, reorder, hide, assign guide,
pick a version). In the TV guide: D-pad moves between programmes, OK plays an airing programme or
opens details (set reminders, **Record** or **Record series** there), Menu/Info opens details, Play/Pause jumps to now.
In the Versions panel, long-press a version to pin it for that channel.

## Phone & web setup

Settings → **Phone & web setup** shows an address, a 6-digit code and a QR code. Open the address on a phone
on the same network (or scan) to add playlists, guides, favourites and profiles. It works only while that
screen is open, stays on your network, and needs no account.

## Licence

MagStrem AI is free software under the **GNU General Public License v3.0** (see `LICENSE`). It bundles
the NextLib FFmpeg decoders for Media3 (GPL-3.0 wrapper), FFmpeg 9.0.1 (LGPL-3.0 build), dav1d (BSD-2) and the
upscaler shaders from FFmpeg Forge (GPL-3.0; ports of AMD FSR 1, NVIDIA NIS, Snapdragon GSR and Anime4K, MIT/BSD);
their notices are under Settings → Open-source licences. Anyone distributing the APK must also offer
its complete source code. Software HEVC/AC-3/DTS decoding may carry patent-licensing obligations in
some countries.

## Licensing note (reference projects)

The reference projects named in the brief, and the two NuvioMobile forks used for Phase 5 ideas, are
mostly GPL/AGPL or non-commercial. None of their code is used here; see the research section of the
architecture doc. The ESPN sports feed is unofficial and undocumented. It can change without notice,
and its use is subject to ESPN's terms. It can be switched off in Sports settings.
