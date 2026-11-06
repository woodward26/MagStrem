# MagStrem AI

An IPTV player and media centre (Jellyfin, Emby, Plex, SMB shares, Xtream movies & series) with a sports hub for Android TV / Google TV, built with Jetpack Compose for TV and
Media3. It is local-first: it works with your own M3U/Xtream playlist and XMLTV guide, with no
account or cloud. MagStrem provides **no** channels or content.

- Architecture, research and roadmap: [`docs/PHASE0_ARCHITECTURE.md`](docs/PHASE0_ARCHITECTURE.md)
- What actually works, and how it was verified: [`docs/STATUS.md`](docs/STATUS.md)

## Build

Requirements: JDK 17+ (21 tested), Android SDK with `platforms;android-37.0` and `build-tools;37.0.0`.
`local.properties` must point `sdk.dir` at the SDK.

```bash
./gradlew test                 # 107 JVM + Robolectric tests (real-SMB tests need MAGSTREM_SMB_TEST, see docs/STATUS.md)
./gradlew :app:assembleDebug   # debug APK
./gradlew :app:assembleRelease # R8-minified, unsigned (no keystore in the repo)
./gradlew lintDebug            # all Android modules
```

Install on a TV over adb: `adb connect <tv-ip>` then `adb install app/build/outputs/apk/debug/app-debug.apk`.

### Restricted networks

If Maven Central rate-limits you (HTTP 429), you can point Robolectric's own downloader at a mirror
without changing the repo: put `robolectric.repoUrl=<mirror>` in `~/.gradle/gradle.properties`.

## Module map

`core:{model,common,matching}` and `data:{playlists,xmltv,xtream}` are pure Kotlin/JVM.
`core:{database,datastore,data,player,designsystem}`, `feature:{home,livetv,settings}` and `app`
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
| Back | Close panel → hide info bar → leave the player |

In channel lists, long-press OK opens the channel menu (favourite, reorder, hide, assign guide,
pick a version). In the TV guide: D-pad moves between programmes, OK plays an airing programme or
opens details (set reminders there), Menu/Info opens details, Play/Pause jumps to now.

## Licensing note

The reference projects named in the brief are mostly GPL/AGPL or non-commercial. None of their code
is used here; see the research section of the architecture doc.
