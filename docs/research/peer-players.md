# Peer players: what established IPTV players do, and what MagStrem could learn

Researched 2026-12-15 from the public pages of four Android TV players the owner named (TiviMate, iMPlayer, GiuTV,
Forge IPTV). Used as **architectural and product references only**: no code, artwork, names or branding are copied,
and no other product's name appears in the app's code or UI (this file is internal research, not shipped).

Open-source players added 2026-12-15 at the owner's request: VesperTV (github.com/NoXqc/VesperTV, Flutter, GPL-3.0)
and IPVIO Stream (github.com/Emrodev/IPVIO-Stream, Kotlin, GPL-3.0). MagStrem is GPL-3.0 too, so their code is
license-compatible, but the rule stays: use them as references and write our own. If any code is ever adapted, keep
its copyright notice, say so in the commit and the third-party notices, and never use their names, logos or
trademarks (VesperTV has a TRADEMARKS.md).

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

- **VesperTV** (open source): Sports with a day strip (yesterday to next week), a spoiler switch that hides every
  score, follow a team by holding OK (its games get a star and come first, "My Teams" page with record, table and
  next two weeks), goal alerts over the stream for your teams, a "This game" tab in the player listing every other
  channel showing the game; see-through guide over full-screen video with adjustable transparency; player options
  as one compact dock of round icon buttons with labels (channels, stream info, recent, reload, audio sync ±5 s,
  buffer, multiview, picture fill cycle, search) that fits the screen; quality badges (HD/FHD/4K, frame rate, HDR,
  Atmos) and a "real 4K" tag only when a channel really decodes at 2160p; Compact UI per profile; Kids profiles limited
  to allowed groups; "open on" tab choice; playlist clean-up rules that survive refreshes (strip a "US| " prefix from
  every name, hide "PPV"), hide lower-quality copies, every change undoable; device sync with one-use 16-digit codes
  that expire after 10 minutes, encrypted on the device; downloads scheduled overnight to the box or a network folder.
- **IPVIO Stream** (open source): Movies home with a rotating full-bleed hero, rows "Because you watched …", "Top 10
  today", "Popular", "Recently added", each with "Show all ›"; categories as a list with counts beside the poster grid;
  genres detected in the background when the provider has none (with a progress chip); live channel list with each
  channel's now/next and a progress bar, big programme details on the right; simple "big tiles" mode for less
  technical viewers (left/right zaps); favourites in your own order, which also sets the up/down zapping order; the
  subtitle you chose for a title is attached again next time; demo mode before adding a playlist; timeshift buffer
  size choice (256 MB to 2 GB); a changelog that marks changes "not device tested yet".

## Where MagStrem already is (verified in code 2026-12-15, not on a TV)

Multi-view, recording (incl. series rules), catch-up, local timeshift, reminders, Trakt-style scrobbling, subtitle
search, trailers, parental PIN, hidden channels/groups and group editing, stream variants grouped with backups and
automatic failover, Sports hub with channels per game, phone setup by QR, backup/restore, in-app update check,
"still watching" / sleep timer, Xtream + M3U, catch-up guide, stream info, auto frame rate, picture-in-picture,
open in another installed player, guide up to 14 days (default 3).

## Features backlog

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
10. [ ] **Name clean-up rules that survive refreshes.** Strip a country/provider prefix ("US| ", "UK: ") from
    channel names, hide names matching a word ("PPV"), per playlist; listed and undoable in Settings.
11. [ ] **Spoiler switch for Sports.** Hide every score (hub, ticker, cards, guide pills) until turned off.
12. [ ] **Score alerts for your teams.** A small pop-up over the stream when a followed team scores (data the
    Sports hub already loads); off by default, per team.
13. [ ] **"This game" in the player.** A side tab listing every other channel carrying the game now playing.
14. [ ] **Remember the subtitle per title.** The subtitle picked for a film or series comes back next time.
15. [ ] **Favourites in your own order** that also set the up/down zapping order in favourites (check what exists).
16. [ ] **Real-resolution badge.** Show 4K/FHD/HD from what the decoder actually reports, not the channel name.
17. [ ] **Simple mode.** Big channel tiles, no menus, left/right to change channel; leave it with the PIN.
18. [ ] **Genres detected on device** for VOD lists that come without categories (from titles and TMDB data the
    user's own key already fetches).

## How they look (screens from their public pages, 2026-12-15)

- **Guide**: a full-width grid with the channel number, logo and name in a narrow column; flat programme cells, the
  focused one filled; a small preview window and the programme's title, time, progress and description above. Five to
  six rows of channels visible under the preview; the sidebar of playlists/groups folds away.
- **Home / Movies**: full-bleed key art behind the focused title ("#1 in trending" kicker, title, year, genre, length,
  rating, one Details button); poster rows with a count in the header ("All movies (110)") and a "See all" tile;
  continue-watching posters carry a thin progress bar; a Top 10 row with large outlined numerals behind the posters.
- **Title page**: a version picker listing language, quality badges and source, the recommended one first.
- **Search**: one field, suggestion chips under it, results grouped as Movies / Channels rows.
- **Settings**: one column of large rows with an icon and a chevron, grouped under small headings.
- **Personalisation**: accent colour picker (one tap changes every highlight).

Our own look compared (ScreenshotTest screens, 2026-12-15): guide, home and Sports hub are on par or denser; the
weak spots are in the backlog below. Changes are made in the app's own design (MagColors tokens, every theme preset),
never copying another app's layout pixel for pixel or its branding.

## Looks backlog

1. [x] **Movie/TV wall: no leftover sliver of the row above.** A short wall could not scroll its last row to the
   top, leaving the previous row cut to a strip of poster over whole captions. Fixed 2026-12-15 in 0.77.1.
2. [x] **Player controls: nothing overlaps or runs off the edge.** A Dec 12 screenshot showed the "Live stats…"
   hint covering the score chip and the action pills running past the right edge ("Picture-" cut). Re-checked
   2026-12-16 on 0.84.0: both still there. Fixed 2026-12-16 in 0.84.1: notices sit in the free strip beside the
   score bug and the live stats card (or under the score bug when narrow); the pills row fades out at its right
   edge while more follow (it already scrolled with the focused pill whole at its left end). Checked in all six
   theme presets by a UI test. A compact dock of icon buttons stays an option if the row grows further.
3. [ ] **Row headers with counts and a "See all" end tile** on Home and Movies/TV rows.
4. [ ] **Version picker on the title page** (pairs with backlog item 3): language, quality badges, source,
   recommended first.
5. [ ] **Top 10 row** only from an honest source: what this profile watches most, or a trending list from the
   user's own TMDB key, labelled as such. Never invented rankings.
6. [ ] **Full-bleed backdrop on Home and Movies** when real art exists (fall back to the current composed art).
7. [ ] **Search suggestions** as chips under the field, and results grouped Live / Movies / TV shows.
8. [ ] **Settings rows**: icon, title, one-line value and chevron, grouped, for faster scanning.
9. [ ] **See-through guide over full-screen video**, transparency adjustable in Settings.
10. [ ] **Live channel list with now/next and a progress bar per channel**, big programme details beside it.
11. [ ] **Sports day strip** (yesterday … next week) and a matchup hero with team badges and "starts in 3 h 10 min".
12. [ ] **Compact layout option** (smaller tabs, groups and rows) per profile.

## TiviMate 6.0 beta (changelog and a screenshot shared by the owner, 2026-12-15)

Checked against our code the same day. **Already have:** timeshift without catch-up, series recording, statistics,
switching between versions of a channel, audio/subtitle language settings, stop when inactive, OpenSubtitles,
next-episode button, Recent group, counts in groups, channel numbers from the playlist (tvg-chno), QR playlist
setup from a phone, playlist update status, remote button actions, private viewing, volume boost, multiview.
Their new look: dark blue background, a slim icon rail, a playlists/groups column with counts, a large preview top
left with title/time/progress/description beside it, and dense guide rows with number, logo and name.

New items for the features backlog (they continue its numbering):

19. [ ] **Hold Left/Right in the guide to change day.** Held, it jumps a day back or forward (the day chips already
    exist in the header; this adds the remote shortcut).
20. [ ] **Guide time span setting.** How many hours the grid shows across (1.5 / 2 / 3).
21. [ ] **Playback speed for films and episodes** (0.5–2x), in the player's options; live stays at 1x.
22. [ ] **Screen margins (overscan) setting** for TVs that crop the edges: shrink the whole interface by 0–5%.
23. [x] **Start-up screen setting** (0.85.0: Home, the last channel, or where you left off, which covers any side
    menu section; also after five minutes or more away).
24. [ ] **Hide group prefixes** ("US| ", "UK: ") in group and channel names, and a one-switch "hide adult groups"
    (check what exists: group hiding and an adult filter are in the code).
25. [ ] **Assign a logo to a channel** (pick from the guide's logos or a link entered from the phone).
26. [ ] **Playlist expiry date** shown where the provider gives it (Xtream `exp_date`), with a warning a week before.
27. [ ] **Recordings:** watch a recording while it is still recording (0.85.0: watching the channel live while it
    records shares the recording's connection; playing the file itself from its start is still to do); keep a programme from catch-up as a recording;
    sort, delete several at once, and delete automatically (oldest first when space runs low, or after N days).
28. [ ] **Multiview:** a corner (picture-in-picture) layout, sound kept on one window of your choice, and "Add to
    multiview" in the channel's hold-OK options.
29. [ ] **Watched marks and season tabs** on series pages (check what exists).
30. [ ] **Automatic backup** of settings and lists to the TV's storage on a schedule (no cloud needed; a cloud copy
    only if the owner adds one later, never required).
31. [ ] **PIN on app start** (separate from profile PINs) and the PIN pad's input method reviewed.
32. [ ] **Teletext subtitles** where the stream carries them (DVB teletext through the player's text renderer).

Looks: their new guide is close to ours (rail, groups column with counts, preview and details on top). Keep ours,
and check row density against it (features item 8, guide density).

### TiviMate 6.0.0 Beta 2 (changelog shared by the owner, 2026-12-16)

Done in 0.85.0: timeshift on/off as a remote button job and a player control (hidden by default); start-up choice
that also applies after five minutes or more away, with unfinished films and paused channels carrying on and a
"where you left off" choice; programme search split into On now, Catch-up and Upcoming; plain reasons for failed
recordings; one provider connection when watching a channel that is being recorded. Already had: timeshift on
channels with catch-up. Not applicable: rooted devices (no root check here), Stalker guides (portals not supported).

33. [ ] **A recording that starts while its channel is watched** should take the player's stream (as Record in the
    player does) instead of opening its own connection, so it works with providers that allow only one.

## IMD TV (github.com/majorleeevil/imd-tv, Kotlin, GPL-3.0; shared by the owner 2026-12-15)

Ideas only, our own code (same rule as the other open-source players; never its name, logo or themes).
How it looks: no permanent side bar. A slim row of sections across the top (Search, Live, Movies, Series, Recordings,
Sports, Settings, clock), and the screen uses the full width. The guide puts the playing channel full-bleed behind
the top half with the programme's title, time, length, quality badge and description over it, and a dense grid
below (logo, name, a catch-up clock icon). Categories slide in from the left on a held Left. A channel's hold-OK menu
holds everything about it (favourite, add to category, recording, guide options, merge, change logo, change number,
move, rename, hide). Theme presets change the whole mood (glass, retro, console-like).

Done from it: **the side rail hides once a section is chosen** and slides back over the screen when Left reaches the
screen's edge; screens use the full width (0.77.3).

New backlog items:

33. [ ] **Hold Left in the guide opens the groups; hold Right jumps to the top of the list.** Hints in the guide's
    footer, as now.
34. [ ] **Everything about a channel in its hold-OK menu**: favourite, add to a group, record, guide options,
    merge versions, change logo, change number, move, rename, hide (several exist in separate places; gather them).
35. [ ] **Change a channel's number** by hand, kept across refreshes.
36. [ ] **Channel name as guide** for event channels with no listings ("PPV 3: Fight Night 20:00" shown as the
    programme).
37. [ ] **Record past programmes from catch-up** (same as features item 27, second part).
38. [ ] **Show the network delay** (a small "25 ms" by the clock) only in a diagnostics option, not by default.

Looks backlog additions:

13. [ ] **Guide with the playing channel full-bleed behind the top half** (title, time, length, quality badge and
    description over it), as an alternative to the window layout in Settings > Guide look.
14. [ ] **Optional top bar of sections** instead of the side rail (Settings > Appearance), for viewers who prefer it.

Not planned: Stalker/MAC portals (needs device-identity imitation), a cloud account required for use (cloud must stay
optional; the TV app stays fully usable without one).

### IMD TV 1.1.0 and 1.2.0 release notes (read 2026-12-15)

Same rule: ideas only, our own code, none of its themes. Checked against MagStrem 0.78.0.

Already in MagStrem: player stats panel, zap banner after a channel change, clear watch history, remove one channel
from Recent, Settings locked to the main profile, another channel for a game ("Fix channel"), Start over on catch-up
channels, match frame rate, spoiler-free sports, online subtitles from OpenSubtitles with your own key, a clear
message when a playlist address returns a web page, per-playlist guide time offsets.

New backlog items:

39. [x] **Sound but no picture: reconnect once.** A live stream that starts with audio and a video track but renders
    no frame within a few seconds is reopened once, then left alone.
40. [x] **Versions of a channel ranked by the resolution actually played.** Remember the height each version really
    played at; use the name's quality tag ("FHD", "4K") only for versions never played.
41. [x] **Hold Back in full screen stops the stream** (a single Back keeps today's behaviour).
42. [x] **Arrow keys never spill over:** a held arrow in the guide's groups and in Settings cannot open the next page
    or land on the screen after it (check against the remote contract in docs/REMOTE.md).
43. [x] **Android TV home screen: Play Next row** with the last channel and part-watched films and episodes
    (platform TV provider API, minSdk 26 already allows it; no new library).
44. [ ] **Catch-up time offset per playlist**, if catch-up requests do not already follow the playlist's guide
    offset (check first).
45. [ ] **Sports matching when the guide names one team in full** and the other only in the description, within
    the game's time window; never on one nickname alone.
46. [ ] **Rating limits for films and series per profile**, with "lock titles that have no rating".
47. [ ] **Guide options:** open groups as the cursor moves over them; hold Up/Down to jump a page (off, up-down,
    left-right); hide the LIVE tag on the preview; elapsed time while the guide updates.
48. [ ] **Pause & rewind live TV on a USB drive** (choose where the buffer lives).
49. [ ] **OK on a channel goes straight to full screen** (option; today OK previews first).
50. [ ] **Long programme descriptions scroll** in the guide header after a short delay instead of being cut off.

Not taken: its new looks (one imitates a satellite TV box's interface, one a teletext screen), MAC/Stalker portal
fixes (portals are not supported), recordings from other boxes on a network share (MagStrem does not record to
network shares).

### IMD TV 1.3 release notes (read 2026-12-21)

Same rule: ideas only, our own code. Checked against MagStrem 0.99.0. The owner approved three groups, all in 0.100.0:
series recording fixes, live TV recovery, and small options (record by word and at a set time, reminders that switch
the channel, skip lengths, channel names in normal case, Brazilian football).

Left for later: films listed in plain M3U playlists shown under Movies. Not taken: MAC portals, its themes,
controls for a self-hosted playlist server.

## Nuvio + IPTV 1.2.0 (github.com/homelessbrian/NuvioPlusIPTV; release notes shared by the owner 2026-12-21)

A fork of a Stremio-style player with live TV added. Ideas only, our own code, never its name or looks. Read from the
release notes; its source was not read. Checked against MagStrem 0.100.0.

Already in MagStrem: backup addresses per playlist, highlights and replays, a channel fixed by hand for a team or
league, win chance, form and tables, the score ticker, the calendar, the old guide kept when a download fails, one
ESPN league failing without stopping the others, seek previews, subtitle sync, programme search with what is on now,
catch-up day by day, a live picture on Home.

New backlog items (51 to 54 approved on 2026-12-22, the others not yet):

51. [x] **HLS links that do not end in .m3u8.** Confirmed missing on 2026-12-22: the same playlist plays at
    "/live/1.m3u8" and fails at "/live/1", "/play?type=m3u8" and "/live/1.php?extension=m3u8" with "Unsupported stream
    container". The other way round (a plain stream behind .m3u8) already works.
    Done in 0.101.0: the first bytes of the answer decide.
52. [x] **The same title from two sources once in Continue watching.** Progress is kept per source and item, so a film
    started from the playlist and then from an add-on shows twice.
    Done in 0.101.0.
53. [x] **A game remembers the channel that worked last time** (today only a channel fixed by hand is remembered).
    Done in 0.101.0, for that one game.
54. [x] **Team names with dots** (N.E.C., A.C. Milan): the matcher splits them into single letters, so a channel
    or programme that writes "NEC" is not matched by that name.
    Done in 0.101.0.
55. [ ] **Fix match**: choose the right film or series by hand when the poster or details are wrong.
56. [ ] **Sports from hidden channels, and a playlist only for sports**: hidden groups stay out of the guide but
    the sports hub may use them.
57. [ ] **Stable and beta updates**: a choice in Settings, About; needs a second kind of release.
58. [ ] **Channel list from an M3U while playing through Xtream.**
59. [ ] **Playback webhooks** for home automation (play, pause, credits), to an address the viewer enters.
60. [ ] **Trakt** (watched history and statuses such as Watching and Dropped).

Not planned: a YouTube section and a music section (each an app of its own; the YouTube one would lean on unofficial
access), a VPN client.

