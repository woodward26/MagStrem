# Remote control: the contract

Everything in MagStrem works with a plain Android TV / Google TV remote: D-pad, OK, Back, and (when the remote has
them) Play/Pause, CH +/-, number keys, Menu, Info, Guide. There is no step that needs a mouse, touch, a keyboard or a
button combination. This file is the reference. When a screen behaves differently from it, that is a bug. The
automated checks that hold the app to it are listed at the end.

Written 2026-12-15 from an outside blueprint (an AI-drafted proposal the owner shared) and the app as it is. Where
the app already did better, or the blueprint was wrong for a real remote, the app's rule stands and the reason is
given.

## Three modes

| Mode | When | What the D-pad does |
|---|---|---|
| Browsing | Home, guide, Sports, Movies, TV Shows, Settings | Moves focus. OK opens. Back goes up one level. |
| Watching | Full-screen live TV with nothing open over it | Up/Down change channel; Left opens the channel list; Right or Info shows the controls; OK opens the list (or pauses, if the viewer chose that) |
| Overlay | A list, panel or the controls over the picture | Moves inside the overlay; the picture keeps playing behind it; Back closes it |

## Everywhere

- **The side rail is hidden while a screen has the remote**, so the screen uses the full width. **Left** from the
  screen's first column slides it back in over the screen. Up/Down move in the rail. Right or OK goes back into the
  screen, and the rail hides again.
- **Back** closes what is open first (a panel, a dialog, the controls), then goes back one screen. Back on Home moves to
  the rail; Back in the rail on Home leaves the app.
- **HOME** (the system button) always goes to the TV's launcher. The app never catches it. Use the rail, or remap a
  coloured button in Settings > Remote buttons, for the app's own Home.
- **Guide** key (where the remote has one) opens the guide. Many remotes have none, so nothing depends on it.
- **Search / mic** key opens Search listening. A spoken search needs the remote's microphone; the app asks for no
  microphone permission of its own.
- **Remote buttons** (Settings): any button the TV passes to apps can be given a job (guide, Sports, last channel,
  sleep timer, record, favourite, Fan View…). A remapped button does its new job everywhere and its old one nowhere.
- **One press, one action.** For a moment after the screen changes, a second OK is ignored, so a heavy thumb or a
  bouncing button cannot open the same channel or title twice (then needing two Backs). Holding OK still works.

## Focus rules

- Focus is always visible. FILL themes (Lumen, Midnight Blue) fill the focused item; RING themes (Classic Teal, OLED
  Black, Amber Warmth, Matrix Green) draw a ring. Focused text and icons keep readable contrast in every theme.
- Cards grow slightly when focused (8%; rows 4%). Focus animations last 120 ms (blueprint: 120–180 ms).
- Focus is never lost. When content is replaced under the cursor (a list reloads, a panel closes), the screen's entry
  point takes it. If the screen is still loading, the rail holds it.
- Coming back to a screen puts focus on what was left: the poster opened, the guide row, the group in the list.
- The focused item is scrolled fully into view. Poster walls and guide rows keep the focused row at a fixed place, so
  the screen does not jump.
- Hidden things never take focus (a folded rail, a closed panel, a covered row).
- **A held arrow stays in its panel.** Holding a direction walks through a list or row quickly but never out of it:
  it stops at the start of a row (the rail does not slide in), on now in the guide, and inside the guide's groups and
  both halves of Settings. Leaving a panel takes a fresh press. (Remotes that resend a held key as separate presses
  without a release count as held too.)

## Live TV, full screen (Watching mode)

| Key | Does |
|---|---|
| Up / CH+ | Channel up |
| Down / CH- | Channel down |
| Left | Channel list over the picture (groups on the left, channels on the right) |
| Right / Info | Controls and programme info |
| OK | Confirms a typed channel number. Otherwise opens the channel list, or pauses/plays if Settings says "OK: pause / play" |
| 0–9 | Type a channel number; OK or a short wait tunes |
| Play/Pause | Pause or resume (live pause uses the timeshift buffer) |
| Rewind / Fast-forward | 30 s back / forward |
| Left / Right while rewound | 10 s back / forward |
| Menu | Audio track (subtitles, picture size and the rest are one row down in the controls) |
| Guide | The guide, on the channel playing |
| Back | Closes what is open; with nothing open, leaves the player (to the guide when it came from there, on the channel now playing, still playing in its window) |
| Hold Back | With nothing open: stops the channel and leaves the player (nothing keeps playing in the guide's window) |

The blueprint had Up = previous channel. A TV's channel-up goes Up, and CH+ and the D-pad agree, so Up stays channel up.

The channel list opens with groups first: Live games (when there are), My teams, Favourites, Recent, All channels,
then the playlist's own groups. Right enters a group's channels, OK plays, Left goes back to the groups.

## Controls over the picture (Overlay mode)

The first press shows the controls. Only then do Left/Right move between buttons, and Down reaches the second row
(guide, live games, multiview, record…). Seeking needs the timeline to be focused, or the stream to be rewound.

## Movies and episodes

| Key | Does |
|---|---|
| OK / Up / Down / Info | Shows the controls (OK skips the intro or credits when that button is offered) |
| Left / Right, controls hidden | 10 s back / forward, shown on the timeline before it plays from there |
| Rewind / Fast-forward | 30 s |
| Play/Pause | Pause or resume |
| Back | Closes the controls, then leaves the player |

The blueprint wanted the first Left/Right to only show the controls. For films, seeking straight away with the
timeline shown is faster and is what people expect, and nothing is lost: the jump shows before it is committed.

## Guide

| Key | Does |
|---|---|
| Left / Right | Earlier / later programme on the same channel; Left at the first programme opens the groups |
| Up / Down | Channel up / down, staying at the same time of day (the cursor does not jump back to now) |
| CH+ / CH- | A page of channels |
| OK | Plays in the guide window; OK again goes full screen (or straight to full screen, as set) |
| Hold OK | Options for the channel and programme (remind, record, record the series are in the programme's details) |
| Play/Pause | Back to now |
| Menu / Info | Programme details |
| Rewind | Catch-up archive (where the provider has it) |
| Record | Record the programme |
| 0–9 | Jump to a channel number |
| Back | Closes what is open, then leaves the guide (to full screen when it was opened from there) |

## Lists, search, settings, profiles

- Lists and rows: D-pad moves, OK opens, hold OK for options (in channel lists: Move up / Move down and more).
- Search: OK on the field opens the on-screen keyboard; the remote's mic key searches by voice.
- Settings: Up/Down through sections, Right or OK into a section, OK changes a setting, Back returns.
- Profiles: Left/Right between profiles, OK chooses; a PIN is typed with the arrows or the number keys.

## How it is checked

- `feature/livetv/.../PlayerKeyMapTest`: every key in Watching mode.
- `app/.../RemoteNavigationTest` and the `ScreenshotTest` screens: real key presses through rail, guide, player,
  Movies, Sports and Settings, with checks that the focused item is whole on screen after each step.
- `app/.../DoublePressGuardTest` and ScreenshotTest "remote - OK pressed twice fast opens a title once…".
- `core/designsystem/.../KeyRepeatTrackerTest`, `BackHoldTest`, and ScreenshotTest "held arrows - stay inside…" and
  "guide - Back from full screen keeps the picture in the window, holding Back stops it" (repeats sent as the
  system sends them).
- None of this has been run on a physical TV yet. Remotes differ: some send ENTER instead of DPAD_CENTER, some have
  no Menu or Guide key. Both are covered by the key maps, but only a real device proves it.
