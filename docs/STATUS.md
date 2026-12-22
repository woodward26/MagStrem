# MagStrem AI — Feature Status

Labels: **[IMPLEMENTED]** code exists · **[TESTED]** automated tests pass · **[DEVICE VERIFIED]** run
on a named physical device · **[PARTIAL]** · **[BLOCKED]** · **[ESTIMATE]** expected, not measured.

**No feature is [DEVICE VERIFIED].** This build environment has no Android TV hardware and no KVM
(so no emulator). Everything about UI, focus, playback and notifications has compiled and passed
lint, but has not been run.

## 0.102.1 (2026-12-22): guide to full screen, and the guide downloaded at every start

From the owner: "when I'm in the live TV guide and I click a channel and it's playing on the small player and I double
click it and now it just freezes with the picture and no sound", and that the guide's last three days are not kept but
downloaded every time the app opens.

**Frozen picture, no sound.** That is what a paused player looks like: since 0.99.0 the picture stays when going full
screen, and nothing on screen said it was paused. The earlier fixes (0.98.2, 0.99.0) dealt with the picture's surface and
skipped paused players. Three ways to get there were found, each shown by a test that failed first:

- **A second player behind full screen.** OK on a channel, and OK again before its address was known, put the previous
  channel's player into full screen's hands and then started another in the guide, which took the sound and one of the
  provider's connections. Full screen now cancels what the guide was about to open, takes the player over only when it
  really is on that channel, and the guide ignores OK once it is being left.
- **The TV's sound output going away for a moment.** Android tells players to pause when headphones are unplugged, and
  sends the same message when the HDMI sound output drops, which a TV can do while it changes refresh rate or picture mode
  (Android 12 source, AudioDeviceInventory). The player obeyed and stayed paused. It now pauses for that message only while
  headphones, wired or Bluetooth, are connected. A sound output that fails during such a change is opened again at once
  instead of showing an error.
- **Anything else that stops it on the way.** For the first five seconds in full screen, a pause or stop the viewer did not
  ask for is undone.

A live picture that something else stopped later on now says so ("Paused. Another app took over the sound. Press OK to go
on."), and OK resumes it. What stopped it is written to the breadcrumbs in the diagnostics.

**The guide at every start.**

- A guide source that could not be downloaded made every start download all sources again. Each source now has its own
  turn: about once a day when its server sends the whole file, every six hours when the server can answer "not changed",
  sooner (at most every two hours) when it runs out, and three hours after a failure. "Update guide now" still updates all.
- At app start the scheduled update, overdue after a night in standby, and the start's own ran at the same time and deleted
  each other's half-written programmes (in the test 1,001 of 3,000 were left). Updates now wait for each other, and the
  second finds nothing left to do.
- The past days a provider's panel lists for catch-up, and its now and next for channels without a guide, were kept in
  memory only. They are kept in the database now (version 18, one new table, one new column): a day that is over is asked
  once, and is still shown when the panel does not answer. Kept for eight days, 400 channels at most, and removed with the
  playlist.

Limits: not tested on a TV, and which of the three ways the owner's TV took is not known. If it still happens, the note on
screen or the breadcrumbs name the cause.

Gate (local): every module's tests, 973 in all, 0 failed, 4 skipped (they need a live server or address); full app suite 136
tests, 0 failed, 1 skipped (the promo pictures); lint on every module clean. The tests for the quick double OK, the HDMI
sound drop, the overlapping updates and the failing source were seen failing without their fixes. The paused note was
looked at in all six themes. Migrations from every older database version pass.

Gate (CI): run 149 passed and published v0.102.1. APK checked: SHA256SUMS match, versionCode 126 / 0.102.1, signed CN=Mag
Stream with v2 and v3.

## 0.102.0 (2026-12-22): a new look for the film player

From the owner, with a picture of another player: "Can you make the player look like this". The arrangement follows the
picture; type, colours, icons and focus are ours, so it follows the theme.

- **What the file is, in badges under the title**: picture size and source bright (4K, WEB-DL with a globe), then quieter
  SDR or HDR, bit depth, codec, sound (Dolby Digital+, TrueHD Atmos and so on) and channels (5.1). Each badge comes from
  the file being played, not from its name; only the source (WEB-DL, BluRay...) is read from the add-on's or the file's
  name, because the file does not say. What is not known gets no badge.
- **Chapters**: the bar is cut where chapters begin, the present one is named over it, and a Chapters button lists them to
  jump to. A film without chapters has one plain bar and no button. The standard player finds them in MKV files, mpv in
  whatever it can read.
- **Round icon buttons**: play, back, ahead, next episode, subtitles, audio, chapters, MultiView, more. The name of the one
  under the cursor is written beside the row. More holds Start over, Speed, Volume boost, Picture, Audio sync and Decoder
  (in mpv: Speed, Timing, Deband, Scaling and the way back to the standard player), each with its present value.
- Closing a panel puts the cursor back on the button that opened it.
- Both film players (standard and mpv) use the same overlay. The live player is unchanged.
- **Sound badge fixed**: it could show the previous film's sound, or none, because it was read before the new track was
  in use. It now comes from the selected track itself.

Limits: "Dolby Digital+" is written out; the double-D symbol is a trademark that needs a licence. The picture's cloud and
people buttons have no counterpart here.

Not tested on a TV. The screen test plays a small real MKV (4K HEVC 10 bit, E-AC-3 5.1, five chapters) through the real
player on the host, checks each badge, walks the row, jumps to a chapter, uses More, and is looked at in all six themes.
The host draws no video, so the pictures show the overlay on black. mpv's side is tested as far as reading its properties.

Gate (local): every module's tests, 957 in all, 0 failed, 4 skipped (they need a live server or address); full app suite
133 tests, 0 failed, 1 skipped (the promo pictures). A first app run had one failure, the new screen test: an earlier test
had left mpv chosen as the player and it carried over. Reproduced with the two tests alone, then every test made to start
on the standard player. The badge, chapter and overlay tests were seen failing without their code. Lint on every module:
no errors.

Gate (CI): run 148 passed and published v0.102.0. APK checked: SHA256SUMS match, versionCode 125 / 0.102.0, signed CN=Mag
Stream with v2 and v3.

## 0.101.0 (2026-12-22): HLS at any address, one entry per title, games that remember their channel

From the owner: "Yes, build all four, starting with the HLS fix" (four picks from another player's release notes; ideas
only, our own code).

- **HLS and DASH channels whose link does not say so now play.** Until now "/live/1" or "/play?type=m3u8" ended in
  "Unsupported stream container". The app looks at the first bytes of the answer and opens it as what it is. The
  channel is opened the right way straight away the next time (until the app restarts), and one that has gone back to
  a plain stream still plays. Films too. A web page in place of a stream is still refused after one request.
- Recording and rewinding such a channel give the usual reason at once (they need a direct MPEG-TS stream) instead of
  saving the playlist text and retrying.
- **Continue watching shows a title once.** The same film or episode started from two sources (the playlist and an
  add-on, say) is one entry, where it was watched last. Films need the same cleaned name plus the same year or length,
  episodes the same series, season and number; when in doubt both stay. Finishing, removing or marking one as watched
  forgets the half-watched copy too, so it does not come back.
- **Team names with dots**: "N.E.C." and "NEC", "A.C. Milan" and "AC Milan" are the same name for the sports hub, in
  channel names and in the guide.
- **A game remembers its channel.** The channel picked for a game (sports hub, match centre, Other channels, or the
  game lists in the player) is where that game starts next time, once its picture has been on. A channel fixed by hand
  still comes first, and if the guide now shows another live game there, that game gets it. Kept per profile for the last
  50 games; not in private viewing. No database change.
- Match centre: no empty Match facts box when two or more channels leave no room for it.
- Release build: CI now stops when the release APK would lack the generated code of a view model (`scripts/verify-hilt.sh`).
  The tests run on the debug variant and would not notice. The 0.100.0 APK was checked by hand: all 49 are in it.
- **Generated code no longer goes missing.** That check stopped the first 0.101.0 build (run 146): the Movies screens had
  lost theirs, and the app would have closed there. Cause: a fault in the code generator, KSP 2.3.13, when it works on
  several modules at once (google/ksp#3286). Generating all feature modules together five times lost code in 5 of 5 runs
  here; with KSP 2.3.15, which has the fix, in 0 of 5. Nothing was published from that build.

Limits: which addresses turned out to be playlists is kept in memory only, so after a restart the first tune makes one
extra request. A film with neither a year nor a length on one side is not merged.

Not tested on a TV. HLS at plain addresses played in the real player against a local server on the host; the DASH
switch is tested only as far as recognising the manifest. In the test for remembered channels the "picture is on"
signal is given by the test, because the host draws no video.

Gate (local): every module's tests, 942 in all, 0 failed: core:data 238 (1 skipped), core:playback 104, core:player 97,
core:model 55, data:sports 46 (1 skipped), feature:livetv 45, core:designsystem 44, core:common 38 (security guards and
design rules), core:matching 38, feature:epg 27, data:mediaservers 11 (2 skipped); full app suite 132 tests, 0 failed, 1
skipped (the promo pictures). A first app run failed throughout because the generated code of feature:home was missing
locally (the fault the new check looks for); regenerated, it passed. The new tests were seen failing without their code.
Lint on every module: no errors. Match centre and its Other channels panel looked at in the default theme; no colours
changed.

Gate (CI): run 147 passed and published v0.101.0. APK checked: SHA256SUMS match, versionCode 124 / 0.101.0, signed CN=Mag
Stream with v2 and v3. The run's own check found the generated code of every view model in the release APK's build.

## 0.100.0 (2026-12-22): recordings by word and by the clock, live TV that recovers from more

From the owner: "Yes, build all three" (three groups picked from another open-source player's 1.3 release notes;
ideas only, our own code).

Recordings:
- A series recording no longer skips another show's episode that carries the same episode tag or start time, records
  an episode once however often it is repeated, and leaves an airing the viewer cancelled alone (Record by hand
  still records it).
- **Record by word** (Recordings): every programme whose title has the word, whole words only, on any channel of the
  playlist. The matches are listed before it is saved. Where programmes overlap, only as many as the account allows
  at once are recorded.
- **Record at a set time** (the guide's hold-OK menu): day, start and length by hand, up to 14 days ahead, 5 minutes
  to 12 hours, exactly those times.
- Database version 17 (a column on the series rules; existing rules are kept).
- Text typed with the remote is readable while its field has the cursor, and Back closes the keys before the panel.

Live TV:
- A picture that freezes while the sound carries on is reopened (at most twice until it has moved for a minute). A
  still picture that never moved is not taken for a frozen one.
- A channel that starts with sound only is reopened once for its picture. Radio is left alone.
- A long outage is retried every 5 seconds for 10 minutes, then every minute, after an hour every 5 minutes, for up
  to 12 hours. The countdown shows minutes when the wait is long.
- Versions of a channel: 50 or 60 fps comes first at the same resolution; a version that failed while another one
  played is passed over for 30 minutes. A version chosen by hand still wins.
- The sports hub never picks a radio station for a game.

Options:
- Settings, EPG & guide: **Reminders switch the channel** (off by default). When the programme is about to start a
  notice counts down 15 seconds; OK goes now, Back stays. Only while the app is on screen.
- Settings, EPG & guide: **Channel names in normal case** (off by default). "SKY SPORTS NEWS HD" shows as "Sky Sports
  News HD"; BBC, HD and other initials keep their capitals. The playlist's own names are kept underneath.
- Settings, UI & on-screen display: **Left / Right skip** (5 s to 1 min) and **Rewind / Fast forward skip** (10 s to
  5 min), for films, episodes, catch-up and rewound live TV. In MultiView the remote's Rewind and Fast forward now
  use the second length, so 30 seconds instead of 10 until it is changed.
- Sports: Brasileirão, Brasileirão Série B and Copa do Brasil (all three answered with games on 2026-12-22).

Also fixed, found by this release's own tests: coming back to a title page while its details were still loading could
turn Resume back into Play, because the older answer arrived last. An older answer no longer replaces a newer one.

Known, not fixed here: an HLS channel whose link does not end in .m3u8 does not open ("Unsupported stream
container"). Reproduced on the host while comparing with another player's notes; first in line for the next release.

Not tested on a TV. The frozen-picture and sound-only checks ran against the real player with made-up streams on the
host, which has no hardware video decoder.

Gate (local): every module's tests, 0 failed: core:player 92, core:playback 101, core:data 232 (1 skipped), core:model
55, core:designsystem 44, core:common 38 (security guards and design rules), core:matching 36, data:sports 46 (1
skipped), data:recording 26, core:database 24, feature:livetv 45, feature:epg 27, feature:library 15, feature:details
14, feature:settings 9; full app suite 132 tests, 0 failed, 1 skipped (the promo pictures). The first full run had two
app failures: the Resume bug above, which now has its own test (it failed before the fix), and a test that waited for
a stream request without letting the main thread run. Lint on every module: no errors. Record by word and Record at a
set time looked at in all six themes; the reminder notice and the new Settings rows in the default theme only.

Gate (CI): run 145 passed and published v0.100.0. APK checked: SHA256SUMS match, versionCode 123 / 0.100.0, signed CN=Mag
Stream with v2 and v3.

## 0.99.0 (2026-12-21): one picture from the guide's window to full screen

Follow-up to 0.98.2, agreed with the owner: instead of making the hand-over from the guide's window to full screen
recover when it goes wrong, take the hand-over out. Until now each screen had its own video view, so going full
screen moved the decoder from the window's surface to a new one at the moment the screens swapped, the riskiest
part of the take-over. Now the app has one video view, beneath every screen, and the window and full screen are two
sizes of it.

- OK on the channel in the guide's window grows the picture to full screen while the guide fades away; Back shrinks
  it into the window again. Same player, same connection, same surface: nothing is re-opened and the decoder never
  moves. The same applies to Home's preview, the Live TV channel list and the sports hub's game window.
- Screens say where the picture goes (`StageVideo`, a drop-in for the old view) and leave a see-through hole there;
  the shared layer (`SharedVideoLayer`) moves under it. The picture glides from one screen's place to the next
  (a spring without overshoot) and follows at once when its own screen moves (Home's page scrolling, Fan View).
- The 0.98.2 first-picture check after a move is kept for views outside the shared layer but no longer armed for
  these hand-overs: on the same surface no new first frame comes, so it would have re-opened a healthy channel after
  4 seconds.
- Unchanged: MultiView, films and series, catch-up and the mpv player keep their own views.
- Not tested on a TV (the host has no video decoders or hardware overlay). The tests check the views and surfaces,
  not the picture itself.

Gate (local): new core:player VideoStageTest 5/5 (the newest screen gets the picture, a screen leaving underneath
never takes it back, one not laid out yet leaves it where it is, leaving hands it back) and a HandoffRecoveryTest
case (no first-picture wait on the shared surface; still armed with separate views). New app test: OK on a guide
window still opening, full screen keeps the window's player, makes no new request, and shows it in the very same
PlayerView and SurfaceHolder, now the size of the screen; it fails without the stage (a second view). The Back test
now checks the same view comes back at the window's size. core:player 87/87, core:designsystem 44/44, security
guards 38/38, feature:livetv 44/44, feature:epg 22/22, full app suite 129 tests, 0 failed, 1 skipped. Host
screenshots show the picture's place as see-through (no real surface behind it on the host); nothing else changed.
Lint on core:player, core:designsystem and the four feature modules: no new warnings.

Gate (CI): run 144 passed and published v0.99.0. APK checked: SHA256SUMS match, versionCode 122 / 0.99.0, signed
CN=Mag Stream with v2 and v3.

## 0.98.2 (2026-12-21): full screen from the guide's window always plays

From the owner: picking a channel in the guide plays it in the small window, and going full screen from there now
plays nothing. Going full screen takes the window's player over so the picture carries on without a new
connection. That take-over accepted any window that had not failed outright, including one whose stream had
ended (the provider closed the connection, while its last picture was still showing) or was paused (sound focus
lost). Full screen then kept that dead player and, seeing the same channel and address, never opened the stream
again: a black screen with nothing happening. Reproduced in the app test on the host, where the window's stream
always stops at once: full screen kept the stopped player and made no request.

- Full screen takes the window's player over only while it is playing or on its way to (opening, buffering,
  reconnecting). Anything else (ended, paused, stopped, failed) is let go and full screen opens the channel itself.
  It checks again when it tunes, in case the stream stopped in between.
- A live channel whose stream ends is opened again at once; if it keeps ending within 30 seconds, the usual
  countdown between tries applies. Before, a provider closing the connection left any live player (full screen,
  guide window, MultiView) on a dead picture for good. Films, episodes and catch-up still end normally.
- After the picture moves between screens (window to full screen, or back), the player waits for its first frame
  on the new screen. If none arrives within 4 seconds of that screen being ready, the channel is opened again
  instead of staying black. This covers TVs whose decoders do not move to a new screen cleanly.
- Each take-over, refusal, ended stream and re-open is noted in the diagnostics log (channel number only, no
  addresses), so a report from the TV can say which case it was.
- Not tested on a TV. The exact cause on the owner's TV is not confirmed: these are the three ways found in the
  code for full screen to end up with nothing playing, and each now recovers by itself.

Gate (local): new core:player HandoffRecoveryTest 4/4 (which states are taken over; the picture check; a live
stream that played and ended is opened again, which failed before the change with the stream left ended; a film
that ends stays ended). The app's guide hand-off test now checks that a stopped window is let go, full screen opens
the channel itself and draws into its own view; it fails on the old code (full screen kept the stopped player) and
passes now. core:player 81/81, feature:livetv 44/44, feature:epg 22/22, security guards 38/38, full app suite 128
tests, 0 failed, 1 skipped. Lint on core:player and feature:livetv: no new warnings.

Gate (CI): run 143 passed and published v0.98.2. APK checked: SHA256SUMS match, versionCode 121 / 0.98.2, signed
CN=Mag Stream with v2 and v3.

## 0.98.1 (2026-12-20): pasting a key from the phone

From the owner: people type API keys from their phones with apps that paste from the phone to the TV, and pasting a
key did not work. Cause: the key field the remote uses ("Type it") is the app's own box with its own keyboard, not a
system text box, and it only listened to OK. Phone apps that control the TV over network debugging send text as one
key press per character (and paste as the Paste key), so every character was dropped. The Paste tab also read the
TV's clipboard only once, when the tab opened, so text sent to the clipboard afterwards was never seen.

- On the key entry screens (API keys, add-on addresses), text typed from a phone app or a keyboard now goes straight
  into Type it wherever the cursor is (the screen switches to it), every character of a burst included. Delete
  removes one; the Paste key, Ctrl+V and Shift+Insert add the TV's clipboard (one line, spaces trimmed). Remote keys
  (arrows, OK, Back, media keys) never type. A character count is shown, so a pasted key can be checked without
  revealing it.
- Every other field that uses the remote keyboard (playlist addresses and logins in setup, Sources, custom channels)
  takes typed text and Paste too, while the cursor is on the field or its keyboard.
- The remote keyboard has a Paste key while the clipboard holds text. Opening the keyboard only checks whether there
  is text; the clipboard is read only when Paste is pressed, so Android's "pasted from your clipboard" notice does not
  appear every time.
- The Paste tab reads the clipboard again whenever something new is copied to it while the tab is open, on coming
  back to the app, and on a new Check again button; its empty message says what to do.
- Not tested on a TV, and not tried with a phone app: the test injects the same key presses network debugging
  sends (the system's key map for each character, all in one burst).

Gate (local): core:designsystem unit tests 44/44 (new TypedInputTest 4, keyboard model 5); feature:settings 9/9;
security guards 38/38; lint on both modules, no new warnings. New end-to-end test (TMDB key: a 32-character burst
typed from outside the field, Delete, the Paste key with a padded multi-line clip, the keyboard's Paste key, the
Paste tab empty then ready) passes, and fails at the first typed burst with the fix taken out. Full app suite: 128
tests, 1 failed, 1 skipped; the failure was the older add-on key test waiting for the Paste tab's old empty message,
updated to the new one and passing on re-run. The first CI run for this release failed in an untouched test (the
player's user agent check): a late retry from the player it had just released reached the test server after the
next opening started and was counted for it. Each opening now asks for its own address and only its own requests
are counted; core:player 77/77.

Gate (CI): run 142 passed and published v0.98.1. APK checked: SHA256SUMS match, versionCode 120 / 0.98.1,
signed CN=Mag Stream with v2 and v3.

## 0.98.0 (2026-12-20): choose on the phone, and Discover by mood

From the owner, after 0.97.0: yes to both offered ideas, plus "install any of these tools that will make the app
better" with a link to a public toolkit repository (monokernn/astra-6.3-toolkit). The toolkit was read, not
installed: it is a set of short prompt files and example projects for a coding assistant (mostly games, 3D and
video), with no library the app could use and a router file that asks the assistant to advertise the repository.
Nothing from it ships in the app. One idea from its list was used as a test habit: a focus audit of each overlay
(open it, move every way, close it, check where the cursor lands), done here for the quick menu opened from the new
mood row.

- **Choose on the phone:** the phone page (Settings, Phone & web setup) opens on a new Watch tab after pairing:
  Continue watching, My list, favourite channels, recent channels, and a search over channels, programmes on now and
  films and series. Play starts it on the TV; Open shows the title page there, with a short note "From your phone:
  <title>". A player on screen gives way first.
  - Security model: a phone can pair only while Phone & web setup (or the API keys screen) is open on the TV, as
    before. A new switch on that screen, "Keep my phone connected" (off by default, kept on this TV only, never in
    backups), lets a paired phone stay connected after the screen closes, only while MagStrem is in front: the
    server stops when the app goes to the background and starts again when it comes back, keeping the sessions,
    which still expire after 30 minutes idle and 8 hours at most. With the switch off, leaving the screen disconnects
    every phone. The server now listens on the TV's own network address only, not every interface. The page sends a
    keep-alive every 4 minutes only while it is visible.
  - The phone never sees media keys, file paths, stream addresses or artwork addresses: each row it is sent carries
    a random handle (the TV keeps the last 600), so the page cannot ask for anything the TV did not list. A handle
    from an old list is refused with "That list is out of date; refresh it". A series asked to play is refused (it
    opens instead).
- **Discover by mood:** a new row on Movies and TV Shows, after Picks for you: Funny, Edge of your seat, Mind-bending,
  Scary, Romantic, Family time, Thoughtful, Adventure, and (films only) Short on time. Moving along the moods shows
  each one's titles below without pressing OK; Down goes into them. A mood is only the sources' own genres (folded
  together: "Sci-Fi & Fantasy" counts as science fiction and fantasy), or for Short on time the runtime the source
  gives (95 minutes or less). Nothing is rated or guessed from a title; titles keep the newest-first order and
  finished ones are left out. A mood appears only with three titles or more; the row is hidden when none has. It is a
  built-in row, so it can be moved or hidden in Settings, Rows. Coming back from a title or closing the quick menu
  keeps the mood that was picked.
- Not checked on a TV, and the phone page was not tried on a real phone (the server and the page's calls are covered
  by tests on this machine, which has no local network: the screen says so there).
- Gate (local): companion server 7/7 (new: with pairing closed nobody new can pair, a paired phone carries on, a
  restart keeps its session, a plain stop ends it); phone watch 3/3 (lists carry no address, path, key or token;
  search; picks, including a series refused for play and an old handle refused), companion backend 3/3; moods 4/4
  (genre folding, avoided genres, Short on time needs a runtime and is films only, order and finished titles left
  out); library 15/15 (row order with the new row); core data 224 (1 skipped), settings 9/9, datastore 6/6; core
  common with the design and security guards 38/38 (fresh); lint library, settings, core data, datastore, app: no
  new warnings. New screenshot tests, all pass: Discover by mood (Down lands on the moods, Right changes the titles,
  the quick menu keeps the cursor in all four directions and gives it back to the card, Up returns to the mood
  picked, a title and back keeps it), Phone & web setup's switch (off at first, saved when turned on), and a channel
  then a title chosen on the phone (the player gives way, Back lands on Home). Full app suite 127: 126 passed, 1
  skipped (8 sports tests failed on the first run because an interrupted local build had left the sports module
  without its generated Hilt code; after regenerating it they pass). Screenshots looked at: the mood row in all six
  themes, the setup screen with the switch off and on, the title page opened from the phone.
- Gate (GitHub workflow, run 140): success on the first try. Release APK versionCode 119 / 0.98.0, checksum OK, signed
  v2 + v3 (CN=Mag Stream). Not tested on a TV.

## 0.97.0 (2026-12-20): the quick menu on Home, My list on Home, and My list in backups

From the owner, after 0.96.0: yes to the next ideas from that list. Two were built:

- **Quick menu on Home:** hold OK, or press the Menu key, on a title in Home's Continue watching, My list, Recently
  added movies and series, and Recommended for you rows (the same menu as in Movies and TV Shows: My list, Mark
  watched / unwatched, Remove from Continue watching in that row, Details). Afterwards the cursor goes back to the
  card; when the action took the card off its row (Remove from My list in the My list row, Remove from Continue
  watching), it goes to the title that took its place in that row instead of jumping to another row. The Movies and
  TV Shows pages now do the same, and Details from their Continue watching row now opens the title page (it used to
  start playing).
- **My list on Home:** a "My list" row after Continue watching, on by default; it can be hidden or moved in Home's
  row settings. Saved home layouts get it in that place too.
- **My list in backups and transfers:** a backup, and a transfer to another TV, now carry each profile's list, matched
  on restore to this TV's sources by type and name. A playlist's films and series come back at once (its on-demand
  source is made during the restore); titles from a media server, share or add-on not on this TV yet are counted and
  come back once that source is added and the backup is restored (or received) again, which adds nothing twice. No
  artwork addresses are stored: a media server's image address can carry its access token. The artwork returns
  from the source once the title is on the new TV's shelves.
- The menu itself is now one shared component, so Home and the Movies and TV Shows pages cannot drift apart.
- Not checked on a TV.
- Gate (local): backup tests 5/5 (new: list travels by source name, a server's title waits for its server, restoring
  again adds the rest and nothing twice, no token in the payload), core data 217 (1 skipped); restore message tests
  2/2, settings 9/9; Home layout test (My list placed after Continue watching in an older saved layout), core model
  51; library 15/15, database 23/23, details 14/14; core common with the design and security guards 38/38 (fresh);
  lint home, library, settings, design system, core data: no new warnings (one from 0.96.0 fixed: Android version
  check annotated). New screenshot tests: Home's My list row and quick menu (Menu key, Mark watched recorded, the
  cursor back on the card, hold OK, Back, Remove from My list leaves the cursor on the title left in the row), and the
  Movies page keeping the cursor in My list after a removal, both pass. Full app suite 124: 123 passed, 1 skipped.
  Screenshots looked at: Home's menu in all six themes, Home's row after a removal.
- Seen on CI, not fixed: the first CI run of this version (run 50632522345) failed one older screenshot test twice,
  in the suite and in its retry, around 14:02 UTC: OK on search's on-now card opened the player, but no stream request
  came within 20 s (the test takes 9 s in green runs). It passes here, alone and in the full suite, at the same guide
  state, and a CI run of the same code at 14:35 UTC passed it first time (run 50636524739). The cause is not known;
  the test now records the main thread every 2.5 s, the busy app threads, the screen's text and the breadcrumbs when
  it fails, so the next failure says where it waits.
- Gate (GitHub workflow, run 139): success (tests passed first time, search test included; the build step was re-run
  once after Maven Central answered 429). Release APK versionCode 118 / 0.97.0, checksum OK, signed v2 + v3
  (CN=Mag Stream). Not tested on a TV.

## 0.96.0 (2026-12-19): My list, a quick menu on title cards, and how the app last closed

From the owner: see whether anything in another open-source IPTV player's latest release (v1.5.8, GPL-3.0) could
improve MagStrem. Its notes were read as a list of ideas only; no code, text or layout was taken from it. Most of
what it lists MagStrem already has (live channels retried after a login refusal, held arrows that never spill,
frame rate measured on live channels, background loading, catch-up, sports reminders). Three gaps were worth
closing now:

- **My list:** films and shows can be saved for later, per profile, kept on this TV only. A "My list" row sits after
  Continue watching in Movies and in TV Shows (last added first, one title is enough for the row); it can be hidden
  or moved in the row editor like any other row. A saved title still on the sources shows as the sources have it
  now (rating, synopsis, 4K), else as it was saved. Removing a source takes its titles off every list. Episodes,
  recordings and catch-up cannot be saved. The title page has a "My list" button, which reads "On My list" with a
  tick once saved and takes it off on a second press. Not in backups yet: a backup does not carry the sources the
  list points to.
- **Quick menu on title cards:** hold OK, or press the Menu key, on a poster in Movies or TV Shows for: Add to / Remove
  from My list, Mark watched / unwatched (films and episodes), Remove from Continue watching (in that row), and
  Details. It opens on its first entry over a dimmed page, the cursor cannot leave it, Back closes it, and the cursor
  goes back to the poster afterwards. The Home rows do not have it yet.
- **How the app closed the last times:** Settings, Diagnostics lists the last five times the app ended as Android 11
  and later record them: when, why in plain words (closed to free memory, crashed, stopped responding, closed for an
  update...), whether it was on screen, and how much memory it held. Only Android's reason code is read, never its
  free-text description, so nothing from a stream or a provider can reach the screen or the support report, which
  now has the same list. Older Android versions say they do not record it.
- New table for My list (database version 16, added by a migration; nothing existing changes).
- Not checked on a TV.
- Gate (local): new database migration test (v15 to v16, list emptied with its source) and the full chain to v16,
  database 23/23; My list repository tests 3/3 (add, remove, order; what cannot be saved; one list per profile) and
  exit-reason wording tests 2/2, core data 216 (1 skipped); browse row and quick-menu entry tests (library 15/15); new
  screenshot test 1/1 (Menu key opens the menu on its first entry, the cursor stays in it, Add to My list, the cursor
  back on the poster, the My list row, hold OK, Mark watched recorded, Back closes, the title page reads "On My
  list"); details 14/14, settings 7/7, core model 51; design and security guards 15/15; lint library, details,
  settings: no new warnings (one of mine fixed). Full app suite 122: 119 passed, 1 skipped, and two older tests failed
  because the new button and row moved what they counted on (the 24/7 channel button is one step further right; the
  row editor's second row is now My list); their expectations were updated and both then passed. Screenshots looked
  at: the menu in all six themes, the My list row, the title page with "On My list". The Diagnostics list was not
  looked at in a render (no screenshot test reaches that screen); its wording is unit-tested. Full app suite rerun
  after the fixes: 122 run, 1 skipped, 0 failed.
- Gate (GitHub workflow, run 136): success. Release APK versionCode 117 / 0.96.0, checksum OK, signed v2 + v3
  (CN=Mag Stream). Not tested on a TV.

## 0.95.0 (2026-12-19): title page with the title's logo, where it streams, and quality badges

From the owner, with a screenshot of a streaming service's title page: make the film page look more like it, with
real badges for 4K, Dolby Vision and so on, and the logo of the streaming service the title is on when known. The
layout stays our own (the two panes, the sources list on the right); the hero on the left is redone.

- **The title's logo:** TMDB's logo artwork for the title (a PNG in the viewer's language, else English, else one
  without words, the best voted) stands in for the name, up to 104 dp tall. It reads as the title's name to the
  screen reader and the tests. With no logo, or one that does not load, the name in large type as before.
- **Where it is on:** for a series, its network's wordmark (TMDB's networks), drawn in the text colour because many
  of TMDB's wordmarks are black or dark and would vanish on the page. Otherwise, for films too, the first
  subscription service TMDB lists for the viewer's country, with its app icon and name. TMDB's streaming data comes
  from JustWatch, so the page says "Streaming info from JustWatch" whenever it shows that. Nothing is shown when TMDB
  lists no service for the country. A series' network is no longer repeated as "Studio".
- **Meta line and ratings:** service, year, genres, length and the age rating on one line; the published ratings on
  the next as value then source ("8.7/10 IMDb", "83% Tomatometer"), in place of the boxes. The tagline is in the
  secondary text colour (it was in the accent).
- **Resume with progress:** the main button reads "Resume" (with the episode for a series), what is left beside it
  ("5 min left", or "from 12 min" when the length is not known) and a bar of how far in under both. "Start over",
  "Sources", "Mark watched" and the trailer follow, then the synopsis (now up to four lines).
- **Quality badges, our own design:** 4K (solid), else HD; Dolby Vision (the name in two weights), HDR10+, HDR10 or
  HLG; Dolby Atmos; the sound layout (5.1, 7.1, 7.1.4). They describe what Play plays: the add-on link it picks when
  add-on links come first (as the add-on names the file, and a line under the badges says so), else the library's
  analysis of its copy (with the "Ready" line under them, as before). No trademark artwork is used.
- **Backdrop:** sharp instead of blurred, dark under the title on the left and opening up to the right.
- Content advisories (the small icons for violence, language and so on) are not shown: TMDB has no field for them
  that is filled in often enough, and none is made up.
- New TMDB requests: the details call also asks for `images` and `watch/providers` (same request, no extra calls).
  Cached details from earlier versions are fetched again once (the cache key changed).
- Not checked on a TV. The logos depend on what TMDB has for each title.
- Gate (local): new TMDB parsing tests (logo by language and vote, PNG only; network; provider by country and
  priority; none for a country TMDB lists nothing for) and the metadata suite 18/18; title page quality tests 4/4
  (details 14/14); new screenshot test for the hero 1/1 (logo about 104 dp tall and reading as the name, service and
  its JustWatch line, Resume with "5 min left", badges and their line); full app suite 121/121 (1 skipped); design
  and security guards 15/15; core data 211 (1 skipped), core model 51. Lint details: 0 errors (three older warnings).
  Screenshots looked at: the hero in all six themes, and the page without a TMDB key. A first full run locally had
  20+ failures because the settings, profiles and player modules' generated Hilt code had gone missing from the
  local build (not the code); regenerated, then one test of mine left "add-on links first" on for the tests after it
  (settings outlive each test), which is fixed.
- Gate (GitHub workflow, run 135): success. Release APK versionCode 116 / 0.95.0, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.94.0 (2026-12-19): match centre in three columns, the game in the middle

From the owner, with a screenshot of the match centre: recent plays at the top right, as wide as the column below
it; the video in the middle; the other sources right under it.

- **Three columns of one width:** left, the score and buttons over the team statistics; middle, under the same
  header, the game playing in the window (the full column wide, 16:9), "Your broadcasts" and "Other channels" right
  under it, and the match facts (the betting line, form, venue) in the room left below; right, from the top of the
  screen, recent plays (key events for other sports), then win probability, then leaders.
- **Recent plays fill their column:** up to 18 plays, newest first during the game, as many as fit whole (a play
  that would be cut in half is left out). For American football the down and distance now sits above the plays.
- **Spoiler-free:** the note on the left, the window and channels in the middle, past meetings and the venue on the
  right. The note now says the channels are listed beside it (it said "on the right").
- Not checked on a TV. The window was 302 dp wide in the corner; in the screenshot test (1920 wide) it is now about
  600, twice as wide.
- Gate (local): match centre screenshot test 1/1, now checking the three columns (window between team stats and
  recent plays, broadcasts right under the window, recent plays above win probability and aligned with it, columns of
  one width); full app suite 120/120 (1 skipped). Lint sports: 0 errors (one older warning). Screenshots looked at:
  the match centre in lumen and classic teal.
- Gate (GitHub workflow, run 134): success. Release APK versionCode 115 / 0.94.0, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.93.0 (2026-12-19): design pass with the Hallmark rules

From the owner: use github.com/nutlope/hallmark to improve the design. Hallmark (MIT, by Together AI) is a design skill
for web pages: HTML and CSS, with Node scripts that check a page in a browser. None of its tooling runs on a Compose TV
app, and no code was taken from it. Its written rules were used as a reference: the gates that catch the habits of
generated screens (labels in spaced capitals, a line of small type over every heading, one coloured word in a title,
facts strung together with middle dots, em dashes in copy). The Noir Cinema look, its palette and its condensed
display face stay as chosen.

- **Labels as written:** small labels (group names, list headings, team codes, statuses, the badges on posters, the
  ticker's "Latest scores", "Live", "New", "Catch-up", "Ready", "In library") are now in sentence case and not
  letter-spaced. Capitals stay where they are the display voice: the wordmark, film and section titles, buttons and
  the side menu, now spaced 0.03 em (buttons were 0.07 em, the side menu 0.06 em).
- **Nothing over a title:** the screen header no longer has a small line above the title or a second colour in it
  ("Hub" in "Sports Hub" was in the accent colour). The facts that sat above now follow the title as a caption
  ("Today, Dec 19, 2026  36 games  8 live"). On Home, the line over the big title ("NBA · 4:48 - 4TH", "On now · BBC
  One", "Continue watching", "In your library · Movie") moved into the facts under it; only the red live badge stays
  above, as the game's state. The "V" between two teams is no longer in the accent colour. The update notice on Home
  lost its small "Update" line over "MagStrem 0.93.0 is ready to install".
- **Facts set apart by space, not dots:** every "2010 · Animation · 14 min" line in the app (title pages, cards, the
  guide, the player, sports, settings, notifications) now separates its facts with a wide space (MetaLine in
  core/model), and blank parts are dropped: a card no longer ends in a stray dot ("2008 ·" under a film with no genre).
  Hints that are instructions are now sentences ("In the window. OK: full screen", "Press OK to install. Back for
  later"); button labels with a value use a colon ("Audio: 2", "Timeshift: on").
- **No em dashes in copy:** playlist test errors, the add-on address warning, diagnostics and the library's episode
  lines use a colon, comma or full stop instead. Missing player statistics say "Not reported" instead of a dash.
- **Kept on purpose:** the two soft fixed lights in the background (Hallmark allows two for a dark, atmospheric
  product, never animated); en dashes in time ranges and scores ("20:00 – 21:00", "2 – 1"), which are figures, not
  prose; the remote's key names in the guide's key list.
- **Guide fix found on the way:** hiding a group from its hold-OK options closed the panel without putting focus
  back on the groups list, as Back does. Focus then landed wherever it fell: sometimes on All channels, sometimes on
  a wide area below the preview with nothing highlighted, from where Down did not move through the groups. It now goes back to the groups (All channels, when the hidden group was
  the one shown). The guide groups screenshot test failed in two full-suite runs this way, and passed when run on
  its own; it now checks where focus goes after hiding.
- **Guarded:** DesignRulesTest now fails on letter spacing past 0.04 em outside the wordmark, on a small-label
  component that turns its text into capitals, on a middle dot joining text, and on an em dash in text.
- Not checked on a TV. Screenshots looked at: Home, Sports Hub and a title page (lumen), Home with the update notice
  (matrix green), the match centre (amber warmth) and a title page with add-on links (OLED black).
- Gate (local): full app suite 120/120 (1 skipped) after the guide fix; before it, two full runs each failed the
  guide groups test as above, and the first also two FanViewTest checks still looking for the old capitals (updated,
  including two checks that a label is absent, which would otherwise pass for the wrong reason). `:core:common` 38/38
  with the new guards; `:core:model` 51/51; `:core:data` 211/211; `:core:mpv` 17/17; `:core:playback` 99/99;
  `:core:player` 77/77; `:core:designsystem` 39/39; `:core:matching` 30/30; `:data:sports` 45/45; `:data:mediaservers`
  11/11; `:data:addons` 7/7; `:feature:details` 10/10; `:feature:epg` 22/22; `:feature:livetv` 44/44;
  `:feature:search` 3/3; `:feature:settings` 7/7. Lint designsystem, home, sports, epg: 0 errors (older warnings only).
- Gate (GitHub workflow, run 133): success. Release APK versionCode 114 / 0.93.0, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.92.0 (2026-12-19): add-on answers, TMDB check, channels in search, the game in the match centre, MultiView buttons

From the owner: Stremio add-ons still give no links to watch films; is the TMDB key actually used; searching a show
("family") finds titles and channels with the word in their name, not the channel showing Family Guy now; and the
match centre should play the game in a corner, on the best of the broadcasts, with a way to choose other channels.

- **Add-ons, what was found:** the path TMDB → IMDb id → add-on streams works end to end in the tests (an IPTV film
  with no IMDb id gets it from TMDB with the viewer's key, then the add-ons are asked with it). Why the owner's TV gets
  no links is not confirmed from here. So the title page now says what each add-on answered:
  - "Add-ons asked with IMDb tt… (from TMDB / from your source / found by an add-on's search)", then one line per
    add-on: "2 links in 0.4 s", "no links for this title", "the add-on returned HTTP 500", or "no answer within 30 s".
    Lines show only the add-on's name, a count, an HTTP status and a time: never its address, which carries the
    viewer's debrid key and settings.
  - Only add-ons whose manifest says they give streams for that kind of title and id are asked (before, every add-on
    was asked, catalogue-only ones included).
  - Slow add-ons that search debrid caches get 30 s (was 15 s). Each request has its own time limit, so an add-on that
    never answers is dropped at 30 s while the others still show.
  - A real gap fixed: with "Both, add-on links first" chosen in Settings, Play on a film played the provider's copy;
    it now plays the first add-on link that plays here (a debrid or direct link). Only checked by a unit test: the test
    player does not open streams, so the end-to-end Play step is not tested.
- **TMDB key:** checked by test. With the viewer's key, the title page's requests to TMDB carry it (search, then the
  film with its external ids), and the IMDb id used for add-ons comes from TMDB. The title page now says so in the
  add-on line ("from TMDB").
- **Search, channels showing it now:** a programme on air now that matches the search was listed, but last, below
  every film, series and channel name. "On now" is now the first row, "Channels showing it right now": a card per
  channel with the programme, channel, time left and progress. OK tunes in. Catch-up and Upcoming stay below.
- **Match centre plays the game:** a game in progress plays in a window top right, beside the score. It starts on the
  first of the viewer's channels for the game, the one the matcher ranks best (the guide naming the teams first, then
  the viewer's preferred feed countries, then the lowest channel number); a channel fixed with Fix channel is used
  first. "Your broadcasts" below marks the one in the window; OK on another plays it there, OK on the one playing goes
  full screen with the same player, and Back brings it back still playing. "Other channels" lists every channel of the
  viewer's to play in the window, without remembering it (Fix channel still does that). Before or after the game,
  broadcasts open full screen as before. The window stops when the page is left, so it holds no connection.
- **MultiView buttons** (owner's photo, 2×2 grid): Layout, Refresh live and Exit sat over the top-right window and the
  remote could not reach them. They were drawn inside that window's area, so nothing was "above" the top windows for
  Up to move to. They are now a bar across the top centre on a dark band, which opens on demand: Up from a window in
  the top row (or the remote's Menu key) opens it with the cursor on Layout. OK on Layout steps through the layouts
  (2×2, side by side, picture in picture…) with the cursor staying on it. Down or Back closes the bar and the cursor
  returns to the window; Back with the bar closed still leaves MultiView. The bar shows by itself for 6 s when
  MultiView opens, and a focused top-row window says "Up: layout, refresh, exit". Side-by-side windows sit mid-screen,
  so "top row" means the highest windows on screen, not only those at the very top.
- **Holding OK on a window went straight to Change channel** (owner): the long press opened the window's options and
  moved the cursor onto their first button, Change channel, while OK was still held; the remote's repeated presses and
  the release then pressed it. Now, after a long press, OK is ignored until it is let go, so the options stay open
  (Change channel, Refresh, Make main window, Sound from this window, Close window). This applies only when OK is
  really held: a long press from an accessibility service sends no key and is not affected.
- Not tested on a TV.
- Tests: `AddonAnswerTest` (5: links, none, 404, HTTP 500 and bad replies without the address in the text, a slow
  add-on dropped at its limit); a `SourceGroups` test for the add-on link Play picks; screenshot tests for the TMDB
  path (an IPTV film, the viewer's key, a scraper add-on with links and a broken one, each answer shown, six themes),
  search (the Disney Channel show on air now found at the top though the channel's name has none of its words, OK
  tunes in, six themes) and the match centre (the window plays the best channel, Other channels plays BBC One in it,
  OK on the best broadcast and again goes full screen, Back keeps it, six themes), and MultiView's bar (hint on the
  window, Up opens it on Layout, OK changes the layout with the cursor kept, Down and Back close it without leaving,
  Menu opens it, six themes), and holding OK on a window as a remote does (press, repeats, release): the options open
  on Change channel and stay; the next OK opens the picker. The test failed before the fix (the held key opened the
  picker). The Fix channel test now steps Left from the window to the buttons.
- Seen in tests, not fixed: opening the full-screen channel list with Left sometimes leaves the cursor on the player
  instead of the channel playing (about half the runs of the MultiView setup on this machine). The test setup now
  closes and reopens the list when that happens. Whether it happens on a TV is unknown.
- Gate (local): new match centre test 1/1; fix channel, sports hub ×2, main screens, title page sources ×3, search ×4
  screenshot tests (one search test failed once in a batch run waiting for the tune-in request, then passed twice;
  it now saves a screenshot and the requests if it fails); `SpoilerFreeTest` 1/1; `FanViewTest` 6/6; `:core:data`
  211/211; `:data:addons` 7/7; `:feature:details` 10/10; `:feature:search` 3/3; `:core:designsystem` 39/39;
  `:core:common:test --rerun` 34/34; lint core/data, details, search, sports 0 errors (two older warnings). MultiView
  screenshot tests 4/4 before the hold-OK fix (picker, bar, films, add-on link first); `:feature:livetv` 44/44; lint livetv 0 errors, nothing
  in MultiView.kt; after the hold-OK fix, MultiView screenshot tests 5/5 and the picker test again on the shared
  setup. The full app suite was not re-run.
- Gate (GitHub workflow, run 132): success. Release APK versionCode 113 / 0.92.0, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.91.3 (2026-12-19): team logos big, with nothing behind them

From the owner (photo of Home's Live now cards): the team logos are still too small; no pill behind them, make the
logo itself bigger.

- **Cause of the pill:** the crest was a circle drawn in whatever box the card had left. On a short card that box was
  wider than tall, so the circle became a grey pill with a small logo inside it.
- **Logos alone:** a team logo is now drawn on its own, with no disc or pill behind it, and always square: it shrinks
  evenly in a small space instead of being squashed. Teams without a logo keep their abbreviation on a coloured disc.
  This applies everywhere crests appear (Home cards, score cards, the scoreboard beside the game, the match centre,
  the player's score pill).
- **Game cards on Home** (Live now, Your teams): the logos take all the height above the title, up to 64 dp. LIVE and
  the channel name moved down beside the details line, so the badge row's height goes to the logos: on the default
  four-per-row card they are about 56–62 dp (were at most 36 dp, and about 22 dp on short cards). Six per row: about
  34 dp, still square.
- Dark logos have no light disc behind them any more, so a mostly black logo can be hard to see on the dark card; the
  owner asked for no background. Not tested on a TV.
- 0.91.2's build was replaced by this one before it finished (pushing to main cancels the running build), so 0.91.3
  carries both fixes.
- Tests: new `TeamCrestCardTest`, with logo images drawn by the test (the recorded sports feeds point at logo hosts
  tests cannot reach): a logo crest is square, the size asked, and its corners show what is behind it (no disc); the
  logo on a four-per-row card is at least 52 dp tall; game cards focused and not, in all six themes, read.
- Gate (local): `TeamCrestCardTest` 2/2; main screens, appearance (six per row), sports hub ×2 screenshot tests 4/4;
  `SpoilerFreeTest` 1/1; `FanViewTest` 6/6; `:core:designsystem` 39/39; `:core:common:test --rerun` 34/34; lint
  designsystem 0 errors, nothing in the changed file. The full app suite was not re-run.
- Gate (GitHub workflow, run 50439320705, re-run after a Maven Central 429): success. Release APK versionCode 112 /
  0.91.3, checksum OK, signed v2 + v3 (CN=Mag Stream).

## 0.91.2 (2026-12-19): adding a TMDB key no longer opens the side menu

From the owner: in Settings → API keys & scrobbling, OK on "Add the TMDB key from your phone" opened the side menu
straight away (TV remote, OK button) instead of the key screen.

- **Cause:** the line pressed goes away with the API keys screen, and the key screen did not take the remote itself.
  For a moment nothing had focus, and whatever picked it up next decided where the cursor went; on the owner's TV
  that was the side menu, which opens whenever it has focus. Stepping through the screen change frame by frame in
  the test suite showed two frames with nothing focused; there the app's own recovery put the cursor on the key
  screen, which is why the earlier tests never saw the menu.
- **Fix:** the key screen puts the cursor on its first choice (Phone, or Edit when a key is already saved) as it
  arrives, so focus moves straight from the line to the new screen. It does the same when the saved-key buttons
  replace the entry choices or the other way round. The same key screen opens from first-run setup, the Movies and
  TV Shows invitation, and the add-on and poster-server settings, so those get the fix too.
- Not tested on a TV. Other screens opened from a list rely on the same recovery for their first focus; none other
  was reported, and they are unchanged here.
- Tests: new app tests: OK on the add-key line, step by step, never leaves nothing focused and the menu never takes
  focus (fails without the fix: frames 19 and 20 had nothing focused); the same line with a key saved lands on Edit;
  OK on the "API key (v3)" field opens the keyboard with a key focused; OK on TMDB API key in first-run setup and on
  Add TMDB key in Movies land on Phone with the menu shut.
- Gate (local): app tests for API keys, first-run setup and the Movies invitation 9/9; `:feature:settings` 7/7;
  `:core:common:test --rerun` 34/34 (security and design guards); lint settings no new issues. The full app suite
  was not re-run for this change (one screen; the tests above cover every way into it).

## 0.91.1 (2026-12-19): bigger team logos in the sports hub

From the owner: in the sports hub, make the team logos bigger.

- **Score cards** (the rows of games): crests 22 → 36 dp, team names 15 → 16 sp, a little more space between the lines.
- **Scoreboard beside the playing game:** crests 32 → 48 dp.
- **Match centre header:** crests 40 → 60 dp.
- **League table:** crests 24 → 34 dp.
- When a team has no logo (or it fails to load), the monogram on the score cards and in the match centre now uses the
  team's own colour from the sports data, as the scoreboard already did, so a team looks the same everywhere.
- The ticker pills and the guide's sports header keep their small crests (they sit in one line of text).
- Not tested on a TV. Checked in the test suite's screenshots (hub, game rows, match centre): the bigger crests fit the
  cards and the scoreboard panel with nothing cut off. The test machine cannot load the logo hosts, so the screenshots
  show monograms; real logos draw in the same circle.
- Gate (local): `:core:designsystem:testDebugUnitTest` 39/39, `:core:common:test --rerun` 34/34 (security and design
  guards), app tests for the sports hub (filter chips; game in the window beside its scoreboard), main screens with
  demo content and spoiler-free mode pass (promo pictures skipped as usual). First run of those failed with "Cannot
  create an instance of PlayerViewModel": an interrupted local build had left the live TV and settings modules with
  an empty code-generation output that Gradle then treated as up to date; re-running that step fixed it (a local
  build problem, no code change). Lint: designsystem and sports no new issues.
- Gate (GitHub workflow, run 50424909715): success. Release APK versionCode 110 / 0.91.1, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.91.0 (2026-12-18): Noir, a new look for the whole app

From the owner: MagStrem looked too much like another IPTV player built the same way (navy background, sky-blue
accent, rounded cards, white focus ring, a floating labelled side panel). They asked for a complete redesign and chose
the "Noir Cinema" direction: warm graphite black, ivory text, one ember accent used sparingly, tall condensed titles,
sharp corners, artwork full-bleed, focus that lifts and brightens with a thin ivory edge, and a guide on a hairline
grid with the selected programme as a solid ivory block.

- **New default theme, Noir** (it replaces Lumen; the saved setting carries over, so anyone on the default gets Noir):
  background #0E0C0B, warm graphite surfaces, ivory text #F3EDE4, ember #FF6A3D for progress, the selected tab, the
  now-playing name and kickers only. Focus on rows and buttons is a solid ivory slab with dark text; on artwork it is a
  thin ivory edge. Classic Teal moves from navy to cool graphite. Midnight Blue, OLED Black, Amber Warmth and Matrix
  Green keep their colours and take on the new shapes, type and layouts.
- **Type:** titles, headings, buttons and section names use Barlow Condensed (bundled, SIL Open Font License 1.1; its
  licence is listed in Settings under Open-source licences, with the other fonts). Section names, buttons, the side menu
  and billboard titles are set in capitals; TalkBack still reads the words as written. Body text moves from Inter to
  Plus Jakarta Sans, which was already bundled; Inter is removed. Nothing goes below 12 sp or below Medium weight.
- **Shapes:** every corner in the app is 2 to 6 dp (it was up to 26 dp); pills, chips, buttons, the now-line pill and
  the day picker are square-cut slabs. Dots, avatars and team crests stay round.
- **Focus:** cards still lift (1.08×) with a shadow; artwork now sits a shade dimmer until its card has focus and
  brightens as it lifts; poster titles under the artwork are quiet until focused. A poster's own title, revealed over
  its art on focus, now shows in every theme (before, only in fill themes) and is always light text on the artwork:
  in fill themes it used to be drawn dark on the dark shade at the bottom of the picture.
- **Side menu:** no longer a floating rounded panel. Left opens a full-height sheet flush with the TV's edge: the
  MAGSTREM wordmark at the top, sections in tall capitals, the one under the remote a solid slab, the section on screen
  marked by an ember bar at the edge, Exit at the bottom as before.
- **Home:** the billboard is taller (350 dp) with the picture full-bleed, darkened only behind the words; the title is
  a title card in 58 sp condensed capitals, the kicker in ember, the slide count a strip of hairline bars. The page's
  backdrop light now comes from below, so the billboard meets the rows without a visible seam.
- **Guide:** open cells on a hairline grid (a 1 dp line at the start of each programme and under each row). The
  programme under the cursor is a solid block in the focus fill with dark text, badges and icons (fill themes), or the
  theme's ring over a light wash (ring themes). Programme colours by kind still work.
- **Player:** the controls no longer sit in a boxed glass card over the picture. The channel details, timeline and
  pills stand on a deep shade rising from the bottom edge (and falling from the top when the details are at the top).
  Transport buttons are square-cut.
- Not tested on a TV. Checked in screenshots from the test suite in all six themes (Home, side menu, guide, player
  controls, OLED screens); not seen on a real screen, so how the condensed type and the dimmed artwork read from a
  sofa is not verified.
- Not done here: every screen does not yet have artwork behind it (Settings, Search and Recordings keep a plain dark
  backdrop), and the on-demand side panel and settings panes keep their framed panels with the new corners.
- Tests: the theme rules (contrast of every text, ring, badge and focus colour on every surface, focus changing at least
  two visual channels, type minimums, programme colours kept apart from the red of LIVE) pass for Noir and the
  restyled Classic Teal; the first Noir red for LIVE sat too close to the guide's colour for shows and was moved.
- One screenshot test changed its measure: "the focused search result stands out" compared the 10th and 90th
  percentile brightness of the row. The ivory row with its condensed title (text under a tenth of the pixels) read
  clearly in the screenshot but scored 0; it now uses the suite's existing text measure (the middle tone against the
  brightest or darkest 1%), as the other small-text checks do. It passes in all six themes.
- The design-rule guard caught the guide's new grid line drawn one pixel wide (one-pixel strokes are kept to the
  divider helper); it is now 1 dp like the line under each row.
- Gate (local): all module unit tests (`testDebugUnitTest`, `:core:model:test`; `:core:common:test` re-run on its own
  after the grid fix, 34/34 with the security and design guards). App suite, 108 tests, 1 skipped (promo pictures):
  first run, only the search test above failed (passed on its own after the change); second full run after the grid
  fix, all passed but one: the player-controls test hung for 300 s inside a settings write (`runBlocking` on the
  DataStore) and was stopped; it passed in the first run and again on its own. `:feature:epg` 22/22. Lint:
  designsystem, home, epg, livetv, settings, app no new issues (existing warnings only).
- Gate (GitHub workflow, run 50417136349): success. Release APK versionCode 109 / 0.91.0, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.90.0 (2026-12-18): failed channels reconnect by themselves, audio badges, Exit in the menu

From the owner: an Exit item in the side menu, badges for the audio language and number of audio tracks, and a
channel that fails reconnecting by itself after 5 seconds.

- **New: a live channel that fails is opened again every 5 seconds** while it stays on screen. The error says "Trying
  again in 5 s…" and counts down; the guide's picture says the same. This comes after the player's own quick retries
  and any backup source, as before. Changing channel, a backup source, Retry, leaving the player or the network coming
  back all cancel the wait. It is not used for films, episodes or catch-up (they have their own handling), nor for
  failures another try cannot fix: a format this TV cannot decode, DRM, or a plain-HTTP block. After 10 minutes of
  failing in a row it stops, so a dead channel left on overnight does not keep asking the provider; Retry still works.
- **New: audio badges.** Beside the picture and sound badges, the player shows the language being heard ("English",
  in the TV's language) and, when there is more than one, how many audio tracks there are ("3 audio"). A track with no
  language gives no language badge; tracks this TV cannot play are not counted. Live and on-demand players.
- **New: Exit** is the side menu's last row, under a line, with a power icon. OK closes MagStrem; players stop and
  hand back their streams as the screen goes.
- Tests:
  - the real player against a server answering 503: a live channel fails, counts down 5, 4, 3, 2, 1, asks the server
    again, fails again and counts down again; once the server answers it plays with no error or countdown left.
  - changing channel during the countdown: the old channel is never opened again.
  - a film that keeps failing still ends in one error with no further requests.
  - the rules: which failures are tried again, the 10-minute limit, the countdown's rounding; the guide picture's
    words.
  - audio badges: language then count, unknown language, unplayable tracks, the TV's language.
  - the side menu: Down from the last section reaches Exit, which is below it and fully on screen; Down stops there; its
    label reads in all six themes; OK closes the app.
- Not tested on a TV. The countdown and the audio badges were checked by tests, not seen on screen (the demo's stream
  has one audio track without a language, so it shows no audio badge).
- Three remote-navigation tests pressed Down ten times to reach "Sources & settings" and relied on the menu stopping
  there; one then pressed OK, which now closes the app. They now press Down until that row has the cursor.
- Gate (local): `:core:player` 77/77, `:feature:epg` 22/22, `:core:designsystem` 39/39, `:feature:livetv` 44/44,
  `:core:common` (SecurityGuardsTest included) pass, `:feature:vod` test sources compile. App suite: 107 of 108 ran
  green after the test fix above (1 skipped: promo pictures, on request only); `RemoteNavigationTest` 6/6 rerun. Lint on
  player, epg, designsystem, livetv, vod, app: no new issues (only the existing warnings).
- Gate (GitHub workflow, run 50395114301): success. Release APK versionCode 108 / 0.90.0, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.89.1 (2026-12-18): silent HLS channels, per-category numbering, guide paging

From the owner: anything to use or improve from another IPTV player's public changelog. Each item was checked
against MagStrem. Several were real bugs here too.

- **Fixed: a silent HLS channel.** Some providers' playlists list only the video codec, even though the stream
  carries sound too. The player believed the list and never looked for sound. Such playlists now have their codec list
  set aside, so the player reads the first segment to see what is really there. Playlists that name their sound, or
  have separate audio, are untouched and still start as fast as before.
- **Fixed: All channels mixed the categories** when a provider numbers each category from 1 (every channel 1, then
  every channel 2...), and a typed number could mean several channels. When at least a fifth of a playlist's channels
  share a number, its channels are now numbered 1, 2, 3... in the provider's category order. Numbers shown for those
  channels change; playlists with unique numbers keep theirs.
- **Fixed: Channel Up/Down in the guide** moved 8 rows, whatever was on screen, and did nothing with fewer than 8 left.
  It now turns a page of the rows on screen and stops on the first or last channel.
- **Fixed: a damaged guide entry.** One element (a title, a description) running to megabytes was stored whole.
  Android cannot read back a database row much over 2 MB, so the guide could fail. Text is now capped at 16 KB per
  element and 16 categories per programme, and the rest of the file parses. A crash was not reproduced here; the cap
  keeps such a row far below the limit.
- **Better film and series matching:** subtitle tags in a provider's name ("AR-SUBS", "EN SUB", "Arabic Subs",
  "Subtitled") are dropped before the metadata search, as "MULTI" and "VOSTFR" already were. "Sub Zero" keeps its
  name.
- **New:** the guide's picture says when its channel fails, is reconnecting, or is taking long to load. Before, it was
  a black box until opened full screen.
- **New:** "When the app opens" can be the live guide.
- **Checked, already fine:** playback carries on while the TV's own settings panel is open (it stops only when the
  app is no longer visible). Channel Up/Down works over the player's error screen. The info badges already show
  resolution (576 lines reads "SD"), HDR, frame rate and codec.
- **Not done, could be next:**
  - download a catch-up programme to watch later;
  - keep the old channel on screen until the new one is ready;
  - hide a playlist's new categories automatically;
  - an Exit item in the side menu;
  - audio language and track-count badges.
  Recording to a cloud drive needs an account link and a new library, so it was not started.
- Tests:
  - an HLS master naming only `avc1` over segments with sound: before the fix the tracks were video and metadata only;
    now audio is there. A playlist naming both codecs still plays both.
  - a provider numbering News and Sport each from 1, listed interleaved: All channels is News 1-3 then Sport 1-2,
    numbered 1-5. Unique numbers are kept.
  - in the guide, Channel Down reaches the last channel and Channel Up the first. With the old fixed 8 rows the test
    fails ("expected to contain: Disney Channel").
  - a 3 MB title and description with 500 categories is cut down, and the next programme still parses (it failed
    before the cap).
  - subtitle tags in names; the guide picture's words; start-up opening the guide.
- Not tested on a TV. The guide picture's status words were checked by unit test, not seen on screen.
- Gate (local): `:core:player` 69/69, `:core:database` 22/22, `:feature:epg` 21/21, `:core:model` 51/51, `:data:metadata`
  16/16, `:data:xmltv` 9/9, `:data:playlists` 17/17, `:core:data` 206/206 (1 skipped), `:core:common` 34/34
  (SecurityGuardsTest included), `:feature:settings` 7/7, `cargo test` 17/17. App suite: 104 of 107 passed in the full
  run. The other 3 (guide groups, stream statistics, whole width) timed out under the full run's load and passed when
  rerun on their own. Lint on player, epg, database: no issues; app: only the existing warnings.
- Gate (GitHub workflow, run 50386501475): success. Release APK versionCode 107 / 0.89.1, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.89.0 (2026-12-17): private DNS and user-agent drop-downs in Settings

From the owner: some internet providers block IPTV servers through their DNS. Add a built-in DNS option, off by
default, with a drop-down of free services, and a drop-down of user agents to use instead of the default.

- **Private DNS** (Settings → Player & buffering → Network) is now a drop-down: Off (the default: this TV's own DNS),
  Cloudflare (1.1.1.1), Google (8.8.8.8), Quad9 (9.9.9.10, its service without threat blocking) and AdGuard
  (94.140.14.140, its unfiltered service). Each choice says what it is. All four are free and filter nothing. An earlier
  build already had a Cloudflare/Google switch on this row. It is now a list with two more services, and it asks them
  in the standard DNS-over-HTTPS format (RFC 8484), which all four answer. If the chosen one cannot be reached, this
  TV's own DNS answers. The change applies at once, and Retry in the player reconnects. Only the lookup changes: a
  provider that blocks the server's address itself is not helped by this. Addresses and DoH URLs come from each
  provider's own documentation; none was reached from this build environment.
- **Fixed:** with a private DNS chosen, a server name starting with a digit (such as `123tv.example`) was taken for
  an IP address and looked up through this TV's DNS instead.
- **Not covered by Private DNS:** the mpv engine looks names up itself, through this TV's DNS. Trailers, subtitle
  search and Trakt keep their own connections.
- **User agent** (just below) is a drop-down too: MagStrem (default), VLC, Kodi, Android system player, Chrome
  (Windows), Apple TV, Samsung smart TV. Each choice shows the exact string it sends. It is used for playlist and guide
  downloads, Xtream logins, streams (both engines), stream checks, recordings and timeshift. A user agent the playlist
  sets for a channel, or one typed when adding the playlist, still wins. The presets carry those products' names
  because they are the strings those players send; no other IPTV app's user agent is included.
- **Fixed:** the mpv engine kept the previous stream's user agent when the next stream had none.
- The drop-down: OK opens the list under the row, with the current choice ticked and focused. OK on a choice picks it
  and closes the list. Back closes it unchanged. Focus goes back to the row either way.
- Tests:
  - DoH query format, and reply parsing: CNAME chains, A/AAAA filtering, NXDOMAIN, truncated input and junk.
  - A local server checks the `dns` parameter and the Accept header.
  - A digit-leading name is asked of the service; a literal address is not.
  - The user agent reaches playlist fetches, Xtream logins and a played stream, and the playlist's own one wins.
  - End to end in Settings: the DNS list opens on Off, Back closes it unchanged, Quad9 is picked and saved; the
    user-agent list picks VLC and the app uses it; the choices read in all six themes.
- Not tested on a TV.
- Gate (local): `:core:data:testDebugUnitTest` 206/206, `:core:player:testDebugUnitTest` 65/65, `:data:xtream:test` 10/10,
  `:core:designsystem` 39/39, `:feature:settings` 7/7, `:core:datastore` 6/6, `:core:common:test` 34/34 (SecurityGuardsTest
  included); ScreenshotTest: the new drop-down test and the Settings d-pad walk pass; lint on data, player,
  designsystem, settings, mpv and datastore: no new issues.
- Gate (GitHub workflow, run 50169774470): success. Release APK versionCode 106 / 0.89.0, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.88.3 (2026-12-17): a film that loses its connection carries on where it was

From the owner: anything to use or fix from another IPTV player's public changelog. Each item was checked against
MagStrem; one real bug came out of it.

- **Fixed:** when a film, episode or catch-up programme lost its connection, the automatic reconnect (and the
  reconnect when the network comes back) reopened it where it had first been opened, usually the beginning, and
  dropped any subtitle the viewer had added while watching. It now carries on at the point it failed, with the
  subtitles loaded so far. The stall, FFmpeg and decoder-switch reopens keep added subtitles too. Live is unchanged
  (back to the live edge).
- **Checked, already fine (no change):** the screensaver stays off during playback; a slow or missing subtitle file
  does not hold or stop the film (new test); odd guide files (blank first line, CRLF, BOM, stray `&`, `&nbsp;`, no
  XML declaration) parse; a 401/403 on a channel change is retried with backoff; add-ons are asked in parallel.
- Tests: a film served from memory loses its connection part-way; the reconnect must resume at the failure point
  with the added subtitle. Before the fix it restarted at 25 ms after failing at 6000 ms; with only the position
  fixed, the subtitle check fails. A 404 subtitle and an 8-second subtitle server do not delay the picture.
- Not tested on a TV.
- Gate (local): `:core:player:testDebugUnitTest` 64/64, `:core:player:lintDebug` clean, SecurityGuardsTest 7/7.
- Gate (GitHub workflow, run 50162529382): success. Release APK versionCode 105 / 0.88.3, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.88.2 (2026-12-17): add-ons with debrid set up need no key in MagStrem

From the owner: their scraper add-on already has debrid set up, so the 0.88.0 hint to add a debrid key in the app made
no sense.

- **How it already worked (unchanged):** an add-on set up with debrid on its own configure page keeps those settings in
  the address that page gives, and answers with ready web links through the viewer's debrid account. Those links are
  "Direct": they show and play with no key in MagStrem. Only an add-on that sends plain torrents (an info hash, no web
  link) needs debrid somewhere, and that means its address installed here has none.
- **Wording fixed:** the Sources switch now says "N plain torrent links hidden", and a note under it names the add-on
  that sent them and says where debrid goes: install the add-on here with the address its configure page gives
  (Settings → Add-ons), and its debrid links then play directly with no key in MagStrem. Picking a plain torrent with
  the switch off says the same; a key in Settings → API keys is mentioned last, as another way. The add-ons pane says
  the same when no add-on is installed, and the "Only links that play" switch says it hides plain torrent links.
- Tests: an add-on whose address carries debrid settings (`…/sort=…|realdebrid=…/manifest.json`) keeps them on every
  request and its links come back Direct; such links show with no key; the note names one or two add-ons; the title
  page test reads the new switch text and note.
- Not tested on a TV, and not tried against a real debrid account (none here).
- Gate (local): `:data:addons:test` 7/7, `:feature:details:testDebugUnitTest` (SourceGroupsTest 5/5), the whole
  ScreenshotTest class 70 run, 1 skipped, 0 failures, then the title-page test again with the note's contrast checked
  in all six themes; lint for details and settings clean; SecurityGuardsTest 7/7.
- Gate (GitHub workflow, run 50074005690): success. Release APK versionCode 104 / 0.88.2, checksum OK, signed v2 + v3
  (CN=Mag Stream).

## 0.88.1 (2026-12-17): fewer dropped frames while channel data changes

From the owner's report: the app sometimes micro-lags. Asked whether writing the app in Rust would help.

- **Rust:** the parts where it pays already use it (M3U and XMLTV reading, `rust_core`, 2.2× faster on guides). The
  screens are Compose and the players Media3/mpv; a Rust interface would mean replacing both with nothing
  comparable on Android TV, and dropped frames come from work done on the main thread, not from the language. Not
  planned.
- **Cause found and fixed:** every channel list a screen watches (the guide, the channel list, the player's side
  panel, favourites, recent, hidden) turned thousands of database rows into channels and grouped their versions on
  the screen's main thread. The background stream check, favourites and the recent-channel mark all write the
  channel table, which re-runs those queries, so the work was repeated while the viewer was scrolling or watching.
  It now runs on a background thread, and a list equal to the last one is not sent again (the guide no longer
  reloads for a health check that changed nothing it shows). The player's zap list (every channel of the playlist,
  grouped) is also built on a background thread when the player opens.
- Already in place and checked: release builds are shrunk and optimised (R8), a baseline profile ships in the APK
  with the profile installer (so the code is compiled ahead of time on install), Compose stability settings.
- Test: "channel lists are built and grouped on the io dispatcher, not in the collector, and equal lists are not sent
  again" counts the work handed to the background dispatcher; it fails without the change (no work handed over) and
  passes with it.
- Not measured on a TV: how many frames this saves depends on the playlist size and the box. Settings → About →
  Performance check and the "Show interface frame counter" switch in Settings show it on the TV.
- Gate (local): app 106 tests (105 pass, 1 skipped: the opt-in promo pictures), feature:epg and feature:livetv pass,
  core:data 199 pass (AppearancePersistenceTest failed once and passed on the rerun; it fails now and then on this
  host, before this change too), lint passes.
- Gate (GitHub workflow, run 49981682153): success. The release APK (versionCode 103) matches SHA256SUMS, reports
  0.88.1 and is signed with v2 and v3 (CN=Mag Stream).

## 0.88.0 (2026-12-17): add-on links for IPTV films, one Subtitles button, catch-up earlier days, Catch-up in the menu

From the owner's report: a torrent-scraper add-on installed but no links in Sources; four subtitle buttons in the
player; the catch-up guide missing earlier days and slow to open from the hold-OK menu; a Catch-up entry wanted in the
side menu.

- **Add-on links for titles without an IMDb id.** Stremio stream add-ons are asked by IMDb id only. An IPTV
  (Xtream/M3U) film or episode carries none, and without a TMDB key nothing looked it up, so a scraper add-on was
  never asked. The title is now searched in the installed catalogue add-ons that can search (film or series
  catalogues, 8 s limit) and the IMDb id of the matching result (title and year) is used; a found id is remembered.
  Episodes use the series' id. When no id can be found, the Sources pane says why and how to fix it (a TMDB key, or a
  catalogue add-on that can search). The same lookup now serves MultiView's add-on links.
- **Torrent links and debrid.** With "Only playable" on, torrent links that need a debrid service were hidden even
  with a Real-Debrid, TorBox or Premiumize key set. They now count as playable when a key is set; without one the
  chip says how many torrent links are hidden and that a debrid key in Settings → API keys plays them.
- **One Subtitles button** in the live player and the film player, in place of Subtitles, Find subtitles, Subtitle
  timing and AI captions. It opens one panel: Off, the stream's tracks, then Find subtitles (film player), Subtitle
  timing and AI captions. The button shows "Subtitles · on" or "Subtitles · AI on". Back from Find or Timing returns
  to the panel. Turning AI captions on closes the panel so its notice can show.
- **Catch-up guide: earlier days.** Two causes. (1) Each guide refresh replaced the stored programmes with the new
  file's, and a provider's XMLTV file usually starts today, so earlier days were deleted at every refresh. Aired
  programmes the new file does not cover are now kept (up to the longest catch-up archive, at most 7 days). (2) For
  days stored before that, or never in the file, an Xtream panel's own archive listing
  (`get_simple_data_table`) fills the part of the day the stored guide lacks; remembered for 30 minutes. M3U
  playlists have no such listing; for them only what the guide file and the kept programmes hold is shown.
- **Catch-up guide opens at once.** It grouped every channel of every playlist on the main thread before showing
  anything; on a large playlist that was the wait after choosing Catch-up guide. It now reads only the channels with
  an archive, off the main thread. A day's stored programmes show at once; the panel's listing, when needed, is added
  when it arrives, the cursor staying on its programme.
- **Catch-up in the side menu**, below Live guide; opens the catch-up guide on its first channel. Hidden with the
  other live sections for a profile with Live TV off.
- **Recent channels:** a channel goes on the recent list as soon as its stream opens. Before, the mark came after
  lookups of the channel's other versions and playlists, so a channel left before those finished was missing from
  the list. Found through the recent-channels UI test, which failed after the Subtitles change made one more control
  focusable and moved its timing; the test also now waits for the record instead of a fixed pause.
- Tests: title page (add-on links for an IPTV film with no IMDb id; the note when none can be found), Sources
  arrangement with and without a debrid key, the live player's Subtitles panel in all six themes, guide retention
  through a refresh whose file starts later (fails without the change), the panel archive fill and the stored-only
  read, the menu's Catch-up item (opens the guide, Left back to the menu, label contrast in all six themes). The film
  player's Subtitles panel has no UI test: the demo film does not play under Robolectric; it is covered by the build
  only.
- Not tested on a TV. Not tested against a real torrent-scraper add-on, a real debrid account or a real Xtream panel's
  archive listing (the panel answer format is taken from the documented API; tests use a mock server).
- Gate (local): every module's unit tests pass (`./gradlew test`). The app's first full run stopped at its 30-minute
  limit with 21 failures, all screens using Settings: KSP had written no Hilt output for feature:settings after a
  clean of that module (the stale build the CI workflow already checks for). Regenerated; those 21 pass. A second full
  app run: 106 tests, 104 pass, 1 skipped (the opt-in promo pictures), 1 failed (recent channels, above), fixed and
  passing 4 runs out of 4; the player, hand-off, timeshift and recent-channel UI tests and feature:livetv (44) pass
  after the fix. Lint passes.
- Gate (GitHub workflow, run 49974497703): success on the second attempt. The first stopped before any test when
  Maven Central answered 429 (too many requests) while fetching the Kotlin Gradle plugin; the job was run again
  unchanged. The release APK (versionCode 102) matches SHA256SUMS, reports 0.88.0 and is signed with v2 and v3
  (CN=Mag Stream).

## 0.87.1 (2026-12-17): OK from the guide's window goes full screen without restarting the stream

- **Fix: full screen from a preview no longer restarts the channel.** Seen on the owner's TV (a phone video): OK on
  the channel playing in the guide's window went to a black screen with the loading spinner for about a second
  (0.93 s measured from the video) before the picture came back. The full-screen player did take the guide's player
  over (0.77.0), but the screen's first ON_START, which arrives as soon as the screen is shown because the app is
  already running, called "resume after a stop" on it: the stream was opened again from the start. The player now
  resumes only after a real stop (the app sent to the background, another screen on top). Home's live card, the Live
  TV channel list's preview and the sports hub window hand over to the same player screen, so the same restart
  happened there and the same change applies; only the guide path has a test. Background and return still resume as
  before.
- Not the cause, checked and ruled out: the display's frame-rate switch (the app's spinner stays drawn throughout, so
  the screen was not blanked by a mode change), the decoder's surface move (Media3 keeps the decoder on a stand-in
  surface on current TVs), timeshift (off by default) and the stream address (built the same way both times).
- Tests: new UI test "guide hand-off - OK on the channel in the window goes full screen on the same connection, without
  a spinner". It counts requests for the stream: two before the fix, one after. (The test player under Robolectric
  draws no video and showed no spinner either way, so the request count is what proves it.)
- The film and catch-up players resume the same way on their first start; there the stream is normally not resolved
  yet, so nothing restarts. Left as is; to be checked separately.
- Not re-checked on the TV yet.
- Gate (local): app 102 tests pass (1 skipped: the opt-in promo pictures), feature:livetv 44 pass, lint on
  feature:livetv passes. The new hand-off test failed before the change (two stream requests) and passes after.
- Gate (GitHub workflow, run 49956528623): success. The release APK (versionCode 101) matches SHA256SUMS, reports
  0.87.1 and is signed with v2 and v3 (CN=Mag Stream).

## 0.87.0 (2026-12-16): smoother live motion, stereo sound, HLS addresses that carry MPEG-TS, Up/Down choice

The owner pointed at the Nuviofy 2.1.5 release notes and asked what would make the player look and feel better or
add features. Nuviofy is GPL-3.0 and written in C on SDL2/OpenGL: only the ideas were used, no code. What was taken:

- **Live channels at 25/50 fps can move the TV to 50 Hz.** Most live MPEG-TS channels do not declare a frame rate,
  so "Match refresh rate to video" had nothing to match and a 60 Hz screen showed uneven motion. The player now
  measures the rate from the frames it shows (the middle half of the gaps between frames, snapped to a broadcast or
  film rate: 23.976, 24, 25, 29.97, 30, 48, 50, 59.94, 60, 100, 119.88, 120; nothing is named while the gaps vary
  too much) and uses it when the stream declares none. Measuring starts again at each channel.
- **Stream statistics: a "Frame rate" row** with the video's rate next to the TV's ("50 fps (measured) · TV at
  60 Hz", "measuring…" until it is known). When the TV's rate is not a multiple of the video's, a note says motion
  can look uneven and where the setting is.
- **Convert surround sound to stereo** (Settings → Audio, video & codecs, off by default). 5.1 and 7.1 sound is mixed
  to two channels on the box with the dialogue (centre) channel at full level, the surrounds at half level and the
  LFE channel left out; peaks are rounded off so loud scenes do not crackle. While it is on, Dolby and DTS are decoded
  on the box instead of passed to a receiver (only decoded sound can be mixed). The mpv player (films and series) uses
  mpv's own standard stereo mix. Applies from the next channel or title. Other layouts (mono, stereo, unusual
  channel counts) are left to Android as before.
- **MPEG-TS behind an address that ends in ".m3u8"** (common with IPTV panels) now plays: when the answer is not a
  playlist, the stream is opened once more as a plain stream and its own bytes decide the format. Before, the player
  retried the playlist four times and stopped with ERROR_CODE_PARSING_MANIFEST_MALFORMED.
- **Up / Down while watching** (Settings → UI & on-screen display, next to "OK while watching"): Switch channel (default), Switch channel,
  reversed, or Open channel list. CH+ and CH− always switch; lists and controls keep normal focus movement.

Already in the app, so nothing to do: the last frame stays on screen while switching channel; MP2 (and other sound the
TV cannot decode) plays through FFmpeg; the guide scrolls continuously.

Left out: the Home hero, Continue watching, title page, search and pause-screen redesigns are that app's own design;
an IMDb parental guide (IMDb offers no public API for it, so it would mean scraping their pages); an update channel
(there are no test builds published to choose); Ko-fi support panel; Report a problem by QR (diagnostics export
exists already); SIMKL, Trakt comments and the rest of their fixes concern features this app does not have or has
done differently.

- Tests: FrameRateEstimatorTest (4: a steady stream is named and snapped; skipped frames and jitter do not change it
  while variable timing gives no answer; a jump back or a stall starts again; the statistics line and the mismatch
  note), StereoDownmixTest (6: centre at full level in both sides, LFE left out,
  surrounds at half, 7.1, peaks below full scale, the processor turns 16-bit 5.1 into stereo only while on and leaves
  stereo and encoded sound alone), AudioOutputPolicyTest (new: nothing encoded is passed on while mixing to stereo),
  MpvConfigTest (new: stereo option and no passthrough), PlayerHelpersTest (new: when a ".m3u8" address is opened as a
  plain stream), PlainStreamFallbackTest (new, on the real ExoPlayer pipeline: a local server answers a ".m3u8"
  address with an MPEG-TS clip; it plays — the same test with the fallback turned off ends in ERROR after five
  requests), PlayerKeyMapTest (new: Up/Down per setting, CH± unchanged). New UI test: the statistics panel shows the
  Frame rate row, on screen and readable against the panel, in all six theme presets (screenshots
  66-player-stats-*; looked at).
- Not tested on a TV: the refresh-rate switch from a measured rate, the stereo mix through real speakers, and a real
  provider's MPEG-TS-at-".m3u8" stream have not been seen working on hardware.
- Gate (local): all app unit and UI tests (100, including the new statistics test) pass in one full uncached run;
  core:playback 99, core:model 50, core:common 34 (DesignRulesTest, SecurityGuardsTest), core:player 61, core:mpv 17,
  core:datastore 6, core:designsystem 39, feature:settings 7 and feature:livetv 44 pass, uncached (feature:vod has no
  unit tests; it compiles). Lint (core:player, core:mpv, feature:settings, feature:livetv, feature:vod, app) and
  Semgrep (499 files, 0 new findings) pass. The first full app run showed the new statistics test leaving a theme
  behind for the tests after it and once hanging on a settings save; it now puts the theme back and saves off the main
  thread, and the next full run passed.
- Gate (GitHub workflow, run 49924031923): tests, lint and signed build passed; release v0.87.0 published, APK sha256
  matches SHA256SUMS, versionCode 100, v2+v3 signatures verified.
- **Repository public (owner, after this release): in-app updates are no longer blocked.** Checked without a login:
  the v0.87.0 app file and SHA256SUMS addresses now answer with a redirect to GitHub's asset host (allowed by the
  updater), where before the change they answered 404. The release feed (api.github.com) could not be asked without a
  login from here, because this environment's network adds one; GitHub answers it for public repositories without a
  login (60 requests an hour per address; the app asks at start, from Settings → About → Updates, and after 12 hours in
  the front). The feed's latest release is v0.87.0 and its two files carry the allowed prefix. Before the change the
  whole history was scanned for key files and tokens: none found. Not tested on a TV.

## 0.86.0 (2026-12-16): updates install from the TV

The owner asked whether the app updates itself. It did not: it only checked the release feed and showed the release
page as a QR code for a phone. Now an update can be installed on the TV itself.

- **Settings → About → Updates: "Download and install vX".** The app downloads the release's app file, shows how far it
  has got, checks it, then hands it to Android's installer. The app closes while the update goes in; open it again
  afterwards. The QR code stays as the other way.
- **Checks before installing.** The app file is taken only from this project's own release downloads
  (`github.com/woodward26/MagStrem/releases/download/…`, redirects only to GitHub's own hosts, HTTPS only), never the
  debug build. It must match the SHA-256 listed in the release's SHA256SUMS, be this app (same package), have a higher
  version code than the one installed, and be signed with the same key (Android refuses a differently signed update
  anyway; checking first gives a plain reason, for example when a test build is installed). Failures say why in plain
  words, and so do the installer's answers (cancelled, blocked, conflicting key, no storage).
- **Android's permission, once.** The first time, Android asks to allow MagStrem to install apps (Android's "Install
  unknown apps" page; a button opens it). Back from that page the update carries on. Android also asks to confirm the
  update itself.
- **Install updates automatically** (on by default, Settings → About). A newer release is downloaded and checked by
  itself and offered on Home in a card: "MagStrem vX is ready to install · Press OK to install · Back for later". The
  card shows on Home only, never over a player; Back leaves that version until the app is next opened. On Android 12
  and later, once MagStrem has installed an update itself, Android can let later updates through without asking: then
  a ready update installs while the app has been in the background for 10 seconds and nothing is recording. If Android
  asks after all, nothing pops up later; the update waits on Home.
- **Never during a recording.** Installing closes the app, so it is refused while a recording runs ("install the update
  when the recording has finished"). Recording alarms are set again after an update (already the case).
- The release feed is asked again when the app comes to the front and the last answer is over 12 hours old (a TV app can
  stay open for days). A downloaded file is kept until it is installed and reused after the app is closed if it still
  matches the checksum. A file that failed its checks is not downloaded again by itself until the app restarts.
- **New permissions:** `REQUEST_INSTALL_PACKAGES` (Android asks the viewer before it allows anything) and
  `UPDATE_PACKAGES_WITHOUT_USER_ACTION` (lets Android 12+ skip the confirmation for MagStrem's own updates). One new
  receiver, not exported, for the installer's answer. Its PendingIntent is the only mutable one in the app (the
  installer has to add its result to it); it names that receiver explicitly. SecurityGuardsTest allows only that one and
  now also checks that only the updater uses the package installer.
- **This version must be installed by hand once** (0.85.0 and earlier cannot install updates). From 0.86.0 on, updates
  install from the TV.
- Tests: UpdateCheckerTest (new: the release's app file and checksum list are read only from the project's downloads,
  never the debug build; anything else falls back to the QR code), UpdateVerificationTest (3: checksum lines in both
  sha256sum forms; each check that blocks an install; the installer's answers), UpdatePromptTest (when the Home card
  shows), SecurityGuardsTest (new: only the updater installs packages). New UI test: About offers "Download and install",
  shows progress, Android's permission step and "Install now" (and "Ask Android again" while installing, for when
  Android's screen was left without an answer); Home shows the card for a downloaded update and Back
  leaves it; both checked for readable text in all six theme presets (screenshots 65-settings-update-downloading-*,
  65b-home-update-ready-*). The steps are shown, not run: no test downloads or installs anything.
- Not tested on a TV. Installing through Android's package installer cannot run in this environment (no device or
  emulator): the download, checks and Android's installer screens have not been seen working end to end.
- **Blocked while the repository is private** (resolved: made public after 0.87.0, see there). The release feed and the release downloads need no login only for a
  public repository. Checked after the release: without credentials the download of v0.86.0's SHA256SUMS answers 404
  (this environment's network adds a GitHub login to api.github.com, so its 200 from the feed proves nothing for a TV).
  On a TV, Settings → About → Updates therefore says "No public release feed" and nothing can be downloaded until the
  repository is public or the releases are also published somewhere public. The real v0.86.0 release answer was checked
  against the parser: the app file's and SHA256SUMS's addresses start with the allowed prefix.
- Gate (local): all app unit and UI tests (99, including the new UI test and UpdatePromptTest) pass in one full
  uncached run; core:model 50, core:common 34 (DesignRulesTest, SecurityGuardsTest), core:datastore 6, core:designsystem
  39, core:data 196 (1 skipped as before: it needs a real Samba server) and feature:settings 7 pass, uncached. Lint
  (core:data, feature:settings, app) and Semgrep (0 new findings) pass. Screenshots of the update panel and the Home
  card in all six presets looked at: readable in each.
- Gate (GitHub workflow, run 49899229771): tests, lint and signed build passed; release v0.86.0 published, APK sha256
  matches SHA256SUMS, versionCode 99, v2+v3 signatures verified.


## 0.85.0 (2026-12-16): timeshift button, start-up choice, catch-up in search, plain recording errors, one connection while recording

From the TiviMate 6.0.0 Beta 2 changelog the owner shared, checked against our code first. **Already had:** timeshift on
channels that also have catch-up (it runs on any direct MPEG-TS channel when set in Settings); one provider connection
when recording from the player (the player's own stream is written). **Not applicable:** rooted devices (we have no root
check) and Stalker portal guides (portals are not supported; the playlist check explains that).

- **Timeshift on or off from the remote and the player.** A new remote button job, "Timeshift on / off (pause and rewind
  live TV)" (Settings → UI & on-screen display → Remote buttons; no button has it by default), and a "Timeshift · on /
  off" pill in the player's controls, shown when timeshift is set up in Settings or turned on with the button. Off stops
  the buffer and goes back to the provider's stream, saying nothing is kept to rewind; on starts it with the Settings
  length (30 minutes when Settings has none). For this visit to the player; Settings keep their value.
- **When the app opens** (Settings → UI & on-screen display): Home, The last channel, or Where you left off (the side
  menu section, the channel, or the film or episode). It also applies when the app comes back after five minutes or
  more in the background; a shorter break leaves everything as it was. **Continue what you left unfinished** (on by
  default): a film or episode left part-way reopens where it stopped when the app starts, and stays on screen after a
  break, whatever the choice above; a paused channel stays put after a break. This replaces "Resume last channel on
  launch" (a TV that had it on now opens on The last channel). The phone companion's settings list offers the same
  choice.
- **Programme search in three lists: On now, Catch-up and Upcoming.** Catch-up lists programmes already shown on
  channels whose archive still reaches back to them (within each channel's catch-up days, newest first); OK plays one
  in the catch-up player. On now and Upcoming tune to the channel as before.
- **Recordings say why they failed in plain words.** For example "HTTP 403" now reads "The provider refused the stream
  (HTTP 403). The login may have expired, the subscription may not include this channel, or all the connections it
  allows were in use." Also 401, 404/410, 429/456/458/509, 5xx, time-outs, a server that cannot be found, refused or
  dropped connections, storage full and no data. Shown on the Recordings screen (recordings made before this version
  included) and in the notice when a recording from the player stops early.
- **Watching a channel that is being recorded uses one provider connection.** Tuning to a channel the recorder is
  writing now plays it from the recording's own stream: a local live window that starts with the recording's last
  half minute (so the picture comes at once) and then follows it, with pause and rewind (the timeshift length, or 30
  minutes). When a recording starts on the channel being watched, the player moves onto it once the recording has the
  stream and closes its own connection. When the recording ends the player goes back to the provider's stream. If the
  window is not ready within 4 seconds (the recording still connecting), the provider's stream opens as before.
  Turning timeshift off is refused while watching from a recording (it would need a second connection), with a note.
  Limit: with a provider that allows one connection, a recording that starts while the channel is watched still
  cannot connect (the player holds it), and keeps retrying as before.
- Tests: TimeshiftToggleTest (3), StartUpPlanTest (7: cold start for each choice, a short break changes nothing, a
  long break, unfinished titles and paused channels carry on, the last channel already on screen stays),
  StartUpSettingsTest (3: defaults, the old switch carried over, the left place kept and cleared),
  RecordingFailureTest (3), ProgrammeSectionsTest (2), the repository integration test (catch-up search finds only what
  an archive holds, newest first, and gives a catch-up key; upcoming search leaves past programmes out), two recorder
  tests (a viewer gets a ready local window at once, with local segments only, marked finished when the recording ends
  and deleted when handed back; a viewer leaving stops the window while the recording carries on). New UI tests: search
  shows On now and Catch-up with its badge in all six theme presets (the focused result's contrast checked in each,
  screenshots 13d-search-programmes-*) and OK on a catch-up result opens the catch-up player; after a break the app
  opens Home or the last channel as chosen while a short break changes nothing; the player's Timeshift pill turns it
  off and on with its notes. The UI test rule now starts every test with "When the app opens" on Home and no place
  left over, as settings are shared across tests in one run.
- Not run on a TV.
- Gate (local): all app unit and UI tests (97, including the 3 new UI tests) pass in one full uncached run; core:model
  50, core:common 33 (DesignRulesTest, SecurityGuardsTest), core:datastore 6, core:data 192, feature:livetv 43,
  feature:search 3, feature:settings 7, feature:epg 18 and core:designsystem 39 pass, uncached. Search screenshots of
  all six presets looked at: section titles, badges and the focused result readable in each. Lint runs in the GitHub
  workflow.
- Gate (GitHub workflow, run 49853689709): tests, lint and signed build passed; release v0.85.0 published, APK sha256
  matches SHA256SUMS, versionCode 98, v2+v3 signatures verified.

## 0.84.1 (2026-12-16): player controls - notices keep clear of the score, the pills fade at the edge

Daily look check (Looks backlog item 2, re-checked on the current build: both faults were still there).

- **A notice no longer covers the score bug.** "Live stats for … press the green button" sat centred at the top and
  hid the game clock and one team's crest. Notices now go in the free strip at the top: right of the score bug and
  left of the live stats card when those are up. Where that strip is too narrow they go under the score bug (still
  left of the stats card), and only when even that is too narrow, under both. Both kinds of notice (tips such as Fan
  View on offer, and warnings such as "Switched to backup source") use the same strip and stack instead of
  overlapping each other. A tip waits while a side panel (channel list, live games) is open, where it used to be
  hidden under the panel anyway; a warning always shows.
- **The row of action pills fades out at its right edge** while more pills follow, instead of ending in a word cut
  in half ("Picture ·"). Only the right edge: the focused pill always sits at the left end of the row, so the fade
  never dims it.
- Tests: NoticeLanesTest (5: nothing up; beside the score bug and left of the stats card; a narrower screen puts
  notices under the score bug; too narrow even there puts them under both; never above the given top). The main
  screens UI test now fails if a notice overlaps the score bug (it failed before this fix: notice 370-1551 px over
  the score bug 49-550 px). A new UI test opens the player controls in all six theme presets (Lumen, Midnight Blue,
  Classic Teal, OLED Black, Amber Warmth, Matrix Green), checks the notice keeps clear of the score bug and that the
  focused pill's label stands out (measured contrast spread 0.34 to 0.82), and saves screenshots 63-player-controls-*.
- Not run on a TV.
- Gate (local): all app unit and UI tests (94, including the new theme test and the stricter main screens test) pass
  in one full uncached run; feature:livetv 40 (with NoticeLanesTest 5) and core:common 33 (DesignRulesTest,
  SecurityGuardsTest) pass, uncached. Screenshots of all six presets looked at: focused pill readable in each, the
  fade the same in each. Lint runs in the GitHub workflow.
- Gate (GitHub workflow, run 49832166377): tests, lint and signed build passed; release v0.84.1 published, APK sha256
  matches SHA256SUMS, versionCode 97, v2+v3 signatures verified.

## 0.84.0 (2026-12-16): MultiView plays films and series from add-on links first

- **A film or episode from the IPTV provider's on-demand library tries an add-on link first in MultiView.** The
  provider's own copy would hold one of the account's few simultaneous streams for as long as it plays; an add-on
  link holds none, so live channel windows keep the account's streams. The provider's copy is the fallback.
  Asked for by a user: "prefer those over IPTV so it doesn't use a connection".
- **Which link.** Add-ons find links by IMDb id. Provider titles rarely carry one, so it comes from the title itself,
  the metadata provider (the viewer's own TMDB key, if set), or an installed add-on's catalogue search with the same
  title and year (provider tags such as "EN -" or "4K" removed; with no year, only an unambiguous match counts, so a
  remake is never guessed). Only direct links are used automatically: a torrent needs the viewer's go-ahead before it
  is added to their debrid service (given on the title page) and a web page does not play here. Windows are small,
  so links of 1080p or less come first, then links that do not say, then 4K; ties go to the viewer's add-on order,
  then the smaller file. Up to three add-on links are kept to fall back on.
- **Falling back.** A link that fails moves the window on to the next one (another add-on link, then the provider's
  copy), at the same place. The window menu says which copy plays ("Playing an add-on link: … Your IPTV streams stay
  free." or "Playing from your IPTV provider (uses one of its streams)") and offers "Try another link (N more)".
  While links are being looked for, the window says "Finding a link for …".
- **Settings → Add-ons link choice is respected.** "Only your provider": add-ons are not asked (as before). "Both"
  (either order): add-on links first in MultiView, provider copy as fallback. "Only add-on links": add-on links only
  in MultiView, also for server titles; if none plays here the window says so. Titles from Jellyfin, Emby, Plex and
  shares otherwise play their own copy (they use no IPTV stream). The Settings explanations say this.
- **The account's limit is checked per window, not by capping the window count.** Before, an account allowing one
  stream limited MultiView to one window. Now, when the viewer has anything that plays without an account stream (a
  media server or share, or an add-on that finds links), the device still decides the number of windows, and each
  live channel or provider copy checks its account's free streams before opening: when all are in use the window
  says "All N of your IPTV account's streams are in use. Close a channel window, or play a film or series from an
  add-on here." MultiView opens with a note when the account allows fewer streams than there are windows. Without
  such sources the old cap stays. (The account's limit is the Xtream max_connections; M3U playlists do not say one,
  so they are not checked, as before.)
- **Fix: provider names with a short first word.** The title cleaner took "Thor:", "Dune:" and similar for a language
  tag and dropped them ("Thor: Ragnarok" → "Ragnarok"), which also hurt metadata matching. A bare tag now has to be
  upper case ("EN - ", "FR: "); "|en|" and "[en]" forms are unchanged.
- **Fix: the player's channel list could open with the cursor on the groups instead of the channel playing.** The
  list's first frame is a placeholder (the database has not answered, or the channel is still loading); it was taken
  for "this group has no channels" and the cursor went to the groups. The list now waits for the real channels.
  Found by the MultiView UI tests, which open MultiView from that list and failed now and then under load.
- Tests: WindowLinksTest (6: which sources ask add-ons first per link choice; direct links only, ≤1080p first,
  unknown, then 4K, three kept; add-on order then smaller file; provider copy last or not at all; the menu lines;
  IMDb id from catalogue search by title and year, ambiguous year-less names left alone). MultiViewAccountsTest (3:
  live windows and provider copies hold streams, add-on links none; room per account; messages). TitleCleanerTest
  gains "Thor: Ragnarok (2017)", "EN - Dune: Part Two 4K", "FR: …". A new UI test with a demo IPTV panel (Xtream
  API, one stream allowed, a film named "EN - Night Train" with no IMDb id) and a demo link add-on (catalogue search
  with two same-named films years apart; 4K, 1080p and torrent links for the newer): the half-watched film picked
  from Movies & series plays the 1080p add-on link at 20:00, the provider's file and the 4K link are not asked for,
  the torrent is not used, the menu says "Playing an add-on link: Demo Links · 1080p. Your IPTV streams stay free."
  with "Try another link (2 more)" (screenshot 62); "Try another link" opens the 4K link at 20:00, then the
  provider's copy ("Playing from your IPTV provider (uses one of its streams)"), after which no further link is
  offered. The test machine's decoder allows one window, so per-account counting across several windows is covered
  by the unit tests only.
- Not run on a TV. Add-on links are only as good as the add-ons the viewer installed; the add-on's copy may be a
  different release, so a saved place can be a few seconds off.
- Gate (local): all app unit and UI tests (93) pass in one full uncached run, after the channel-list fix; before that
  run, the three MultiView UI tests passed four runs in a row (12/12) with the fix and temporary trace output in.
  Module suites, uncached: core:common 33, core:data 189, core:matching 30, core:model 40, core:playback 95,
  data:addons 6, data:mediaservers 11, data:metadata 15, data:xtream 10, feature:details 7, feature:epg 18,
  feature:livetv 35 (rerun after the channel-list fix), feature:settings 7, all passing. Lint runs in the GitHub
  workflow.
- Gate (GitHub workflow, run 49745043591): tests, lint and signed build passed; release v0.84.0 published, APK sha256
  matches SHA256SUMS, versionCode 96, v2+v3 signatures verified.

## 0.83.0 (2026-12-16): MultiView 2.0 — films, series and live channels together

- **MultiView windows play films and episodes as well as live channels.** Each window holds a live channel or a title
  from the viewer's own sources (media servers, Stremio add-ons). The device ceiling is unchanged (the planner decides
  how many windows the TV can run); only the audio window is unmuted.
- **Titles keep their place.** A film or episode opens where it was left (Continue Watching) and saves its place every
  10 s while playing, on pause, and when its window is changed, closed or MultiView is left. A refresh reopens it 2 s
  before where it was.
- **Window menu** (hold OK on a window): for a title, a progress bar with the time and length, then −10 s,
  Pause / Play and +10 s (it opens on Pause / Play), "Change title" and "Refresh (keeps your place)". A live window
  says "Live · seeking is off" and offers "Refresh window". The focused title window shows its progress under its name.
  The remote's Play/Pause, Rewind and Fast-forward act on a focused title window.
- **Refresh live** (top bar, when any live window is open) reconnects every live window; films and episodes are not
  touched.
- **Picker** ("Add to MultiView"): tabs Recent, Sports, All channels, **Movies & series** (titles in progress, with
  where each resumes) and **Search** (channels, films and series from one field). The channel tabs gain a **"Find a
  channel" bar** (every word in the name, any case, accents ignored, or the start of a channel number). A series opens
  to its seasons, a season to its episodes; Left or Back goes up a level.
- **From the film player:** a "MultiView" button opens MultiView with the film in the first window at its current
  position (standard player; not in the mpv player yet).
- Our own design, asked for after a user shared another app's release notes; nothing of that app's look or name used.
- Tests: MultiViewTitlesTest (seek bounds, progress, clock, refresh point, save cadence, live-only refresh) and four new
  MultiViewPickingTest cases (channel search bar, title lines, series opening, episode order). A new UI test, backed
  by a demo add-on with a streamable film: the live window menu; the channel search bar finds BBC One only; Movies &
  series shows the half-watched film "Resumes at 42:18"; Search finds it; picked, it opens at 42:18 in the window; the
  menu opens on Play with −10 s / +10 s; +10 s moves it to 42:28; refresh reopens at 42:26; leaving MultiView saves
  42:26 to Continue Watching. The existing picker test passes with the renamed title.
- **CI no longer hangs silently.** The 0.82.0 workflow run (49712143523) stopped at the job's 60-minute limit inside the
  app tests (they finish in about 12 minutes; one test stalled on GitHub's machine, and the log could not say which),
  so 0.82.0 was never published; its side menu ships in this release. Now: each UI test runs under a 5-minute
  watchdog that prints where the test is stuck and interrupts it, so a stall becomes a named failure that the workflow
  runs once more; the log names every app test as it starts and ends; the app test task stops itself after 35
  minutes. A temporary probe confirmed the watchdog ends a sleep, a blocked coroutine and a loop under Robolectric. The
  ticker test's main-thread pumping is bounded (50 tasks per check), since an endless idle() could not be interrupted.
- The first 0.83.0 workflow run (49722319795) finished in time and named three problems, all fixed:
  - **Player start-up crash (app bug):** when settings and the database answered at once, the live player's start-up
    reached a field declared further down its class before the constructor had set it (NullPointerException; seen in
    the guide's Back test on GitHub's machine). The start-up now runs after construction.
  - **The stall:** the "whole width" UI test wrote a setting with runBlocking on the test's main thread (the same
    deadlock as the ticker test's). The watchdog stopped it at 5 minutes with the stuck line. That test and two other
    clean-up writes now go off the main thread.
  - **Design rule:** the side menu (0.82.0) used a font weight below Medium for unselected items; now Medium. The local
    gate had missed it because Gradle reused a cached result of the rule (it reads other modules' sources, which Gradle
    does not track); the local gate now runs uncached.
- Gate (local, uncached): all app unit and UI tests (92) pass in one full run; core:common 33, core:model 40,
  core:playback 92, feature:livetv 35, feature:epg 18, feature:settings 7 pass. feature:vod compiles; it has no unit
  tests. Not run on a TV.
- Gate (GitHub workflow, run 49728457814): tests, lint and signed build passed; release v0.83.0 published, APK sha256
  matches SHA256SUMS, versionCode 95, v2+v3 signatures verified.

## 0.82.0 (2026-12-16): the side menu opens as a panel with every section named

- **Side menu:** Left at a screen's edge now opens the menu as a panel over the screen: the app's mark and name at the
  top, then every section with its icon and name (Home, Live guide, Sports, Movies, TV Shows, Recordings, Search,
  Sources & settings). The item under the remote is filled in the theme's focus style; the section on screen keeps
  its bar. It opens on the section on screen; Right or choosing a section closes it. A shade behind the panel keeps
  the names clear of the picture. Each section's name is read once by accessibility services. Our own design (asked
  for after a user compared another app's menu; nothing of that app's look or name used).
- UI test: from the guide, Left reaches the menu on "Live guide"; the rows are panel-wide and list every section, all
  on screen; Down moves to Sports; Right returns to the guide.
- The ticker UI test's settings writes during playback now also keep the test's main thread running while they are
  awaited (0.81.0 moved them off it; a later full run still hung once, because a settings read the app had started on
  the main thread held the store until the main thread ran again; this cannot happen in the app, whose main thread
  never stops). Passed in two runs on its own and in the full run below.
- Gate (local): all app unit and UI tests (91) pass in one full run. Only the app module changed since 0.81.0, whose
  module suites (core:common 33, core:model 40, core:matching 30, core:playback 87, core:data 183, core:designsystem
  39, feature:settings 7, feature:details 7, feature:epg 18, feature:livetv 31) passed. Not run on a TV.
- Gate (GitHub workflow, run 49712143523): stopped at the 60-minute job limit during the app tests; not published.
  Shipped in 0.83.0.

## 0.81.0 (2026-12-16): score ticker options (see-through, over channels, position); screens use the whole width

- **Score ticker options** (Sports settings, shown when the ticker is on):
  - **Ticker background:** Solid (as before), 85%, 75% or 65%. See-through, the strip is the theme's background at
    that strength; text is brightened, LIVE becomes a red badge and the losing team is dimmed less, so it stays
    readable over any picture. TickerRulesTest checks every theme at every see-through step over white, light grey,
    mid grey and black pictures: text and secondary text at least 4.5:1, the losing team and the LIVE badge 3:1.
    65% is the lowest step for that reason.
  - **Ticker over live channels** (off by default): the ticker also shows over a full-screen live channel. It steps
    aside while the player's controls, banner or a panel are open, and comes back when they close. Scores are only
    fetched during playback when this is on.
  - **Ticker position:** Bottom (as before), Bottom left, Bottom right (a shorter rounded box in the corner) or Top.
    Screens make room for it at the top or bottom.
- **Screens use the whole width** (Appearance & themes → Screen → "Use the whole screen width", on by default): the
  guide runs from the left edge of the TV to the right; Home's rows, Movies, Sports, Settings, Search and the pages
  opened from Settings keep only a 12 dp edge (room for a focused card to grow without being cut off). Turning it
  off brings back the earlier margins for TVs that crop the edges of the picture (overscan). Players and their
  overlays are unchanged.
- **Fix found by the tests:** with the screen starting at the TV's left edge, Right from the side rail had nothing to
  its right to move to, so the remote could not get back into the screen. Right from the rail now goes to the screen
  by name rather than by position.
- UI tests: the ticker at the top of the guide with the guide below it; off over a channel by default, on when asked,
  out of the way of the controls and back after Back; a bottom-right box. Whole width: Home's first card at the small
  edge and the guide touching both sides by default; the switch turns it off (stored) and the margins come back on
  Home and in the guide. Two older checks that told the rail from the screen by position (left of 40 px) now tell
  it by the rail's own items.
- The ticker UI test now saves settings off the test's main thread while a channel plays: in one full run, saving
  with the main thread blocked hung the test (the app never blocks its main thread on settings).
- Gate (local): all app unit and UI tests (90) pass in one full run; core:common (33, incl. DesignRulesTest,
  SecurityGuardsTest), core:model (40), core:matching (30), core:playback (87), core:data (183), core:designsystem
  (39, incl. ThemeRulesTest and TickerRulesTest), feature:settings (7), feature:details (7), feature:epg (18) and
  feature:livetv (31) pass. Not run on a TV.
- Gate (GitHub workflow, run 49705893632): tests, lint and signed build passed; release v0.81.0 published, APK
  sha256 matches SHA256SUMS, versionCode 93, v2+v3 signatures verified.

## 0.80.0 (2026-12-16): soft programme colours in the guide

- **Colour programmes by type** (Customise guide → Programmes; off by default): each programme gets a faint tint and
  a thin stronger edge for its kind: Sport (green), News (blue), Films (purple), Kids (yellow), Factual (teal), Shows
  (pink). The kind comes from the guide's own categories (several languages and the standard DVB content names);
  when the guide gives none that fit, from the channel's group name ("UK | Sports", "Kids"). Never guessed from the
  title: anything else stays uncoloured. A group-based kind is only as right as the provider's grouping (a talk show on
  a channel in a sports group is coloured as sport). The setting shows a legend; each coloured programme also says its
  kind to accessibility services.
- **Readable on purpose:** no colour is near the red of LIVE, REC or the live-score dot. In a coloured programme the
  times use the title colour at 80% (the theme's grey fell under 4.5:1 on the lighter colours), and LIVE, NEW, REC and
  the live-sport dot get a dark backing. ThemeRulesTest checks every kind on every theme's backgrounds: titles at least
  7:1, times 4.5:1, scores 7:1, badges at least as readable as with colours off (or 4.5:1), ended programmes 3:1. The
  cursor's programme keeps the normal focus fill (with the kind's edge).
- UI test: off by default; turned on in Customise guide (legend shown); every kind in the demo guide is coloured, and
  the drawn edge of a sport programme is green and of a news programme blue (read from the rendered screen).
- Gate (local): all app unit and UI tests (88) pass in one full run; core:common (33, incl. DesignRulesTest,
  SecurityGuardsTest), core:model (40), core:matching (30), core:playback (87), core:data (183), core:designsystem
  (36, incl. ThemeRulesTest), feature:settings (7), feature:details (7), feature:epg (18) and feature:livetv (31) pass.
  Not run on a TV.
- Gate (GitHub workflow, run 49693327289): tests, lint and signed build passed; release v0.80.0 published, APK
  sha256 matches SHA256SUMS, versionCode 92, v2+v3 signatures verified.

## 0.79.0 (2026-12-16): reconnect on sound without picture, versions ranked by real resolution, Play Next row, hold Back to stop, held arrows stay put

Five items picked from a peer app's release notes (read only; no code or design taken), checked against the remote
contract in docs/REMOTE.md.

- **Sound but no picture: reconnect once.** A live channel that plays sound, has a video track and a surface to
  draw on, but shows no frame within 8 s is opened again once per tune ("Sound but no picture: opening the channel
  again"), then left alone. Unit test for the rule (once per channel, not again after the reopen, not when the
  picture came, not without a video track or surface). The wiring in the live player is not exercised by a UI test
  (the test player draws no frames) and has not been seen on a real broken stream.
- **Versions of a channel ranked by the resolution they really played at.** The height a version last played at
  (recorded from playback) now outranks the name's tag ("FHD", "4K"); the tag counts only for versions never played.
  Used by the automatic choice, the version order and the player's version list (which drops the name tag once a
  real resolution is known). Unit tests for the order.
- **Android TV home screen: Play Next row.** The last channel watched and part-watched films and episodes appear in
  the TV's Play Next row and open in the app (the title resumes; the channel opens as a channel link). Settings → UI
  & on-screen display → "On the TV's home screen" turns it off and clears the row. Artwork is sent only as a plain
  http(s) address with nothing secret in it (an address with a password or token in it is left out). Uses the
  platform's TV provider (no new library) and adds the permission to write this app's own rows
  (com.android.providers.tv.permission.WRITE_EPG_DATA). Unit tests for which cards are built and how the row is
  updated; writing to the TV's provider and opening a card are **not tested and not seen on a TV**.
- **Hold Back in full screen stops the stream.** With nothing open over the picture, a press of Back still goes to
  the guide with the channel playing in its window; holding Back (0.7 s) leaves and stops it. Unit test for press
  vs hold; UI test: Back keeps the picture in the guide's window, holding Back leaves nothing playing.
- **Held arrows never spill over.** A held direction walks through a panel but never out of it: in the guide it stops
  on now and stays inside the groups (no menu), in Settings it stays in the list of areas or in the pane, and rows
  stop a held Left at their start instead of sliding the rail in. A fresh press crosses as before. Remotes that resend
  a held key as presses without a release count as held. Unit test for the tracker; UI test sends repeats as the
  system does (fails without the change: a held Right left the guide's groups).
- docs/REMOTE.md: hold Back and held arrows added to the remote contract.
- Gate (local): all app unit and UI tests (87) pass in one full run; core:common (33, incl. DesignRulesTest,
  SecurityGuardsTest), core:model (36), core:matching (30), core:playback (87), core:data (183), core:designsystem
  (34), feature:settings (7), feature:details (7), feature:epg (18) and feature:livetv (31) pass. Not run on a TV.
- Gate (GitHub workflow, run 49684500905): tests, lint and signed build passed; release v0.79.0 published, APK
  sha256 matches SHA256SUMS, versionCode 91, v2+v3 signatures verified.

## 0.78.0 (2026-12-15): Add-ons get their own settings area; choose which links play; first-run list for playlist, add-ons and keys

- **Settings → Add-ons** (its own section in the rail, under Playlists & sources): each installed Stremio add-on with
  what it adds (Movies rows, TV Shows rows, links, subtitles), Movies / TV Shows on or off, move up or down, remove,
  and a switch for each of its catalog rows. Buttons to install an add-on and to order the rows on Movies and TV Shows.
- **Which links play:** "Play films and episodes from" — both with your provider first (default), both with add-on
  links first, only your provider, or only add-on links. The title page's Play button and its source list follow it,
  and an empty source list says which links are turned off. "Only links that play on this TV" (also on the title page) is here too.
- **Order of sources on Movies and TV Shows:** one list of every on-demand source (playlists, servers and add-ons),
  moved up or down; Movies and TV Shows list their sources in that order.
- **Category add-ons land on the right tab:** an add-on whose catalogs are only series no longer appears on Movies
  (and the reverse). A tab whose only sources are switched off now says "No TV shows in your sources" with Manage
  sources, instead of "No media sources".
- **Bigger, clearer settings text:** larger rail and row text throughout Settings and its sub-screens; the focused
  row shows its full explanation.
- **First run:** the welcome screen is now a list — IPTV playlist, Stremio add-ons, TMDB API key, More API keys —
  each opening its entry screen and returning to the list, on the line it left from, showing what is already added.
  Then Start watching (or Skip for now).
- **Fix: the d-pad no longer jumps about in setup.** Setup rows no longer send Left to the side rail's memory,
  leaving an empty field no longer pops an error that pushed the lines below down while moving, the "Work it out"
  button is always reachable (it explains an empty address instead of being greyed out), and a note from the type
  screen no longer carries over to the details screen.
- UI tests added: Down and Up visit every line of the start list, the type screen and the Xtream details in order;
  the add-on and key rows open their screens and come back to the same line; the Add-ons area (what an add-on adds,
  its rows, which links play, source order changing Movies and TV Shows).
- Two TV Shows UI tests waited for "Featured shows", which also names the collection in the Movies/TV Shows side
  panel; when the panel came first they pressed Down before the row existed. They now wait for the row itself.
- Gate (local): all app unit and UI tests (85) pass; core:common (33, incl. DesignRulesTest, SecurityGuardsTest),
  core:data (180), feature:details (7) and feature:settings (7) pass. Two earlier full app runs failed the two TV
  Shows tests above (fixed in the test); one of those runs also failed the player's recent-channels test once, which
  passed in the other runs and was not changed. Not run on a TV.
- Gate (GitHub workflow, run 49669699192): tests, lint and signed build passed; release v0.78.0 published, APK
  sha256 matches SHA256SUMS, versionCode 90, v2+v3 signatures verified.

## 0.77.3 (2026-12-15): side rail hides once a section is chosen; screens use the full width

- **The side rail hides once you pick a section** (Live guide, Movies, Home…), so the screen gets the whole width.
  Left at the screen's left edge slides the rail back over the screen with a dark fade behind it; Right hides it
  again. UI test: the rail is off screen in the guide, back on Left, gone again on Right.
- **Backdrops reach the left edge:** Home, title pages and other screens no longer leave a darker strip where the
  rail used to sit.
- **Research:** a GPL-3.0 Android TV IPTV app compared with ours (reference only, no code or design taken);
  items added to the backlogs.
- Two UI tests were adjusted to the wider screen: the d-pad "first of the line" check no longer ignores the
  billboard's first button, and on the movie wall the six demo films now fit one row, so the "no leftover caption of
  the row above" check (0.77.1's fix) only runs when a second row exists and is not exercised by the demo data.
- Gate (local): all app unit and UI tests (83) pass; core:common (33, incl. DesignRulesTest, SecurityGuardsTest)
  pass. Not run on a TV.
- Gate (GitHub workflow, run 49646091347): tests, lint and signed build passed; release v0.77.3 published, APK
  sha256 matches SHA256SUMS, versionCode 89, v2+v3 signatures verified.

## 0.77.2 (2026-12-15): one OK, one action; side rail centred; remote-control contract

- **Fix: a quick double press of OK no longer opens the same screen twice.** The second press landed on the screen
  being left (still on screen and focused during the change) and opened the title, channel or page again, so Back
  then needed two presses. While a screen change is in progress, a new OK and its release are ignored; holding OK
  still works. UI test: OK twice fast on a Movies poster, then one Back returns to the poster (fails without the fix).
- **The side rail is centred vertically** on the screen instead of sitting at the top.
- **docs/REMOTE.md:** the remote-control contract for every screen (browsing, watching, overlay), from an outside
  blueprint checked against the app. Where the blueprint and the app differ, the reason is written down.
- **Research:** a newer release of an established player compared with ours; 14 items added to the backlog.
- Gate (local): all app unit and UI tests (82, incl. DoublePressGuardTest and the double-press UI test) pass;
  core:common (33, incl. DesignRulesTest, SecurityGuardsTest) pass. A first, clock-based version of the guard made
  25 UI tests fail by dropping deliberate presses; it was replaced before release. Not run on a TV.
- Gate (GitHub workflow, run 49634424042): tests, lint and signed build passed; release v0.77.2 published, APK
  sha256 matches SHA256SUMS, versionCode 88, v2+v3 signatures verified.

## 0.77.1 (2026-12-15): movie and TV walls without leftover slivers; peer-player research

- **Fix: Movies/TV poster walls no longer leave a strip of the row above.** Moving down to the last row of a short
  wall (a collection of six films) scrolled only part way, so the row above stayed as a thin cut of poster sitting on
  top of its whole titles and years. The wall now leaves room under its last row, so every focused row rides at the
  top like the others. UI test: Featured films, second row focused, no caption of the first row is on screen (the
  test fails without the fix).
- **Research:** docs/research/peer-players.md compares established Android TV players' features and looks with ours,
  with a features backlog and a looks backlog that the daily improvement run works through.
- Gate (local): ScreenshotTest "movies - the poster wall keeps the focused row's titles in sight…" and "movies and
  tv shows - each tab keeps its own back stack…" pass; feature:library unit tests (13) pass; core:common tests (incl. DesignRulesTest, SecurityGuardsTest) pass.
  Not run on a TV.
- Gate (GitHub workflow, run 49596317346): tests, lint and signed build passed; release v0.77.1 published, APK
  sha256 matches SHA256SUMS, versionCode 87, v2+v3 signatures verified.

## 0.77.0 (2026-12-15): guide hand-off without a pause, Back returns to the channel playing, more channels imported, Sports filters, theme fixes

- **Fix: OK from the guide's window to full screen no longer pauses.** The guide removed its picture before the
  full-screen one attached, so for a moment the decoder had no surface and waited for the stream's next key frame
  (about a second on many IPTV streams). The full-screen player now takes the guide's player before its first frame,
  and the guide keeps showing it until it leaves, so the decoder moves straight from one surface to the other. The same
  on the way back (Back from full screen into the guide's window). Not run on a TV: the gap only exists with real
  video.
- **Fix: Back from full screen puts the guide's cursor on the channel now playing.** After changing channel in the
  player (its channel list, numbers, up/down), Back returned to the guide's old row. When the new channel is outside
  the group or filter shown, the guide now opens All channels and lands on it; when the player could not be handed
  back (timeshift, an error), the cursor still goes to the last channel watched. UI test: News group, CNN full screen,
  101 typed, Back: the cursor is on ESPN in All channels.
- **Fix: the yellow "Guide not downloaded yet · Check guide source" pill stays only while that is true.** It now goes
  as soon as any guide source of the playlist has downloaded or holds programmes, says "Guide still downloading" while
  the first download runs, and is not shown when the rows already show real listings (an Xtream panel's now-and-next).
  Unit tests for each case. The exact state on the reporter's TV was not reproduced here.
- **Fix: channels that other players show are no longer missing.**
  - M3U lines with request headers after the address (`http://…/1.ts|User-Agent=Mozilla/5.0 (…)&Referer=…`, Kodi
    style) were skipped as "URL contains whitespace", or kept with the headers inside the address. The headers are
    now read (User-Agent, Referer, others) and the address played on its own. A space inside an address is sent as
    %20 instead of dropping the channel. Same in the native parser; parity test passes.
  - "Group stream versions" merged different channels whose names differ by an ordinary word ("WWE Raw" and "WWE",
    "NFL Network" and "NFL", "Geo News" and "Geo TV", "… Feed 2"). Versions are now grouped only when the names differ
    by quality, codec, frame rate or a backup marker. Takes effect at the next playlist refresh. The switch is in
    Settings (Group stream versions) for anyone who wants every stream listed separately.
  - Xtream: channels whose group the panel does not list, or that give it in `category_ids` (newer panels), are
    placed in their group or in "Uncategorised" instead of appearing in no group.
  - Not compared against the reporter's playlist (not available here).
- **Fix: Sports filters change the whole page.** A sport chip or Live now narrowed the rows, but the game window, its
  scoreboard and channels stayed on a game the filter hides, and the Live now count ignored the filter. The featured
  game now comes from the filtered games and the window switches to it. UI test: Ice hockey shows only NHL games,
  Basketball brings the NBA back, Live now hides games not in progress.

- **Fix: ring-style themes (OLED Black, Classic Teal, Amber Warmth, Matrix Green).** Text and icons on a focused item
  used the colour meant for the light focus fill, but these themes keep the item dark under a ring: the focused sidebar
  icon (and focused entries in the channel list, guide menus, MultiView picker, library and the guide warning) went
  black on black. Focused content now follows the theme's focus style; a theme rule test checks its contrast on what a
  focused item shows, for every theme. UI test on OLED Black: the focused sidebar icon is light.
- **Fix: QR codes are always dark on a white tile with a quiet border.** Three screens drew the code straight on the
  theme background (the add-on and API key entry help, the update notice), so on OLED Black it was invisible and phone
  cameras could not read it on any dark theme. UI test: the Stremio add-on help QR has its white tile on OLED Black.
- Screenshots of home, guide and settings on OLED Black reviewed; no other element found unreadable.

Gate (local): ScreenshotTest guide hand-off/Back, guide remote, guide without guide data and both sports hub tests
pass (5 tests, 0 failures); OLED Black, appearance and key entry UI tests pass (3, 0 failures); core:designsystem
theme rules (6) pass; feature:epg (incl. GuideProblemTest 7), core:matching, data:playlists (incl. native
parity), data:xtream, core:data unit tests and rust_core cargo tests pass.
GitHub workflow (run 49472343013): tests, lint, semgrep and the signed release build passed; release v0.77.0
published (APK checksum matches SHA256SUMS; version 0.77.0 / code 86; v2 + v3 signatures verified, release key).

## 0.76.2 (2026-12-12): Sports no longer stalls after the guide and home; first release published by the workflow

- **Fix: sports data is fetched once when several screens ask together.** Home, the guide's sports header and the
  Sports hub each asked ESPN for the day's games and the live scores as they opened, and each copy is 14-28 requests.
  The app keeps ESPN to 60 requests a minute, so the copies queued and the hub could stay empty for minutes. Now a
  screen asking during a load waits for it and shares its result (per day and per provider). Test: three days-lists
  and three live-score requests at once fetch each ESPN scoreboard exactly once. Not run on a TV.
- **Fix: the Sports hub opens on the game window on a slow device.** The app's rule that focus is never lost could
  enter the page first, on the filter chips below the window; the list then scrolled the window and scoreboard off the
  top (seen on the 2-core CI runner). The hub now goes back to the top and asks for the window until it has the
  cursor, as the Movies page does since 0.75.0. Not run on a TV.
- **CI:** a push to main with a new versionName builds, signs and publishes the v<version> release itself; each
  failing test's message is printed in the build log.
- **Tests:** waits for the Sports scoreboard and the Fan View panel allow more time on the 2-core CI runner.

Gate (local): ScreenshotTest 43 tests, 0 failures; core:data, core:common (design and security rules) and
feature:sports unit tests pass, including the new one; feature:sports lint clean.
GitHub workflow (run 49423250463): 802 tests, 0 failures; lint, semgrep and the signed release build passed; release
v0.76.2 published with the APK signed by the release key (v2 + v3 signatures verified). Full suite, lint, semgrep and the signed build run in the GitHub workflow.

## 0.76.1 (2026-12-12): release build fixes (no app changes)

- **CI:** the unit-test step no longer excludes a task this build does not have (every run had failed there). A
  release published from the GitHub website now gets the signed APK attached instead of failing because the release
  already exists.
- **Tests:** the main-screens test waits for the Sports scoreboard instead of looking the moment "Lakers" appears (a
  race that reproduced locally). Waits that ran out on the 2-core CI runner were lengthened: sports hub, record in the
  player, fan view.
- App code is the same as 0.76.0.

Gate (local): ScreenshotTest class 43 tests, 0 failures on the final code; the rest unchanged since the 0.76.0 gate.

## 0.76.0 (2026-12-12): the guide laid out for the remote

- **The top of the guide:** the picture on the left (the channel playing in the guide; until then the programme's
  artwork or the channel's logo, with "OK to watch here"), and beside it the programme under the cursor: title, times
  with a progress bar and the minutes left, the channel with LIVE, and two lines of plot.
- **The grid runs the full width** under the group line and day tabs, so the rows show number, logo and name again.
  The column of the channel's next programmes on the right is gone; the details panel (hold OK) still lists them.
- **Flatter cells:** a hairline gap between programmes, and the cursor's programme tinted and outlined in the accent
  colour.
- **The remote's keys** along the bottom: OK Play, Hold OK Options, LEFT Groups, PLAY Back to now, CH +/− Page,
  REW Earlier (on catch-up channels), 0–9 Channel number.
- Tests: the guide's header title is found by a test tag; guide and main screen tests pass. Not run on a TV.

Gate (local): 801 tests, 0 failures; lint clean; release build OK; semgrep 0 new. The release APK is signed by the
GitHub workflow.

## 0.75.0 (2026-12-08): more on screen, sized for the remote

- **Screen density** (Settings → Appearance → Screen): the whole interface is drawn smaller so more fits on the TV.
  Dense (72 %), Standard (82 %, the new default) and Large (100 %, the size of earlier versions). At Standard on a
  1080p screen the guide shows eight channel rows under its header, Movies shows six posters a row, and the Sports
  hub's featured game, its channel and the first games fit without scrolling. Text sizes keep their 12 sp floor in the
  design; the setting scales everything together.
- Fixed: Back from a title page could leave the cursor on the first poster instead of the one opened (the app's
  rule that focus is never lost entered the page first). The page now asks again until the opened poster has focus.
- Tests: screen tests follow the density (safe-area margin, the actor biography scrolled back into view).
  Not run on a TV.

Gate (local): 801 tests, 0 failures; lint clean; release build OK; semgrep 0 new. The release APK is signed by the
GitHub workflow.

## 0.74.0 (2026-12-08): the guide redesigned

- **Day tabs** over the guide: Live TV and the group, then the days it holds (up to two back into the catch-up archive,
  four ahead); OK jumps the grid to that day at the same time of day. The clock sits at the right.
- **The header:** the programme's artwork behind the words, the title, its times with a progress bar and the minutes
  left ("~3 min left"), the channel line and two lines of plot.
- **On the right:** the picture (the channel playing in the guide) and the cursor's channel as a timeline from its
  programme on: times and titles, the one on now with its progress.
- **Cleaner rows with more in them:** channel number and logo (the name is in the header and the side panel, and
  read out as a label), programmes as two-line glass tiles with their times, the cursor's tile outlined in white,
  and a red now line with the time in a red pill. Rows are taller by default (Standard 46 dp; Compact stays one line).
- **Back in time on catch-up channels:** Left walks back into what has aired, one programme per press, to the start
  of the channel's archive; OK plays it from the archive. Back returns to now, and Back again opens the groups.
- **Smooth scrolling:** moving in time slides the grid to its new start (a quarter of a second) instead of jumping.
- Fixed: the groups column did not land on the group shown on a long list since More moved to the top (0.72.0).
- Tests: day tabs (unit); the guide screen and remote tests updated for the new layout and the new Left; 15 guide
  screen tests pass. Not run on a TV.

Gate (local, on a fresh build machine): 801 tests, 800 passed in the full run; the one failure (main screens: the
Sports hub's scoreboard not yet shown, timing of the demo game) passed on a re-run with the Sports hub test (2/2). Lint
found one error in the new day tabs (LocalDate.ofInstant needs Android 14), fixed; the guide's lint re-run is clean.
Release build OK; semgrep 0 new. The release APK is signed by the GitHub workflow (release key in the repository's
secrets), which is fixed in this version to build its generated code before the tests.

## 0.73.0 (2026-12-01): the live guide in the glass style

- The guide's groups column and grid sit on rounded glass panels (the same glass as the player, side bar, Movies and
  TV Shows); the time band is translucent; programmes are rounded glass tiles with a small gap; the programme under
  the cursor keeps its blue tile.
- Layout, sizes, the channel column and every remote path are unchanged.
- Tests: the guide screen tests and renders pass unchanged. Not run on a TV.

Gate: 799 tests, 0 failures; lint, release build, 16 KB alignment, Hilt mapping and semgrep (0 new) clean.

## 0.72.0 (2026-12-01): guide groups and the guide warning

- **More at the top** of the guide's groups column: Find a programme, Catch-up guide, My channels, Customise guide;
  then a Groups heading, All channels, Favourites and the groups.
- **The yellow "Placeholder guide" strip** no longer sits across the guide for channels the provider simply sends no
  listings for (such as some adult or 24/7 groups): those show their name blocks, and the header line says there is no
  guide information for that channel. The strip shows only when the guide itself is the problem (no guide address,
  the address failing, nothing downloaded), as a pill at the right that names it.
- "Guide not downloaded yet" only when no listings were saved at all (it was shown when no source recorded a download
  time, even with listings present).
- Catch-up guide: just after midnight, today opens on the programme on now even though it began before midnight (it
  was missing from today's list, and the cursor landed on the next one).
- Tests: the guide walk to Find a programme and Catch-up guide, no strip on a working guide, the strip naming a failed
  guide address, the catch-up day across midnight (unit). Not run on a TV.

Gate: 799 tests, 797 passed in the full run; the two failures were tests, fixed and their suites re-run: the My channels walk went down (More is now at the top), 1/1; the companion tamper check overwrote a ciphertext byte with 00, a no-op 1 time in 256, now flips it, 6/6. Lint, release build, 16 KB alignment, Hilt mapping and semgrep (0 new) clean.

## 0.71.0 (2026-12-01): Movies and TV Shows in the glass style, with search

- **Search** at the top of each tab (Movies: films, TV Shows: series), across every source. Titles the sources already
  listed are matched on the TV (case and accents ignored, every word typed must appear, titles starting with it
  first), and sources that can search are asked too.
- **Titles under posters are no longer cut off:** the wall keeps the focused row at its top, with its title and year
  in full; the row before leaves no stray captions and the next row's posters show below.
- **Glass and a cinematic look:** the title under the cursor fills the screen behind glass panels (the group list and
  the poster wall), on the browse page too; a larger title; its facts as glass chips (rating in the accent, year,
  length, genres, picture class); the open group a tonal pill.
- The header no longer shows the year twice when the title already has it ("… (2025) (2025)").
- Tests: title matching (3), the wall and search by remote (captions in sight, a film found, nothing found), the
  existing Movies / TV Shows screen tests. Not run on a TV.

Gate: 798 tests, 0 failures; lint, release build, 16 KB alignment, Hilt mapping and semgrep (0 new) clean.

## 0.70.0 (2026-12-01): the side rail in the glass style

- The side rail is a floating glass capsule (the same glass as the live player's panel), as tall as its icons,
  instead of a dark band down the whole side. The section on screen is a tonal pill with its marker; the focused
  item's name shows in a small glass label beside it.
- Width, focus, the remote paths in and out of the rail, and every screen beside it are unchanged.
- Tests: the main screens and rail renders and their remote-navigation checks pass. Not run on a TV.

Gate: 794 tests, 0 failures; lint, release build, 16 KB alignment, Hilt mapping and semgrep (0 new) clean.

## 0.69.0 (2026-12-01): a 24/7 channel from a series

- **On a series' page**, 24/7 channel makes one of your own channels (Guide → My channels) that plays the series
  around the clock from that moment: **In order from S1 E1** (to the last episode, then from the start again) or
  **Shuffled**. Tune in and an episode is already running, like live TV; Watch now opens it straight away.
- Works with any source that lists a series' seasons and episodes (your IPTV provider's series section, media
  servers, add-ons). Specials (season 0) are left out. Episode lengths come from the source; an episode without one
  counts as 45 minutes and the channel's times say they are approximate. Up to 3,000 episodes.
- If the source lists no episodes, no channel is kept and the page says so.
- Tests: the line-up in order and shuffled, looping, 45-minute stand-in, seasons sorted and specials left out, the
  recipe stored and read back; the title page panel by remote (24/7 channel → In order → Channel made → Done).
  Not run on a TV or against a real provider's series.

Gate: 794 tests, 0 failures; lint, release build, 16 KB alignment, Hilt mapping and semgrep (0 new) clean.

## 0.68.0 (2026-12-01): skip ads in recordings

- **When a recording finishes**, this TV looks it over for ad breaks (nothing is sent anywhere); a recording made
  before this version is looked over the first time it is played. One recording at a time, in the background.
- **How breaks are found:** the channel's own SCTE-35 ad markers when the stream kept them (exact; many IPTV panels
  strip them). Otherwise a guess: a moment of black picture (a keyframe far smaller than the recording's usual one)
  that lines up with silence marks a boundary, and two or more ad-length spots in a row (whole multiples of 5 s,
  20 s to 10 min in all) make a break. When the TV has no decoder for the recording's sound, the picture alone is
  used. A programme cut that looks the same can be mistaken for a break.
- **In the player:** a Skip ad button during a break (the same button as Skip intro). Settings → Timing → Ad
  breaks in recordings: Skip ad button (default), Skip by itself (each break once, with a notice saying how long
  it was), or Off. The result is kept in a small file beside the recording and deleted with it.
- Tests: the detector on a real ffmpeg recording (black + silence around two 15 s spots) and on built SCTE-35
  streams (splice_insert, time_signal); spot rules; the saved file; silence spans; the repository end to end under
  Robolectric (picture-only, as Robolectric has no audio decoder). Not run on a TV: the audio decode step, the
  button and skipping by itself in the player.

Gate: 790 tests, 0 failures; lint, release build, 16 KB alignment, Hilt mapping and semgrep (0 new) clean.

## 0.67.0 (2026-12-01): the live player in the glass style

From the hybrid concept (Apple-style glass and depth, Material colour and pills), for the live player only.

- **One glass sheet** at the bottom of the picture: the channel and programme details, the timeline (now white, with
  the event marks), the buttons and the recent channels. Zapping (a channel without the controls) shows the same
  sheet with the details and timeline only.
- **Details:** the programme title in the display face; under it LIVE (or Paused), channel, number, times and time
  left on one line; the description on one more. Picture class, favourite, tune time and the quick info the viewer
  chose are chips on the right.
- **Channel details: Top** (Settings → Appearance) puts the details on a glass card of their own at the top; Bottom,
  in the sheet, is now the default.
- The score bug stays top left; the live stats card shows only when it fits above the sheet; recent channel cards
  are shorter. Every button, remote path and panel is as before. The glass is a translucent panel, not a blur of the
  picture behind (Android does not blur a video behind a panel cheaply).
- Tests: the player screen tests and remote-navigation tests pass unchanged apart from the renders. Not run on a TV.

Gate: 778 tests, 777 passed in the full run; the one failure (SportsRepositoryTest) was the test itself at 00:19 UTC (a fixture one minute after kickoff crossed midnight), fixed and its suite re-run 4/4. Lint, release build, 16 KB alignment, Hilt mapping and semgrep (0 new) clean.

## 0.66.0 (2026-11-30): ideas from OpenStrm 2.1.5 and PureFusion's release notes

Read as reference from their published release notes (OpenStrm publishes no source); written here, nothing copied.

- **Favourites in the guide** (OpenStrm): with favourite channels, "Favourites (N)" sits under All channels in the
  groups column, and the guide opens on it (Customise guide → Open on Favourites, on by default). Not when the guide
  is opened on a group, or when the picture coming back from full screen is a channel outside the favourites. Up to
  All channels widens the list again.
- **Find a group** (OpenStrm): from twelve groups up, a field at the top of the groups column narrows the list by the
  name shown or the playlist's own.
- **Clear Continue watching** (OpenStrm, PureFusion): Settings → You, press twice. Forgets this profile's position in
  every unfinished film and episode on this TV; finished titles stay watched; positions kept on a media server are
  not changed there.
- **Recent channels** (PureFusion): Settings → You → Clear recent channels (press twice), and hold OK on a channel in
  the player's recent row to take only that one off (the channel itself stays).
- **Guide and playlist downloads over HTTP/1.1** (PureFusion): a server that resets a download over HTTP/2 is
  remembered and the download is tried again at once over HTTP/1.1; that server keeps HTTP/1.1 for seven days after
  the last time, across restarts. A server already on HTTP/1.1 that fails again fails as before.
- Not taken: P2P streams (would need a torrent library), Stalker/MAC portals (a device identity the app does not
  imitate), plugin store and trials (their business model), per-channel picture mode (not chosen).
- Tests: HTTP/1.1 fallback (a reset download asks for a retry and the host then uses HTTP/1.1 for a week; a second
  reset on HTTP/1.1 is an ordinary failure), recent channels (remove one, clear, watch again), Continue watching
  (clear removes unfinished only), and a D-pad test (guide opens on Favourites with only those channels; Left rests on
  Favourites; Up to All channels shows every channel). Find a group has no screen test (the demo has too few groups).
  Not run on a TV.

Gate: assembleDebug OK · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings · tests: 778 results, 1 failure on the first run (a player test matched the old exact text of the recent channels heading, which now carries its hold-OK hint); test fixed and the full app suite re-run: 72 of 72 passed. Not run on a TV.

## 0.65.0 (2026-11-30): sports hub with the game playing

Layout from a screenshot the viewer sent; nothing of another app's name or artwork used.

- **Game window** (top left): a live game plays on one of your channels: a favourite team's game first, else the
  first live game a channel of yours shows. LIVE badge, channel, "away at home · state". OK: full screen; the
  window's player goes along still running, and Back brings it back to the hub still playing (no re-tune), with the
  games below.
- **Scoreboard** (beside it): each side's ranking, crest, name, record, points per period (columns for the periods
  still to come), and total; then league · state · channel, and the last play. OK opens the match centre.
  Spoiler-free mode shows who plays and the state only. Line scores, records, rankings, state and last play come
  from ESPN's scoreboard (other sources do not publish them; the card then shows the totals).
- **Channels showing the game** (below): every one of your channels matched to it (guide or listed broadcaster, as
  before; nothing guessed). OK plays one in the window; OK on the one playing goes full screen.
- **Below:** the sport chips, then "Live now" (in progress · starting soon) and a row per league. OK on a live game
  with a channel puts it in the window; on any other game, its match centre. Hold OK: match centre (live) or a
  reminder (to come).
- Tests: ESPN parsing of line scores, records, rankings, state and last play (two real college games, one edited
  to half time), the sports cache keeping them, and a D-pad test (window, scoreboard, channels row, chips, rows;
  OK full screen, Back: the same channel still playing in the window). Not run on a TV.

Gate: assembleDebug OK · full run 775 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings. Clean on the first run. Not run on a TV.

## 0.64.0 (2026-11-30): five fixes taken from ARVIO's latest changes

ARVIO (Apache-2.0) published fixes for the same IPTV problems; read as reference, written here, nothing copied.

- **Frozen picture recovery (live):** a channel whose picture and sound stop while the player still says it plays
  (the position stands still, no error) is re-opened after 8 seconds, like a stall, with its own note ("The picture
  froze: opening the channel again"). Same limit as stalls: three tries until playback moves again. Media3 has its
  own detector for this, but it is marked experimental; the app's one-second watchdog does it instead.
- **Xtream lists sent as index-keyed objects** (`{"0": {...}, "1": {...}}` instead of an array) are read like arrays:
  live channels, categories, films and series. Any other object (an error, `{}`) is still an empty list.
- **Films and series per category:** a panel that answers the full film or series list empty, or too slowly
  (timeout, broken answer), now has Recently added loaded category by category, three at a time. Such a panel is
  remembered for six hours. A refused login or an HTTP error is not retried per category.
- **Backup server addresses per playlist** (Settings → Playlists → Backup servers): up to five other addresses of the
  same provider. A server alone (host and port) uses the playlist's login and path; a whole address is used as
  typed. A refresh tries the main address, then each backup; channels always keep main-server addresses, so
  favourites, guide links and ids never change. Playback uses the server that delivered; when a channel fails on
  every retry and automatic failover has no other version or playlist left, it is tried once on each other server.
  Backups are stored encrypted with the playlist's address. Not covered yet: the Xtream guide download and Xtream
  films/series still use the main address, and the encrypted settings backup does not include backup servers.
- **Catch-up start time when the panel names no time zone:** the zone is now read from the panel's clock
  (`time_now` against `timestamp_now`, rounded to a quarter hour); if that is missing too, the device's zone and UTC
  are tried in turn with a 1 KB request to the archive, and the first that answers with a stream is kept for the
  playlist. Before, UTC was assumed.
- Tests: watchdog (freeze, limit, reset on movement, pause and buffering clear it), Xtream client (index-keyed lists,
  panel zone from the clock, archive answer check), Xtream VOD fallback against a test server (empty full list, a
  full list that times out and is then skipped, index-keyed categories), server failover rules, an integration test
  (main server down: loaded from the backup, stored with main addresses, played from the backup, switched back), and
  a screen test of the Backup servers field. Not run on a TV or against a real panel.

Gate: assembleDebug OK · full run 772 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings. Clean on the first run. Not run on a TV or against a real panel.

## 0.63.0 (2026-11-30): guide time corrections, group options and channel order

The three guide items left over from 0.62.0. The time correction follows the same idea as ARVIO's (Apache-2.0)
per-playlist guide offset; written here, nothing copied.

- **Guide time correction** for a guide that shows programmes too early or too late: per playlist (hold OK on a
  group → Guide time for <playlist>: −30 / +30 min / No change, up to ±12 h) and per channel (channel options:
  Guide −30 / +30 min, and reset to the playlist's). The downloaded guide is never rewritten: every read moves the
  programmes, so the guide grid, now and next in the player, reminders, series recordings, catch-up and the sports
  matching all use the corrected times, and a change shows at once. Programme search results are not moved yet.
- **Group options** (hold OK on a group in the guide's groups column): channel order for that group, a name of your
  own (empty restores the playlist's), and Hide this group. Hidden groups leave the list; "Hidden groups (N)" at the
  end of the list shows them again. Hold OK on All channels for the order of the whole list and the hidden groups.
  Renaming does not change what parental locks or sports detection see (they use the playlist's name).
- **Channel order:** playlist order, channel number, name A–Z (by the name shown, so a removed country tag does not
  decide it), recently watched first, favourites first. Customise guide → Channel order sets it for every group
  without one of its own.
- Tests: GuideFixesTest (offsets, clamping, group settings, saving with awkward names, sorting), an integration test
  (a playlist offset moves every programme read by 90 minutes, a channel's own offset takes its place, removing both
  restores the guide), and a D-pad test (hold OK on Sports: Name A–Z puts CBS first, guide time +30 min and back,
  rename, hide, Hidden groups, show again, Back returns to the groups list). Not run on a TV.

Gate: assembleDebug OK · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings · tests: 756 results; the first two runs had 2 failures each, all in the app's screen tests (the new group-options test left a renamed group in the shared settings store, then checks that ran on fixed sleeps under load). Fixed (settings reset after the test; waits instead of sleeps), and the full app suite re-run: 69 of 69 passed. Not run on a TV.

## 0.62.0 (2026-11-30): the live guide in the classic IPTV-guide layout, with its remote behaviour

Built from a published user guide for a popular Android TV IPTV player (read as reference: its documented settings
and remote buttons) and screenshots of that guide. Layout and behaviour only; nothing of that app's name, logo or
artwork is used.

- **Look:** the header no longer folds: the picture on the left, then the programme title with a star, its times
  with a small progress bar and its length, "Live TV · group", the channel and the description. A slate time band
  carries the date and time over the channel column, the half-hour marks and a small marker at now, with a thin
  line down the grid. Rows are flat with hairlines between them; the channel playing is named in blue with ▶;
  programmes are flat cells split by hairlines, and the one under the cursor is a band of the selection colour
  with white text. The groups column is a plain list with the group shown in blue.
- **OK plays in the guide's window first** (Customise guide → Remote → "OK on a channel"): OK on a channel airing
  now starts it in the picture and you stay in the guide; OK on it again goes full screen with that player (no
  reconnection). Locked channels go straight to full screen, which asks the PIN. "Full screen" keeps the old way.
- **Hold OK** opens the channel's options (record, favourite, hide, guide data…), for remotes with no Menu key;
  releasing OK after the hold does not press the panel's first button.
- **Back returns to now first:** Back while the cursor is on a later programme (or back in the archive) brings it to
  the programme on now; the next Back goes to the groups, as before.
- **Number keys** jump to that channel number after a short pause (the digits show top right).
- **Fast-forward** pages down the channel list (Rewind still steps back into the archive).
- **Channel names:** "Remove country tags from names" ("UK | Sky Sports 1" → "Sky Sports 1", "[FR] TF1" → "TF1";
  three-letter words such as "BBC:" are left alone), plus your own text to remove from the start or end of names.
  Only the guide's display changes. Unit-tested.
- Tests: new "guide remote" D-pad test (OK previews then full screen, hold OK opens the options and its release
  presses nothing, Back from a later programme returns to now then reaches the groups, typing 105 goes to channel
  105); the guide planes test now checks the picture stays up while browsing the grid; tests that open a channel from
  the guide press OK until it is full screen. Not run on a TV.

Gate: assembleDebug OK · full run 749 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings. (A first clean gate was re-run after the renders showed the LIVE badge squeezed on the header's times line; it moved to the channel line.) Not run on a TV.

## 0.61.0 (2026-11-30): live guide planes with the D-pad, picture kept in view

The guide has three planes side by side: the channel grid, the categories and the menu. Moving between them now
behaves the same way every time, and the channel playing in the guide's window stays in view.

- **The picture stays up outside the grid.** The header used to stay folded (picture gone) once the cursor had gone
  below the second row, even after Left to the categories or the menu. It now folds only while the cursor is in the
  grid; in the categories or the menu it is open, with the channel still playing.
- **Right walks back the way Left came.** The guide remembers the plane focus left from: Right from the menu returns
  to the categories (on the group shown) when you came through them, or to the grid (on its row). Previously focus
  coming back from the menu always went to the grid.
- **The categories stay put while the menu has focus**, instead of folding away under it and sliding the grid.
- New D-pad test (ScreenshotTest "guide planes"): channel playing full screen, Back to the guide, down the grid, Left to
  the categories, Left to the menu, Up/Down in the menu, Right, Right, then grid → menu → Right. It checks focus at
  every step, that the picture is visible outside the grid, and that the guide's player is still set to play. It
  failed on 0.60.0 (picture folded in the categories) and passes now. Not run on a TV.

Gate: assembleDebug OK · full run 741 test results, 1 failure (MultiView picker test: the long press came before the channel list had put its cursor on a row; timing in the test, not the app. It passed alone twice; the test now waits for a focused channel and passes) · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings. Not run on a TV.

## 0.60.0 (2026-11-30): GPU upscalers for the mpv player (from FFmpeg Forge)

FFmpeg Forge (github.com/Aaronstanley78/FFmpeg-Forge-Desktop) is a desktop file converter: almost all of it runs
outside programs (ffmpeg.exe, NVIDIA RTX/OptiX helpers, Python/PyTorch, Monkey's Audio, Visual Enhancer) or needs a
desktop GPU, so it cannot run in a TV app (and launching programs is barred here). The part that fits is its mpv
user shaders, taken unchanged with their licences (GPL-3.0 ports of MIT/BSD algorithms; Settings → Open-source
licences).

- **Settings → Player → mpv → Upscaler** (Enhanced picture only): Off (default), FSR 1 (AMD), NIS (NVIDIA),
  SGSR (Snapdragon), Anime4K (animation); **Upscaler sharpness** 0–100 % for FSR, NIS and SGSR, mapped as FFmpeg
  Forge maps it. The enlarging passes only run when the picture is smaller than the screen; FSR's sharpening and
  Anime4K's clean-up run at any size.
- The shader is filled in and written to the app's own mpv folder off the main thread, then handed to mpv as
  `glsl-shaders`. If it cannot be prepared, mpv plays without it.
- Unit-tested: every bundled shader fills in completely at any sharpness, the sharpness formulas, locale-proof
  numbers, the licences next to the shaders, and that only the GPU mode gets a shader. **Not run on a TV:** whether
  each shader compiles on a given TV's GPU and how fast it runs are unknown (no hardware here). If playback stutters
  or the picture fails, set Upscaler to Off.

Gate: assembleDebug OK · full run 740 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings. Not run on a TV.

## 0.59.0 (2026-11-30): UI/UX review fixes (unslop-anything method)

Reviewed with the method and static detector of the MIT-licensed unslop-anything skill (read as reference; nothing
copied into the app, no dependency added). Called a light case: the screens are this product's own, so only the
findings were fixed. Report and waivers: `.unslop-anything/`.

- **Profiles never show a failure as "nothing here":** a person, studio or genre page that comes back empty now says
  whether no TMDB key is set (and where to add one) or TMDB returned nothing (not listed, or the connection failed),
  with Retry.
- **Cards named, not only coloured:** match events read "Yellow card · player" / "Red card · player" beside a drawn
  card, so colour is not the only signal; goals use the app's ball icon.
- **No colour emoji standing in for icons:** the guide's reminder mark is a bell icon that follows the cell's focus
  colours; MultiView's sound window shows a speaker icon; "Pinned" and "Reminder set" are plain words.
- **LIVE dots hold still:** the dot in LIVE badges and in the player's LIVE badge no longer pulses forever (the
  shared badge also stopped recomposing every frame).

Gate: assembleDebug OK · full run 731 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping · Semgrep 0 new findings. Card marks not shown in any render (the demo game is basketball). Not run on a TV.

## 0.58.0 (2026-11-23): the guide redone after the viewer's reference

- **One column, as on a TV's own live guide** (replaces 0.57.0's three panes): "Live TV · group" and the clock along
  the top; a quiet header panel with the channel's logo on a tile, then number, channel and group, LIVE and the
  channel's badges, the programme in large type, "Today 3:30 PM – 6:00 PM · 61 min left · episode · genre", a white
  progress bar while it airs and the description, and the picture on the right; then the grid under "Today" and the
  half-hour marks. Channels sit on tiles (number, logo, name), the cursor's row outlined in red; programmes are dark
  tiles with the title and, under it, the times; the programme under the cursor is a light tile with dark text.
  Reminder and recording marks sit in the cell's corner.
- **Every feature kept:** the groups (and filters, providers, find a programme, catch-up guide, my channels, customise)
  slide in with Left as before ("Always shown" remains an option); scores in the cells, LIVE/NEW/4K badges, catch-up
  marks, dimmed ended programmes, the sports scoreboard header in sports groups, the live preview and its hand-off,
  the NOW line (thinner, can be turned off), the scores ticker, Back walking out, the archive. The details (favourite,
  record, reminder, channel options) open with the Menu or Info key, or with OK on a programme that is not on now, as
  before 0.57.0; 0.57.0's header buttons are gone.
  [TESTED: all app tests, their guide-ready check now the "Live TV" line] Not run on a TV.

Gate: assembleDebug OK · full run 728 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.57.0 (2026-11-22): the guide in three panes, on demand in the profile look

- **Live guide, three glass panels** (the viewer's reference layout): the groups down the left, always shown by
  default (All channels and each group with its channel count, then Filters, Providers when there are several
  playlists, and More: find a programme, catch-up guide, my channels, customise guide; the group shown has a sky
  outline); the live preview and the programme card on the right; the grid with the date, Now and the time ruler
  below. The card has **Info**, **Favourite +** and **Record** (Up from the top of the grid; Back returns to the grid;
  not reachable while the header is folded). Focus coming into the guide always lands in the grid. "Folds away while
  browsing" is still offered in Customise guide. The preview takes at most ~42% of the header so the card keeps its
  lines; the header is taller, so about one row fewer fits.
- **Not as in the reference:** no "More" button (Info opens the panel that has every channel option; Record is there
  instead); the app menu stays the slim icon rail shared by every screen; the channel column keeps names beside logos.
- **Movies and TV Shows** in the profiles' look: the hero with the profiles' scrim and larger title, the rating as a
  chip, the shelves' headings, posters with the rating chip and "year · Film/Series" under the title, and the chosen
  entry of the category column as a white pill like the profile tabs. Navigation and focus rules are unchanged.
  [TESTED: ScreenshotTest, all 35 app tests: the guide's Left to the groups, Down to Sports, catch-up guide at the end
  of the list, My channels, the folding option (now set explicitly), OK playing from the grid, Back walking out;
  Movies/TV Shows browsing and Back to the poster opened] Not run on a TV.

Gate: assembleDebug OK · full run 728 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.56.0 (2026-11-21): cinematic profiles, and memory that gives back when asked

### Actor, studio and genre profiles

- **Actor and crew pages** (select someone in a title's Cast or Crew): a full-width hero with their portrait, the
  backdrop of their most popular title, what they are known for, how many titles they have and how many are in the
  viewer's library. **Follow** keeps them in a local list (Room v15 `followed_person`; nothing is sent anywhere).
  **Share** shows their TMDB page as a QR code for a phone, since a TV has no share sheet worth using. Tabs:
  **Overview** (born / died / birthplace card, biography with Read more, Known for, In your library), **Filmography**
  (filters All / Movies / TV shows / Acting / Directing / Writing / Production / Other crew / In library, only those
  with something in them; sort Popular / Newest / Oldest / Rating / Title / In library first; grid or list) and
  **Photos** (TMDB portraits, opened full screen). A title the library has opens its own page; any other title is
  searched for in the sources, as before. Back from a title lands on it again with the tab, filter and sort kept.
- **Library matching**, in order: TMDB id, IMDb id, then exact normalized title + the same year, only when nothing in
  the library contradicts it. No fuzzy matching: a remake (another year) never matches, two films sharing a title and
  year match neither, a series never matches a film. "In library ×2" when several sources have it.
- **Known for** ranks by TMDB vote count within their main department (popularity is what trends this week).
  Talk-show and news appearances (TMDB TV genres 10767 and 10763) are left out of the filmography.
- **Studio pages** (title page → Explore → the studio): TMDB's company details (headquarters, country, parent,
  description) and its most popular films and series, with In-library badges. Films only: TMDB lists networks, not
  companies, for series. **Genre pages** (Explore → a genre): the viewer's films filed under that genre first, then
  TMDB's most popular in it.
- **Not built:** no verified badge, awards, notifications or "similar people": TMDB has no data for them, so none
  is shown. Following has no effect beyond the label and the stored list yet (no row of followed people, no alerts).
  The on-demand screens were not restyled to the profile look.
  [TESTED: TmdbPeopleTest (one-request person page, roles and departments, talk shows dropped, company, discover,
  genres); PeopleTest (matching order, remakes and ambiguous titles never match, credits merged per title, filters,
  sorts, Known for, studio/genre matching and genre gathering); ProfileTextTest (birth line and age);
  MigrationTest v14→v15 and the full chain; ScreenshotTest against a TMDB stand-in on the demo server: from Sintel's
  cast to the actor page with Follow first, badges, Read more, Follow, Down to the tabs, Filmography, the In library
  filter by D-pad, a title opened and Back landing on it, then the studio and genre pages] Nothing was tried against
  the real TMDB in this environment. Not run on a TV.

### Memory

- **Trim when Android asks:** the app maps `onTrimMemory`/`onLowMemory` to four levels and passes them to every
  rebuildable cache: the guide's programme panels, library catalogue pages (and, in the background, whole pools),
  skip-segment answers, sports data and Fan View, Custom TV lineups and the profiles' library index. Each is rebuilt
  on next use. Coil already trims its own image cache on these callbacks, so the app does not do it twice. Nothing
  that is playing is touched.
- **Bounded maps:** caches that grew for the life of the process now keep the most recently used entries only
  (guide panels 300, catalogue pages 96, skip segments 200).
- **Diagnostics → Memory:** measured values only, read when the screen opens or on Refresh: Java heap (used of max),
  native heap, total PSS and graphics as Android reports them, the image memory cache (used of max), the image disk
  cache and the database (marked as storage, not RAM), the number of live players, and the last memory pressure
  Android reported. **Free memory now** runs the background-level trim and clears the image memory cache.
- **Not built:** a slimmer row model for very large "All channels" lists, a cap on Details → Details hops, a rule
  that pauses previews while a trailer plays, and any image-size policy beyond Coil's own. No on-device profiling or
  heap dumps were taken (no TV here), so no limit was tuned from measurements and no saving is claimed.
  [TESTED: MemoryTest (level mapping, LRU bound, trims reach every registered cache); MemoryDiagnosticsTest (a
  snapshot reads real values, storage kept apart from RAM, Free memory now trims); SubtitleShiftTest checks the live
  player count] Not run on a TV.

Gate: assembleDebug OK · full run 728 test results, 1 failure (design rule: two colour literals in the profile components), fixed with theme tokens and DesignRulesTest, design-system and details tests rerun green · lint clean (all modules) · signed release rebuilt after the fix, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.55.0 (2026-11-21): torrent streams through your own debrid account

- **Debrid services:** Real-Debrid, TorBox and Premiumize, each with the viewer's own key (Settings → API keys, kept
  in the vault; with several keys, Real-Debrid, then TorBox, then Premiumize is used). Add-on streams that are
  torrents ("Debrid required") play through that account: the service fetches the file and returns an https link
  that the normal player opens. MagStrem never downloads or shares torrents itself.
- **Asked every time:** choosing such a stream asks "Play with <service>?", because it adds the torrent to the
  viewer's list there. Without a key, the title page explains where to add one.
- **Cached:** TorBox and Premiumize can say which torrents they already have; those streams show a **Cached** badge.
  Real-Debrid disabled its cache check upstream, so it cannot be told in advance: a torrent it does not have yet is
  reported as "fetching (x %), try again later" and stays in the viewer's Real-Debrid list. Premiumize adds an
  uncached torrent to the viewer's transfers and says so.
- **File choice:** the file the add-on named, else its file index, else the largest video file.
- **Privacy:** keys, hashes and links are never logged or printed; the add-on stream keeps only a validated hash.
  TorBox's download-link call takes the key as a URL parameter (its API's design); it goes over https only and is
  never logged.
  [TESTED: DebridTest against a mock server — hash validation and file choice; Real-Debrid add/select/wait/
  unrestrict with the token only in the header, "fetching" and refused-token messages; TorBox batch cache check,
  create/list/requestdl, refused key, not ready; Premiumize cache check, direct links, transfer added when not cached;
  the repository's key choice, no-key message (nothing sent), invalid hash; AddonsTest keeps the hash and never prints
  it] The title-page dialog and settings cards are not exercised by an automated test (the demo add-on offers no
  torrents). Nothing was tried against the real services (no accounts here). Not run on a TV.

Gate: assembleDebug OK · full run 715 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.54.0 (2026-11-21): Custom TV — channels made from your film library

- **My channels** (Live guide → groups column → My channels): make a channel from a genre of your film library or a
  word in the title (e.g. "Christmas"). Each channel loops its films end to end on a fixed schedule that starts when
  it is made; the order is a shuffle fixed for the channel. The list shows what is on; the detail shows the film on
  now with its times and the next six. Delete removes it. Room v14 table `custom_channel` stores only the recipe and
  the start time; the schedule is computed (nothing grows over time).
- **Watching** opens the on-demand player tuned like live TV: the scheduled film starts at the point the schedule is
  at, and when it ends the next one comes on. A line in the player says the channel and what is next. Films whose
  source gives no running time count as 100 minutes and the times are marked approximate. Channel viewing adds
  nothing to Continue Watching and sends no scrobbles. Channels always use the standard player.
- **Not built:** custom channels are not rows in the guide grid itself (they are a list beside it), folder recipes
  have no picker in the UI yet (the data layer supports them), and series/episodes are not used (films only).
  [TESTED: CustomScheduleTest (slot and offset, loops before/after the start, back-to-back guide slots, fixed shuffle);
  CustomTvRepositoryTest (create, lineup of playable titles, mid-film tune-in, keyword, rename, delete, empty
  recipe); MigrationTest v13→v14 and the full chain; ScreenshotTest: My channels from the guide shows the channel on
  air with what follows, and the New channel form] Playing a channel's film was not exercised by a test (the test
  harness cannot play the demo films). Not run on a TV.

Gate: assembleDebug OK · full run 708 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.53.0 (2026-11-21): subtitles found and timed on the TV, a keyboard for the remote

- **Subtitle timing without rebuffering:** the player's text renderer is wrapped (Media3 `ForwardingRenderer`) and
  rendered at the playback position minus the offset, so cues move later or earlier at once, for embedded and
  sideloaded tracks alike (±60 s; earlier works as far as subtitles are buffered ahead). It replaces the old shifted
  file copies, which re-prepared the stream. [TESTED: SubtitleShiftTest on a real ExoPlayer: a line due at 3 s shows at
  ~3 s, ~5 s with +2 s and ~1 s with −2 s; changing the offset mid-play makes no request and keeps the player]
- **Live player:** with subtitles on, a "CC sync" pill opens Earlier −0.5 s / Later +0.5 s / Reset.
- **Find subtitles (on demand):** searches OpenSubtitles.com with the viewer's own API key (Settings → API keys; vault,
  never logged), in the subtitle language set (else the TV's) or all languages: films by TMDB or IMDb id, episodes by
  show title and numbers. The list shows language, release, downloads, fps, SDH, trusted; OK downloads it
  (`POST /download`, then the temporary https link) and adds it to the playing title (one short rebuffer for the
  new track). Files are cached by file id, so picking one again uses no download. A free key without signing in allows
  5 downloads a day per IP (OpenSubtitles' rule; the limit and reset time are shown). No account sign-in is built.
  [TESTED: OpenSubtitlesTest against a mock server: parameters, parsing, headers, download, cache, no-key / refused /
  limit messages] The panel itself is not exercised by an automated test, and nothing was tried against the real
  service (no key here).
- **D-pad keyboard:** setup wizard, Add playlist and API key fields no longer open the TV's keyboard. OK on a field
  opens a keyboard under it: digits, letters (shift), symbols, an address row (http://, https://, www., .com, .net, /,
  :, ?) for addresses, Show/Hide for passwords, Space, Delete, Clear, Done, and "TV keyboard" to use the system one
  (voice, phone remote apps). Back closes it and returns to the field. There is no Wi-Fi screen in the app (Android TV
  owns Wi-Fi settings), so none was changed. [TESTED: DpadKeyboardModelTest; ScreenshotTest: typing in the setup
  address field with the D-pad, the TV's keyboard stays hidden, Back returns to the field] Not used on a TV.

Gate: assembleDebug OK · full run 701 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.52.0 (2026-11-21): recording without a second connection

- **Record in the live player** now writes the file from the bytes the player already reads: the player's own
  upstream is wrapped in a pass-through tap (`TapDataSource`, installed when a direct live stream is prepared) and
  Record only attaches a file to it. No request, no second player, no re-prepare. Writing happens on its own thread
  through a bounded queue (2 MB); if the storage cannot keep up for 250 ms, or a write fails (disk full, drive
  removed), the recording stops there, is kept, and is marked "Incomplete: …"; playback is never held up. MPEG-TS files
  start on a packet boundary; the duration comes from the stream's own timestamps.
- **When it ends:** at the programme's end (an hour without a guide), "Stop recording" (the Record pill toggles), Stop
  in Recordings, changing channel, or leaving the player. Handing the picture back to the guide preview keeps it
  recording. A recording left by an app that was stopped is closed as interrupted on the next start.
- **On screen:** a small "● REC 0:42" mark at the top right while recording; notices when it starts and how it ended.
- **Room v13:** `recording.mode` (CONNECTION | TAP). The DVR engine, the scheduler and the connection-conflict check
  only see CONNECTION rows, so a player recording never opens a request of its own.
- **Not tapped (falls back to the DVR with its own connection, with the warning):** HLS/DASH, DRM, archive/catch-up
  and disk-cached streams. Scheduled recordings while nothing plays still use one connection (then the only one).
  Watching a channel that a scheduled recording is already downloading still opens a second stream (not addressed).
  No user-picked (SAF) folder yet: storage choices are unchanged.
  [TESTED: TapSinkTest (order, bounded peak, overflow, write error, double close, reason keeps queued bytes);
  TapRecordingTest on a real ExoPlayer and a counting server (one request before, during and after recording;
  file is an in-order run of the stream starting on a TS packet with every 188-byte sync intact; channel change and
  release end it; a failing file ends it as incomplete while playback carries on; HLS not tapped);
  RecordingRepositoryTest (no engine request, PTS duration, stop from Recordings, incomplete, interrupted);
  MigrationTest v12→v13 and the full chain; ScreenshotTest: Record in the player shows REC, opens no second
  connection, Stop ends it] Not run on a TV or against a real provider.

Gate: assembleDebug OK · full run 687 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.51.0 (2026-11-21): cinematic, adaptive guide header

- **Header:** the live preview in a rounded 16:9 window on the left (the programme's artwork, or the channel's logo,
  while nothing plays; LIVE badge when airing) and a glass card beside it: channel logo and the programme in large
  type; channel, episode and badges; two lines of description; start, a progress line, end and time left. The clock
  left the header: the ruler now shows the day ("Fri, Nov 20") beside Now, and the NOW pill shows the time.
- **Adaptive:** in a sports group (a group named like a sport, or the Live sport filter) the card splits: the
  programme on the left, LIVE NOW on the right (score pills of the games on the viewer's channels, with the channel)
  and UP NEXT (today's next kick-offs, when sports data is on).
- **Density kept:** the header is 168 dp open (18 dp more than before) and folds to its title line (64 dp) on the
  first move in the grid, as before: ten channel rows while browsing at 1080p. The preview's width folds away with it.
- **Focus:** the focused programme cell has a soft blue glow (three widening bands drawn outside its clip, no blur)
  on top of the ring, shadow and lift. "Providers" heads the playlists in the groups column, with channel counts.
  [TESTED: ScreenshotTest renders of the open header, the folded header on ESPN (ten rows), and a sports group's
  scoreboard header and back to the plain one] Not seen on a TV.

Gate: assembleDebug OK · full run 673 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.50.0 (2026-11-19): backup sources, Fix channel, MultiView filters, Highlights, DNS resolver

- **Backup sources (live TV):** when the stream playing fails (HTTP 404/403, timeout) or stalls (rebuffering 8 s
  after it had played, a first load that has not started after 12 s, reconnecting for 10 s), the player tries an
  untried version of the same channel in the same playlist, then the same channel in another of the viewer's
  playlists (same tvg-id or name), and says "Switched to backup source". Same player and screen; each stream is
  tried once per zap, so it never loops; with nothing left, the error stays. [TESTED: BackupSourcesTest;
  ScreenshotTest backup walk: the main playlist's stream answers 404, the backup playlist's copy of the same channel
  is opened from inside the player and the notice shows] Not seen against a real provider outage.
- **Fix channel (Sports):** the match page has "Fix channel": a list of every channel; the choice is kept for one
  team's games or the whole league (Room v12, table sports_channel_override, per profile, keyed by playlist and the
  channel's stable id). It comes before the matcher everywhere (the match page's channels, the hub, the player's score
  overlay); "Use the suggested channels again" forgets it. [TESTED: MigrationTest v11→v12 and the full chain;
  SportsRepositoryTest (saved in Room, wins on the next load with a new repository, overlay follows, clearing restores
  the matcher); ScreenshotTest fix-channel walk]
- **MultiView picker filters:** Recent (last 15 watched), Sports (channels with a live game now), All channels, as
  chips above the lists; Sports is chosen when games are on. [TESTED: MultiViewPickingTest; multiview walk]
- **Highlights (Sports hub chip):** one grid from two sources, newest first, each card badged. YouTube: searched with
  the viewer's own YouTube Data API key (Settings → API keys, kept in the key vault; none built in) for today's and
  yesterday's finished games, 5 games at most, answers kept 30 minutes (100 quota units per search); the video opens in
  the TV's YouTube app or browser (the app has no web view and plays no YouTube itself). Add-ons: titles of catalogs
  whose name says sports, highlights or replays, played in the app's own player. Either source failing leaves the
  other. [TESTED: HighlightsTest (YouTube answer, catalog choice, merge order, routing); ScreenshotTest highlights
  render with a demo add-on and a stand-in for YouTube's search] Not run against YouTube itself.
- **DNS resolver** (Settings → Playback → Network): System default, Cloudflare or Google, the public ones over HTTPS
  with the app's existing HTTP client (no new library), at their fixed addresses. Every request uses it, live and
  on-demand streams included (the players share the client). Applied at once: remembered answers and idle connections
  are dropped, so Retry re-resolves. When the chosen resolver cannot answer, the system's does; with System default no
  hostname goes to a third party. "Test DNS resolution" looks up example.com and says which resolver answered.
  [TESTED: SwitchableDnsTest (custom answers when the system fails with UnknownHostException, system answers when
  the custom one fails, nothing sent to a public resolver on System default, DNS-JSON parsing, the request shape
  against a local server, switching drops cached answers)] Not tried on a network that blocks DNS.

Gate: assembleDebug OK · full run 672 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.49.0 (2026-11-19): three-pane catch-up guide

- **Catch-up guide**, opened from the end of the guide's group list ("Catch-up guide") or a catch-up channel's details
  panel (on that channel). Three glass panes: the channels with an archive (any of their versions) across the
  viewer's playlists with their archive length (30 %); the chosen day's programmes (45 %: start time in tabular
  figures, title, a replay mark on aired programmes still in the archive, LIVE on the one airing, older or future
  ones quieter; today's list goes on under a "Tomorrow" divider when the guide has tomorrow); the last seven days
  (Today highlighted) and a card for the programme under the cursor (title, times and length, up to four lines of
  description, up to three genre tags). Right and Left move between panes; moving along the channels or the days
  changes the middle list while the cursor stays put. OK on an aired programme plays it from the archive (any
  version whose archive covers it), on the programme airing now plays the channel live; for older or future ones it
  says why not. Days are calendar days in the TV's zone (a daylight-saving day stays one day).
  [TESTED: CatchupDayTest (days, past day filter, today running into tomorrow, landing on now, no archive, a 25-hour
  day); ScreenshotTest catch-up walk (opens on BBC One, Right lands on the programme on now, Up to a replay, Right to
  the rail on Today, Down to Yesterday keeps the cursor on the rail and changes the list, Left back, OK plays from the
  archive)] The demo guide has only today's listings, so the renders show an empty Yesterday and no Tomorrow divider;
  the divider is covered by the unit test only.

Gate: assembleDebug OK · full run 655 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.48.0 (2026-11-19): recent channels in the player

- **Recent channels row** at the bottom of the player controls, under the pills: a "TV Guide" card first, then the
  last 15 channels watched (the one playing left out), most recent first. 16:9 glass cards, 180 × 101 dp, 12 dp
  corners: logo, channel number in a pill (tabular figures), name, the programme on now (from the guide, looked up per
  playlist off the main thread, refreshed each minute) and a 2 dp progress line. Down from the pills enters the row,
  Up returns; OK tunes the channel in place (same player, same screen); OK on TV Guide opens the guide. The centre
  play/pause now rises above the controls when they are this tall, instead of sitting over the progress bar.
  [TESTED: RepositoryIntegrationTest (20 channels watched in a shuffled order: 15 kept, newest first, a re-watch moves
  to the front); ScreenshotTest recent-channels walk (Down to TV Guide, Up back to the pills, Right to ESPN, OK tunes
  it without leaving the player)]

Gate: assembleDebug OK · full run 649 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.47.0 (2026-11-19): guide polish, catch-up controls

- **Guide header:** the faded channel-logo watermark is gone (the right side shows the programme's own artwork, or the
  live preview, or nothing). Left: the channel's logo (48 dp) and name; middle: the programme, its times, progress and
  description; right: a date and time pill. It folds to its title line on the first move inside the grid and opens
  again when the categories take the focus.
- **Guide cells:** unfocused cells are a 40 % elevated surface; the focused one is opaque and a little brighter, with
  a 2 dp primary ring, an elevation-8 shadow and a 2 % lift, in every theme (no light fill box any more). Titles are
  bold; the focused title is pure white. Ended programmes are dimmed by the theme's dim alpha (0.4 to 0.42 in the
  presets). The 2 dp progress bar on the programme on now ends exactly under the NOW line.
- **NOW line:** a crisp 2 dp line over a soft glow with a glowing dot at the top (the "NOW" box over the first row is
  gone); the current time sits in a pill in the time ruler above it. 1 dp half-hour lines run through the grid.
- **Score pill:** dark translucent pill, red live dot, score in tabular figures, clock in a quieter white. **Ticker:**
  36 dp high, the label inside the title-safe margin, tabular score digits, taller dividers between games.
- **Catch-up controls:** amber CATCH-UP badge and a "−1h 12m from live" badge; programme start–end; elapsed over
  length ("19:34 / 30:00"); a 4 dp timeline with start and end times under it, time left between them, a glowing
  thumb and a time tooltip over the target while scrubbing; the description under it; back 30 s / play-pause /
  forward 30 s in the middle, Start over on the left, Jump to live on the far right, hidden at the live edge of a
  programme still on air. Scrub thumbnails were not added (archive streams give no thumbnail track). [TESTED:
  CatchupClockTest (30-minute programme, delay, live edge); ScreenshotTest catch-up walk asserts the badges, Jump to
  live and elapsed/length on an ended programme; guide polish render]

Gate: assembleDebug OK · full run 647 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.46.0 (2026-11-19): skip intro/credits, software audio switch, "Because you watched", typo-tolerant search

- **Skip intro / recap / credits / preview** in the on-demand player, from TheIntroDB (its real v4 format: arrays of
  start/end in ms, either open), looked up once per title by TMDB or IMDb id (episodes by series id, season, number)
  once the duration is known. A "Skip intro · OK" pill bottom right while the playhead is in a segment; OK jumps to its
  end (with the controls up it is a button among them). Setting on by default. [TESTED: IntroDbClientTest (documented
  example answer, open ends, active window, request shape, 404, no id means no request)] Not walked in the UI tests:
  the demo films have no TMDB/IMDb ids (and tests never reach the internet). Not seen against the live service.
- **Software audio decoder switch** (Settings → Decoding): FFmpeg audio was already the fallback after the TV's own
  decoders; the switch removes only that renderer. [TESTED: FfmpegIntegrationTest renderer list both ways] No AC-3
  stream was played on a TV without AC-3 here.
- **OMDb ratings:** already on the title page (IMDb, Rotten Tomatoes critics, Metacritic, only what a source gave, the
  user's own OMDb key over https, TMDB when there is none); unchanged.
- **"Because you watched <title>"** row on Home: the largest group of recommendations with that reason (two or more);
  none without watch history. [TESTED: BecauseYouWatchedTest]
- **Typo-tolerant search:** when nothing matches as typed, close spellings by edit distance (Avatr → Avatar, Spidrman →
  Spider-Man), labelled as such. [TESTED: TypoMatchTest, search walk Disnay → Disney Channel]

Gate: assembleDebug OK · full run 643 test results, 0 failures · lint clean (all modules) · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.45.0 (2026-11-19): sources across playlists, reconnect on network return, update check, TV-to-TV transfer

- **Sources:** when another of the viewer's playlists carries the channel playing (same normalized name or tvg-id), a
  "Sources" pill lists each playlist's version; OK re-tunes in place, same player and screen. [TESTED: ScreenshotTest
  sources walk, two playlists, switched twice without leaving the player]
- **Reconnect:** the live player now also listens for the network coming back (Wi-Fi/Ethernet reconnect, waking from
  standby onto a network) and reopens a stream that is retrying or failed on the network at once, with a fresh retry
  budget. Already there: stall detection and reopen, a quality step-down after repeated stalls, four retries with
  backoff (about 0.5, 1, 2, 4 s) and a Retry button after that. [TESTED: ReconnectTest, PlaybackStressTest]
  Not done: re-resolving a playlist entry's address on retry (only matters for addresses with expiring tokens).
- **Updates:** Settings → About shows what a background check of the project's public release feed found (once,
  20 s after launch; one unauthenticated GET). A newer version is offered as its release page in a QR code for a phone;
  the TV never downloads or installs anything (no install permission). The repository is private today, so the feed
  answers 404 and About says there is no public release feed. [TESTED: UpdateCheckerTest]
- **Transfer to another TV** (Settings → Backup & keys): the sending TV encrypts its playlists (with logins), guide
  addresses, profiles, favourites/hidden channels and settings under a one-time 8-character code (AES-GCM, PBKDF2 210k,
  as backups) and offers them on the local network for 5 minutes or 3 downloads; the receiving TV types the address
  and the code. API keys from the vault are never included; the code is only shown on screen. TVs have no camera, so
  there is no QR scanning. [TESTED: BackupRepositoryTest transfer round trip on localhost: wrong code refused, keys absent
  from payload and wire, logins restored, offer gone after its downloads] Not run between two real TVs.

Gate: assembleDebug OK · full run 633 test results, 0 failures · lint: one error (the player library's manifest lacked ACCESS_NETWORK_STATE for the network callback; the app already declares it), fixed and the full lint re-run clean · signed release rebuilt, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.44.0 (2026-11-19): player controls redesign

- **Info banner:** channel logo (48 dp tile), channel name and number, the programme (one line), times, and its
  description (two lines, muted) on the left; on the right a LIVE badge with a breathing dot (alpha in the graphics
  layer) or Paused, and the stream's badges from what the decoder reports: picture class (4K / FHD / HD / SD), the HDR
  format, the frame rate. A value not reported is left out. 48 dp from the sides. [TESTED: OsdLookTest, 08-player-hud]
- **Centre controls (zone 1):** one large play/pause in the middle with −30 s / +30 s either side; OK toggles, Left /
  Right on it skip (when the timeshift buffer allows), Down goes to the pills, Up from the pills comes back. It fades
  after 3 s without a key while playing (alpha and a small slide in the graphics layer, 150 ms) and keeps focus, so OK
  still pauses at once. The controls open on it. [TESTED: player walk: open on play/pause, Down to Guide, Up back]
- **Timeline and pills (zone 2):** 4 dp progress with start, end and "Next"; while rewound, Go live leads the pills.
  Back with the controls up hides them; the player stays. [TESTED: player walk]
- **OK while watching** (Settings): "Channel list" (default, as before) or "Pause / play" with nothing on screen.
  [TESTED: PlayerKeyMapTest]
- The video surface is its own composable under the overlays; showing or hiding the controls changes overlay state
  only (AnimatedVisibility and graphics-layer alpha), not the surface.

Gate: assembleDebug OK · full run 627 test results, 0 failures · lint clean · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.43.0 (2026-11-19): Home cards, guide header and grid polish, MultiView picker

- **Home, Recent channels overlap (user report):** on cards without artwork the logo had a fixed 80 dp slot measured from
  the top while the title was pinned to the bottom, so a two-line title ran over the logo on short cards. The card is a
  column now: badges, the logo / crests / initials in the room left, a one-line title, the category or programme and a
  2 dp progress line, on a dark accent gradient. Home rows sit 24 dp apart; the list ends 80 dp clear of the bottom.
  Neutral team crests turn dark on a light focused card. [TESTED: ScreenshotTest main screens]
- **Ticker:** already one strip in the app shell for every screen (content padded above it), scrolled with a graphics-
  layer translation; now a solid elevated surface with a hairline on top, 40 dp.
- **Guide header:** 150 dp, folding to its title line (64 dp) once the cursor goes two rows down or the grid scrolls;
  the fold animates in the layout and graphics layers. The local-fallback notice is a slim translucent pill
  ("Placeholder guide · Check guide source") that takes focus and opens the guide source. [TESTED: guide-without-data walk]
- **Guide grid:** the now line has a soft glow and a NOW tab; the programme on now has a 2 dp progress bar; ended
  programmes stay dimmed in the graphics layer; the focused cell keeps its ring and lift. The grid stays a lazy column of
  rows with one focus node (no nested lazy grids).
- **MultiView picker:** a glass panel on the right 42 % (the windows keep playing), a groups rail and the group's channels
  (number pill, logo, name, UHD/HDR badges from the name); Left/Right between them, Left on the groups or Back closes.
  [TESTED: MultiViewPickingTest, ScreenshotTest multiview picker walk]

Gate: assembleDebug OK · full run 625 test results, 1 failure (the home D-pad walk waited for a row title that the wider row spacing now leaves below the screen; the wait was fixed and the ScreenshotTest class re-run: 22 of 22 pass) · lint clean · signed release built, verify-release PASS, every Hilt ViewModel present in the release mapping. Not run on a TV.

## 0.42.0 (2026-11-19): guide navigation fixes, side-panel channel list redesign

- **Guide, Left on catch-up channels:** Left from the programme on now goes to the categories; it no longer walks back
  through days of archive. The archive is a mode entered on purpose ("Earlier programmes" in the details panel, or the
  rewind key) and left with Back or Play; outside it, moving up or down never lands the cursor on a programme that has
  ended. [TESTED: ScreenshotTest catch-up walk]
- **Guide, Back:** walks up the screen and is always consumed inside the guide: panels/details close, the archive
  returns to now, the grid moves to the categories, and only Back on the categories leaves the guide. [TESTED: same walk]
- **Player channel list, missing programme info:** the info card uses the guide grid's own lookup for the focused channel
  (the downloaded guide, then an Xtream panel's own listing), else the grid's placeholder block; "No programme
  information" is gone. [TESTED: player walk asserts the guide's programme on the card]
- **Player channel list, new look:** one drawn scrim (groups 95 %, channels 85 %, picture 20 %), 48 dp safe sides; groups
  with a glass focus, 1.05 lift, an accent bar and right-aligned tabular counts; channel rows on elevated cards (40 %,
  80 % focused) with a monospaced number pill, a logo tile and a clock icon for catch-up; a glass info card with the
  channel, programme, a "No guide data" state and a Watch button (Right from a channel, Left back). Text reaches 4.5:1
  over a pure white frame in all six themes. [TESTED: ChannelOverlayContrastTest, ScreenshotTest 07b / 07b2 renders]
- Guide categories: secondary text when idle, accent when shown, 14 sp, tabular counts.

Gate: assembleDebug OK · full run 622 test results, 0 failures · lint clean · signed release built, verify-release PASS (16 KB alignment, native parsers for both ABIs), every Hilt ViewModel present in the release mapping. Not run on a TV.



Details: [`NATIVE.md`](NATIVE.md).

- UTF-8 M3U playlists and UTF-8/ASCII XMLTV guides are read by a Rust library (`libmagstrem_core.so`, arm64-v8a and
  armeabi-v7a, 16 KB pages) through JNI; it pulls the input in 64 KB chunks and returns flat batches, so memory stays
  bounded. Any other charset, a missing or mismatched library, or a failure inside it uses the Kotlin parsers (renamed
  `KotlinM3uParser` / `KotlinXmltvParser`), which stay in the app. Playback is unchanged (ExoPlayer). [TESTED:
  NativeBridgeTest, 15 Rust unit tests, every playlist and guide test run on both engines (`test` and
  `testKotlinParsers`, the latter with the library deliberately unloadable), NativeParityTest (400 random playlists,
  300 random guides, identical results)]
- Host timings: playlist 63 → 57 ms (1.1×), guide 556 → 255 ms (2.2×). The Performance check now times both readers on
  the TV. [no TV results yet]
- CI installs Rust 1.97.0, the Android targets, cargo-ndk 4.1.2 and NDK 29.0.14206865; verify-release.sh fails a release
  without the library for both ABIs.

Gate: assembleDebug OK · full run 621 test results (the 25 parser tests counted twice, once per engine), 0 failures · 15 Rust tests pass · lint clean · signed release built, verify-release PASS (16 KB alignment, libmagstrem_core.so for both ABIs), every Hilt ViewModel present in the release mapping. Native parsing has not been run on a TV.

## 0.40.0 (2026-11-18): on-device performance check

- **Settings → About → Performance check** (all builds): reads a made-up playlist and XMLTV guide with the app's own
  parsers, then again through a refresh's own batching into a scratch database, and reports time, items per second,
  peak heap, GC count and blocking time, and main-thread frames (slow, worst) per stage, plus the device's facts.
  Quick (10,000 channels, 30,000 programmes) or Full (a 100,001-line M3U, about 57 MB of XMLTV). Saved as a text file
  in the app's files folder; nothing sent. Answers whether parsing is worth moving to native code before any is added.
  [TESTED: PerformanceCheckTest (every entry read and stored, scratch database and inputs removed), ScreenshotTest
  performance check walk; no TV results yet]
- The playlist and programme row mapping are shared top-level functions now (the check measures the same work).

Gate: assembleDebug OK · full run 584 unit and Robolectric tests, 0 failures · lint clean · signed release built, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. The check has not been run on a TV.

## 0.39.1 (2026-11-18): team logos on the score bug and in the guide

- The player's score bug shows both teams' crests beside "HOME 17 – 14 AWAY"; the guide's live score pills show them
  in cells wide enough. The logo is the source's own, else TheSportsDB's badge (`TeamLogoResolver`, the viewer's key,
  kept in Room), resolved for the games the live board places on channels and once per game for the score bug.
  Without a logo, the crest is the team's monogram in its own colour from the data. [TESTED: ScreenshotTest main
  screens (03-guide, 08-player-hud) and fan view walk; logo images not loaded in tests (no network), renders show the
  coloured monograms]

Gate: assembleDebug OK · full run 582 unit and Robolectric tests, 0 failures · lint clean · signed release built, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. Logo images loading not checked on a device.

## 0.39.0 (2026-11-18): Fan View colours, resilience, simulation, logos

Details: [`FAN_VIEW.md`](FAN_VIEW.md).

- **Real team colours** from ESPN (`team.color` / `alternateColor`) on the scorebug, win probability, players and
  pictures; fallbacks to theme accents, the away team's second colour when the two clash, outlines for colours too
  dark or pale for their surface. The fixed palette is gone. [TESTED: TeamColorsTest, EspnDetailTest, render of the
  recorded Lakers at Pistons game]
- **Hardened ESPN parsing**: unknown fields ignored, the summary mapping wrapped, `LiveGameFeed.Unavailable` with a
  clean "Live stats temporarily unavailable" notice. [TESTED: EspnResilienceTest, SportsDataProviderTest, FanViewTest]
- **Simulate Live Sports Data** under Settings → Developer options, debug builds only: a made-up game on every
  channel, a new pitch every 5 s. [TESTED: DeveloperOptionsTest, app walk]
- **Team logos**: the source's own, else TheSportsDB's badge (viewer's key), cached in Room per league + team;
  monogram in the team's colour otherwise. [TESTED: TheSportsDbBadgeTest, TeamLogoResolverTest; logo loading not
  checked on a device]

Gate: assembleDebug OK · full run 582 unit and Robolectric tests: the first run had 1 failure, the no-focus-traps walk finding a real trap (Settings now lists ten areas; the one below the screen edge was laid out with no size at the top left and Left from the rail landed on it): the rail now scrolls; the second run caught the scroll placed inside the rail's focus restorer (Left from a pane no longer returned to the area shown): moved outside; third run 582 tests, 0 failures · lint clean · signed release built, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. Not checked on a device: team logos loading (no network in tests, renders show the monogram), the TheSportsDB fallback against the live service, the Developer options area on a TV.

## 0.38.0 (2026-11-18): Fan View

Details: [`FAN_VIEW.md`](FAN_VIEW.md).

- **Game matching** from the programme on now (both teams must match one live game), cached per programme; no match,
  no Fan View. [TESTED: SportsMatcherTest]
- **SportsDataProvider** with a live implementation (ESPN via the repository, 15 s while live, stops when over) and a
  mock (10 s). **Baseball from ESPN's play-by-play**: count, outs, runners, matchup with box-score lines, pitches,
  spray chart. [TESTED: SportsDataProviderTest, EspnBaseballTest on a recorded 2025 World Series game]
- **Split player**: picture 65 % or 70 % top left (same surface, resized once), panels beside and under it; focus
  zones, Back to the picture then out of Fan View, never out of the player. [TESTED: FanViewTest, ScreenshotTest
  fan view walk with real ESPN data]
- **Panels**: score, team tabs, field on one canvas (drawWithCache, draw-phase reads), chips that point at the field,
  strike zone and matchup, win probability (draw-phase animation), players. [TESTED: FanViewTest renders, Compose
  compiler report: all Fan View composables skippable]
- **NFL, NBA, NHL**: drive chart on a football field (line of scrimmage, line to gain, snaps as hops), shot chart on a
  full court, shot map on a rink; chips and a focusable list of snaps or shots for each, game card and box-score
  lines per sport. [TESTED: EspnFanDataTest on three games recorded 2026-11-08, FanViewTest renders 44–46 and a
  ten-snap isolation run]
- **Activation**: offer note, controls button, green key (remappable, also a remote-button action), auto-open and split
  settings, hidden in Spoiler-free. [TESTED: PlayerKeyMapTest, walk test]
- **Not measured**: the brief's macrobenchmark (no TV or emulator here); no frame numbers are claimed.

Gate: assembleDebug OK · first full run 555 unit and Robolectric tests, 3 failures: two design rules (colour literals in the Fan View pictures, now `SportsPalette` tokens in the theme file; yard numbers at 10 sp, now 12) and the player walk asserting a team name the generic panel used to show (it now checks the NBA shot chart drawn from the recorded game) · second run: the Gradle daemon was killed for memory (leftover Kotlin compile daemons), test step rerun alone on a fresh daemon: 555 tests, 0 failures · lint clean · signed release built, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. Not run on a TV: no macrobenchmark or frame numbers; Fan View for NFL, NBA and NHL checked on recorded games and hand-built states, not on a game followed live.

## 0.37.0 (2026-11-18): the rest of the integrations list

Details: [`INTEGRATIONS.md`](INTEGRATIONS.md).

- **Row editor** per tab: move, hide, merge add-on catalog rows into a named row (interleaved, each title once),
  unmerge, reset. [TESTED: RowLayoutTest, BrowseRowsTest, ScreenshotTest title page extras]
- **Add-on order of preference** (Earlier / Later): section order on title pages, tie-break between equal streams,
  default catalog row order. [TESTED: SourceGroupsTest, MediaRepositoriesTest]
- **Test stream** on a source: reachability, first-byte time, file kind from its bytes, seek support, speed against the
  file's bitrate; never the address. [TESTED: StreamCheckerTest, ScreenshotTest]
- **TMDB invitation** on Movies / TV Shows after setup, below the second shelf; Not now is final. **Only playable**
  remembered. [TESTED: BrowseRowsTest, MediaRepositoriesTest, ScreenshotTest]
- **Catalog pages kept on the TV** (Room v11 `catalog_page`, titles only): instant rows after a restart, stored copy
  when the add-on is down (up to a week). [TESTED: MigrationTest 10→11 and full chain, MediaRepositoriesTest]
- **Trailers with sound**: source trailer files in a title-page panel, YouTube ones handed to the YouTube app;
  ducked focus on expand, other playback at 15% (not paused), restore on collapse, session mute, Audio busy, setting
  on by default. [TESTED: TrailerAudioTest (focus, duck, collapse, session mute, refused focus, focus loss),
  AddonsTest trailers, ScreenshotTest]
- **Fixed**: on title pages the debrid explanation and the "no browser" note only appeared while an episode's sources
  drawer was open (a misplaced brace in 0.36.0); the header's buttons now wrap instead of squeezing one to an icon.
- **Not device-verified**: trailer playback and ducking on a real TV, the YouTube hand-off, the stream test against
  real servers.

Gate: assembleDebug OK · full run 533 unit and Robolectric tests, 5 failures: 4 stale debug KSP (Hilt view models not generated; regenerated, rerun green), 1 timing race in the TV Shows walk (the shows row can arrive after the hero under load; the test now waits for it, as a viewer would) · ScreenshotTest 18/18 and RemoteNavigationTest 6/6 on rerun · lint clean after one fix (byte-order marks written as escapes in the stream check) · signed release built, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. Trailer playback, ducking, the YouTube hand-off and stream tests against real servers not run on a device.

## 0.36.0 (2026-11-18): keys from your phone, add-on catalogs as rows, stream playability

Details: [`INTEGRATIONS.md`](INTEGRATIONS.md).

- **One entry screen** for the TMDB key, the SpatialPosters server and Stremio add-ons: Phone (QR to a one-time
  pairing page served on the TV's LAN address only; 128-bit token, one value, 4 KB cap, three tries, 5 min), Paste,
  Type it (masked, 10 s reveal, no autocorrect). Checked before saving; Invalid clears, Unreachable keeps with Retry.
  Saved into the existing stores (no second vault). [TESTED: PairingServerTest, IntegrationsTest, KeyEntryTest,
  MediaRepositoriesTest (add-on checks), ScreenshotTest key entry]
- **Add-on catalogs as rows**: one row per movie/series catalog on its own tab, credited, paged on scroll, Retry
  and empty tiles, per-row switches. [TESTED: BrowseRowsTest, MediaRepositoriesTest catalog rows]
- **Stream playability**: Direct / Debrid required / Opens externally (YouTube left out), grouped sources with your
  provider first, "Only playable" default, debrid explanation, browser hand-off. [TESTED: AddonsTest,
  StreamPlayabilityTest, SourceGroupsTest]
- **Kept as is, not as the brief described**: TMDB v4 read tokens are accepted (the app already authenticates with
  them; refusing them would break working setups). Stremio catalog pages use the protocol's own `skip=N` path.
- **Not built**: custom merged rows and row reordering; manual add-on stream priority; "Test stream query" in
  Provider Health; first-run TMDB banner; a persisted "only playable" setting (it is per screen, default on);
  Room warm cache for catalogs (memory only, 1 h).

Gate: assembleDebug OK · full run 508 unit and Robolectric tests, 1 failure (the screenshot walk's Sports hub step: the demo ESPN data was shifted to the Eastern date while the hub lists the device's date, so between 00:00 and 05:00 UTC the 23:00Z game fell on the day before; the demo now shifts by the device's date), ScreenshotTest rerun green (17/17) · lint clean · signed release built after regenerating stale release KSP for settings and Live TV, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. QR pairing, phone paste and add-on install not run on a device or with a real phone.

## 0.35.0 (2026-11-17): first-run, refresh, health, crash recovery, voice

Scope decision and v1 definition of done: [`V1_SCOPE.md`](V1_SCOPE.md).

- **Setup wizard** (first launch with no playlist; Home's Add playlist): Xtream / M3U / "I'm not sure" detection from a
  pasted address; MAC portals explained, not attempted; inline errors; real connection test (Xtream sign-in, first
  8 KB of an M3U); optional XMLTV check; saved before import, Retry on failure. [TESTED: PlaylistProbeTest,
  OnboardingTest, ScreenshotTest wizard walk, RemoteNavigationTest]
- **Refresh**: per-playlist interval (Off/3/6/12/24 h, 6 h default), due-only scheduled job, conditional guide
  downloads (ETag / Last-Modified, 304 keeps the guide; full download at least daily), "Updated … ago" / Stale, guide
  "may be out of date". Ingestion keeps its existing write-new-generation + one-transaction swap. [TESTED:
  RepositoryIntegrationTest]
- **Provider Health**: counts from one query per playlist (cached 60 s, no network on open), six-step diagnostics with
  the real error per step, sanitised zip export. [TESTED: RepositoryIntegrationTest]
- **Crash recovery**: cleaned crash log with the last 50 events; one-time "Resume last playback?" after a playback
  crash, never auto-tuned. [TESTED: CrashRecorderTest]
- **Voice**: Search mic and in-player commands (hold Info, or the remote's search key) via the TV's recogniser only;
  hidden without one; no microphone permission; transcripts never logged or stored. [TESTED: VoiceIntentResolverTest
  (29 fixtures), PlayerKeyMapTest, ScreenshotTest voice search]
- **Amendments**: 6a guide cell background and text colours now read at draw time (BasicText ColorProducer);
  6c densities are explicit in Density.kt; 6e Reset writes AppearanceSettings.Default, the first-run value; 6f no
  ViewModel holds Compose state; 6h parallax on by default, layered art only, off on low-memory TVs. [TESTED:
  ParallaxGateTest]
- **Not built**: trailer audio unmute (no trailer panel exists; needs a playable trailer source), per-codec zap and
  macrobenchmark numbers (no device, no benchmark dependency), Stalker portals, local M3U files.

Gate: assembleDebug OK · full run 496 unit and Robolectric tests, 1 failure (a settings D-pad walk that expected Delete right after Refresh; the playlist row now has Auto-refresh between them), test updated and rerun green, plus the pairing-server tests (4) · lint clean after two fixes (API-33 readNBytes, a literal byte-order mark; LocalActivity for reportFullyDrawn) · signed release built, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. Not run on a device.

## 0.34.0 (2026-11-17): Movies and TV Shows as separate tabs

On demand is split into two rail tabs, **Movies** and **TV Shows**. There is still one details screen and one
library repository; nothing was duplicated. There is no stored VOD catalogue (titles come live from each source),
so there is no database migration.

**Classification** (core:model `VodContentClassifier`, deterministic, done where each source is read)
- Rules in order: Xtream endpoint (get_vod_* is a movie, get_series* is a series); the source's own declared type
  (Jellyfin/Emby Type, Plex type, add-on type); M3U markers (series tag, Series / TV Shows group); heuristics
  (season or episode numbers, SxxExx / 1x02 in the name, season folders on shares); otherwise Movie, and the
  default is counted. Every client (Xtream, Jellyfin/Emby, Plex, add-ons, SMB) sets `MediaItem.contentType`
  through it. [TESTED: VodContentClassifierTest, MediaServerClientsTest]
- Settings → Diagnostics shows, per source, how the titles read this session were sorted (movies, shows, and how
  many were movies only by default). [TESTED: VodSortingLinesTest]
- Accuracy against real providers' playlists has **not** been measured: only fixtures and mock servers.

**Typed repository** (core:data `LibraryRepository`)
- `getNewReleases`, `getTopRated`, `getGenres` / `getByGenre`, `getTrending`, `getRandomBatch` per content type,
  all cut from one gathering per tab (every source at once, 12 s each, kept 10 minutes). Rows cannot mix types.
  [TESTED: VodShelvesTest, MediaRepositoriesTest typed accessors]
- Trending is TMDB's weekly trending list matched to titles in your sources (by TMDB id, else title and year).
  Without a TMDB key the row is left out and nothing is sent. [TESTED: MediaRepositoriesTest]
- Random: seeded once per type per session (no SQL random); the same row every time you come back. [TESTED]

**Tabs** (feature:library)
- Two routes, `MoviesRoute` and `TvShowsRoute`: each tab keeps its own back stack, view models, rows and the poster
  opened last. Switching tabs from a title page and back returns to that title page. [TESTED: ScreenshotTest
  "movies and tv shows - each tab keeps its own back stack"]
- Rows: Continue watching, Trending (with TMDB), New releases / New episodes, Top rated, Picks for you, up to four
  genres, In 4K (server-verified), Random. A library too small for any shelf shows All movies / All shows.
  [TESTED: BrowseRowsTest]
- Empty tab: "No movies in this playlist" / "No TV shows in this playlist" with Refresh and Manage sources.
  [TESTED: ScreenshotTest 09c-tv-shows-empty]
- The title page branches on type (seasons and episodes for a series, none for a film). [TESTED: ScreenshotTest
  10b-series-details]
- The remote's on-demand button opens Movies, TV Shows or the tab used last (kept across restarts); set under
  Settings → Media servers. [TESTED: VodTabsTest, MediaRepositoriesTest landing]
- Each media source can be switched off for Movies or for TV Shows (Settings → Media servers); the open tab
  gathers again, the other tab is untouched. [TESTED: MediaRepositoriesTest, ScreenshotTest]

**Search**: chips All / Movies / TV Shows (default All) filter the on-demand results of one search; episodes count
as TV Shows. [TESTED: MediaFilterTest]

**Not done / limits**
- M3U playlists' VOD entries are still channels in Live TV, not titles in Movies or TV Shows.
- Type switches are per media source, not per IPTV playlist (Xtream sources follow their playlist).
- Continue watching and Picks for you are kept on the tabs (filtered by type), beyond the brief's row list.
- No macrobenchmark of tab switching (it would need a new dependency); no device run.
- Live TV and EPG code paths were not changed.

Gate: assembleDebug OK · 470 unit and Robolectric tests, 0 failures (full run), tab and D-pad tests rerun after the lint fix (14 + 6 + 7 pass) · lint clean · signed release built, verify-release PASS (16 KB alignment), every Hilt ViewModel present in the release mapping. Not run on a device.

## 0.33.0 (2026-11-17): themes and the 10-foot design system

The guide-app ergonomics (dense guide, thick focus ring, what is playing marked) as a themeable design system,
plus behaviour borrowed from Apple TV (focus physics, safe area, focus memory, no traps), Netflix (row pinning,
per-row memory, 4 or 6 per row) and YouTube TV (guide density, strong titles). Names are our own: no other
product's name appears in the code or on screen.

**Design system** (core/designsystem)
- `ThemeTokens`: one data class per theme, no defaults; `ActiveTheme` (snapshot state) behind the `MagColors`
  facade, `LocalThemeTokens` for scoped previews. No colour literal outside the token objects (DesignRulesTest).
  [IMPLEMENTED] [TESTED: ThemeRulesTest, DesignRulesTest]
- Focus: `FocusVisualState` (unfocused, focused, pressed, selected, playing, recording) and `FocusSpec`: cards
  1.08×, selected 1.10×, pressed 0.98×, rows and buttons 1.04×; shadow 8/16 dp; ring ≥ 2 dp in the theme colour on
  the frame focus arrives, scale/shadow/ring width over 120 ms ease-out, all in the graphics layer or draw phase.
  Every state changes at least two channels. [TESTED: ThemeRulesTest, FocusEngineTest ring-on-first-frame]
- Type: body and labels Medium or heavier, nothing under 12 sp (46 sizes raised), titles ≥ 16 sp, channel names and
  guide titles ≥ 14 sp, card titles two lines reserved. [TESTED: ThemeRulesTest, DesignRulesTest]
- Safe area 48/24 dp on Home, Live TV, guide, On demand, Sports and Settings; `hairlineDivider()` for decorative
  lines only. [IMPLEMENTED]

**Themes**: Lumen (default, as before), Classic Teal, OLED Black (white rings, muted accents), Midnight Blue, Amber
Warmth, Matrix Green; all pass the contrast rules (text ≥ 4.5:1 on background and both surfaces, ring ≥ 3:1, ended
programmes at the dim alpha ≥ 3:1). Accent: the theme's, your own from a 24-swatch grid (moved to the nearest
readable shade when needed, and the screen says so), or the playing title's artwork colour on its page and the On
demand hero only (grey or surface-like art rejected, 800 ms debounce, cached). Extra contrast on, off or following
Android's high-contrast text setting. [TESTED: ThemeRulesTest, ThemeManagerTest]

**Focus and rows**: Home gives focus back to the row left (Back from a title or the player); rows keep the focused
card at the leading edge, keep their place while scrolled away, and re-anchor when the card size changes; parallax
only on posters with a real second layer (studio logo), within 8 dp; a walk over Home, guide, On demand, Sports and
Settings finds no focus trap (Left reaches the menu in ≤ 6 presses). [TESTED: FocusEngineTest, ScreenshotTest
no-trap walk]

**Densities**: Home 4 or 6 wide cards per row (or posters), sized to fit exactly; channel list rows 44/56/120 dp
with number, name, programme, 2 dp progress, 24 dp logo, and an accent bar plus live dot on the channel playing;
guide Dense (one-line titles) or Comfortable (two-line), ended programmes dimmed by alpha, 2 dp now line with a
LIVE tab updated once a minute. [TESTED: DensityTest, ScreenshotTest appearance renders]

**Info banner**: 2–10 s or stays until Back/Info; details at the top or above the controls; three shade strengths
(the live picture cannot be blurred, see below); quick info (resolution/HDR, audio, bitrate, catch-up, clock).
[TESTED: OsdLookTest]

**Settings → Appearance & themes**, with a preview card that shows the theme under the cursor without changing the
app; one `AppearanceSettings` value on disk; Reset writes `AppearanceSettings.Default`; text size 0.85–1.25×.
[TESTED: AppearancePersistenceTest, ScreenshotTest settings preview]

Fixed on the way: the chosen theme was never applied after start-up (the root read it only inside its effect);
with no idle border the focus ring grew from zero and was missing on the first frames; changing card size moved the
focused card 80 px off its place. All three were found by the new tests.

Deviations, agreed before work started: focus fill kept as a per-theme style (Lumen, Midnight Blue) beside the ring
style; rows and guide cells lift 1.04× rather than 1.08× (wider elements would cover their neighbours); a theme
change recomposes what shows colour once, on confirm (previewing touches only the preview card); text size scales
type rather than LocalDensity; banner "blur" is shade strength, because Compose blur cannot reach the video surface
under the banner; the guide keeps its four row sizes (Dense = the two smaller); screenshot comparison uses the
existing Robolectric harness, no Paparazzi/Roborazzi; artwork colours cached in memory, not in Room;
LocalContentColor still set at the root (the TV library's default is black). Compose compiler reports:
`./gradlew assembleDebug -PcomposeReports=true` (build/compose-reports per module). Nothing is device verified,
and focus response time on hardware is an estimate, not a measurement.

Gate: `assembleDebug` ✓ (no warnings); full unit suite rerun ✓ (451 tests, 0 failures); lint: one error found and
fixed (the player read a StateFlow's value while composing), then all modules ✓; signed release ✓ (verify-release
PASS, 16 KB alignment); Hilt view models present ✓ after regenerating stale release annotation-processing output
(the first release build lacked five view models' Hilt modules; no code change was needed).

## 0.32.0 (2026-11-17): consolidation pass — playback recovery, catch-up for Flussonic, parental locks, dead-channel check, more sports sources

Targets every Android TV / Google TV box sold in the US, not a chip family: nothing below depends on a SoC; where a
device may lack something (StrongBox, picture-in-picture, exact alarms) it is detected and the app falls back.

**Playback**
- DNS answers cached for 5 minutes (a failed connect forgets the address; a stale answer is used up to 1 h when the
  resolver is down). Media memory is handed back when a player stops. Frame-rate matching set separately for live
  and on-demand, with "only 50/60 Hz" and a switch delay. [IMPLEMENTED] [TESTED: CachingDnsTest, FrameRateSettingsTest]
- Recovery the viewer can read: retries with jittered back-off, then a step down to the lowest quality, with a note
  on screen ("Connection lost: reconnecting (attempt 2 of …)", and a note when quality was lowered). Stats panel: stream server host and kind, live offset, frame drops,
  a per-channel Low latency switch, and "Other player" (asks twice, then hands the stream to another app). The global
  buffer profile stays as it was. [IMPLEMENTED] [TESTED: playback stress suite]
- Sleep timer, and "stop when nobody is watching" after N minutes without a button press (banner first, then the
  app steps aside). [IMPLEMENTED] [TESTED]

**Catch-up**
- Archive address forms: Xtream, `?utc=`/`lutc` (flussonic/shift styles), Flussonic HLS/DASH
  (`<name>-<from>-<duration|now>`) and MPEG-TS (`timeshift_abs-<from>.ts`), detected from the stream address or
  forced per playlist (`flussonic-hls`, `flussonic-ts`). Before playing, the archive window is checked: "not started
  yet", "older than the N days this channel keeps" or "no archive" are said plainly. HTTP 403/404/410 on an archive
  stops with "This programme is no longer in the archive" instead of retrying; the end-of-programme panel offers the
  next programme, another version of the channel, or Jump to live. [IMPLEMENTED] [TESTED: CatchupTest,
  archive 404/410 stress test] Not tried against a live Flussonic server.

**Guide and search**
- "Find a programme" inside the guide; programme search matches titles first, then descriptions (titles 54 ms,
  a miss 207 ms on the 1 M-programme test database). Reminders checked end to end (notification, no full-screen
  intent, in-app banner). [IMPLEMENTED] [TESTED: DatabaseScaleTest, ReminderRepositoryTest]
- The groups column folds by re-measuring only; the guide no longer recomposes per animation frame. Interface frame
  counter (Settings → UI, off by default). R8 full mode confirmed on (AGP default). [IMPLEMENTED]
- Record button on the remote records (or stops) the programme under the cursor in the grid. [IMPLEMENTED]

**Parental locks** (Settings → You → Parental locks)
- Lock whole groups per playlist, or single channels from the guide's details panel. Locks need a PIN on the main
  profile and open with it for the rest of the session ("Lock now" closes them). Enforced where every live stream and
  catch-up stream is opened, so the player, previews, MultiView and catch-up all ask; the guide marks locked rows and
  asks before opening a locked group. Locks do not hide channels or stop recordings already set. [IMPLEMENTED]
  [TESTED: RepositoryIntegrationTest parental locks]

**Dead channels** (Settings → Playback, off by default)
- Every few hours, on Wi-Fi/Ethernet with the battery not low and nothing playing, up to 60 channels not checked for
  a day are opened for a moment. A stream is marked offline only after failing twice; playing it clears the mark.
  "Hide dead channels" leaves offline streams out of the guide, channel lists and zapping (a channel stays while one
  version works; Favourites never hidden). [IMPLEMENTED] [TESTED: RepositoryIntegrationTest background check]

**Picture-in-picture**: Home while the guide's preview plays shrinks it into a corner window (when PiP is on); only
the picture is composed there, and the guide returns as it was. The preview now stops when the app goes to the
background without PiP. [IMPLEMENTED] [TESTED: PipHostTest]

**Recordings**: while recording, the wake-up alarm stays at most two minutes ahead, so if Android stops the app
mid-recording it comes back and continues in the same file. [IMPLEMENTED] [TESTED: RecordingPlannerTest]

**Companion (phone)**: new Channels tab — hide/show whole groups, tick many channels and hide/show them, change a
channel's guide link; favourites can be put in order. No stream address is ever sent to the phone. [IMPLEMENTED]
[TESTED: CompanionBackendTest]

**Sports**: MLB (statsapi.mlb.com) and NHL (api-web.nhle.com) league feeds beside ESPN, switchable in settings
(both undocumented league feeds; NHL terms allow personal, non-commercial use). They add TV networks per game
(national/home/away), the pitcher at the plate, scoring plays, penalties and three stars. Games from several sources are
merged, league feeds first. [IMPLEMENTED] [TESTED: LeagueFeedsTest against recorded real responses]

**Security and storage**: secrets decrypted once per run and kept in memory; the Keystore key goes in StrongBox when
the device has it; support report (Diagnostics: TV, settings and source health, no log) with addresses, logins and tokens removed; image links that failed
are remembered so dead logos are not fetched again, with fallback to another version's logo. Scrobble backlog sends
one start and one stop per viewing. [IMPLEMENTED] [TESTED]

Not done, with reasons: no player pool and no guide rewrite to a custom LazyLayout (no measurement shows a need);
no new dependencies (Cronet, macrobenchmark); cloud sync stays blocked; no Stalker portal support. Nothing in this
release is device verified.

Gate: `assembleDebug` ✓ (no warnings); full unit suite rerun: 423 tests, 1 failure, fixed: SecurityGuardsTest caught the
support report starting the system `logcat` command (the app runs no shell commands), so the report no longer
includes a log; the guard and report tests then pass. Lint ✓ (all modules, then the two touched modules again);
signed release ✓ (verify-release PASS, 16 KB alignment); Hilt view models present ✓.

## 0.31.0 (2026-11-16): posters from your own SpatialPosters server, with the usual artwork as the fallback

Checked first, against the project's source (github.com/TheAceOfficials/SpatialPosters, AGPL-3.0): the two image
addresses are real (`/api/poster/movie/{id}` and `/api/poster/tv/{id}`; `{id}` is a TMDB id or an IMDb `tt…` id).
Its real parameters are `bs` (badge look: shadow, pill, bar, colored, bordo, vetro), `badges=0`, `ranking=0`, `lang`,
`region` and `fmt`. There is **no `style` or `clean` parameter**, so none is sent. The server must have a TMDB key
(its own, or one sent as `x-api-key`). MagStrem only calls this HTTP interface; none of the project's code is in the
app, and there is no shared public server: the viewer runs their own.

- **Settings → UI & on-screen display → Artwork & catalog enhancements → SpatialPosters artwork:** the switch
  ("Enable dynamic SpatialPosters artwork"), the server address (typed without `https://`, with a sub-path, or as a
  pasted manifest/poster link: all cleaned up), Test, a status light (green: the server rendered a poster; red: no
  answer; amber: not checked yet), badge style, rating/quality badges on or off, Top-10 ribbons on or off, and a
  sample poster from the server once it works. [IMPLEMENTED] [TESTED: ScreenshotTest 12c-spatial-posters]
- **The test is a real one:** the server's status page must answer like SpatialPosters, then it must render TMDB
  film 550 with the chosen options; the message says which step failed (not a web address, not a SpatialPosters
  server, no TMDB key on the server, too busy, no answer). [IMPLEMENTED] [TESTED: SpatialPostersServerTest]
- **Routing:** posters of films and shows whose TMDB or IMDb id is known (Xtream, Jellyfin, Plex, TMDB matches) are
  asked from the server in On demand (rows and wall), Home shelves, Search, More like this, cast filmographies and
  the title page's suggestions. Episodes, seasons, channels, backdrops and titles without an id keep their own
  artwork. Same pipeline as every image: decoded at the card's size, hardware bitmaps, 25 % heap / 24 MB memory
  cache, Coil's bounded disk cache. Posters from the server already carry rating, quality and logo, so MagStrem's
  own poster badges are not drawn over them. [IMPLEMENTED] [TESTED: SpatialPostersInterceptorTest]
- **Fallback, never a blocked screen:** the attempt runs on the image loader's background threads behind the card's
  placeholder. No image within 2.5 s, a server error, or a title the server does not have → the ordinary TMDB or
  playlist artwork loads instead. After a server failure nothing more is asked from it for 30 s (doubling to 10
  minutes while it keeps failing), then one request probes it: a dead server costs one timeout, not one per poster.
  A title the server lacks (404) does not count against the server. [IMPLEMENTED] [TESTED: SpatialBreakerTest,
  SpatialPostersInterceptorTest: hung server, 404, 503, closed port, feature off]
- **"Send my TMDB key to this server"** (off by default, for servers set up without a key): sent as `x-api-key`
  only on the network hop that goes to the configured server's poster path, never to an image host the server
  redirects to, over plain http only inside the home network, and the consent is dropped when the address changes.
  [IMPLEMENTED] [TESTED: SpatialPostersServerTest]

Not done, with reasons: a **`style` / `clean` option** (the server has no such parameters); **posters for titles
that have no artwork at all** (the card would need a second layout path; they keep their title card);
**backdrops** (the server's interface for Jellyfin/Plex-style clients is posters only); status is **not kept across
restarts** (it shows "Not checked yet" until the first poster or a test). Not device verified, and not tried against
a live SpatialPosters server: there is none reachable from the build machine, so the behaviour is tested against a
local server that answers the way the project's source says it does.

Gate: `assembleDebug` ✓ (no warnings); full unit suite rerun ✓ (362 tests, 0 failures); lint ✓ (one error in the new
screen found and fixed: a locale read inside a composable); signed release ✓ (verify-release PASS, 16 KB alignment);
Hilt view models present ✓.

## 0.30.0 (2026-11-16): settings in two panes, tunnelled playback, banner timeout, encrypted backup & restore

Audit before this change: Settings was one long list (about 70 rows) that already had buffer profiles (Low latency /
Balanced / Stable, each a real Media3 load-control profile), refresh-rate matching (`Surface.setFrameRate` /
display-mode switching), per-format passthrough (AC3, E-AC3, DTS, TrueHD...), subtitle language/size/background/
colour/height, AI captions, guide time correction, the channel-list zap behaviour ("switch and close" versus "list
stays open", i.e. direct zap versus browsing while the channel plays behind) and the guide's look (row height, hours
on screen, text size). Missing: a structure you can find things in, tunnelled playback, a banner timeout, range
controls, and backup.

- **Two panes:** a settings rail (~28 %) with Playlists & sources, EPG & guide, Player & buffering, Audio, video &
  codecs, Subtitles, UI & on-screen display, Backup & keys, About; the area under the cursor shows on the right
  (~72 %) at once. Right enters it; Left from its edge and Back return to the rail on the same area (rows that used to
  hand Left to the app's own rail now hand it to the settings rail); Back on the rail leaves Settings. The rail
  remembers its place (`focusRestorer`). Every existing setting moved into an area; none was removed.
  [IMPLEMENTED] [TESTED: RemoteNavigationTest, ScreenshotTest 12-settings, 12b-settings-player]
- **Sliders:** a D-pad slider row (Left/Right step the value, the track shows where it sits) for guide days, guide
  time correction (−12 h to +12 h in 15-minute steps), banner time, channel number entry time and subtitle height.
  [IMPLEMENTED]
- **Tunnelled playback** (Player & buffering): asks Media3 for tunnelling, which it enables only when the TV's audio
  and video decoders both support it. Off by default. [IMPLEMENTED]
- **Channel banner time** (UI & on-screen display): 2 to 10 s; the zap banner follows it. [IMPLEMENTED]
- **Encrypted backup & restore** (Backup & keys): settings, playlists with their addresses and logins, guide
  sources, profiles, favourite and hidden channels, and the viewer's API keys, in one file encrypted with a
  passphrase (PBKDF2-HMAC-SHA256, 210,000 rounds; AES-256-GCM). Saved in the app's folder on the TV's storage
  (no permission needed; copy it to a USB stick or another TV); restore adds what is missing (playlists already
  there are kept) and refreshes. Not included: watch history, recordings, WeTrakr sign-in. Xtream logins are
  restored without a network check, so a restore works offline. [IMPLEMENTED] [TESTED: BackupRepositoryTest]

Not done, with reasons: **Stalker (MAC) portals** (they authenticate as a set-top box by imitating its MAC address
and identity; the app does not imitate devices; said in the Sources area); **WebDAV / Google Drive sync** (Drive
needs an OAuth app registration and a Google account flow; the app stays usable without any account, as the
project requires; backups go through a file instead); **a `DefaultAllocator` slab-size switch** (not a
viewer-meaningful choice: buffer profiles already size the allocator); **a hardware-decoder priority switch**
(Media3 already ranks hardware decoders first; the player's controls switch a stream to the FFmpeg software decoder);
**separate per-playlist guide time offsets** (the correction applies to every guide). Not device verified.

Gate: `assembleDebug` ✓ (touched modules recompiled with no warnings); full unit suite rerun ✓ (346 tests,
0 failures); lint ✓; signed release ✓ (verify-release PASS, 16 KB alignment); Hilt view models present ✓.

## 0.29.0 (2026-11-16): your own keys (TMDB, OMDb, WeTrakr), pasted from your phone; WeTrakr scrobbling

MagStrem ships no API keys. This release makes "bring your own key" a first-class part of the app and adds
WeTrakr (wetrakr.com) scrobbling with the viewer's own WeTrakr app.

- **Credential vault (`ByokCredentialStore`):** TMDB API key (v3) and/or read-access token (v4), OMDb key, WeTrakr app
  key and the WeTrakr account's access/refresh tokens, encrypted at rest with AES-256-GCM. The key is held by the
  Android Keystore; on TVs whose Keystore fails (some budget sticks), a random AES key in the app's private
  no-backup storage is used instead (decided once per install and remembered; weaker, stated in code). Not
  `EncryptedSharedPreferences`: that library is deprecated, and the app already had an equivalent Keystore store,
  which this builds on. Screens see a `StateFlow` of masks (`••••a8f9`) and statuses only (Not configured / Saved,
  not tested / Connected / Invalid key). The pre-0.29 single TMDB value moves to the right field on first start.
  [IMPLEMENTED] [TESTED: ByokCredentialStoreTest]
- **Interceptors:** `TmdbAuthInterceptor` adds the credential at request time (token as `Authorization: Bearer`,
  else key as `api_key`); with neither, nothing is sent and the call fails with `TMDB_KEY_MISSING` (an IOException,
  which OkHttp requires of interceptors), which the metadata code already treats as "use the source's own details
  and artwork". A key TMDB refuses during normal browsing marks it "Invalid key". `WeTrakrAuthInterceptor` adds the
  app key, API version, the app's own User-Agent and, for account calls, the bearer token.
  [IMPLEMENTED] [TESTED: TmdbAuthInterceptorTest, WeTrakrClientTest]
- **Checks before saving:** TMDB `GET /3/configuration`; WeTrakr app key with a public read (`GET /movies/126`) and
  the account with `GET /account/settings`. A typed key is saved only when the service accepts it. OMDb has no free
  check that does not spend the daily quota, so its key is saved as given (said on screen).
- **WeTrakr:** sign-in on the TV with WeTrakr's documented device flow (code + QR to wetrakr.com/activate, polling at
  WeTrakr's interval, slow-down honoured); tokens renewed before they expire; sign out revokes the refresh token.
  Scrobbling for films and episodes (never live TV, catch-up or recordings) in both on-demand players, as events,
  not heartbeats: start after 10 s of playback, pause, start again on resume or after a seek, stop at the end or on
  leaving; WeTrakr's 80 % threshold decides "watched". Events go to a database queue first (Room v10, kept 7 days,
  at most 200) and a WorkManager job sends them in order when there is a network, retrying with backoff; without
  an app key and a signed-in account the queue waits and resumes on its own once both are there.
  [IMPLEMENTED] [TESTED: ScrobbleTrackerTest, WeTrakrRepositoryTest, MigrationTest v9→v10]
- **Paste from the phone:** Settings → API keys & scrobbling runs the existing companion server while it is open:
  QR with the TV's address, a short-lived pairing code and a one-time secret (no lasting credential in the QR),
  encrypted session; the phone page has a new "API keys" tab. Keys sent from the phone are checked by the TV and
  only the answer comes back, never a stored key. Not a separate unauthenticated HTTP form: anyone on the network
  could have written keys into the TV that way. [IMPLEMENTED] [TESTED: CompanionBackendTest]
- **Screen:** left, TMDB / OMDb / WeTrakr cards with status badge, masks, fields (hidden input), Test connection /
  Test and save / Clear key, WeTrakr Sign in / Sign out and scrobbles waiting; right, the phone QR (or the WeTrakr
  sign-in code and QR while signing in) and where to get each free key. [IMPLEMENTED] [TESTED: ScreenshotTest 13-api-keys]

Not done, with reasons: pasting WeTrakr access tokens by hand (WeTrakr issues them only through sign-in, and the
device flow is the documented way for TV apps); WeTrakr watchlist/history sync into the On demand rows is the next
step (the client already reads the lists; the rows and Room cache are not built yet). Not device verified; no real
TMDB or WeTrakr key was used in testing (all against local test servers).

Gate: `assembleDebug` ✓ (touched modules recompiled with no warnings); full unit suite rerun ✓ (344 tests,
0 failures); lint ✓; signed release ✓ (verify-release PASS, 16 KB alignment); Hilt view models and the scrobble
worker present in the release build ✓.

## 0.28.2 (2026-11-16): the guide is never blank — placeholder blocks, a fallback strip, and the guide source from inside the guide

Before this change, a channel the guide had nothing for (no guide address, an address that fails, a channel the
guide does not list) showed "No information" across its whole row; a new M3U playlist with a broken guide address
showed a guide of empty rows.

- **Placeholder blocks (`SyntheticEpgGenerator`):** rows the stored guide (and, for Xtream accounts, the
  provider's own listings) have nothing for get continuous two-hour blocks on even hours of the TV's clock, across
  the whole guide window, at once. Each block is titled with the channel's own name, cleaned of country prefixes
  and quality tags ("UK: Sky Sports Main Event FHD" → "Sky Sports Main Event"; a "24/7" tag is kept), its second
  line is the playlist group and "No guide data", and its text says they are placeholders. Shown in italics and
  muted; real listings replace them as soon as they arrive. [IMPLEMENTED] [TESTED: SyntheticEpgGeneratorTest,
  ScreenshotTest 03g-guide-fallback]
- **Kept in memory, not written to the database (a deliberate change from the request):** rows in the programme
  table feed search, "On now", the player's now/next, reminders, series recordings and sports matching; placeholders
  stored there would appear in all of them as if they were real listings (a series rule for "Sky Sports" would
  record every two hours). They are generated for the rows near the cursor (cheap: about 12 per row per day), so
  they render as fast as stored data. They never claim "live", carry no categories, and the guide header shows the
  channel alone for them (no LIVE tag, no "min left").
- **Placeholder details:** the details panel shows the channel, the block's times marked "placeholder", Watch
  channel (or catch-up for a past block on a channel with an archive: the archive for those times is real), Guide
  source, Assign guide data; no Remind me / Record, which need a real programme. [IMPLEMENTED]
- **Fallback strip:** while any row shows placeholders, a quiet line above the time bar says "Local guide
  fallback", with the reason when the playlist's guide itself is the problem (no guide address / guide address
  failed / not downloaded yet), and a "Check guide source" button. [IMPLEMENTED] [TESTED: ScreenshotTest]
- **Guide source panel, inside the guide:** this playlist's guide sources (and the ones added for all
  playlists) with what each delivered (programmes, channels matched) or why it failed; Test (downloads the first
  3 MB and reads it as XMLTV, storing nothing); Turn on / off; a new guide address, tested before it is saved,
  which becomes the playlist's guide (failed address sources of that playlist are turned off) and starts an update;
  Update guide now, with the refresh's progress. Back closes the panel, not the guide. [IMPLEMENTED] [TESTED:
  RepositoryIntegrationTest, ScreenshotTest 03h-guide-source-panel]
- **Fix found on the way:** a guide source turned off still showed its listings in the guide (the guide query
  did not check it); it now does. [IMPLEMENTED] [TESTED]

Not device verified.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (326 tests, 0 failures); lint ✓; signed release ✓
(verify-release PASS, 16 KB alignment); Hilt view models present in the release build ✓.

## 0.28.1 (2026-11-16): Back that never skips a layer, catch-up that plays the archive, a guide refresh that a repeated channel cannot break

Audit findings (each one a cause of the reported bugs, found in the code, not reproduced on a TV):

1. **Back leaving the player or guide instead of closing the overlay.** Overlays closed through Compose
   `BackHandler`, which goes through the activity's back dispatcher, where the most recently *registered*
   callback wins. Navigation registers its own there, and registration order changes when screens stop and
   start again (home button, picture-in-picture, screensaver), so navigation's "pop the screen" could sit in
   front of the overlay's "close". The app also targets SDK 37, so on Android 16+ the Back key is delivered
   only through that dispatcher, never as a key event. And the remote's GUIDE button inside the player opened
   the guide as a top-level screen, which drops the player from the back stack: Back from that guide went to
   Home.
2. **Catch-up playing live instead of the archive.** On-demand playback from position 0 was prepared with no
   start position. Catch-up served as a live-type HLS playlist (`?utc=` shift archives, sliding archive
   windows) then starts at the playlist's default position, the live edge. Falling behind such a window
   re-synced to live too, and the live speed control could nudge archive playback towards the edge.
3. **Guide refresh failing on some guides.** Guide channels were inserted with a plain insert keyed by
   (source, channel id, generation); duplicates were removed only within one 1,000-row batch. A guide that
   declares a channel again later in the file (merged feeds do) hit a constraint error and the whole source's
   refresh was thrown away.

Changes:

- **Back, deterministically:** Back is handled on the key path, in the screen's own modifier chain, before the
  dispatcher is asked (`Modifier.onBackKey`), in a fixed order: the newest open overlay layer (versions
  flyout, quick actions, groups panel), typed digits, the open panel, the controls; only on the clean picture
  does Back leave the player. Same for the on-demand players, mpv, MultiView and the guide (programme details,
  then the slid-out groups drawer, then leave). `BackHandler` stays as a fallback. The manifest opts out of
  predictive back (`enableOnBackInvokedCallback="false"`) so Android 16+ TVs deliver Back as a key as well.
  GUIDE in the player returns to the guide it came from (picture keeps playing in the preview) instead of
  stacking a new one. [IMPLEMENTED] [TESTED: BackLayersTest; ScreenshotTest catch-up walk presses Back twice
  and lands on the guide]
- **Archive playback:** on-demand items always start at an explicit position (0 included), so a live-type
  archive window starts at its beginning; archive playback speed is pinned at 1.0; falling behind an
  archive window goes to its oldest part, never to live; archive streams are kept out of the on-demand disk
  cache (a programme still airing grows). [IMPLEMENTED] [TESTED: RepositoryIntegrationTest]
- **Catch-up URL rules:** playlists that give archive days but no `catchup`/`catchup-source` (Xtream
  `get.php` exports) now use Xtream archive paths when the live address has the Xtream shape (a `/live/`
  segment or an explicit port); `catchup="append"` without a template uses the `utc`/`lutc` query. Each rule
  reports how precisely it can name a start time (minute for Xtream paths, second for `{utc}`), so jumps land
  on the right second. Stalker portals are not supported by this app at all, so there is no Stalker catch-up.
  [IMPLEMENTED] [TESTED: CatchupTest]
- **Catch-up player:** past programmes (guide, "Start over" in the player) open a dedicated player on the
  programme's clock: a scrubber showing what has aired, the live edge while it is still on air and a pending
  jump; −30 s / +30 s, Left/Right 10 s (held: the jump happens when the remote goes quiet, so the archive is
  not re-opened at every step), Start over, and Watch live (back to the channel's player when catch-up was
  started from it). A jump seeks inside the current stream when it can and otherwise asks the archive again
  from the new time. Position and time labels are read in the draw phase or in their own small
  composables, so the HUD does not recompose as time passes. [IMPLEMENTED] [TESTED: ArchiveTimelineTest,
  ScreenshotTest 03f-catchup-player]
- **Guide refresh:** repeated `<channel>` declarations are ignored (first one kept) instead of failing the
  refresh; pruning and channel matching after a refresh can no longer turn a good refresh into a failure; the
  worker retries anything unexpected with exponential backoff (on-demand and periodic). [IMPLEMENTED]
  [TESTED: RepositoryIntegrationTest "a guide that declares a channel again later in the file still loads"]
- **Progress lines** are drawn rather than laid out (value read in the draw phase). [IMPLEMENTED]

Already in place, checked and left as they were: WAL journal mode is forced on the database (not left to
"automatic", which picks rollback journalling on low-RAM devices); guide writes go in 1,000-row
transactions through a bounded pipe from the streaming parser; a refresh writes a new generation and swaps
it in atomically, so the stored guide stays on screen during a refresh and after a failed one; Xtream
accounts fill channels the downloaded guide lacks from the panel's own listings; the guide and channel list
keep focus by stable ids with explicit focus targets (selected group, playing channel), and focus scale,
cell fill and the now-line were already read in the draw/layer phase.

Not device verified. Back on Android 16+ depends on the platform honouring the manifest opt-out, which Android 16's
documentation says it still does (not checked on a device); if a later Android version stops honouring it, the BackHandler fallback still closes
overlays in order but can again compete with navigation.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (321 tests, 0 failures); lint ✓; signed release ✓
(verify-release PASS, 16 KB alignment); Hilt view models present in the release build ✓.

## 0.28.0 (2026-11-16): live sport in the channel list and the guide, channel versions, games in MultiView

Audit before this change: the player's channel list (0.26) already kept its place between groups and
channels by id, kept the picture playing beside it and opened on the channel playing; the guide already
composed only the rows on screen and, in each, only the programmes in the visible time window, drew its
now-line without recomposing, and the score ticker could already run along the bottom of the guide (Sports
settings). Missing: live scores anywhere in either list, channel versions in the list, and a way to watch
several live games at once from it.

- **One shared live scoreboard:** games on now, placed on the viewer's channel only on firm or likely evidence
  from the guide (never a guess), refreshed every minute while the player or the guide is open (the sports
  sources' own caches keep the traffic as before). [IMPLEMENTED] [TESTED: LiveScoreboardTest]
- **Channel list:** "Live games" and "My teams" (games of the viewer's favourite teams) lead the group list
  while there are any; channel rows show the score ("LAL 94 – 97 DET · Q4 4:48"; spoiler-free: "LIVE · LAL v
  DET"), as does the card for the focused channel. [IMPLEMENTED] [TESTED: ChannelListFocusTest]
- **Versions:** HD/FHD/4K/backup versions of a channel are one row ("3 versions ›"); Right lists them beside
  the list; OK plays one; Left or Back returns to the row. OK on the row plays the pinned or best version, as
  a zap does. [IMPLEMENTED]
- **Live games in MultiView:** in Live games / My teams, "Watch the first n together in MultiView" (2 to 4,
  within what the TV's decoders allow) opens them in MultiView. It is offered only when the account says it
  allows that many streams (Xtream accounts report it); for other playlists the limit is unknown and the
  shortcut is not shown (MultiView itself stays in the player's controls). [IMPLEMENTED]
- **Guide:** the programme airing now on a channel showing a live game carries the score pill; programmes
  the guide marks as live broadcasts or new episodes carry LIVE / NEW, and the airing programme on a 4K
  channel 4K; the focused programme lifts slightly (spring), drawn without recomposing the row. Titles stay
  on one line with an ellipsis. [IMPLEMENTED]

Not done, with reasons: a custom 2D LazyLayout for the guide (it already composes only visible rows and
visible programmes; a rewrite would not compose less); colour sampled from the live picture (the video is
on a hardware overlay surface, which the app cannot read); "zero black frame" was done in 0.25 (the last
picture stays until the new channel's first frame). Not device verified.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (313 tests, 0 failures); lint ✓; signed release ✓
(verify-release.sh PASS, all screen models present).

## 0.27.0 (2026-11-16): On demand browse page, two-pane title page, sources from every source and add-on

Audit before this change: On demand opened on one collection's poster wall; the title page put everything in
one long column, focused Play with a single attempt (a series' Play button, which waits for its episodes, was
often missed and focus went nowhere); add-on streams were played as "the first playable link", with no way to
see or choose others; Back from a title landed at the top of the wall.

- **Browse page** (On demand, Movies or TV series, now the default): a hero for the title under the cursor
  (its artwork crossfading in 250 ms, a colour taken from it tinting the fade, rating, year, genres, verified
  quality, synopsis, Play/Resume or Episodes, and Details), then shelves: Continue watching, Picks for you
  (the on-device recommender), Recently added, Top rated (by the sources' own ratings), In 4K (only titles a
  media server analysed as 4K) and the four most common genres. The hero follows the cursor once it rests
  120 ms. The focused poster grows (1.12) and its neighbours dim to 75%, both in the draw phase. Collections,
  History and Calendar stay in the left column; picking a source or collection opens its wall as before.
  [IMPLEMENTED] [TESTED: BrowseRowsTest; Robolectric D-pad walk: Right to the hero's buttons, Down to the first
  shelf, Right, Down, Up back to the same poster, Up to the hero]
- **Back lands on the poster that was opened**, on the browse page and on the walls. [IMPLEMENTED]
- **Title page in two panes:** left, the title (tagline, year, runtime, maturity rating, verified quality), a
  rating bar with only the ratings sources publish (IMDb, Rotten Tomatoes critics' Tomatometer, Metacritic,
  TMDB users: OMDb publishes no audience score and nothing is invented), synopsis, Play / Resume / Start over /
  Sources / Mark watched, cast and crew, more from the library, similar titles; right, how to watch it.
  The cursor lands on Play / Resume as soon as that button exists (retrying until it does). The artwork behind
  is blurred on Android 12+ TVs that are not low on memory. [IMPLEMENTED] [TESTED: Robolectric, focus on Play]
- **Sources:** for a film, every way to play it, best first (resolution, then Dolby Vision/HDR, remux,
  Atmos/DTS:X), with filters (All, 4K, 1080p, HDR / DV, Your library): the copy opened, the same title in the
  viewer's other sources, and every directly playable stream from each installed add-on, looked up by IMDb id
  (episodes by series id, season and episode). Quality, HDR, sound, codec, size and peers are read only from
  what each add-on writes about its stream. OK plays it (in the standard player or mpv); hold OK for its full
  description (never its address, which can carry account details). Torrent links are still not supported.
  [IMPLEMENTED] [TESTED: StreamTagsTest, SourceResolverRulesTest, AddonsTest]
- **Series:** season chips and an episode list (thumbnail, number, title, runtime, watched mark, synopsis,
  progress); OK plays; hold OK or Menu opens that episode's sources in a drawer; Back closes it. [IMPLEMENTED]
- **Cast and crew** open the person's films and series (TMDB, with the viewer's own key); selecting one
  searches the viewer's sources for it; Back returns to the title selected. [IMPLEMENTED]

Not done, with reasons: a watchlist (there is no watchlist yet; it needs its own storage and screen);
Trakt / Simkl scrobbling and ratings (they need the viewer's own app registration and sign-in, not built);
Rotten Tomatoes audience score (no source the app uses publishes it); SVG title logos (TMDB logos are not
fetched yet); moving focus scale/dim into a custom Modifier.Node (the card already animates in the draw
phase; the gain would be small). Not device verified.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (310 tests, 0 failures); lint ✓; signed release ✓
(verify-release.sh PASS, all screen models present).

## 0.26.0 (2026-11-16): channel list over the picture (groups + channels), new player keys

Audit of the player before this change: the channel list lived in the fourth tab of the Left panel and was a
drill-down (groups, then OK, then channels, Back to return), so going between a group and its channels lost
the place each time; OK opened the controls; Left opened live games.

- **While watching:** Up/Down and CH± change channel (banner for 3.5 s), OK and Left open the channel list,
  Right and Info show the controls, Guide opens the guide, digits type a number (OK commits at once), Back
  leaves only when nothing is open. While rewound in the timeshift buffer, Left/Right still seek 10 s.
  [IMPLEMENTED] [TESTED: PlayerKeyMapTest]
- **Channel list over the picture:** groups on the left (Favourites, Recent, All channels, then the playlist's
  groups, with counts), the group's channels beside them (number, logo, name, what is on, a live progress bar,
  HD/FHD/4K and Catch-up marks), the picture still playing on the right with what is on the focused channel.
  [IMPLEMENTED]
- **Focus, by id, never by position:** opens on the channel playing in its group; resting on a group shows its
  channels after 120 ms (the picture keeps playing); Right or OK enters them on the channel last visited
  there, else the channel playing, else the first; Left from any channel returns to that list's group
  wherever it is; Up/Down at the ends stay put; CH± and Page up/down jump eight channels; the list keeps the
  cursor about a third of the way down while scrolling. [IMPLEMENTED] [TESTED: ChannelListFocusTest;
  Robolectric D-pad walk: Left opens on the playing channel, Left to its group, Down, Right, Down, Left back
  to the same group, Right back to the same channel, Back closes, Right shows the controls]
- **OK on a channel** (Settings, Playback): "Switch and close" (default) or "Switch, list stays open" (OK again
  on the channel playing closes it). **Left on the groups:** opens the guide (default) or closes the list.
  [IMPLEMENTED]
- **Hold OK on a channel:** add to / remove from Favourites, record what is on, watch in MultiView, hide the
  channel; Back or a choice returns the cursor to the same channel. [IMPLEMENTED]
- Live games, recent channels and "this game elsewhere" stay in their own panel (the Live games remote button,
  or the controls' Games button).

Not done: copying stream information (no use on a TV without a clipboard target); per-channel locks
(profiles already have a PIN and a Live TV switch). Not device verified.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (300 tests; the one failure was the new D-pad test looking
for "Groups" where the heading renders as "GROUPS", fixed, app suite rerun 18/18); lint ✓; signed release ✓
(verify-release.sh PASS, all screen models present).

## 0.25.1 (2026-11-16): guide focus between groups and channels; guide loading (user report)

Report: "issue with EPG and guide when moving between channel list and categories; EPG takes a long time to
load and in some cases does not load."

Causes found and fixed:

1. **Right from the group list arrived before the group changed.** Resting on a group shows it after 350 ms;
   pressing Right sooner entered the old group's channels, and the new group then replaced them under the
   cursor, moving it back to the first row. Right (and OK) now opens the group the cursor is on at once.
   [IMPLEMENTED] [TESTED: Robolectric D-pad test that fails without the fix: Down to News, Right, Down at
   once, the cursor stays on CNN]
2. **Focus pulled out of the group list.** The grid took focus whenever its channel list went from empty to
   filled, which also happened while browsing past an empty group. It now only takes focus on opening the
   guide or closing the details panel, never while the group list has it. [IMPLEMENTED]
3. **Programmes waited for the slowest channel.** For Xtream accounts the guide read the downloaded guide
   (fast) and then asked the panel for every channel it had nothing for, up to 46 at a time, before showing
   anything. Rows with downloaded programmes now show at once; the panel is asked afterwards, one batch at a
   time, only for rows still near the cursor. [IMPLEMENTED] [TESTED: repository test, no network for stored
   programmes]
4. **A failed answer was never asked again.** A channel the panel did not answer (timeout, error) stayed
   empty until the guide was reopened. It is now asked again after 2 minutes when the cursor comes back.
   [IMPLEMENTED] [TESTED: repository test, a failed answer is left out and a later one succeeds]

The guide row under the cursor is now marked "selected" for accessibility services.

Gate: `assembleDebug` ✓; full unit suite ✓ (296 tests, 0 failures); lint ✓; signed release ✓ (verify-release.sh
PASS, all screen models present).

Not device verified. If programmes are still missing for some channels after this, the likely cause is
the guide data itself (channels without a match in the downloaded guide): Sources & settings shows how
many channels each guide source covers, and "Assign guide data" fixes a channel by hand.

## 0.25.0 (2026-11-16): third performance pass (zap picture, caption tap, MultiView, memory)

What was still left, ranked:

1. **Black flash on every channel change** (`core/player/.../PlayerVideoSurface.kt`). PlayerView closes a black
   shutter whenever the player starts a new stream. It now keeps the last picture of the old channel until
   the new one draws its first frame. Video stays on a SurfaceView (the hardware overlay plane). [IMPLEMENTED]
2. **Caption audio tap still allocated on the audio thread** (`core/player/.../Captions.kt`, `queueInput`): a
   copy of every PCM buffer, the 16 kHz result, and a queue entry, about 150 objects a second. Now the
   resampler reads straight from the player's buffer and writes into a lock-free single-producer/single-
   consumer ring of primitive samples (`SpscShortRing`, 8 s); nothing is allocated on the audio thread. A
   background loop drains it into one reusable array. The ring publishes through two volatile counters only
   (correct without the memory fences Android 8 lacks); an earlier overwrite-the-oldest design failed the
   new two-thread test and was replaced. [IMPLEMENTED] [TESTED: SpscShortRingTest incl. a 2-million-sample
   two-thread hand-off; tap tests incl. byte order]
3. **MultiView windows and previews decoded full frame rate** (`LivePlayerController.setMaxVideoHeight`).
   Windows of 720p and below now also take at most 30 fps when the stream offers a choice. [IMPLEMENTED]
4. **Group names duplicated per channel row** (`core/data/.../Mappers.kt`): every channel read from the
   database carried its own copy of its group's name; with 25,000 channels that is 25,000 strings for a few
   hundred names. They are now shared (interned). [IMPLEMENTED]
5. **Image cache on low-RAM TVs** (`MagStremApplication`): a fixed 24 MB instead of a share of the heap.
   [IMPLEMENTED]

Checked and already in place (no change): one ExoPlayer reused across zaps; Media3's default allocator is
already pooled 64 KB segments trimmed on reset; HLS chunkless preparation (redundant variants fail over by
default); MPEG-TS joins on non-IDR keyframes (the larger timestamp search applies to recordings only); one
shared OkHttp pool (HTTP/2, keep-alive); refresh-rate matching (seamless and full switching, settings);
stall watchdog with backoff and failover to other versions of a channel; MultiView reads the hardware
decoder instance limits and falls back by window; streaming parsers; WAL; batched imports and indexes;
the guide composes only visible rows and only programmes inside the visible time window; focus visuals
drawn in draw-phase modifiers (no `Modifier.composed` anywhere); stability configuration and strong
skipping; R8 full mode (AGP default), resource shrinking, baseline profile.

Not done, with reasons:
- *Preloading neighbouring live channels (`DefaultPreloadManager`)*: built for short on-demand clips. A
  preloaded live stream either keeps downloading (a second and third connection; most IPTV accounts allow
  one) or stops and falls behind the live edge, so it would start minutes-old or be thrown away.
- *HTTP/3 (Cronet)*: adds a large native library; IPTV panels rarely offer QUIC.
- *App-level DNS cache*: Android already caches DNS per record lifetime; holding records longer than the
  provider allows would break load-balanced panels.
- *Custom 2D LazyLayout guide*: the guide has no nested lazy rows; it already composes visible rows only and
  culls programmes to the visible window, so a rewrite would not change what is composed.
- *Full-text search tables*: token search would stop matching inside words ("ball" in "Football"); search is
  debounced (350 ms) and returns a limited number of results. To revisit with measurements on a 25,000-channel list.
- *Experimental dynamic scheduling*: experimental in Media3 and untestable here with the FFmpeg renderers.

Not measured: zap time, frame pacing and GC pauses need a TV and a profiler; no "<100 ms" or "zero frame
drops" claim is made.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (294 tests, 0 failures, after regenerating feature:livetv's
Hilt code, the known KSP flake); lint ✓; signed release ✓ (verify-release.sh PASS, all screen models present).

## 0.24.0 (2026-11-16): IPTV performance pass (zapping, guide, captions)

The five IPTV-specific costs found, each fixed:

1. **Holding CH+/CH− opened a stream per channel passed** (`feature/livetv/.../PlayerViewModel.kt`, `step()`
   and `tune()`). Each press started a new prepare, a timeshift buffer and a guide query, and on one-stream
   Xtream accounts each aborted connection still counted. Now a single press tunes at once; presses that
   follow within 350 ms move the banner immediately and open the stream once they stop for 120 ms.
   Timeshift skips add up the same way (one seek after the presses stop). [IMPLEMENTED]
2. **Every guide row rebuilt on every D-pad step** (`feature/epg/.../GuideScreen.kt`, grid items). Each move
   made a new screen state, and every visible row recomputed its multi-day slot list and filtered all
   reminders and recordings. Slots are now remembered per row (by its programmes and window) and the marks
   are indexed once per change, so only the rows the cursor touches recompose. [IMPLEMENTED]
3. **The guide's "now" line never moved** (`GuideScreen.kt`, `NowLine`). It read the clock only when composed.
   It now reads a 30-second clock in the draw phase: it moves by redrawing, without recomposing the guide.
   [IMPLEMENTED]
4. **AI captions boxed every audio sample on the audio thread** (`core/playback/.../Captions.kt`,
   `SpeechResampler` and `CaptionChunker` used `ArrayList<Short>`; 16,000 allocations a second while captions
   are on), and the chunker was reset from the main thread while the audio thread wrote to it. Buffers are now
   primitive arrays; the audio thread only hands over its 16 kHz copy through a dropping queue, and chunking
   runs on a background thread that alone owns the chunker. [IMPLEMENTED] [TESTED: existing CaptionsTest]
5. **Quality jumps on adaptive live streams** (`core/player/.../LivePlayerController.kt`). Default adaptive
   selection steps up after 10 s at 70% of measured bandwidth; it now needs 15 s of buffer and 65%, and keeps
   its quality longer before discarding, so it climbs less often into a stall. Live playback may now nudge
   speed by up to ±3% to stay at the live offset rather than rebuffer. [IMPLEMENTED]

Checked and already in place (no change): one player reused across zaps (only the media item changes; the
guide preview hands its playing player to full screen); HLS chunkless preparation; MPEG-TS joins on non-IDR
keyframes (the larger timestamp search only applies to seekable recordings and catch-up, never to live
streams); one shared OkHttp connection pool (HTTP/2, keep-alive) for every player and request; the track
selector's defaults already limit adaptive streams to the display size and rank hardware decoders first;
MultiView caps each window's height and falls back to lower caps or software decoding when a codec fails;
M3U is read line by line, XMLTV with a pull parser, Xtream lists as a JSON stream; Room runs in WAL mode,
guide imports are written 1,000 programmes per transaction, and programme lookups use the
(source, channel, start) and stop-time indexes; the guide grid composes only the rows on screen and, in each,
only the programmes inside the visible time window; captions draw in their own composable, apart from the
player controls; Coil is bounded (15% on low-RAM TVs), hardware bitmaps on, crossfade off; R8 full mode,
resource shrinking and the baseline profile (start-up, Media3 playback, Coil, all app code) from 0.23.0.

Not done, on purpose: a standby player preloading the next channel (most IPTV accounts allow one stream at a
time). `ImmutableList` and extra `@Immutable` annotations: the stability configuration already marks the
model types and collections stable, and strong skipping is on.

Not measured: zap time, frame rate and stutter need a TV and a profiler; nothing here is device verified,
and no claim of under-250 ms zapping is made.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (288 tests, 0 failures, after regenerating feature:home's
Hilt code, the known KSP flake); lint ✓; signed release ✓ (verify-release.sh PASS, all screen models present).

## 0.23.0 (2026-11-16): performance pass (memory, D-pad, images, startup)

Audit first; the five biggest costs found in the code, each fixed:

1. **Media buffers sized for phones with plenty of memory** (`core/player/.../LivePlayerController.kt`, load
   control). Media3 keeps its buffer on the Java heap and by default lets the video buffer reach ~128 MB per
   player; a preview plus the full-screen player, or the 2–8 windows of MultiView, each got that much on a TV
   whose heap limit is 192–256 MB. Now each player gets a share of a quarter of the heap (an eighth on low-RAM
   TVs), 12–96 MB, split between players that run together (`BufferBudget`). Time thresholds still win, so a
   stream always reaches its minimum buffer. Start-up thresholds unchanged (0.5–1 s before playback starts,
   by buffer profile). [IMPLEMENTED] [TESTED: BufferBudgetTest]
2. **On demand header rebuilt on every D-pad step** (`feature/library/.../Library.kt`). The focused title was
   screen-level state: each step through the poster wall recomposed the whole screen, crossfaded a new
   full-width backdrop and the title header, and started their image decodes, even while holding a direction.
   The cursor's title is now read only through `snapshotFlow` and the header follows once the cursor rests
   130 ms. [IMPLEMENTED] [TESTED: existing D-pad/smoke tests]
3. **Posters downloaded twice on a fresh wall** (`core/designsystem/.../ComposedPoster.kt`). The badge-placement
   analysis asked for its own small copy at the same time as the poster, so an uncached poster could be fetched
   twice. Analysis now waits until the poster has loaded and reads the small copy from Coil's disk cache.
   [IMPLEMENTED]
4. **Guide read per row while scrolling Live TV channels** (`feature/livetv/.../ChannelBrowserViewModel.kt`).
   Each focused card queried the "coming up" programmes at once; now after the cursor rests 130 ms.
   [IMPLEMENTED]
5. **Artwork accent recomputed on every title page** (`core/designsystem/.../Artwork.kt`). Palette ran (off the
   main thread) on each visit; results are now kept by artwork URL (LRU, 64). [IMPLEMENTED]

Also: the guide no longer restarts its group-list query when the group changes, only when the playlist does;
the Home billboard no longer recomposes on every key press (its idle timer reads a plain timestamp); Coil's
memory cache is 15% instead of 25% on low-RAM TVs (hardware bitmaps stay on, crossfade stays off, images are
decoded at the size drawn); the DVR service's forced stop on Android's time limit is bounded to 3 s on the
main thread; the baseline profile now also covers Media3's playback loop, HLS/MPEG-TS parsing, codec
renderers and Coil (Media3 ships no profile); release builds drop verbose/debug logging (R8 full mode, AGP's
default, stays on; Media3, Hilt, Room and serialization bring their own keep rules; there is no Retrofit).

Checked and left as they are: every lazy list and the guide grid already have stable keys and content types;
every row remembers and restores its focused item (`tvRow` save/restore); the guide's group switch already
waits for the cursor to rest; HLS chunkless preparation was already on; no blur is used anywhere; no database,
playlist, guide or audio-tap work runs on the main thread (Room suspend calls, WorkManager, loader threads).
Compose: strong skipping is on (Kotlin 2.x) and the stability config marks the model types and standard
collections stable, so converting UI state to `ImmutableList` would not change what is skipped.

Not done, on purpose: **preloading neighbouring live channels** (Media3 `DefaultPreloadManager`). It opens a
second and third connection to the provider; most IPTV accounts allow one stream at a time and would cut off
the channel being watched. Zapping keeps its current speed-ups (stream addresses of the channels either side
resolved in advance, 0.5–1 s start threshold, reused player).

Not measured: frame rate, input latency and zap time need a TV and a profiler; nothing here is device
verified. The baseline profile is still hand-written rules; a profile generated from real journeys on a TV
should replace it.

Gate: `assembleDebug` ✓; full unit suite rerun ✓ (288 tests, 76 suites, 0 failures); lint ✓; signed release ✓ (verify-release.sh PASS, 16 KB aligned, all Hilt screen models present after regenerating KSP for feature:settings and feature:sports).

## 0.22.1 (2026-11-16): Home "Recently added" rows flickering (from the user's video)

- **Cause: a loop.** Loading the rows records each media source's status (its last error) in the database.
  Home restarted the loading whenever the source list changed, and that status write counted as a change, so
  every load restarted the next one. The interrupted load was taken as "no titles": the rows vanished and came
  back over and over, and the provider's full film and series lists were requested again each time.
- **Fixed three ways:** a status is only written when it changes (media sources and playlists); Home restarts
  only when sources are added or removed; an interrupted or failed load keeps the rows on screen. The Xtream
  "newest" lists are also reused for 30 minutes even when a catalogue is smaller than the row. [IMPLEMENTED]
  [TESTED: database test that an unchanged status wakes nothing (fails on the old query)] — not device verified.

## 0.22.0 (2026-11-15): catch-up

Before: the catch-up days a playlist declares were read and shown as a badge, nothing more; the guide kept
only six hours of the past and could not play it.

- **Watch aired programmes from the channel's archive.** In the guide, channels with catch-up reach back as far
  as their archive goes (Left walks back in time; on other channels Left still opens the groups). Aired
  programmes in the archive stay bright with a replay mark; OK plays one from its start in the on-demand player
  (seekable, pause, standard player or mpv). Channels without an archive show their past greyed out.
  [IMPLEMENTED] [TESTED: Robolectric, BBC One demo channel with a 2-day archive, Left then OK]
- **Watch from the start:** the details panel offers it for the programme on now (and "Watch (catch-up)" for
  aired ones); the live player's controls have **Start over**. [IMPLEMENTED]
- **Archive addresses:** Xtream Codes accounts (`/timeshift/user/pass/minutes/YYYY-MM-DD:HH-MM/id.ts`, in the
  panel's own time zone, which it reports at sign-in); M3U `catchup="default"`, `"append"` (with
  `catchup-source` templates and their `{utc}`, `${start}`, `{duration:60}`, `{Y}-{m}-{d}`... placeholders),
  `"shift"`/`"timeshift"`, `"flussonic"`/`"fs"` and `"xc"`, following Kodi's IPTV Simple client. A rule in the
  `#EXTM3U` line applies to every channel without its own. [IMPLEMENTED] [TESTED: unit (every rule) +
  repository integration (Xtream with a London panel, M3U shift and template)]
- **The guide keeps the past** as far back as the longest archive among the viewer's channels (at most a week;
  six hours when no channel has one), so aired programmes can be found. Catch-up titles are not added to
  Continue watching or recommendations (they leave the archive), and never open a second connection for seek
  thumbnails. Database v9 stores each M3U channel's catch-up rule. [IMPLEMENTED] [TESTED: migration]
- Not device verified: whether a given provider's archive answers at these addresses can only be seen on a TV.

Gate: unit + Robolectric tests, lint, signed release build and `scripts/verify-release.sh`. Not run on a TV.

## 0.21.0 (2026-11-15): remote buttons

- **Settings → Remote buttons:** give any remote button a job. "Press a button to set it" learns whatever the
  remote sends (colour keys, CH±, Info, Menu, CC, Record, Last, numbered extra keys...); common buttons are
  listed ready to set. Jobs anywhere: open the guide, Home, Sports, On demand, Recordings, Search, Settings, play
  the last channel. While watching: channel up/down, previous channel, play/pause, info bar, audio track,
  subtitles, the live games panel, picture size, record, favourite, MultiView. A changed button does only its new
  job; "Normal use" gives it back. [IMPLEMENTED] [TESTED: unit + Robolectric (learn the red button, set it, press
  it from Home)]
- Never remappable, so the app always stays usable: arrows, OK/Enter, Back, Home, Escape, power, volume, mute,
  sleep/wake and the number keys (channel numbers). Settings stays behind the main profile's PIN when a button
  opens it. On-demand players (standard and mpv) take play/pause, info, audio and subtitles.
- **Previous channel** in the live player (the classic "Last" button). [IMPLEMENTED]

Gate: unit + Robolectric tests, lint, signed release build and `scripts/verify-release.sh`. Not run on a TV.

## 0.20.0 (2026-11-15): mpv as a second player for films and series

- **Settings → Player for films and series: Standard (ExoPlayer) or mpv.** Live TV always uses the standard
  player. With mpv: resume, progress saved and reported to media servers, next-episode countdown, audio and
  subtitle tracks (embedded and side-loaded), subtitle and sound timing, speed, refresh-rate matching, the
  viewer's subtitle look, sound passthrough following the "Sound to your receiver" choices (decoded on
  Bluetooth). [IMPLEMENTED] — **mpv has not played anything yet: the native library cannot run in this build
  environment. Needs a TV.**
- **mpv picture modes:** Enhanced (GPU: all subtitles incl. styled ASS, debanding, scaling Fast/High quality;
  HDR is tone-mapped to SDR) or Direct (the TV's decoder draws straight to the screen: HDR reaches the TV,
  lightest, but mpv cannot show subtitles). Deband and scaling also switchable in the player. [IMPLEMENTED]
- **Either player hands over to the other:** the standard player's "Can't play this title" offers "Try with
  mpv"; mpv offers "Play with the standard player" when it cannot open a source (network shares, DRM streams)
  or cannot run on the TV. [IMPLEMENTED] [TESTED: Robolectric, the "cannot run" path and the switch]
- **How it is packaged:** libmpv-android 1.0.0 (MIT wrapper; mpv GPL; its own FFmpeg 8, GPL v3 build). The app
  already ships FFmpeg 9 for the standard player under the same file names, and Android loads one library per
  name, so at build time mpv's FFmpeg copies are renamed (`libavcodec.so` → `libmvcodec.so`, ...) and every
  reference to them rewritten in place, same length, so the files keep their 16 KB alignment
  (`core/mpv/build.gradle.kts`). arm64-v8a and armeabi-v7a. APK grows by the mpv libraries (see the gate line).
  Mpv-infinity was not used: its terms do not allow reusing its code. [IMPLEMENTED] [TESTED: config and track
  reading unit tests; renamed libraries checked with readelf]

Gate: unit + Robolectric tests, lint, signed release build and `scripts/verify-release.sh` (17 arm64 libraries,
all 16 KB aligned). APK 69 MB (was 21 MB): mpv and its FFmpeg for two processor types, stored uncompressed as
16 KB alignment requires. Not run on a TV.

## 0.19.0 (2026-11-14): guide appearance, folding groups, Xtream guide fixes

- **Guide appearance (Settings → TV guide, or "Customise guide" at the end of the guide's groups list):**
  channel numbers, logos and names on/off (one always stays on), row height (4 sizes), hours on screen (1 to 4),
  text size (4 sizes), the information area (full / one line / off), the groups column (folds away / always
  shown), start time in each programme, grey out ended programmes, red dot on live sport, current-time line,
  clock. Applies at once; the channel column is only as wide as what it shows. [IMPLEMENTED] [TESTED: unit +
  render]
- **Groups fold away while browsing.** Right into the grid folds the groups column (the grid widens, and the group
  shown is named above the channels, "‹ Sports"); Left at the start of the grid slides it back with the cursor
  on the group shown. [IMPLEMENTED] [TESTED: Robolectric D-pad walk]
- **Xtream guide not updating — likely cause fixed.** The app-wide HTTP client allowed one call at most 10
  minutes. A provider's `xmltv.php` is read while it downloads, at the speed the database stores it, so a large
  guide could be cut off near the end and discarded on every attempt. Guide and playlist downloads now have no
  total limit (a server silent for 60 s still fails them). [IMPLEMENTED] — not device verified.
- **Xtream fallback:** channels the downloaded guide has nothing for (broken or partial `xmltv.php`) get the
  panel's own per-channel listing (`get_short_epg`, now and next) in the guide grid, the player and Home's on-now
  info; at most 60 channels per screen, four requests at a time, remembered 30 minutes. Not used for sports
  matching, which reads the downloaded guide only. [IMPLEMENTED] [TESTED: client parsing]

Gate: unit + Robolectric tests, lint, signed release build and `scripts/verify-release.sh`. Not run on a TV.

## 0.18.1 (2026-11-14): player title bar from the user's TV photo

- The score no longer sits under the channel details: it is placed below the title bar, measured, however many
  lines the bar takes; the live stats card lines up with it. [IMPLEMENTED] [TESTED: render]
- Beside the channel name: what is on, from the guide; on a channel without guide data, the game the sports
  data places on it ("NCAA Football · SMU v Wake Forest"). Under it: channel number, programme times and time
  left. [IMPLEMENTED] [TESTED: render]
- Stream pills (4K, HDR10, HEVC, sound) are larger in the player (13 sp, was 9). [IMPLEMENTED]

## 0.18.0 (2026-11-14): sports games matched to channels through the guide

- **The guide decides which of the viewer's channels show a game.** Games in progress are matched against
  what each channel's guide has on now (not only at the provider's kick-off time, so a pre-game block running
  into the game counts). A channel the sports data lists as broadcaster is only suggested when its own guide
  does not show something else at that time, and always ranks below channels whose guide names the game.
  Event channels (named after the game) keep their place. [IMPLEMENTED] [TESTED: matcher unit tests]
- **Sports hub lists every matched channel** ("ESPN +2"), marks a listing that comes only from the sports data
  ("· listed broadcaster"), and says "not found in your guide" when none of the viewer's channels shows it.
  [IMPLEMENTED]
- **Guide current from the start.** When the app opens (and when the Sports hub opens) the guide is downloaded
  again if it was never downloaded, is more than 12 hours old, or runs out within 6 hours. Sports hub and
  Home's Live now row match channels again the moment a guide update finishes, and the hub shows "Updating the
  TV guide to find the channels showing these games" with progress meanwhile. [IMPLEMENTED] [TESTED: staleness
  rule in the repository integration test] — not device verified.

Gate: unit + Robolectric tests, lint, signed release build and `scripts/verify-release.sh`. Not run on a TV.

## 0.17.0 (2026-11-14): guide updates, Home artwork, films and series apart

- **Guide update could never finish on a large provider guide.** Android stops ordinary background work after
  ten minutes; a full Xtream guide (many channels × several days) can take longer on a TV box, and the
  refresh was then thrown away and retried, with the old guide (or none) left in place. The refresh now runs
  as a foreground task under a quiet "Updating TV guide" notification. [IMPLEMENTED] — not device verified;
  whether this was the cause on the user's TV is not confirmed.
- **"Update guide now" visibly does something**: a live line under the button ("Downloading…", "Reading …:
  40,000 programmes", "Matching channels to the guide…", "Waiting for a network connection…"). Pressing it
  replaces a refresh that is only waiting to retry. Each guide source shows when it updated, how many
  programmes it holds and, for a playlist's own guide, how many of its channels are matched (so an empty
  guide explains itself). [IMPLEMENTED] [TESTED: repository integration test]
- **The open guide re-reads programmes when a refresh finishes** (it used to keep what it loaded first,
  empty rows included). [IMPLEMENTED]
- **Home cards without colour gradients**: programme artwork from the guide when it has any (with the channel
  logo on it), the two teams' crests for games, the channel logo, or the name's initials, on a dark card.
  [IMPLEMENTED] [TESTED: render]
- **Recently added movies / Recently added series** rows on Home (new layout rows, placed after Continue
  watching, also in layouts saved before). Xtream panels have no "latest" call: the full film and series
  lists are streamed once (not held in memory) and the newest kept by the panel's added date, refreshed every
  half hour. [IMPLEMENTED] [TESTED]
- **On demand: Movies and TV series apart.** The two are the first entries on the left; collections and titles
  follow the one chosen. [IMPLEMENTED] [TESTED]

Gate: unit + Robolectric tests, lint, signed release build and `scripts/verify-release.sh`. Not run on a TV.

## 0.16.0 (2026-11-14): live guide fixes from the user's TV photos

- **Category names no longer cut off.** The guide's category column is wider (204 dp, was 150), and the
  focused name scrolls (marquee) if it is still longer than the column. [IMPLEMENTED] [TESTED: render]
- **Moving over a category shows its channels.** Resting on a category for 350 ms switches the grid to that
  group; the cursor stays in the category column. Going back to All channels starts the list from its top
  (fixed: rows are keyed by channel, so the list used to stay on the previous group's first channel).
  [IMPLEMENTED] [TESTED: Robolectric D-pad walk]
- **No auto-play while browsing.** The guide no longer starts a preview for the focused channel. Its picture
  window only shows what was watched full screen, still playing, after Back. [IMPLEMENTED] [TESTED]
- **Back from full screen keeps playing.** When the player was opened from the guide, Back hands the same
  running player back to the guide (no new connection to the provider); the guide moves its cursor to that
  channel. Not when timeshift was on, the stream failed, or the player was opened from elsewhere.
  [IMPLEMENTED] [TESTED: Robolectric, the guide shows the channel as playing after Back] — the absence of a
  reconnect on a real provider is not device verified.
- **Live TV section removed** from the menu (it duplicated the guide). Home's category shortcuts now open the
  guide on that category. Its channel menu moved into the guide's details panel (Menu key, or OK on a later
  show): Add to / Remove from Favourites, Assign guide data, Hide channel; the panel now also opens on a
  channel with no guide data. Favourites re-ordering (move up/down) is not in the guide yet. [IMPLEMENTED] [TESTED]
- **In-player Left panel has a Channels tab**: All channels plus every group; OK opens a group's channels,
  OK on a channel switches, Back returns to the groups. [IMPLEMENTED] [TESTED: Robolectric D-pad walk]

- **Fixed: OK to bring up the player controls could also press the Guide button** (the key-up of the same
  press landed on the newly focused button). Found by the new tests; the key-up is now consumed.
  [IMPLEMENTED] [TESTED]

Gate: unit + Robolectric tests, lint, signed release build and `scripts/verify-release.sh`. Not run on a TV.

## 0.15.0 (2026-11-14): ideas from Nuvio KE, performance pass

Asked for: items 1, 2, 3, 5, 6, 7 and 8 from the Nuvio KE review (GPL-3.0, github.com/Arshad-Kamal/Nuvio-KE, read as
a reference only), then whatever compose-performance-skills, impeccable and the code-review skill could do for
smoothness. Still **not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| Wrong-file warning: a film or episode running more than 10 % (at least a minute) longer or shorter than its listed runtime pauses at the start and asks "Play it anyway / Go back"; not for resumed playback, transcodes or clips under 5 min | [IMPLEMENTED] [TESTED] rule | `RuntimeCheckTest`. The overlay itself is not driven by a test. Where a media server reports the file's own length, the two always agree, so this mostly catches add-on and Xtream sources |
| Sound to the receiver: each of Dolby Digital, Dolby Digital Plus/Atmos, DTS, DTS-HD/DTS:X, TrueHD can be set to "Decode on this TV"; with Bluetooth audio connected everything is decoded; player badges show how the sound really leaves the box (PCM decoded or bitstream, and HDMI / Bluetooth / speakers) | [IMPLEMENTED] [TESTED] rules | `AudioOutputPolicyTest` (format rules, Bluetooth, output labels, and the audio sink refusing a switched-off format so the player decodes it). Real receivers not tested |
| Picture badges in both players: resolution, HDR format, frame rate, codec, sound format, sound output | [IMPLEMENTED] | Replaces the text line; shown when "stream details" is on |
| Title page "Ready" line from the media server's analysis of the file: resolution and codec, HDR, main sound track, size; a note when the TV does not report the file's HDR format | [IMPLEMENTED] [TESTED] data | `MediaServerClientsTest` (Jellyfin: "2160p HEVC · Dolby Vision · Dolby TrueHD 7.1 · Atmos · 58.3 GB"; Plex: "2160p HEVC · HDR10 · Dolby Digital+ 5.1 · 21.4 GB"). Only sources that analyse files (Jellyfin, Emby, Plex) have it |
| On demand: History (what this profile watched, by day) and a Show filter (Everything / Not watched yet / Started) | [IMPLEMENTED] [TESTED] | `MediaRepositoriesTest` (finished film stays in History), `LibraryFilterTest`. The filter applies to titles loaded so far and keeps loading while few match |
| Set up for this TV: reads memory, display (HDR, refresh rates), hardware decoders, sound pass-through and free storage; suggests buffer, frame-rate matching, previews, poster effect, disk cache and timeshift, each with a reason; Apply and Undo; offered on the welcome screen and in Settings | [IMPLEMENTED] [TESTED] | `DeviceSetupTest` (rules, undo), `RemoteNavigationTest` (welcome → setup → Apply → Undo with the remote). Suggestions are rules of thumb from what Android reports, not measurements |
| Profile PIN: 4 to 8 remote presses (arrows or digits), stored only as a salted PBKDF2 hash, wrong tries back off 30 s → 15 min; asked when switching to a locked profile or launching with one active; switching away locks it again. A locked first profile also locks Settings for the others. Live TV can be turned off per profile (guide, Live TV, Sports leave the rail; live screens are refused) | [IMPLEMENTED] [TESTED] | `ProfileLockTest`, `MigrationTest` 7→8, and a remote-only end-to-end test (picker, wrong then right PIN, rail without live TV, Settings PIN). A household lock: four arrow presses are 256 combinations |
| Fixed during the work: the new profile column first had no SQL default, which made the fresh-install seed of the default profile fail silently | [TESTED] | Caught by `ChannelDaoTest`; the column now has `DEFAULT 0` and the test asserts the default profile exists |
| Performance: focus fades on every card, button and chip now repaint in the draw phase instead of recomposing on each frame; guide cell fades likewise, and cells keyed; stability config widened (Home and Live TV state now stable); Home shelves share a content type; calmer focus lift | [IMPLEMENTED] | Diagnosis and fixes in `docs/perf-audit-2026-11-14.md` (compiler reports: 107/107 composables skippable). **No frame-time numbers**: Macrobenchmark needs a TV |

**Gate 0.15.0 (2026-11-14)**: `./gradlew test --rerun-tasks --max-workers=2`: 257 tests, 0 failures, 4 skipped
(Samba ×2, live ESPN, one media test needing a server). Lint 0 errors (one found and fixed: the picker now gets its
activity safely). Clean release build without the build cache: all 30 `@HiltViewModel` classes have generated Hilt
modules; `scripts/verify-release.sh` PASS; APK 21.1 MB.

Not done from the list: item 4 (country and language filters), as chosen.

## 0.14.0 (2026-11-12): ideas from VesperTV

Asked for: anything from the open-source VesperTV player (GPL-3.0, github.com/NoXqc/VesperTV, a Flutter app) that
would improve MagStrem. Read as a reference only; nothing was copied (it is Flutter/Dart and uses mpv, so its code
would not fit anyway). Still **not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| Picture modes in both players: Fit, Stretch, Zoom; a control in the player and a setting; remembered | [IMPLEMENTED] | Rendered in the HUD; no test of the video view's resize itself |
| Audio sync −5 s to +5 s in 50 ms steps (Left/Right on the slider row, ±0.5 s buttons, Reset), in both players and remembered. Sound later: silence is written ahead of it; sound earlier: samples are left out; a change applies only the difference; after a seek or channel change the whole shift is applied again | [IMPLEMENTED] [TESTED] | `AudioDelayProcessorTest` (silence, dropped samples across buffers, changes, re-apply after flush, limits); `PlaybackStressTest` plays a real stream with the shift set and changed. **Not measured against a picture on a TV.** Does not move sound sent straight to a receiver (Dolby, DTS passthrough); the panel says so |
| Preferred audio language and subtitle language (30 languages); subtitles then come on by themselves in that language when a stream has them; the player's CC state now reflects what is really shown | [IMPLEMENTED] [TESTED] settings reach the player | `PlaybackStressTest` checks the track-selection parameters; choosing a track from a real multi-language stream is not tested |
| Spoiler-free switch (Settings → Sports data): no scores in the ticker (games only, no headlines, "FINAL" without OT), score cards, Home rows and billboard, the match page (score, stats, plays, win probability and leaders replaced by a note; broadcasts stay), the player's score, live stats card, goal marks and live-games list, and no goal or full-time banners | [IMPLEMENTED] [TESTED] components | `SpoilerFreeTest` renders a score card, the ticker and a score line both ways. Match page and player gating are not covered by a test |
| Side panel on Left in the live player now has tabs: Live now (as before), Recent (channels watched lately), This game (your other channels showing the game on screen). Right walks the tabs and closes from the list; works without sports data too (opens on Recent) | [IMPLEMENTED] [TESTED] | `ScreenshotTest` opens it, walks to Recent and closes it with Back. The zap banner no longer draws over the panel (seen in the render, fixed) |

**Gate 0.14.0 (2026-11-12)**: `./gradlew test --rerun-tasks --max-workers=2`: 242 tests, 0 failures, 4 skipped
(Samba ×2, live ESPN, one media test needing a server). (A first run lost its Gradle daemon to memory held by old
Kotlin compile daemons; after stopping them the run passed.) Lint 0 errors, known warnings only. Clean release build
without the build cache: all 29 `@HiltViewModel` classes have generated Hilt modules; `scripts/verify-release.sh`
PASS; APK 21.0 MB.

Not taken from VesperTV, and why: Trakt/Simkl scrobbling (needs a registered app secret, which this app must not
ship); Kids profiles with a PIN and allowed groups (a larger piece: profiles exist, the lock does not yet); remember
a chosen channel per team, Multiview 1 + 3, skip intro/credits from Jellyfin/Plex markers, downloads (candidates for
next releases); mpv as a second player (size).

## 0.13.0 (2026-11-12): ideas from OwnTV

Asked for: anything from the open-source OwnTV player (GPL-3.0, github.com/ahXN00/OwnTV) that would improve MagStrem.
OwnTV was read as a reference only; nothing was copied. Most of its playback list MagStrem already had (back to live
after a pause, number keys, stall recovery, connection limits, stream-type detection). Four gaps were filled. Still
**not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| OK on the channel already playing in a preview (guide window, behind Live TV, behind the Home billboard) goes full screen with the same player: no re-tune, no second connection, no black gap. The preview's size cap is lifted, sound comes on, the viewer's frame-rate setting applies. Any other channel stops the preview first, as before | [IMPLEMENTED] [TESTED] | `PlaybackStressTest` plays a real MPEG-TS stream through ExoPlayer, hands it over, and checks it keeps playing with no new request to the server. A preview nobody takes is released after 10 s, or at once when the player opens another channel (also tested) |
| Audio focus: the Assistant or another app's sound pauses or ducks the stream; unplugging headphones pauses | [IMPLEMENTED] | Off for MultiView windows (they would pause each other) and the muted Home preview. Not covered by a test |
| DRM declared by the playlist: Widevine and PlayReady licence servers (with headers), ClearKey keys given in the playlist (answered on the TV, nothing sent out), in the `#KODIPROP` forms Kodi reads: `license_type` + `license_key`, `drm_legacy`, and the newer `drm` JSON. Clear readable errors when a licence or key is refused | [IMPLEMENTED] [TESTED] parsing, storage, request | `KodiDrmTest` (all forms, rejects unusable ones, keys never in `toString`), `MigrationTest` 6→7, `RepositoryIntegrationTest` (playlist → player request), `PlaylistDrmTest` (ClearKey licence JSON). **Playback of a protected stream is not tested**: no protected test stream here. Widevine depends on the TV (most Android TV devices have it; PlayReady is rare). A protected stream whose URL does not say HLS is opened as DASH |
| Picture-in-picture: Home while a channel or film plays keeps it in a corner window; only the picture shows there; closing the window stops playback and frees the connection | [IMPLEMENTED] [TESTED] gating | Off by default (Settings, next to Live previews). Enters only when on, offered by the TV and video is playing (`ScreenshotTest`); `PipHostTest` checks controls are hidden in the window. Whether a given TV offers it is up to the TV maker |

**Gate 0.13.0 (2026-11-12)**: `./gradlew test --rerun-tasks --max-workers=2`: 233 tests, 0 failures, 4 skipped
(Samba ×2, live ESPN, one media test needing a server). Lint 0 errors, known warnings only (the picture-in-picture
warning was fixed: Android 12+ now enters on its own). Clean release build without the build cache: all 29
`@HiltViewModel` classes have generated Hilt modules; `scripts/verify-release.sh` PASS; APK 21.0 MB.

Not taken from OwnTV, and why: libmpv as a second player (about 20 MB more native code; MagStrem already falls back to
FFmpeg decoders); Stalker/Ministra portals (a separate protocol, worth its own release); custom DNS / DNS over HTTPS,
colour-key shortcuts and start on boot (small, candidates for next time); a menu-labels setting (the rail already
shows the label of the focused item).

## 0.12.0 (2026-11-12): guide like the user's reference image, score ticker

Asked for: a guide laid out like a reference image, and a bottom ticker with NFL, NBA and NHL scores and finals,
sports headlines, league logos and clear LIVE/FINAL marks, scrolling continuously, configurable, updating without
interrupting playback or guide navigation, and fading away in full screen. Rendered and reviewed with
`ScreenshotTest`; still **not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| Guide header: LIVE mark and title, subtitle, channel logo, time, minutes left with progress, badges, description on the left; the live preview (or the programme's artwork, or the channel logo) on the right fading into the page; date and time card in the corner | [IMPLEMENTED] [TESTED] rendered | No "CC" badge: the guide data does not say whether captions exist |
| Guide categories always on screen to the left of the channels, with an icon and channel count; the group shown in sky blue; "Live sport" and "HD only" filters at the end. Left from the grid goes there, OK picks, Right returns, Left again reaches the menu | [IMPLEMENTED] [TESTED] | Screenshot test presses Left into the list and Right back. Icons are chosen from the group name |
| Channel column: logo, number, name; "Now" chip above it | [IMPLEMENTED] rendered | |
| Score ticker along the bottom of Home, the guide, Live TV and Sports: live first (red dot, clock), finals (FINAL, F/OT; the losing side dimmed), games still to start (kick-off time); a league headline after each league; league logos with the league's short name when a logo cannot load | [IMPLEMENTED] [TESTED] rendered | `EspnTickerTest` on recorded ESPN scoreboards (live, final, upcoming without invented scores; overtime and postponed wording; headlines) |
| Ticker scrolls continuously on the GPU; new results are swapped in when the strip comes round, so it never jumps; it is not focusable, so it never takes the remote | [IMPLEMENTED] | Smoothness on a TV stick not measured |
| Ticker data: refreshes every minute and headlines every ten, and only while it is on screen, never during full-screen playback | [IMPLEMENTED] | Not covered by an automated test |
| Ticker fades out when anything goes full screen | [IMPLEMENTED] | |
| Settings → Sports: ticker on/off and categories (NFL, NBA, NHL, MLB, college football and basketball, WNBA, MLS, Premier League, Champions League, sports headlines) | [IMPLEMENTED] | Default: NFL, NBA, NHL, MLB, headlines |
| Source | — | ESPN's public site data (unofficial, see the ESPN row in Phase 5): the ticker is empty when that source is switched off. Headlines are ESPN's own; nothing is written by the app |
| Side rail | — | Kept as the slim icon strip (the user had asked for it not to pop out), not the reference's wide labelled menu |

**Gate 0.12.0 (2026-11-12)**: `./gradlew test --rerun-tasks --max-workers=2`: 220 tests, 0 failures, 4 skipped
(Samba ×3, live ESPN). (A run with default parallelism was killed for memory; two workers fit.) Lint 0 errors, known
warnings only. Clean release build without the build cache: all 29 `@HiltViewModel` classes have generated Hilt
modules; `scripts/verify-release.sh` PASS; APK 21.0 MB.

## 0.11.0 (2026-11-12): theme from the user's typography and colour spec

The user supplied a Compose theme (typography, palette, shapes, a focusable card example). Applied to the existing
design system rather than pasted in, so every screen picks it up. Rendered and reviewed with `ScreenshotTest`; still
**not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| Fonts: Plus Jakarta Sans (Medium, SemiBold, Bold) for titles, headings, channel names and scores; Inter (Regular, Medium, SemiBold) for body text and labels | [IMPLEMENTED] [TESTED] rendered | Both SIL OFL 1.1 with no reserved names; licence texts in Settings → Licences. Full font files kept so Cyrillic and Greek channel names render. Replaces Barlow Condensed. APK +0.6 MB |
| Type scale from the spec: headlineLarge 34/40 bold, titleMedium 18/24 semibold, bodyLarge 15/22, labelMedium 14/18 with tabular figures; the rest of the scale derived in the same proportions | [IMPLEMENTED] | Tabular figures also on kickers, badges and scores so clocks and channel numbers do not jitter |
| Palette from the spec: slate canvas #0B0F19, surfaces #151C2C / #1E293B, off-white focused fill #F8FAFC with dark text, sky blue #38BDF8 for focus rings, progress and selection, softened text whites, live red #EF4444, dividers #283548 | [IMPLEMENTED] rendered | Amber stays only where it means something: ratings, favourites, warnings, and the home side of team comparisons |
| Shapes from the spec: 6 dp badges, 10 dp cards and guide cells, 14 dp panels | [IMPLEMENTED] | |
| Focused cards lift to 1.04 with a 2 dp sky ring (the spec's card example), driven by the app's spring motion | [IMPLEMENTED] | |
| Guide cells on the surface colour, the airing ones a step lighter, ended programmes in the muted text colour | [IMPLEMENTED] rendered | |
| Titles mixed case instead of condensed uppercase (Jakarta Sans is wide) | [IMPLEMENTED] rendered | Small kickers stay uppercase |

**Gate 0.11.0 (2026-11-12)**: `./gradlew test --rerun-tasks`: 217 tests, 0 failures, 4 skipped (Samba ×3, live ESPN).
Lint 0 errors, known warnings only. Release APK 21.0 MB, `scripts/verify-release.sh` PASS.

## 0.10.0 (2026-11-12): reference layouts, motion, groups on Left, score off by default

Asked for on 0.9.1 with two screenshots (a guide and an On demand screen) and a promotional video of a sports-first IPTV
player: redesign like those, iOS-quality animation, the side bar popping up unwanted, the score always on in full
screen, and (later) groups opened with Left rather than a drop-down. The video was used for layout ideas only; no assets
from it are in the app. Screens were **rendered and reviewed** with `ScreenshotTest`. Still **not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| Side rail stays a narrow strip of icons; the focused item shows its name beside it; the section marker glides | [IMPLEMENTED] [TESTED] rendered | `RemoteNavigationTest`. It no longer widens over the screen |
| Player: score shows with the controls, for 8 s after the score changes, or when pinned ("Keep score on screen"); never on by default | [IMPLEMENTED] | Not covered by an automated test |
| Motion: spring focus lift that can be redirected mid-way, press sink, fades for colour, sliding panels, screens fade and settle | [IMPLEMENTED] rendered (still frames only) | Smoothness on a TV stick is [ESTIMATE]: only scale, offset and alpha animate, which the GPU composites |
| Guide like the reference: dense rows (number, logo, name, catch-up/playing mark), one-line cells, date and time above the channels, info cross-fades, the list glides | [IMPLEMENTED] [TESTED] rendered | |
| Groups: Left at the start of the guide or of the Live TV channel row slides in the list of groups (no drop-down, no chip row); OK picks, Right/Back close, Left again reaches the menu | [IMPLEMENTED] [TESTED] | D-pad test checks open, close, pick and Left-to-menu on Live TV; the guide path is rendered |
| On demand like the reference: plain list of sources and collections, header for the focused title over its artwork, poster wall | [IMPLEMENTED] [TESTED] rendered | |
| Player: Left while watching opens the games on now with the viewer's channel for each; OK switches channel without leaving | [IMPLEMENTED] [TESTED] rendered | Only when a sports source is set up |
| Match page: "Your broadcasts" with how sure each match is; OK plays | [IMPLEMENTED] [TESTED] rendered | |
| Fix: ESPN match summaries list broadcasters in a different shape from the scoreboard, so the match page could not find the game's channel from them | [IMPLEMENTED] [TESTED] | `EspnDetailTest` |
| Fix: stepping into a screen chosen in the rail waited 300 frames; a slow source could outlast that and leave the remote on the rail. Now 8 s of real time | [IMPLEMENTED] [TESTED] | Found by the screenshot run |
| Not done | — | Sports hub as a list grouped by competition (it stays a card grid); follow menu with team/competition/sport choices; tabs (Recent / Watchlist) in the in-player games list |

**Gate 0.10.0 (2026-11-12)**

- `./gradlew test --rerun-tasks`: every test task executed: **217 tests, 0 failures, 4 skipped** (3 need a Samba
  server, 1 calls the live ESPN feed).
- Lint: 0 errors in every module; warnings are the ones listed under "Lint warnings kept on purpose". One new warning
  from this work (an animated offset read during composition) was fixed.
- Release APK (20.3 MB, throwaway test key): `scripts/verify-release.sh` PASS; baseline profile present.

## 0.9.1 (2026-11-11): D-pad moves one item at a time

Reported from a TV on 0.9.0: "the d-pad hops around, doesn't go item by item". Reproduced in `ScreenshotTest` once the
harness declared the leanback feature the way a TV does. Still **not run on a TV**; the fixes are judged by the tests below.

| Cause found | Fix | Status |
|---|---|---|
| On TV hardware Compose scrolls differently: every focus move parks the focused item at 30% of the list. Earlier tests did not have this switched on, so the renders did not match a TV. It cut the top off Home as soon as it opened | The app sets its own scrolling rule on every device (`TvFocus.kt`): rows keep the focused item in first position and slide under it; lists scroll only enough to keep the item clear of the top and bottom edges; Home and title pages return to their very top when focus is back on the header | [IMPLEMENTED] [TESTED] rendered |
| Up/Down landed on whichever item was geometrically nearest: down from the eighth card onto the fourth of the next row, down from a playlist onto "Delete" | Row rules (`tvRow`, `TvLazyRow`, `TvButtonRow`): a row is entered at the item it had last, or its first | [IMPLEMENTED] [TESTED] |
| Right at the end of a row could jump to a card of another row; Left at the start could reach a card scrolled off screen | Right at the end stays; Left at the start goes to the side rail | [IMPLEMENTED] [TESTED] |
| Rows remembered an item that only start-up focus had touched | A row remembers its place only when the viewer walks out of it | [IMPLEMENTED] [TESTED] |
| VOD player controls were a fixed row that could not scroll | The row scrolls with focus | [IMPLEMENTED], not rendered |

Tests: two D-pad tests in `ScreenshotTest` press keys on the real app and check each step (over 90 presses): Home rows
walk card by card and back through the same cards, stop at the end, are entered at their first card and re-entered where
they were left, Left from a row's first item reaches the rail and Right returns to that item, and the billboard comes
back whole; Live TV channel numbers go up by exactly one per press; the poster wall
and Settings lines are entered at their first item; the focused item is never cut off by a screen edge.

Known limits:

- Between lines, the nearest line is still chosen by Compose's geometry. A short left-aligned button row directly under a
  full-width row can lose to a wider row further down; the one case found (a playlist and its Refresh/Delete buttons) is
  wired explicitly. Grids (posters, score cards) and table-like lists keep their column on purpose.
- The guide grid moves its own cursor and is not covered by these rules.
- The tests press one key and wait for the screen to settle. Holding a key down (auto-repeat) on a slow box is not tested.

**Gate 0.9.1 (2026-11-11)**

- `./gradlew test lintDebug`: **217 tests, 0 failures, 4 skipped** (3 need a Samba server, 1 calls the live ESPN feed).
  Test tasks Gradle reported as up to date (22, in modules this change did not touch) were run again with `--rerun`.
- Lint: 0 errors in every module; warnings are the ones listed under "Lint warnings kept on purpose".
- Release APK (20.3 MB, signed with the throwaway test key): `scripts/verify-release.sh` PASS; baseline profile present.

## 0.9.0 (2026-11-10), branch `redesign-lumen`

Ideas taken from two projects the user pointed to: **APL-TV** (MIT) for the artwork-led billboard, live TV playing behind
the interface and the title page layout, and **NuvioPlusIPTV** (GPL-3.0) for stream tolerance and performance settings.
They were read as references; no code was copied. Screens were **rendered and reviewed** with `ScreenshotTest` (demo
playlist, guide and add-on catalogue with synthetic artwork). Still **not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| Home billboard: up to 8 slides (live games that have a channel, resume, new library titles, on now), backdrop artwork, page dots, advances every 12 s, Right past the last button goes to the next slide | [IMPLEMENTED] [TESTED] rendered | |
| The channel's picture plays behind the interface: Home billboard (muted, capped at 720p, after 2.5 s) and Live TV (with sound, after 0.9 s on a channel) | [IMPLEMENTED] | **Picture not seen**: tests have no video decoder. Stopped before full-screen play so one-connection accounts are not double-booked |
| Live TV: now/next header, group chips, channel cards, upcoming strip | [IMPLEMENTED] [TESTED] rendered | |
| Title page: backdrop behind, rating pills, plot, credits, **More from your library** (same source, closest in genre first; works without a TMDB key) | [IMPLEMENTED] [TESTED] rendered | Ordering covered by `MediaRepositoriesTest`. It is the viewer's own library ordered by overlap, not a recommendation service |
| On demand: header, denser poster wall with ratings | [IMPLEMENTED] [TESTED] rendered | |
| **Focus hand-off rewritten**: one frame-driven rule replaces three timer loops. Choosing a screen in the rail lands in it once the screen change has finished; lost focus returns to the screen's entry point, or to the rail while a screen is still loading | [IMPLEMENTED] [TESTED] | `ScreenshotTest` drives every screen with D-pad keys and logs the focused item; `RemoteNavigationTest`. The earlier timer version failed intermittently on On demand in the test. The user's report of D-pad trouble on a TV has not been reproduced on a device |
| Stream tolerance: keyframes that are not IDR accepted, CEA-608 captions exposed when undeclared, chunkless HLS preparation, wider timestamp search in transport streams | [IMPLEMENTED] | No automated test plays a damaged stream; the effect on real providers is unverified |
| Compose stability configuration for model classes | [IMPLEMENTED] | Fewer recompositions is [ESTIMATE]; not measured |
| Baseline profile (hand-written rules, packaged in the release APK) | [IMPLEMENTED] | Start-up gain is [ESTIMATE]; a profile generated on a device would be better and needs a device |
| Setting: live previews on/off | [IMPLEMENTED] | |
| Not done | — | In-player left-key mini guide; title logos; restyled Recordings / Settings layouts; genre rows on On demand |

**Gate 0.9.0 (2026-11-10)**

- `./gradlew clean test lintDebug`: **215 tests, 0 failures, 4 skipped** (3 need a Samba server, 1 calls the live ESPN
  feed). In the clean run the test tasks of 16 unchanged modules were restored from the build cache, so those 16 were
  run again with `--rerun`; all executed and passed.
- Lint: 0 errors in every module; the warnings are the ones listed under "Lint warnings kept on purpose".
- Release APK (20.3 MB, R8, signed with a throwaway test key that is not in the repository):
  `scripts/verify-release.sh` PASS: v2/v3 signature, not debuggable, exported components, 16 KB alignment.
  `assets/dexopt/baseline.prof` is in the APK.
- 16 screens rendered by `ScreenshotTest`; artwork in the renders is synthetic test artwork served by a local server.

## Redesign 0.8.0 (2026-11-09), branch `redesign-lumen`

Rebuilt against the user's reference mockup ("Lumen TV 2"). Every screen below was **rendered and reviewed** with
`ScreenshotTest`: the real app on Robolectric with native graphics at 1920×1080, seeded with a demo playlist and guide
and with ESPN responses recorded on 2026-11-08. Still **not run on a TV**.

| Area | Status | Notes |
|---|---|---|
| Design system: night/amber palette, Barlow Condensed display face (OFL), one focus language (bright pill, amber ring) | [IMPLEMENTED] [TESTED] rendered | Text colours follow focus automatically on every screen |
| Side rail replacing the drawer; Left/Back reach the current section; status pills | [IMPLEMENTED] [TESTED] | `RemoteNavigationTest`, `ScreenshotTest` |
| **Focus loss fix**: focus fell out of the screen when content was replaced (welcome → Home after loading), so the next D-pad press landed on a random card | [IMPLEMENTED] [TESTED] | Found with the screenshot test; the shell now restores focus on the next frame |
| Home: live-game hero with sport artwork, Live now, Your teams, Continue watching, On now (all channels) | [IMPLEMENTED] [TESTED] rendered | |
| Live guide: preview window tuning the focused channel after 0.9 s, programme info and badges, filter chips (group, Sports only, HD) | [IMPLEMENTED] [TESTED] rendered | Preview stops before full-screen play (one-stream accounts). Video in the preview **not seen** (no decoder in tests) |
| Sports hub: score-card grid, sport and live filters, day switch, channel per game | [IMPLEMENTED] [TESTED] rendered | |
| Match centre: team stats, key events / scoring plays / recent plays, win probability, leaders, form, head-to-head, odds, attendance | [IMPLEMENTED] [TESTED] | `EspnDetailTest` on recorded real responses. xG is not published by ESPN and is not shown |
| Player overlay: title bar, score bug with clock, live-stats card, timeline with goal/card marks (timeshift), pill controls | [IMPLEMENTED] [TESTED] rendered | Event marks use the provider's wall-clock times |
| Correct game on shared channels (a listed broadcaster no longer beats the game the channel's guide names) | [IMPLEMENTED] | Found in the screenshot test |
| Not done from the mockup | — | In-player left-key mini guide (the Guide button and key open the full guide); restyled On demand / Recordings / Settings layouts (they use the new tokens only) |

## Latest verification gate — Phase 7 (2026-11-09)

Run as separate steps:
1. `test` (with `MAGSTREM_SMB_TEST` and `MAGSTREM_ESPN_LIVE=1`), then the SMB and ESPN test tasks again with
   `--rerun` (environment variables are not Gradle task inputs);
2. `lintDebug`;
3. `:app:assembleRelease` signed with a throwaway test key, then `scripts/verify-release.sh` on the APK.

All steps were **BUILD SUCCESSFUL** / **PASS**.

- **209 tests, 0 failures, 0 skipped** (184 at Phase 6 + 25 new). The real-Samba SMB test ran (not skipped) and so
  did the live ESPN smoke test: "ESPN live: 57 fixtures over 4 days; 3 live; detail stats=8".
- **Lint, 15 Android library modules + app:** 0 errors, 8 warnings, all listed in "Lint warnings kept on purpose".
- **Release APK (R8, signed v2+v3):** 20 MB; non-debuggable; `allowBackup=false`; only the launcher activity and
  permission-guarded library components exported; 7 arm64 native libraries 16 KB-aligned. See
  [`RELEASE.md`](RELEASE.md).
- **Still no TV hardware or emulator.** Phase 7 tested everything that can run on the JVM, including the real
  ExoPlayer pipeline over an emulated codec and the full app UI under Robolectric. Nothing is [DEVICE VERIFIED].

| Module | Tests (Phase 7 additions) |
|---|---|
| core:data | 31 (+4 network faults, +1 database scale) |
| core:matching | 22 |
| core:playback | 22 |
| core:common | 19 (+6 security guards) |
| core:player | 18 (+6 playback stress, +1 subtitle size limit) |
| data:recording | 12 |
| data:sports | 11 |
| core:database | 10 |
| data:mediaservers, data:metadata, data:playlists | 8 each (playlists +1 scale) |
| data:companion, data:xmltv | 6 each (xmltv +2 scale) |
| data:xtream | 5 |
| data:addons, feature:livetv | 4 each (addons +1 size limit) |
| app, feature:epg, core:recommendations | 3 each (app: 3 new D-pad navigation tests) |
| core:datastore, core:model, core:designsystem | 2 each |

## Phase 7 — Production hardening

| Spec item | Status | Evidence / notes |
|---|---|---|
| Full regression testing | [TESTED] | Gate above: every module, real Samba, live ESPN |
| Network failure testing | [TESTED] | `NetworkFaultTest` (MockWebServer: 503, connection closed mid-body, slow headers, throttled body). Playlist and guide refreshes keep the existing data on failure and their errors never contain credentials; add-on failures give clear messages. **Bug found and fixed:** the shared HTTP client's 10-minute total-call timeout cut live streams, timeshift and recordings after 10 minutes. Streaming now uses a client with no total limit and a 30 s read timeout |
| Playback stress testing | [TESTED] on emulated codec | `PlaybackStressTest` drives the real `LivePlayerController` + ExoPlayer over Robolectric's emulated MediaCodec with a real H.264/AAC MPEG-TS clip: tune, 60 rapid zaps, recovery from two 503s, a permanent failure that stops retrying, background/foreground re-tune, 20 players with no leaked threads. Real decoding, frame drops and A/V sync are **not** covered |
| Remote navigation testing | [TESTED] under Robolectric | `RemoteNavigationTest` launches the real `MainActivity` with Hilt, then uses only D-pad, OK and Back key events: welcome screen → add playlist → back; drawer → Settings; drawer → Recordings. On a real TV, focus visuals and every screen still need a manual pass ([`RELEASE.md`](RELEASE.md) checklist) |
| Performance profiling | [TESTED] host baselines | [`PERFORMANCE.md`](PERFORMANCE.md): 1M-programme / 347 MB XMLTV in 5.3 s, 300k-entry M3U in 0.58 s, 20k-channel database timings, a query-plan guard on the guide grid. Measured on the build host, **not on a TV**. Cold start, zap-to-first-frame, frame pacing and Baseline Profile need a device |
| Memory testing | [TESTED] bounded heap | The XMLTV and M3U tests run with a 96 MB heap against inputs up to 3.6× larger, so buffering regressions fail. LeakCanary is in debug builds only (457 classes in debug, 0 in release). On-device `meminfo` not done |
| Security review | [TESTED] | [`SECURITY.md`](SECURITY.md): threat model, 3 findings fixed (stream timeout; unbounded HTTP subtitle download; add-on size checked only after reading), `SecurityGuardsTest` scans every main source file for unredacted logging, hardcoded secrets, trust-all TLS, dynamic code loading, JS WebViews, shell execution, `println`/`printStackTrace` and mutable PendingIntents. Not a third-party audit; no dependency CVE scan (offline) |
| Release build verification | [TESTED] | Signing from environment variables (no key in the repo), `scripts/verify-release.sh` (signature, debuggable, backup, exported components, permissions, 16 KB alignment). **Bug found and fixed in the verifier itself:** its exported-component check passed without checking anything; it now fails if it cannot find the launcher |
| Device test matrix | [BLOCKED] | No TV hardware or emulator here. Checklist in [`RELEASE.md`](RELEASE.md) |

### Phase 7 limitations (explicit)

- Every number in `PERFORMANCE.md` is from the x86-64 build host. TV processors are several times slower.
- The playback stress tests use an emulated codec: they test player control, retries and resource release, not
  decoding, rendering or A/V sync.
- The navigation tests prove the key paths work under Robolectric. They do not show focus visuals, and they do not
  cover every screen.
- No dependency vulnerability scan was possible without network access to the CVE databases.
- The release was signed with a throwaway key to test the pipeline. A real release key is still needed.

## Previous gate — Phase 6 (2026-11-08)

Run as separate steps: `test` (with `MAGSTREM_SMB_TEST` and `MAGSTREM_ESPN_LIVE=1`; SMB and ESPN modules forced
to re-run with `--rerun`), then `lintDebug`, then `:app:assembleRelease`. All three steps were **BUILD SUCCESSFUL**.

- **184 tests, 0 failures, 0 skipped.** These include:
  - real-Samba SMB;
  - the live ESPN smoke test ("ESPN live: 115 fixtures over 4 days");
  - a test that runs the companion page's own JavaScript crypto in Node.js against the TV-side Kotlin server.
- **Lint, 15 Android library modules + app:** 0 errors. The remaining warnings are listed below.
- **Release APK (R8):** 20.1 MB, unsigned. The companion page assets are packaged.
- **Still no TV hardware or emulator.** Nothing in Phase 6 that draws on screen, decodes video or listens to audio
  has been run on a device.

| Module | Tests |
|---|---|
| core:data | 26 |
| core:matching | 22 |
| core:playback (+ MultiView planner/layouts/fallback, caption pipeline) | 22 |
| core:common (+ poster analyser) | 13 |
| data:recording | 12 |
| core:player (+ audio tap) | 11 |
| data:sports | 11 |
| core:database (migrations 1→…→6) | 10 |
| data:mediaservers (+ verified quality badges, Jellyfin upcoming) | 8 |
| data:metadata (+ TMDB studio logo) | 8 |
| data:playlists | 7 |
| data:companion (pairing, crypto, server, Node interop) | 6 |
| data:xtream | 5 |
| data:xmltv, feature:livetv | 4 each |
| data:addons, core:recommendations, feature:epg | 3 each |
| core:datastore, core:model, core:designsystem | 2 each |

## Earlier gate — Phase 5 (2026-11-08)

Run as separate steps: `test` (with `MAGSTREM_SMB_TEST` and `MAGSTREM_ESPN_LIVE=1`), then `lintDebug`, then
`:app:assembleRelease`. All three steps were **BUILD SUCCESSFUL**. The SMB tests were forced to re-run
(`--rerun`), because environment variables are not Gradle task inputs and an up-to-date task can hide
a skipped run.

- **Update after the FFmpeg integration (same day):** 152 tests, 0 failures, 0 skipped; lint 0 errors; release
  APK **20.0 MB** (was 4.9 MB; the FFmpeg native libraries for two ABIs account for the difference).
- **151 tests, 0 failures, 0 skipped.** The real-Samba SMB tests ran, and so did the live ESPN smoke test:
  "ESPN live: 115 fixtures over 4 days; 12 live; detail stats=14".
- **Lint on 15 Android library modules + app:** 0 errors. Lint found 3 real errors in this phase, all fixed:
  - a missing notification-permission check in the recording service;
  - `ACCESS_NETWORK_STATE` missing from `core:data`'s manifest;
  - a non-observable `Locale` read in a composable.
- **Release APK (R8):** 4.9 MB, unsigned. The merged manifest contains the recording service (dataSync), the
  alarm and boot receivers, and their permissions.
- **Still no TV hardware or emulator.** UI, playback, overlays, notifications, the recording service and
  display-mode switching are compiled and linted, not run.

| Module | Tests |
|---|---|
| core:matching | 22 |
| core:data (IPTV, media, sports, DVR engine with a real MPEG-TS stream, stream choice) | 21 |
| data:recording (TS segmenter, HLS ring, packet aligner, recording planner; ffmpeg-made fixtures) | 12 |
| core:playback (subtitle parse/shift/AutoSync, refresh-rate choice, gain, stall watchdog, throughput ranking, episode navigator) | 12 |
| data:sports (football-data.org, TheSportsDB, ESPN incl. live smoke test) | 11 |
| core:common | 10 |
| core:database (DAO + migrations 1→…→5) | 9 |
| core:player (gain processor, error classes, cache eligibility, subtitle loader) | 9 |
| data:mediaservers (Jellyfin/Plex subtitles, transcode, upcoming; real SMB incl. sibling .srt) | 8 |
| data:metadata | 8 |
| data:playlists | 7 |
| data:xtream | 5 |
| data:xmltv | 4 |
| feature:livetv | 4 |
| feature:epg | 3 |
| core:datastore, core:model, core:designsystem | 2 each |

### Reproducing the SMB tests

Without the variable set, the real-server tests skip (they show as skipped, never as passed). To run them:

1. Run any Samba server with a `media` share containing:
   - `Movies/The Matrix (1999)/The.Matrix.1999.1080p.BluRay.mkv` (any bytes)
   - `Movies/The Matrix (1999)/The.Matrix.1999.1080p.BluRay.en.srt` containing the line `Wake up, Neo.`
   - `TV/Dark/Season 1/Dark.S01E01.720p.mkv`
2. Export `MAGSTREM_SMB_TEST=host:port:share:user:password:<sha256 of the Matrix file>`.

## Phase 5 — Advanced playback, timeshift, DVR, unofficial ESPN feed

At the user's explicit request, this phase adds ESPN's **unofficial** public JSON feed. It also brings in
features suggested by two GPL-3.0 forks of NuvioMobile ([luqmanfadlli/NuvioMobile-Enhanced],
[DavidVamaiotu/NuvioMobile-Reshaped]). Those features were rebuilt here from their descriptions only. No
code from the forks was copied (see the architecture doc's research table).

| Feature | Status | Evidence / notes |
|---|---|---|
| ESPN provider (`site.api.espn.com`, 14 leagues): fixtures, live scores, clock, box-score stats, possession, down & distance, standings, broadcasters | [IMPLEMENTED] [TESTED] | Fixtures from trimmed real responses, plus a live smoke test against the real host (see the gate). Date ranges return HTTP 400 on every league, so single US-Eastern dates are queried. **Unofficial and undocumented:** it can change or disappear without notice, and its terms of use are ESPN's. It is on by default and can be switched off in Sports settings |
| Broadcaster evidence in fixture→channel matching ("Listed broadcaster: X (US)" = LIKELY, region-aware) | [IMPLEMENTED] [TESTED] | |
| ESPN preferred when providers report the same match; broadcasts merged | [IMPLEMENTED] [TESTED] | |
| Timeshift: pause/rewind live TV, 15–120 min | [IMPLEMENTED] [TESTED] segmenter/ring | MPEG-TS is split at keyframes (H.264/HEVC NAL types, or RAI) into a rolling local HLS window; ffmpeg reads the produced playlist back. Playback switches to the local playlist so **only one upstream connection** stays open. It adds a few seconds of delay, so it is opt-in. HLS/DASH sources are reported as unsupported. Player integration [IMPLEMENTED], not run |
| DVR: record a programme, record now, series recordings | [IMPLEMENTED] [TESTED] | Engine test: a real MPEG-TS clip served over HTTP is recorded to a file; the stream ends and is reconnected and appended until the padded window closes. Whole packets only (a cut packet would corrupt the joined file), with duration measured from PTS. HLS channels fail with a clear message |
| Padding (start 0–10 min early, finish 0–60 min late), storage choice (internal / USB / SD), free-space guard | [IMPLEMENTED] [TESTED] padding | |
| Conflict detection against the connection limit (default 1 per playlist) | [IMPLEMENTED] [TESTED] | Overlapping recordings are saved but flagged in the guide message and the Recordings list |
| Series rules: every airing / same channel / any channel; repeats of an already scheduled episode skipped; re-applied after each guide refresh | [IMPLEMENTED] [TESTED] | |
| Foreground recording service (dataSync), exact alarms, re-arm after reboot/update | [IMPLEMENTED] | Not run. Exact alarms need "Alarms & reminders" access on Android 12+; without it a background start can be refused. The user is notified, and the app starts due recordings when opened. Android 15 caps dataSync services at 6 h per 24 h: `onTimeout` closes files cleanly, so long recordings can end early there → [PARTIAL] |
| Recordings screen (play, stop, cancel, delete, series rules, storage, padding); Record in guide details and the player | [IMPLEMENTED] | Recordings play through the VOD player (seek, pause, speed) |
| Refresh-rate matching: Off / Seamless only / Always | [IMPLEMENTED] [TESTED] chooser | Exact-rate choice (23.976 ≠ 24) at the current resolution. Seamless uses Media3's `Surface.setFrameRate`; Always sets the window's `preferredDisplayModeId` and restores it on exit. Not run on a TV |
| Subtitle style: size, background (none/outline/shadow/box/see-through box), colour, height | [IMPLEMENTED] | Applied to Media3's SubtitleView; overrides embedded styling |
| External subtitles: Jellyfin/Emby (text streams as WebVTT), Plex sidecars, SMB sibling `.srt/.vtt/.ass` with language tags | [IMPLEMENTED] [TESTED] | The SMB sibling was verified on the real Samba share. Image subtitles (PGS/VobSub) stay with the container |
| Subtitle timing: ±0.5 s, **sync by ear** (Heard it / Saw it), **AutoSync** | [IMPLEMENTED] [TESTED] algorithms | AutoSync aligns the external file to the text export of an embedded track (Jellyfin) by voting on cue-start differences. In the test it recovered a 2.3 s shift despite 20 % missing lines, jitter and extra cues, and it refuses unrelated files. No audio is analysed or sent anywhere. Shifts apply to external files only |
| Playback speed 0.5–2× (on-demand; pitch kept) | [IMPLEMENTED] | |
| Volume boost (+6 / +12 dB, soft knee, no wrap-around) | [IMPLEMENTED] [TESTED] | Media3 `BaseAudioProcessor` for PCM 16-bit/float; inactive for encoded passthrough (AC-3/E-AC-3/DTS to a receiver are never altered) |
| Transcode fallback when the device cannot decode a file (Jellyfin/Emby HLS, Plex universal transcoder) | [IMPLEMENTED] [TESTED] URL building | Triggered once, on decoder/format errors only. **Not tried against a real server** → [PARTIAL]; Plex in particular may need a fuller client profile on some servers |
| Stall auto-resume (stuck buffering 12 s → re-open at the same position, up to 3×) | [IMPLEMENTED] [TESTED] watchdog | |
| VOD disk cache (progressive HTTP only; ≤ 2 GB, leaves 1 GB free; setting) | [IMPLEMENTED] [TESTED] eligibility | Media3 `SimpleCache` in the purgeable cache directory |
| Seek previews while scrubbing (keyframe thumbnails) | [IMPLEMENTED] | MediaMetadataRetriever on a separate read: HTTP, local recordings, and SMB through a `MediaDataSource` adapter. **Disabled for Xtream** (a second connection can break one-stream accounts) and for HLS/DASH. Not run, so thumbnail speed on TV hardware is unknown |
| Pinned stream versions (per profile and channel) and connection-aware version choice | [IMPLEMENTED] [TESTED] | Throughput is learned per network kind (Wi-Fi / Ethernet) from HLS/DASH and on-demand downloads only: continuous live TS arrives at the stream's own bitrate and would understate the link. A version the connection cannot carry is moved behind ones it can |
| Private viewing (no Continue watching, recents, last channel or server watch history) | [IMPLEMENTED] | |
| Episode navigator (find by number / s2e5 / title, newest-oldest, unwatched only, jump to up next) | [IMPLEMENTED] [TESTED] logic | Shown for seasons with more than 6 episodes |
| Upcoming-episodes calendar | [IMPLEMENTED] [TESTED] Jellyfin client | Jellyfin/Emby `Shows/Upcoming` only. Plex, Xtream and SMB publish no air dates, so they contribute nothing; nothing is guessed |

### Phase 5 limitations and BLOCKED items (explicit)

- **dav1d / FFmpeg software decoders:** see "FFmpeg / dav1d" below: integrated through NextLib, not
  device-verified.
- **Nothing here ran on a TV**, including:
  - display-mode switching;
  - the recording service under Doze;
  - exact-alarm behaviour;
  - seek-preview speed;
  - subtitle rendering.
- **Recording opens its own connection.** On a one-stream account, recording one channel while watching
  another will fail on one side; the app warns but cannot prevent it.
- **Recording supports raw MPEG-TS only.** HLS live channels need a segment downloader (not built).
- **AutoSync needs a reference track the server can export as text** (Jellyfin/Emby). Elsewhere, use sync by
  ear or the ±0.5 s steps.
- **Embedded subtitle tracks cannot be time-shifted.**

[luqmanfadlli/NuvioMobile-Enhanced]: https://github.com/luqmanfadlli/NuvioMobile-Enhanced
[DavidVamaiotu/NuvioMobile-Reshaped]: https://github.com/DavidVamaiotu/NuvioMobile-Reshaped

## Phase 6 — Advanced features

| Feature | Status | Evidence / notes |
|---|---|---|
| **Extension framework:** Stremio add-on protocol (manifest, catalog, meta, stream, subtitles) as a media source | [IMPLEMENTED] [TESTED] | Shapes follow the add-on SDK docs. Add-ons are **declarative only**: JSON that is never executed. Accepted: http(s) manifests and http(s) stream/subtitle URLs only (torrent/infoHash, usenet, archives, YouTube ids and external pages are ignored); request headers limited to a safe list. The user reviews a permission summary before installing. Configured manifest URLs are stored encrypted, not in Room. MagStrem bundles no add-ons |
| Internal extension points: `SportsProvider`, `MediaServerClient`, `RecommendationProvider`, `TranscriptionProvider` | [IMPLEMENTED] | Compile-time modules (Hilt). No dynamic code loading |
| **Local recommendations:** "Your usual at this time" (channels) and "Recommended for you" (titles) | [IMPLEMENTED] [TESTED] | Room v6 `watch_event` (validated migration). Computed from time of day, weekday/weekend, a 21-day recency half-life and genre taste. Every row shows its reason. Sessions under 30 s are not stored, and 2-minute zaps don't count. Kept 180 days. Private viewing records nothing. Clearing is in Settings. Nothing is uploaded; there is no external AI |
| **MultiView** 2 / 4 / 8 (8 experimental) | [IMPLEMENTED] [TESTED] planner | The planner reads the hardware decoder instances, memory class/RAM, low-RAM flag, cores, thermal status, max decode height, learned bandwidth and the Xtream `max_connections`, then picks the window count and resolution cap and explains every limit. Layouts: side by side, PiP, 2×2, 1+3, 3×3. Per window: own player, resolution cap, muted except the sound window; swap with the main window; change channel; close. Runtime fallback: the player's FFmpeg retry, then lower resolution after 8 s of >15 % dropped frames, then close the window (never the main one). **Not run on hardware**: real decoder limits vary a lot between TVs |
| **Poster compositing:** subject-aware badge/logo placement, contrast scrims, verified quality badges, studio logos, optional depth carousel | [IMPLEMENTED] [TESTED] analyser + badges | Saliency analysis on a 54×81 copy (gradient + saturation + centre prior), giving a focal box, the calmest corner for badges and the calmer band for the logo. The scrim is the minimum for WCAG 4.5:1 white text. 4K/HDR10/HDR10+/HLG/Dolby Vision/Atmos badges come **only** from the server's stream analysis (Jellyfin `MediaStreams`, Plex `Media/Stream`), never from titles. Studio logo: TMDB PNG logos only (vector/SVG logos are skipped: no SVG decoder). Depth effect is off by default |
| **AI live captions** | [IMPLEMENTED] [TESTED] pipeline | Pass-through Media3 audio processor (decoded PCM only), then 16 kHz mono with speech-only chunks (silence is never transcribed or sent), then a provider, then a timed overlay with adjustable delay. Providers: Android's **on-device** recogniser (Android 13+ with an on-device recogniser on the TV; no audio leaves the TV), or any **OpenAI-compatible** endpoint (OpenAI, Groq, a Whisper server on your own network) with optional translation to English. **Consent:** the service only runs when the user has explicitly allowed sending audio to exactly that host; changing the address revokes it; enforced in one place and tested |
| **Companion phone/web setup** | [IMPLEMENTED] [TESTED] | The TV runs a small HTTP server **only while its screen is open**. Pairing: a 6-digit code (5 min, single device, rotates after 5 wrong tries) or a QR code (adds a one-time 128-bit secret). Keys: DH (RFC 3526 group 14) plus HKDF with the code. Messages: AES-256-CTR with HMAC-SHA256 and replay counters. Limits: per-address and global rate limits; sessions expire after 30 min idle or 8 h. Requests whose `Host` is not the TV's address are refused (anti DNS-rebinding). Strict CSP, all text inserted as `textContent`. The page can add playlists, Xtream accounts and guides, toggle favourites, manage profiles and change a few settings; **it can never read back stored URLs, passwords or tokens** (tested) |

### Phase 6 limitations (explicit)

- **No cloud sync and no companion account.** Everything works on the local network; the TV stays fully usable
  without the companion. Cloud sync remains optional and unbuilt.
- **Companion pairing by typed code** resists passive Wi-Fi sniffing and remote guessing. An attacker
  actively intercepting LAN traffic during the pairing minute could still brute-force a 6-digit code
  offline. **Scanning the QR code removes that risk.** A PAKE would fix it for typed codes too; not done.
- **The browser-side crypto** is aes-js + js-sha256 (MIT), bundled because WebCrypto is unavailable on plain-HTTP
  pages. Its interoperability with the TV is tested (Node.js); it has not been audited.
- **AI captions:**
  - Timing is approximate: media time is estimated at the audio processor, which runs ahead of the speaker by about the
    AudioTrack buffer (250 ms compensation), and recognition adds 1–6 s; hence the delay setting.
  - No captions while audio goes to a receiver as Dolby/DTS passthrough (no PCM to listen to); the user is told.
  - Whether a TV has an on-device recogniser is up to its manufacturer. Local Whisper on the TV itself is not
    included (needs NDK models).
- **MultiView** opens one upstream connection per window. On accounts that report `max_connections`, the planner
  respects it; M3U providers do not report limits.
- **Not done from the spec's Phase 6 wishlist:**
  - channel-group management from the companion;
  - a cloud recommendation provider (the interface exists);
  - TIF / Watch Next launcher integration (spec section 19).

## FFmpeg / dav1d software decoders (NextLib) — MagStrem is now GPL-3.0

The user chose to license MagStrem AI under **GPL-3.0** (`LICENSE`) in order to ship
`io.github.anilbeesetti:nextlib-media3ext:1.11.1-0.17.0`. NextLib's Media3 wrapper is GPL-3.0, so GPL-3.0
applies to every distributed build, and anyone who distributes the APK must offer the complete source code.

| Item | Status | Evidence / notes |
|---|---|---|
| NextLib renderers (FFmpeg audio/video, dav1d AV1) next to the platform decoders | [IMPLEMENTED] [TESTED] wiring | Built for Media3 **1.11.1**, the same version as the app. `MagRenderersFactory` now extends `NextRenderersFactory`, keeping the volume-boost audio sink. Extension mode ON: hardware first, FFmpeg for formats the TV lacks |
| Automatic FFmpeg retry on a decoder error (once per item, audio or video side), before server transcoding | [IMPLEMENTED] | Uses the failing renderer's MIME type and `FfmpegLibrary.supportsFormat` |
| Manual decoder switch (Auto / Hardware / FFmpeg): live Stats panel, VOD controls | [IMPLEMENTED] [TESTED] state | Through NextLib's `DecoderManager` |
| Diagnostics: FFmpeg version and its software formats | [IMPLEMENTED] | |
| Safe when the native libraries cannot load | [TESTED] | Robolectric: the host JVM cannot load bionic `.so` files. The player still builds, FFmpeg reports unavailable, and decoder switching works |
| Release APK packaging | [TESTED] | Native libs for arm64-v8a and armeabi-v7a only (TVs are ARM; x86 dropped, about 20 MB saved). After R8, the JNI entry points and every class and method the native code calls back by name (`growOutputBuffer`, `SimpleDecoderOutputBuffer`, `VideoDecoderOutputBuffer`) were checked with dexdump and are intact |
| Licence notices: Settings → Open-source licences (GPL-3.0, LGPL-3.0 and BSD-2 texts bundled) | [IMPLEMENTED] | |
| Actual software decoding of AV1/HEVC/AC3 on a TV | **not verified** | Needs an ARM device; this environment has none. Performance is the open question: 1080p AV1 via dav1d is usually fine on recent arm64 TVs, but 4K software decode generally is not |

**What is in the native build.** Read from the configure string inside `libavcodec.so`:
- FFmpeg **9.0.1** built with `--enable-version3`, without `--enable-gpl`, so the FFmpeg licence is
  **LGPL-3.0**.
- dav1d linked in (BSD-2-Clause).
- No libavformat is shipped, so the mbedTLS mentioned in the configure flags does not end up in the APK.
- Decoders: H.264, HEVC, MPEG-2, VP8, VP9, AV1 (dav1d); AAC, AC3, E-AC3, DTS, TrueHD, MP3, Opus, Vorbis,
  FLAC, ALAC, AMR, PCM μ/A-law.

**Not included in this NextLib release:** the FFmpeg subtitle path (PGS/VobSub/ASS) described in NextLib's
README on `main` is absent from the 0.17.0 artifact's classes.

**Patents.** Software decoders for HEVC, AC-3/E-AC-3 and DTS can carry patent-licensing obligations in some
countries. This is the distributor's responsibility; it is noted here, not resolved.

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

- **No ESPN or other undocumented feeds in Phase 4.** Superseded in Phase 5: the user asked for ESPN's
  unofficial feed, which now supplies down & distance and possession.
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
- EPG grid quick-zap preview pane (mini player).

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
| `UsableSpace` (DVR free-space guard) | Recordings deliberately ignore clearable cache when deciding the disk is full; `allocateBytes` would evict the timeshift/VOD caches mid-recording |
| `ChromeOsAbiSupport` | The APK ships ARM ABIs only (arm64-v8a, armeabi-v7a): it is a TV app, and an x86_64 FFmpeg build would add size for no target device |
| `NewerVersionAvailable` NextLib 0.18.0 | 0.17.0 is the version integrated and tested against Media3 1.11.1; upgrade deliberately, not via a lint prompt |
| Lifecycle lint jar "invalid APIs" (2 library modules) | A mismatch between AndroidX Lifecycle's bundled lint checks and lint in AGP 9.5; not project code |

## Must happen before Phase 3

1. Device test matrix (S905X-class box, Chromecast with Google TV, NVIDIA Shield, a TV with limited
   decoders). Cover: the guide grid D-pad paths, the profile picker, the action menu, reminder
   notification + banner, first-frame and zap medians with and without prefetch, and memory with a
   20k-channel playlist.
2. Compose UI tests (Robolectric + `ui-test-junit4`) for focus restoration in the browser and guide. *(Started in Phase 7: `RemoteNavigationTest` drives the real app with D-pad keys; focus restoration in the guide is still not covered.)*
