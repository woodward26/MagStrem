# Native parsers (rust_core)

MagStrem reads M3U playlists and XMLTV guides with a small Rust library, `libmagstrem_core.so`, and falls back to the
Kotlin parsers whenever it cannot be used. Playback is not involved: ExoPlayer (Media3) is unchanged.

## What runs where

| Input | Parser used | Why |
|---|---|---|
| M3U, UTF-8 (after charset detection) | native (`NativeM3uParser`) | the common case |
| M3U, any other charset (Latin-1, Windows-1252, UTF-16…) | Kotlin (`KotlinM3uParser`) | the native reader only decodes UTF-8 |
| XMLTV, UTF-8 or ASCII declared or implied (after gunzip) | native (`NativeXmltvParser`) | the common case |
| XMLTV, any other declared encoding, a UTF-16 BOM, zero bytes in the head | Kotlin (`KotlinXmltvParser`, kxml) | same |
| Library missing, wrong ABI version, or switched off | Kotlin | fallback |
| A native failure during a parse (a panic inside the library) | Kotlin for the rest of the session | `NativeBridge.disable` |

`PlaylistParser` and `XmltvParser` are the only entry points and choose per call; `ParseReport.engine` and
`XmltvParser.Report.engine` say which one ran (`"native"` or `"kotlin"`). Both engines build entries with the same Kotlin
rules (`M3uRules`): the native side only splits lines, attributes and directives, and reads XML.

## The boundary (JNI)

`core/native` → `NativeBridge` (Kotlin) ↔ `rust_core/src/jni_api.rs`.

- **In:** the `InputStream`, a reused 64 KB `ByteArray`, primitives (window, time shift) and a language string.
  Rust pulls the input itself by calling `InputStream.read(byte[], int, int)`, one chunk at a time, so memory is a
  buffer plus one batch whatever the file size (the 96 MB-heap scale tests pass natively: 300,000 M3U entries and a
  347 MB guide).
- **Out:** flat little-endian `ByteArray` batches of up to 512 records (`rust_core/src/wire.rs`, read by `WireReader`).
  No Java objects are created on the native side.
- **Errors:** an `IOException` from the stream (network) reaches the caller unchanged; malformed XML is an
  `IllegalStateException("Malformed guide XML: …")`, as with kxml; a panic is caught and becomes
  `RuntimeException("native parser failed")`, which also switches native off for the session.
- **Versioning:** `ABI_VERSION` (now 1) on both sides; Kotlin refuses a library with another version.
- **Threads:** calls block on the stream; the repositories call them on their IO dispatcher, as before.

Nothing is logged by the library. The app logs one line (tag `MagNative`) if native is unavailable or switched off,
with the reason only, never a URL or file content.

## Building

Needs: Rust (1.97 is what CI uses) with the `aarch64-linux-android` and `armv7-linux-androideabi` targets,
`cargo-ndk` (4.1.2), and the Android NDK `29.0.14206865` (from `sdk.dir` in `local.properties`, `ANDROID_HOME`, or
`ANDROID_NDK_HOME`; override the version with the Gradle property `magstrem.ndkVersion`).

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi
```

```bash
cargo install cargo-ndk --version 4.1.2 --locked
```

```bash
sdkmanager "ndk;29.0.14206865"
```

Gradle does the rest:

- `:core:native:cargoAndroid` runs `cargo ndk -t arm64-v8a -t armeabi-v7a -P 26 build --release --locked` into
  `core/native/build/jniLibs`, linked for 16 KB pages; the app's `merge*JniLibFolders` tasks depend on it, so every APK
  carries both ABIs. Sizes: arm64-v8a 556 KB, armeabi-v7a 393 KB (stripped, LTO).
- `:core:native:cargoHost` builds the library for the build machine; the JVM tests load it.

Crates: `jni` 0.21 and `quick-xml` 0.37 (plus their own dependencies, pinned in `Cargo.lock`). No network, no file
system, no threads inside the library.

## Tests

- `cargo test` in `rust_core/`: line splitting, attributes, directives, XML entities, time zones, windowing, CRLF.
- `NativeBridgeTest` (core:native): records across 7-byte reads, IOException passthrough, malformed XML, closed handles.
- Every `data:playlists` and `data:xmltv` test runs twice: `test` with the native library (and asserts that the
  native engine ran), then `testKotlinParsers` with the library path pointed at a file that does not exist, so the
  same tests prove the Kotlin fallback.
- `NativeParityTest`: 400 seeded random playlists and 300 seeded random guides (odd whitespace, BOMs, CRLF, quotes,
  directives, entities, time zones, windows) parse to identical results with both engines.
- `NativeBenchmarkTest`: host parse times, written to `build/benchmark/`.

## Measuring on a TV

Settings → About → **Performance check** times the Kotlin and native readers side by side ("playlist: read (Kotlin)"
vs "playlist: read (native)", same for the guide) and reports the speed-up, along with each read's share of a full
refresh. Host numbers are in [`PERFORMANCE.md`](PERFORMANCE.md); they are not TV numbers.

## Known differences and limits

- Attribute-value whitespace normalisation (tabs/newlines inside an XML attribute) and unknown entity references:
  kxml rejects an unknown entity; the native reader keeps it as text. Neither appears in the parity corpus.
- Unicode (non-ASCII) digits in durations and times are not accepted natively.
- Open-ended programmes flushed at the end of a guide are emitted sorted by channel natively (map order in Kotlin);
  the set of programmes is the same.
- x86/x86_64 devices are not built for; they use the Kotlin parsers.
