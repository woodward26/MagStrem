# Fan View

Live game stats beside a smaller picture, in the live player.

## Using it

- When the programme on now is a game we can match, a note offers it once: press the **green** button, or **Fan View**
  in the controls. The green button can be given another use in Settings → Remote buttons; "Fan View" is also an
  action there.
- The picture keeps 65 % (or 70 %, Settings → Sports → Fan View split) of the width, top left, 16:9. Beside it: the
  score and inning or clock, team tabs (away / both / home), and for baseball the field, the chips and the
  pitcher/batter card. Under it: the count, the win probability and the players.
- **Remote:** from the picture, **Right** goes into the column beside it, **Down** to the players. **Left** or **Up**
  from a panel comes back to the picture (a blue ring shows it is focused). **Back** from a panel returns to the
  picture; **Back** on the picture closes Fan View. Back never leaves the player while Fan View is open. The channel
  keys still change channel.
- **The field without a pointer:** the chips under the field say what it shows (runners, count and outs, last pitch,
  last ball in play). Focusing a chip points its part out on the field.
- Settings → Sports: **Auto-open Fan View on matched games** (off by default), **Fan View split** (65/35 or 70/30).
- **Spoiler-free** hides Fan View entirely (it shows scores).

## Where the data comes from

- **Matching:** IPTV streams carry no game ids. The programme on now is read from the guide; its title (else its
  description) is split into two sides ("Yankees vs Red Sox", "Boston Red Sox at New York Yankees", "NBA: Lakers @
  Pistons") and both must match the teams of one live game, by full name, short name or nickname. One side is never
  enough. Failing that, the score bug's broadcaster/guide evidence is used. The answer is kept for the programme; a
  miss is retried after 5 minutes. No match: no Fan View button, no note.
- **Live data:** `SportsDataProvider` is the panel's only data interface. The live implementation polls the game's
  detail every 15 s while it is live (the repository keeps each answer 30 s), from ESPN first. Unchanged answers are
  not passed on; polling stops when the game ends and whenever Fan View closes. A mock implementation
  (`MockSportsDataProvider`, a new pitch every 10 s) drives the tests and renders.
- **Baseball** comes from ESPN's play-by-play: inning, count, outs, runners, the pitcher and batter with their
  box-score lines, the current at-bat's pitches (type, speed, location) and one ball in play per at-bat (spray chart:
  250-unit space, home plate near (125, 200), about 2.5 ft per unit). The strike zone drawn is approximate: the box
  where called strikes land in recorded games (ESPN does not publish it). Other sports show score, clock, win
  probability, last play and the game's leaders.

## Evidence

- **Video isolation:** the picture is the same `PlayerView`/`SurfaceView`; Fan View changes its modifier once on
  open/close (no per-frame resize, so no surface churn). Live data lives in `FanViewViewModel`, not the player's;
  `PlayerScreen` only collects the game's identity and open/closed, so a pitch never recomposes it.
  `FanViewTest` drives ten pitches through the panels next to a stand-in surface that counts its compositions: zero
  recompositions of the stand-in.
- **Draw-phase updates:** the field is one `drawWithCache` canvas: the park's paths are built once per size, and the
  runners, balls in play, count dots and highlights are read inside `onDrawBehind`, so a new pitch invalidates the
  drawing, not the composition. The win-probability bar animates an `Animatable` read in `drawBehind`.
- **Compose compiler report** (`./gradlew :feature:livetv:compileReleaseKotlin -PcomposeReports=true`): every Fan View
  composable (`FanViewPanels`, `FanViewContent`, `SideColumn`, `ScoreHeader`, `TeamBadge`, `BaseballField`,
  `FieldChips`, `MatchupCard`, `StrikeZone`, `GameCard`, `WinProbability`, `PlayersList`, `FanVideoRing`) is
  restartable and skippable.
- **Focus:** `FanViewTest` (Right/Down in, Left/Up out, including from a chip level with the players list) and the
  player walk test (green opens it, Right enters the panel, Back returns to the picture, Back closes Fan View without
  leaving the player).

## Known limits

- **Not run on a TV.** There is no Android TV hardware or emulator here, so the brief's macrobenchmark (dropped frames
  while toggling on a 4K stream on a low-RAM profile) has not been run. The design avoids the known causes (one surface
  resize per toggle, no recomposition on data), but no frame numbers are claimed.
- ESPN's live `situation` block for baseball could not be recorded (no MLB games in November); the parser reads it
  when present and otherwise derives the situation from the last play, which is what the tests cover.
- Matching depends on the guide naming both teams. Programmes titled only "MLB Baseball" with no teams in the title or
  description are not matched (the score bug's broadcaster evidence may still find them).
- ESPN's feed is unofficial and can change or rate-limit without notice; Fan View then shows the last data it had or
  nothing.
- Team colours are not published in the data the app keeps; each team gets a stable colour from a palette.
