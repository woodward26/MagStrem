# Fan View

Live game stats beside a smaller picture, in the live player.

## Using it

- When the programme on now is a game we can match, a note offers it once: press the **green** button, or **Fan View**
  in the controls. The green button can be given another use in Settings → Remote buttons; "Fan View" is also an
  action there.
- The picture keeps 65 % (or 70 %, Settings → Sports → Fan View split) of the width, top left, 16:9. Beside it: the
  score and inning, quarter or period, team tabs (away / both / home), then one picture per sport with its chips:
  - **Baseball (MLB):** the field with runners and balls in play, the count, the pitcher/batter card and strike zone.
  - **American football (NFL):** the field with the offense driving left to right, its end zone in its colour, the
    line of scrimmage (blue), the line to gain (yellow, only when there is a down), and the drive's snaps as hops
    stacked from the top (gains white, losses red, scores gold); the drive's snaps listed under it.
  - **Basketball (NBA):** the full court, each team's field-goal attempts at the basket it attacks (home on the
    right), made filled, missed hollow; the shots listed under it.
  - **Ice hockey (NHL):** the rink, each team's shot attempts at the goal it attacks (home on the right): goals gold,
    shots on goal filled, missed hollow, blocked as crosses; the shots listed under it.

  Under the picture: the game card (count, or down and distance with the drive and earlier drives, or field goals and
  threes per team, or shots on goal, strength and goals), the win probability and the players with their box-score
  lines (batting/pitching; points, rebounds, assists, field goals; passing, rushing, receiving; goals, assists, shots,
  ice time and saves for goalies).
- **Remote:** from the picture, **Right** goes into the column beside it, **Down** to the players. **Left** or **Up**
  from a panel comes back to the picture (a blue ring shows it is focused). **Back** from a panel returns to the
  picture; **Back** on the picture closes Fan View. Back never leaves the player while Fan View is open. The channel
  keys still change channel.
- **The pictures without a pointer:** the chips under each picture say what it shows (baseball: runners, count and
  outs, last pitch, last ball in play; football: down and distance, line to gain, the drive, the last snap;
  basketball: field goals per team, threes, the last shot; hockey: shots on goal, goals, strength, the last shot).
  Focusing a chip points its part out on the picture. For football, basketball and hockey every mark is also a row in
  the list under the picture (newest first); focusing a row rings its mark.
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
  where called strikes land in recorded games (ESPN does not publish it).
- **American football** comes from ESPN's drive chart: the drive in progress (`drives.current`, else the last one),
  its snaps (timeouts, warnings, ends of periods and kickoffs are not drawn as snaps; a drive starts where its first
  snap does, so after a return), each snap's end spot (offense's frame: 100 minus yards to the end zone), and the
  results of earlier drives. Down and distance come from the live `situation` block while a game is on; after the
  game there is none, and none is shown.
- **Basketball** comes from ESPN's play-by-play: every shooting play with a spot (half court in feet, rim at (25, 0));
  free throws carry a placeholder spot (about −2 147 483 648) and are left out. Shooters named by the box score when
  the play gives only an id.
- **Ice hockey** comes from ESPN's play-by-play: goals, shots on goal, missed and blocked shots with spots (rink in
  feet, −100..100 by −42.5..42.5). Teams change ends each period; each attempt is turned so the shooter attacks one
  goal, then drawn at its team's end. Strength (power play, shorthanded) from the latest play.
- Other sports show score, clock, win probability, last play and the game's leaders.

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
  `FieldChips`, `MatchupCard`, `StrikeZone`, `GameCard`, `WinProbability`, `PlayersList`, `FanVideoRing`,
  `FootballField`, `FootballChips`, `BasketballCourt`, `BasketballChips`, `HockeyRink`, `HockeyChips`, `MarkList`,
  `SituationSummary`, `Legend`) is restartable and skippable. The side column recomposes its choice of picture only
  when the sport changes (a `derivedStateOf`), not on each play.
- **Parsers:** `EspnFanDataTest` on three games recorded 2026-11-08 (NYJ at KC final, LAL at DET in the 4th quarter,
  TB at WPG in the 3rd period), expected values read from the JSON separately: 159 field-goal attempts with 33 free
  throws left out, 81 hockey attempts with 15/22 shots on goal (the goalies' shots against), the last NFL drive's
  four snaps from KC 37, 23 earlier drives.
- **Renders:** `FanViewTest` draws each sport (screenshots 44 football, 45 basketball, 46 hockey) and drives ten new
  snaps through the football picture with zero recompositions of the stand-in surface.
- **Focus:** `FanViewTest` (Right/Down in, Left/Up out, including from a chip level with the players list) and the
  player walk test (green opens it, Right enters the panel, Back returns to the picture, Back closes Fan View without
  leaving the player).

## Known limits

- **Not run on a TV.** There is no Android TV hardware or emulator here, so the brief's macrobenchmark (dropped frames
  while toggling on a 4K stream on a low-RAM profile) has not been run. The design avoids the known causes (one surface
  resize per toggle, no recomposition on data), but no frame numbers are claimed.
- The football picture's down and distance and the basketball and hockey charts were checked on recorded games and
  hand-built states, not on a game followed live from start to end.
- ESPN's live `situation` block for baseball could not be recorded (no MLB games in November); the parser reads it
  when present and otherwise derives the situation from the last play, which is what the tests cover.
- Matching depends on the guide naming both teams. Programmes titled only "MLB Baseball" with no teams in the title or
  description are not matched (the score bug's broadcaster evidence may still find them).
- ESPN's feed is unofficial and can change or rate-limit without notice; Fan View then shows the last data it had or
  nothing.
- Team colours are not published in the data the app keeps; each team gets a stable colour from a palette.
