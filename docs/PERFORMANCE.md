# MagStrem AI — Performance & memory baselines

**What these numbers are.** They were measured on the build host (x86-64 Linux, JDK 21) by the automated
tests named below, on 2026-11-08. They are **not TV numbers**. TV processors (Cortex-A53/A55/A73 class) are
typically 3–8× slower per core than this host, and storage is slower. Use them as regression baselines (the
tests fail on order-of-magnitude regressions) and as relative guidance. Device baselines (startup, zap time,
frame drops) still have to be recorded on real hardware; see "Not measurable here" below.

## Parsing (streaming, bounded heap)

Both test modules run with a **96 MB heap** (`maxHeapSize` in their `build.gradle.kts`), so a parser that
buffers its input fails with OutOfMemoryError.

| Test | Input | Result |
|---|---|---|
| `XmltvScaleTest` | Generated XMLTV: 5,000 channels × 200 programmes = **1,000,000 programmes, 347 MB** | 5.3 s (≈189,000 programmes/s); input 3.6× larger than the heap |
| `XmltvScaleTest` | Same generator, gzip-compressed on the fly (200,000 programmes) | streams through the decompressor |
| `PlaylistScaleTest` | Generated M3U: **300,000 entries, 54 MB** | 0.58 s (≈519,000 entries/s) |

## Native vs Kotlin parsers (0.41.0, `NativeBenchmarkTest`)

The parsers are native (Rust, [`NATIVE.md`](NATIVE.md)) by default since 0.41.0. Same input, same JVM, parser only
(entries handed to a sink), best of several runs after warm-up, build host, 2026-11-18. The JNI path is included: Rust
pulls the stream through `InputStream.read` and records come back in batches decoded in Kotlin.

| Input | Kotlin | Native | Speed-up |
|---|---|---|---|
| M3U, 100,001 lines (50,000 entries), 9 MB | 63 ms | 57 ms | 1.1× |
| XMLTV, 150,000 programmes, 57 MB | 556 ms | 255 ms | 2.2× |

Reading alone (no JNI, no Kotlin objects; `cargo run --release --example bench`): the same M3U in about 26 ms, the same
guide in 180–240 ms. For playlists, building the Kotlin entry objects dominates, so the native gain is small; for
guides, XML reading dominates and native halves it. Both engines also pass the 96 MB-heap scale tests above. **Not TV
numbers:** Settings → About → Performance check times both readers on the TV.

## Database at large-provider size (`DatabaseScaleTest`)

A 20,000-channel playlist and a 5,000-channel guide with 48 programmes each (240,000 programmes), ingested
through the real repositories (download, parse, generation swap, EPG matching), on Robolectric's SQLite:

| Operation | Time | Used by |
|---|---|---|
| Playlist refresh, 20,000 channels | 1,178 ms | background refresh |
| Guide refresh, 240,000 programmes (+ matching) | 3,178 ms | background refresh |
| Zap list, 20,000 channels (warm) | 191 ms | opening the player (once, then cached) |
| Guide grid query, 40 channels × 6 h | 6 ms | each guide scroll page |
| "On now" for 5,000 channels | 22 ms | Home row |
| Channel search | 13 ms | Search |
| Programme search | 59 ms | Search |

**Query-plan guard:** the guide grid query must resolve through
`index_programme_sourceId_channelId_startMillis`. The test fails if the plan becomes a scan of
`programme`. Measured plan:
`SEARCH m USING INDEX sqlite_autoindex_epg_mapping_1 → SEARCH s USING INTEGER PRIMARY KEY → SEARCH p USING INDEX index_programme_sourceId_channelId_startMillis`.

Earlier phase baselines, still covered by tests:
- Fuzzy EPG matching: 2,857 lookups against a 20,000-channel guide in 44 ms (`core:matching`).
- Timeshift segmenter: real ffmpeg-made TS clips are segmented, and ffmpeg validates the HLS output (`data:recording`).

## Playback control under stress (`PlaybackStressTest`)

These run the real `LivePlayerController` and ExoPlayer pipeline over Robolectric's emulated MediaCodec,
streaming a real H.264/AAC MPEG-TS clip from a local server:

| Scenario | Result |
|---|---|
| Tune | reaches PLAYING with the H.264 + AAC formats identified and media time advancing |
| 60 zaps in quick succession | ends on channel 60, playing, no error |
| 2 × HTTP 503 before success | recovers (ExoPlayer's load retry); ≥ 3 requests; no error shown |
| Server down for good | readable error; then **no further requests** (no hidden retry loop) |
| Background → foreground | the stream is released and re-opened at the live edge |
| 20 players created and released | thread count back to baseline (+≤4): no leaked playback threads |

Decoding speed and display are **not** represented: the emulated codec does no real decoding.

## Network failure behaviour (`NetworkFaultTest`)

Playlists, the guide and add-ons were tested against HTTP 503, a connection closed mid-body, a server that
never answers, and garbage responses. In every case:
- the refresh fails cleanly;
- the last good data stays in place;
- error texts carry no credentials.

The same suite pins the **fix for streams cut at 10 minutes**: the app-wide HTTP client limits a call to
10 minutes (right for downloads). Live playback, timeshift and recordings are single calls lasting hours and
were being aborted at that limit. They now use a streaming client with no total-call limit and a 30 s read
timeout.

## Memory-leak tooling

- **LeakCanary 2.14** is included in **debug builds only** (verified: 457 classes in the debug APK, none in
  release). It reports retained Activities, ViewModels and Fragments while testers use a debug build on a TV.
- Player release is covered by the thread-count test above. ViewModels release players, timeshift sessions,
  MultiView windows, the companion server and caption engines in `onCleared`.

## On-device check (Settings → About → Performance check)

Added in 0.40.0 to answer, on real TV hardware, whether reading playlists and guides is worth moving to native code
(the proposed Rust core). It runs on the TV, with made-up data only:

- generates a playlist (Quick: 10,000 channels / 20,001 lines; Full: 50,000 channels / 100,001 lines) and an XMLTV
  guide (Quick: 30,000 programmes, about 11 MB; Full: 150,000 programmes, about 57 MB) in the app's cache;
- **read**: the app's own `PlaylistParser` / `XmltvParser`, parser only;
- **read + database**: the same input through the same batching (`pipeBatched`) and row mapping a refresh uses, into a
  scratch copy of the app database (deleted afterwards; the viewer's playlists and guide are never touched);
- per stage: time, items per second, peak heap above the start, garbage collections and blocking GC time (ART), and
  main-thread frames while a spinner is on screen (slow = later than 1.5 refresh periods, and the worst gap);
- an idle stage first (the screen alone, 2 s) as the frame baseline;
- device facts: model, chip (Android 12+), Android version, cores, ABIs, RAM, low-RAM flag, refresh rate, heap limit.

The report is shown on screen and saved as `Android/data/com.magstrem.tv/files/perf-check/report-<time>.txt`. Nothing is
sent anywhere. The headline is reading's share of a refresh: if it is small, a faster parser cannot make refreshes much
faster. **No TV results yet**; the build-host (Robolectric) run of Quick gave reading as 16–20 % of a playlist refresh and
47–58 % of a guide refresh, which says nothing about a TV.

## Not measurable here (needs TV hardware)

| Item | Why | How to measure |
|---|---|---|
| Cold start time | no device/emulator (no KVM) | `adb shell am start -W` on each target, or Macrobenchmark `StartupTimingMetric` |
| Zap time (key press → first frame) | needs a real decoder and display | the app records it: Stats panel "First frame" / "Median first frame" |
| Frame pacing in the guide grid and rows | needs a display | Macrobenchmark `FrameTimingMetric`, or Perfetto |
| Baseline Profile | generation requires a device | add a `:baselineprofile` module and run it on a TV |
| Real MultiView capacity | decoder instances vary by SoC | open MultiView; the planner reports why it limited the windows |
| Power and thermals during 8-window MultiView / captions | hardware | Perfetto + thermal status |

Target device profiles from the spec: low-end Android TV, mid-range Google TV, high-end Android TV, Google
TV streamer, and a TV with limited decoders. None was available in this environment.
