# MagStrem AI — Security & privacy review (Phase 7, 2026-11-08)

The review was done on the source code, the merged release manifest and the R8 release APK, with
automated guards added so the rules below keep holding. It is not a third-party audit or a penetration test.

## What is protected, and from whom

| Asset | Threat | Control |
|---|---|---|
| IPTV logins, playlist URLs with tokens, media-server tokens, add-on URLs, caption API key | other apps; backups; logs; the companion page | AES-256-GCM with a non-exportable Android Keystore key (`SecretStore`); never stored in Room; backup and device transfer disabled (`allowBackup=false`, data extraction rules exclude everything); `Redaction` strips credentials from every logged or displayed URL/error; the companion can write secrets but has no way to read them back (tested) |
| Viewing history | other apps; uploads | App-private Room DB; never uploaded; private viewing records nothing; "Clear viewing history"; 180-day retention |
| Audio of what is watched (AI captions) | silent upload | Sent only to a transcription service the user explicitly allowed **by host**; changing the address revokes consent; silence is never sent; enforcement in one place (`CaptionProviders.current()`), tested |
| The TV over the LAN (companion) | other devices on the network; malicious web pages on the phone (DNS rebinding); replay; guessing | Server runs only while its screen is open. Pairing: 6-digit code or QR (adds a one-time 128-bit secret), 5-min expiry, single use, rotation after 5 wrong proofs, per-address and global rate limits. Keys: DH group 14 + HKDF. Messages: AES-256-CTR + HMAC-SHA256 with replay counters; sessions expire after 30 min idle / 8 h. Requests with a foreign `Host` header get 421; strict CSP; untrusted text only via `textContent`; error messages never echo internals. All tested, including the page's own JS in Node |
| The app from add-ons | code execution, credential theft | Add-ons are declarative JSON only; nothing is executed; only http(s) stream/subtitle links are used; request headers limited to an allow-list; responses capped at 8 MB **while reading**; permission summary before install; no bundled add-ons |
| The app from hostile servers (playlists, guides, subtitles, media servers) | memory exhaustion, injection | Streaming parsers (proven with inputs larger than the heap); subtitle downloads capped at 8 MB while reading; XML parsing without external entity resolution (XmlPull); SQL only through Room bind parameters (raw SQL is constants) |
| Other apps on the TV | intents | Only the launcher activity is exported; the recording service and receivers are not exported; all PendingIntents are immutable (guarded); launch extras can only open existing channels or fixtures |

## Findings in this review (fixed)

1. **Live streams, timeshift and recordings were cut after 10 minutes.** The shared HTTP client's
   `callTimeout(10 min)` applied to hour-long streaming calls. Streaming now uses a derived client: no
   total-call limit, 30 s read timeout. Regression test in `NetworkFaultTest`. (Reliability; found during the
   security review of timeouts.)
2. **Subtitle downloads over HTTP had no size limit** (only SMB was capped), so a hostile subtitle URL could
   exhaust memory. Now capped at 8 MB while reading, including chunked responses without `Content-Length`
   (`SubtitleLimitTest`).
3. **Add-on response size was checked after reading the whole body**, which defeated the cap. Now enforced
   while reading (`AddonsTest`).

## Automated guards (run with every test build: `SecurityGuardsTest`)

Every main source file in the repository is scanned for:
- `Log.*` calls mentioning URLs, passwords, tokens, keys or secrets without `Redaction`;
- hardcoded secrets (OpenAI/Google/GitHub/Slack key formats, `api_key = "…"` literals);
- trust-all TLS (`X509TrustManager`, `HostnameVerifier`), dynamic code loading (`DexClassLoader`, …),
  JavaScript-enabled WebViews, shell execution (`Runtime.exec`, `ProcessBuilder`);
- `println`/`printStackTrace` in shipped code;
- mutable `PendingIntent`s.

## Accepted risks and known limits

- **Cleartext HTTP is allowed app-wide** (`network_security_config`). Most IPTV providers and home media
  servers use plain HTTP; blocking it would make the app unusable for them. Credentials therefore travel
  however the user's provider requires; MagStrem cannot upgrade that.
- **Companion pairing by typed code**: an attacker actively intercepting LAN traffic during the pairing
  minute could brute-force the 6-digit code offline (DH without a PAKE). The QR path is not affected. The
  browser crypto libraries (aes-js, js-sha256) are widely used but unaudited.
- **The Room database is not separately encrypted.** It is in app-private storage and contains no
  credentials, but it does hold channel names, viewing history and recording metadata.
- **No automated dependency-vulnerability scan was possible here.** OWASP Dependency-Check and OSV need
  network databases that this environment cannot reach. All dependencies are current releases (see
  `gradle/libs.versions.toml`); NextLib 0.18.0 is newer than the pinned, verified 0.17.0.
- **Responses from the user's own media servers** (Jellyfin/Plex JSON) are read without a size cap; they
  are trusted endpoints the user signed in to.
- **Guides can be very large.** A hostile guide could fill storage over time (rows are replaced each refresh,
  not accumulated).
- **The ESPN feed is unofficial**: no authentication and no data beyond public scores are involved.

## Release-time checks

See [`RELEASE.md`](RELEASE.md): non-debuggable, exported components, permissions, signing, 16 KB page
alignment of native libraries.

## Static scan (Semgrep)

`scripts/semgrep.sh` scans the main sources (tests and build output excluded) with Semgrep and the community rules
for Kotlin, Android and secrets. The engine version and the rules commit are pinned in the script; both are fetched
into `.semgrep/` (gitignored) on first use, nothing is vendored, metrics are off and the rules are read locally (not
from the semgrep.dev registry). It runs in CI after lint and in every release gate.

Reviewed, accepted findings are listed with their reason in `scripts/semgrep-baseline.txt` (AES-GCM nonce check, the
LAN servers' plain sockets, cleartext for IPTV, the exported launcher activity). Any finding not listed there, or any
scan error, fails the run; baseline entries that stop matching are reported so they can be removed. To accept a new
finding, review it, then add it to the baseline with its reason in the same change.

