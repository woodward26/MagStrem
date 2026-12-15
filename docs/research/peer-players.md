# Peer players: what established IPTV players do, and what MagStrem could learn

Researched 2026-12-15 from the public pages of four Android TV players the owner named (TiviMate, iMPlayer, GiuTV,
Forge IPTV). Used as **architectural and product references only**: no code, artwork, names or branding are copied,
and no other product's name appears in the app's code or UI (this file is internal research, not shipped).

Sources: tivimate.com and an independent TiviMate guide (cloudje.eu/en/tivimate-guide), implayer.tv,
giulabs.com/giutv, forgeiptv.app.

## What each one stands out for

- **TiviMate**: the reference TV guide (dense rows, smooth scrolling), multi-view up to 9, DVR with padding (2 min
  before, 10 after) and series recording to internal/USB/SMB storage, catch-up, 14-day EPG, auto frame rate, hide
  channels and custom groups, "dummy" channels from a local file/URL, stream-info overlay, hand-off to an external
  player, companion app for backup/sync.
- **iMPlayer**: cloud dashboard (add playlists, hide content, manage several devices from a browser), device sync,
  local timeshift, downloads, reminders, Trakt sync, multi-view, deep interface customisation. Live, VOD, catch-up and
  guide in one cable-like layout.
- **GiuTV**: "cleans up" a list rather than showing it raw: duplicates joined into one channel with backups; one
  poster per movie with its versions listed (recommended first); guide checked against real game calendars; a frozen
  picture reconnects by itself without changing channel; Sports tab with live/later/tomorrow in local time and every
  channel carrying each game, teams you watch move to the front; main + second language for app, live and VOD
  (matching channels and versions first, subtitles in the second language); "are you still watching" stop after
  1/2/4 h; in-app update notes; clear message when an ISP blocks streams.
- **Forge IPTV**: deliberately simple: M3U/M3U8, XMLTV, favourites, categories, now-and-next, fast remote navigation.

## Where MagStrem already is (verified in code 2026-12-15, not on a TV)

Multi-view, recording (incl. series rules), catch-up, local timeshift, reminders, Trakt-style scrobbling, subtitle
search, trailers, parental PIN, hidden channels/groups and group editing, stream variants grouped with backups and
automatic failover, Sports hub with channels per game, phone setup by QR, backup/restore, in-app update check,
"still watching" / sleep timer, Xtream + M3U, catch-up guide, stream info, auto frame rate, picture-in-picture,
open in another installed player, guide up to 14 days (default 3).

## Backlog for the daily improvement run

Each item must be checked against the code first (it may already exist), then built in the app's own design, with
tests, and released only when the gate passes. Highest value first; tick and date an item when it ships.

1. [ ] **Frozen picture recovery in place.** A stall watchdog already re-opens streams stuck in BUFFERING
   (LivePlayerController.watchStalls). Gap: a picture frozen while the player still reports READY (frames stop,
   position not advancing). Detect that and reconnect the same stream quietly before trying a backup source.
2. [ ] **Main + second language.** Choose two languages; channels, stream versions and VOD versions in those
   languages sort first; subtitles default to the second language when the audio is the first.
3. [ ] **One poster per movie across playlists.** Same title/year from several sources shown once with a version
   picker (recommended first: playable, best quality, preferred language).
4. [ ] **Teams you watch come first in Sports.** Count watches per team (on device only) and boost their games.
5. [ ] **Recording padding and storage choice.** Before/after padding defaults suited to sports, and storage on USB
   or a network share when available.
6. [ ] **"Your provider may be blocking this" message.** Recognise patterns that point to ISP blocking (TLS resets,
   specific HTTP codes on many channels at once) and say so plainly with what to try.
7. [ ] **What's-new notes in the update prompt.** Show the release notes of the new version before updating.
8. [ ] **Guide density options.** More rows on screen for big lists; check the guide against the reference density.
9. [ ] **Guide sanity check against sports calendars.** Flag guide entries whose sports fixture time disagrees
    with the fixture feed, and prefer the fixture time in the Sports hub.

Not planned: Stalker/MAC portals (needs device-identity imitation), a cloud account required for use (cloud must stay
optional; the TV app stays fully usable without one).
