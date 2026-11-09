# MagStrem AI — Release build and verification (Phase 7)

## Building a signed release

The signing key is never in the repository. The release build reads it from environment variables; without them it
produces an unsigned APK (useful for checking R8 output, not installable).

| Variable | Meaning |
|---|---|
| `MAGSTREM_KEYSTORE` | path to the keystore (`.jks` / `.p12`) |
| `MAGSTREM_KEYSTORE_PASSWORD` | keystore password |
| `MAGSTREM_KEY_ALIAS` | key alias |
| `MAGSTREM_KEY_PASSWORD` | key password |

```bash
export MAGSTREM_KEYSTORE=/secure/magstrem-release.jks
export MAGSTREM_KEYSTORE_PASSWORD=…  MAGSTREM_KEY_ALIAS=magstrem  MAGSTREM_KEY_PASSWORD=…
./gradlew :app:assembleRelease
scripts/verify-release.sh app/build/outputs/apk/release/app-release.apk
```

Keep the keystore and its passwords outside the project directory and out of shell history (for example, a CI
secret store). Losing the key means installed copies cannot be updated.

The release build type is minified and resource-shrunk by R8, explicitly non-debuggable, and signed with APK
Signature Scheme v2 and v3. `versionCode` / `versionName` are in `app/build.gradle.kts` (currently 7 / 0.7.0).

## What `scripts/verify-release.sh` checks

Uses the newest Android SDK build-tools (`apksigner`, `aapt2`, `zipalign`) and `readelf`. Exits non-zero on the first
failure.

1. Signed with the v2 or v3 scheme; prints the certificate SHA-256 so it can be compared with the expected key.
2. `android:debuggable` is not set to true.
3. `android:allowBackup` is false.
4. Every exported component is either the launcher activity (`com.magstrem.tv.MainActivity`) or guarded by a
   permission. Library components (WorkManager, ProfileInstaller, Bluetooth validation) are listed with their
   permission.
5. Lists the requested permissions and the package / SDK levels for review.
6. `zipalign -c -P 16 4`: zip entries aligned, uncompressed native libraries on 16 KB boundaries.
7. Every arm64-v8a `.so` has `LOAD` segments aligned to 16 KB or 64 KB (needed on 16 KB-page devices; Google Play
   requires it for apps targeting Android 15+).

The script protects against passing vacuously. It fails if it cannot see the launcher activity as exported (which
would mean the manifest parsing is broken), and it fails if there are no arm64 native libraries to check. This was
added after a real bug: the first version read `exported` as `"true\n"`, so no component was ever counted as
exported and the check passed without testing anything. The fixed check was tested both ways: it fails when a
permission is removed from an exported component, and it fails when the launcher is renamed.

### Result in this environment (2026-11-09) [TESTED]

Signed with a throwaway test key (created only for this run, never committed), the R8 release APK passed:

- Signature v2/v3 verified.
- Not debuggable; `allowBackup=false`.
- Exported: `MainActivity` only, plus `SystemJobService` [`BIND_JOB_SERVICE`], `DiagnosticsReceiver` [`DUMP`],
  `ProfileInstallReceiver` [`DUMP`], `BluetoothValidationActivity` [`BLUETOOTH_PRIVILEGED`].
- Permissions: `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `INTERNET`,
  `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM`, `WAKE_LOCK`.
- `versionCode` 7, `versionName` 0.7.0, `targetSdkVersion` 37, `minSdkVersion` 26.
- Zip alignment OK; all 7 arm64 native libraries (FFmpeg, dav1d, NextLib JNI) are 16 KB aligned.

LeakCanary is a `debugImplementation` dependency: 457 LeakCanary classes in the debug APK, 0 in the release APK.

## Before publishing (cannot be done here)

These need a real TV and are not verified. None of the items below is [DEVICE VERIFIED].

**Devices.** The spec's profiles: a low-end Android TV (Amlogic S905X-class, 1–1.5 GB RAM), a mid-range Google TV
(e.g. Chromecast with Google TV), a high-end Android TV (e.g. NVIDIA Shield), a Google TV Streamer, and a TV with
limited hardware decoders. Include at least one 16 KB-page device if available.

**Install and start**
- [ ] `adb install` of the signed APK; the app appears in the TV launcher row (leanback banner) and opens from it.
- [ ] Cold start time (`adb shell am start -W`), recorded per device.
- [ ] Update install over the previous version keeps playlists, profiles and secrets.

**Remote and focus**
- [ ] Every screen reachable with D-pad, OK and Back only; focus visible everywhere; Back never leaves a dead screen.
- [ ] Guide grid: long scrolling, day changes, focus restored after closing the player.

**Playback**
- [ ] Live TV: first frame, median zap time (Stats panel), with and without prefetch.
- [ ] HLS, MPEG-TS, Xtream VOD, Jellyfin/Plex direct play, SMB files; AC-3/E-AC-3 passthrough to a receiver.
- [ ] Software decoders: an AV1 file (dav1d) and a codec the TV lacks (FFmpeg) both play.
- [ ] Timeshift: pause 15 min, rewind, catch up. DVR: a recording across a stream drop plays back cleanly.
- [ ] Watching for more than 10 minutes is not interrupted (regression check for the Phase 7 timeout fix).
- [ ] MultiView: the planner's choice matches what the device can actually decode; fallback steps work.

**Background and system**
- [ ] Reminder notification and banner; recordings start from an exact alarm with the screen off and after reboot.
- [ ] Memory with a 20k-channel playlist and a large guide (`dumpsys meminfo`), no LeakCanary reports in a debug build.

**Privacy**
- [ ] AI captions: nothing is sent before consent; on-device speech recognition works where the TV offers it.
- [ ] Companion: pairing by code and QR from a phone on the same Wi-Fi; the server stops when its screen closes.
