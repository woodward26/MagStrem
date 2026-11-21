# Integrations: keys, add-ons and where streams come from

MagStrem ships with no keys and no content of its own. Everything below is something you connect yourself, and
every entry goes through **one screen** (Settings → Media servers → Add add-on; Settings → API keys → "Add the TMDB
key from your phone"; SpatialPosters → "Set the server from your phone").

## The entry screen

Three ways to enter a value; use whichever is easiest:

- **Phone** (the default): a QR code. Scan it with your phone's camera (same Wi-Fi as the TV), type or paste the
  value on the page that opens, press Send. The page is served by the TV itself, only on its own local address, only
  while the Phone tab is on screen, for at most 5 minutes, and it accepts exactly one value (three wrong tries end
  it). It is plain HTTP on your local network: a TV cannot hold a certificate your phone would trust, so it relies on
  the one-time random code in the QR instead. Nothing is broadcast; the value is never shown back.
- **Paste**: reads the TV's clipboard when you open the tab.
- **Type it**: the remote's keyboard. The value is masked; "Show for 10 s" reveals it briefly.

Every value is **checked before it is saved**. A refused value is cleared and the reason shown; if the service could
not be reached, the value is kept and Retry offered. Saved keys show as "•••••••• saved" with Edit and Remove.

## TMDB key

What: ratings, artwork, cast, and the Trending rows. Where: themoviedb.org → Settings → API. Either the **v3 API key**
or the **v4 read-access token** works (the app authenticates with both). Stored in the encrypted key vault
(Android Keystore, AES-GCM). Without it: no Trending rows, no TMDB ratings or cast; everything else works.

## SpatialPosters server

What: your own SpatialPosters server, which draws rating and quality badges on posters. The check asks its status
page, then renders one known poster. Stored in settings (it is an address, not a secret). Remove it to go back to
plain posters.

## Stremio add-ons

**Configure the add-on on its own web page first**, then use the manifest address it gives you (it usually ends in
`/manifest.json`; `stremio://` links work too). An unconfigured add-on is refused with that instruction. The address
can carry your add-on settings, so it is kept in the encrypted secret store; only the host is shown.

What an add-on brings depends on what it declares:

- **Catalogs → rows.** Every *movie* catalog becomes its own row on **Movies**, every *series* catalog its own row on
  **TV Shows**, credited "From <add-on>", after the app's own rows (Trending, New releases… stay as they are). Other
  catalog types (channels, anime, …) are skipped. Rows page in as you scroll (up to 500 titles). A catalog that fails
  shows a Retry tile; an empty one says so.
- **Streams → sources.** On a title page the add-on's streams for that title (matched by IMDb id) appear beside your
  provider's copy.
- An add-on with both does both; a stream-only add-on adds no rows.

**Showing and hiding rows:** Settings → Media servers lists each add-on's catalogs with a switch per row; changes apply
at once. Switching a source off for Movies or TV Shows (same screen) removes its rows and titles from that tab.

**Ordering and merging rows:** Settings → Media servers → **Rows on Movies** / **Rows on TV Shows** lists every row the
tab can show (the app's own, the genre rows, each add-on catalog). Up / Down moves a row (the order is kept; rows that
appear later go after the ones you placed; **Reset order** goes back to the app's order). Shown / Hidden works for any
row. Pick two or more add-on rows, **Merge selected**, and name the row: it shows their titles interleaved (one of each
in turn, each title once), in the place of the first of them; **Unmerge** splits it again.

**Add-on order of preference:** in the same list each add-on has **Earlier** / **Later**. The preferred add-on's
section comes first on title pages, its streams win ties with other add-ons' streams of the same quality, and its
catalog rows come first on the tabs (until you order rows by hand).

**Catalogs kept on the TV:** catalog pages are stored (titles and artwork only: no add-on address, no streams, no watch
progress), so rows appear at once after a restart. A stored page younger than 6 hours is used without asking the add-on;
an older one is fetched again, and if the add-on does not answer the stored copy (up to a week old) is shown instead of
a Retry tile. Removing an add-on deletes its pages.

## The sources list on a title page

- **Your library & provider** first (the default Play), then one section per add-on.
- Chips: **Direct** plays here. **Debrid required** is a torrent: with a Real-Debrid, TorBox or Premiumize key in
  Settings → API keys it plays through the viewer's own account after a confirmation (it adds the torrent to their
  list); the service fetches it and returns an https link. **Cached** marks torrents TorBox/Premiumize already have
  (Real-Debrid has no cache check any more). Without a key, set up a debrid service on the add-on's own page instead.
  MagStrem never downloads or shares torrents itself. **Opens externally** opens the TV's browser.
- **Only playable** is on by default and hides the last two kinds; switch it off to see them with their chips. The
  choice is remembered.
- YouTube links are never listed (they do not play outside YouTube's own app).
- **Test stream:** hold OK on a source for its details, then Test stream. It asks for the start of the file (at most
  1 MiB) and says whether the source answered, how fast, what kind of file it is (from its first bytes), whether the
  server allows jumping ahead, and whether the download keeps up with the file's bitrate. Nothing is decoded, so it
  cannot promise the picture plays; it catches dead links, refusals, web pages posing as videos and slow servers.

## Trailers

- **Trailer files** from your sources play in a panel on the title page: Jellyfin's local trailers, Plex trailer extras,
  and add-on `trailerStreams` with a direct link. Back puts the trailer silently behind the title; Close stops it.
- **YouTube trailers** (TMDB's videos, Jellyfin's remote trailers, add-on YouTube ids) open in the YouTube app, or a
  browser. The app does not extract YouTube streams.
- **Sound:** expanding a trailer asks for transient, duckable audio focus and turns the sound on (Settings → Interface →
  Trailer sound when expanded, on by default). Anything else playing in the app drops to 15% and keeps playing; collapsing
  gives the sound back and restores it at once. Muting a trailer by hand holds for the rest of the session. If another app
  will not share the sound, the trailer stays silent and says "Audio busy".

## Skip intro, recap and credits (TheIntroDB)

Films and episodes with a TMDB or IMDb id get a Skip button during the intro, recap, credits and preview, from
TheIntroDB's community timings (theintrodb.org, API v4, `GET /v4/media`). Lookups need no key (5,000 a day per
address; the service's terms ask for client-side use, which this is). One request per title played, once its duration
is known (it identifies the cut); an episode is looked up by its series' id with its season and number. A 404 means
nobody has submitted times yet: no button. Settings → Playback → "Show Skip intro / credits" turns it off. Nothing is
submitted from the app.

## Privacy

Keys, add-on addresses, stream addresses and torrent hashes never appear in logs, crash logs or the diagnostics
export. Nothing is sent anywhere except to the service the value belongs to.

## Known limits

- Add-ons that need extra request headers (Authorization, API keys in headers) are not supported by the protocol;
  configure them on their page so the address carries what they need.
- Stream requests do not send extra hints (file name, video hash), so some add-ons return fewer results.
- Add-on order of preference breaks ties; it does not put a lower-quality stream above a better one.
- A film playing in the optional mpv engine is not turned down while a trailer has sound; only the standard player follows the duck.
