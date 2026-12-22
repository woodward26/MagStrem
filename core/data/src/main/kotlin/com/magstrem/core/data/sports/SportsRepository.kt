package com.magstrem.core.data.sports

import com.magstrem.core.data.correctedWithin
import com.magstrem.core.data.widestMillis
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import com.magstrem.core.model.TickerItem
import com.magstrem.core.model.TickerFeed
import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.data.work.MatchReminderWorker
import com.magstrem.core.database.SportsChannelOverrideEntity
import com.magstrem.core.database.EpgDao
import com.magstrem.core.database.MatchReminderEntity
import com.magstrem.core.database.SportsCacheEntity
import com.magstrem.core.database.SportsDao
import com.magstrem.core.database.FavoriteTeamEntity
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.matching.FixtureChannelMatcher
import com.magstrem.core.matching.LogicalChannels
import com.magstrem.core.matching.NameNormalizer
import com.magstrem.core.matching.SportsChannel
import com.magstrem.core.matching.SportsGuideEntry
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelSuggestion
import com.magstrem.core.model.FavoriteTeam
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.MatchEvidence
import com.magstrem.core.model.Sport
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.SportsSettings
import com.magstrem.core.model.StandingRow
import com.magstrem.core.model.Team
import com.magstrem.data.sports.EspnProvider
import com.magstrem.data.sports.FootballDataProvider
import com.magstrem.data.sports.SportsException
import com.magstrem.data.sports.SportsProvider
import com.magstrem.data.sports.TheSportsDbProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class SportsEndpoints(
    val footballData: HttpUrl = "https://api.football-data.org/v4/".toHttpUrl(),
    val sportsDbV1: HttpUrl = "https://www.thesportsdb.com/api/v1/json/".toHttpUrl(),
    val sportsDbV2: HttpUrl = "https://www.thesportsdb.com/api/v2/json/".toHttpUrl(),
    val espn: HttpUrl = "https://site.api.espn.com/apis/".toHttpUrl(),
    val mlb: HttpUrl = "https://statsapi.mlb.com/api/".toHttpUrl(),
    val nhl: HttpUrl = "https://api-web.nhle.com/v1/".toHttpUrl(),
)

/**
 * Sports data from the providers the user configured, cached in Room, merged and de-duplicated, plus
 * favourites, match reminders and "where to watch" built from the user's own channels and guide.
 */
@Singleton
class SportsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val secrets: SecretStore,
    private val settings: SettingsRepository,
    private val dao: SportsDao,
    private val epgDao: EpgDao,
    private val playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    private val profiles: ProfileRepository,
    private val endpoints: SportsEndpoints,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) : com.magstrem.core.common.Trimmable {
    private val keyState = MutableStateFlow(SportsSettings())
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    // Providers are kept (not rebuilt per call) so their rate limiters see every request.
    private var providerCache: Pair<String, List<SportsProvider>>? = null
    private val memory = HashMap<String, Pair<Long, Any>>()
    /**
     * One load per key at a time: screens opening together (home, the guide's sports header, the hub) ask for the same
     * day and the same live scores at once, and each copy of a load is a dozen or more requests to a provider whose
     * limiter then queues them for minutes. A caller arriving during a load waits for it and reads its result.
     */
    private val listLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private val memoLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    override val trimName = "Sports answers"
    override fun trim(level: com.magstrem.core.common.TrimLevel) {
        if (!level.atLeast(com.magstrem.core.common.TrimLevel.LOW)) return
        synchronized(memory) { memory.clear() }
        fanViewCache.clear()
    }

    val settingsFlow: Flow<SportsSettings> = combine(keyState, settings.sportsFeeds, settings.sportsOverlay, settings.espnEnabled, settings.leagueFeedsEnabled) { k, feeds, overlay, espn, leagueFeeds ->
        k.copy(preferredFeeds = feeds, overlayEnabled = overlay, espnEnabled = espn, leagueFeedsEnabled = leagueFeeds)
    }

    suspend fun setLeagueFeedsEnabled(enabled: Boolean) = withContext(io) {
        settings.setLeagueFeedsEnabled(enabled)
        providerCache = null
        synchronized(memory) { memory.clear() }
    }

    suspend fun setEspnEnabled(enabled: Boolean) = withContext(io) {
        settings.setEspnEnabled(enabled)
        providerCache = null
        synchronized(memory) { memory.clear() }
    }

    suspend fun refreshKeys() = withContext(io) {
        keyState.value = SportsSettings(footballDataKey = secrets.get(FD_KEY) != null, sportsDbKey = secrets.get(TSDB_KEY) != null)
    }

    suspend fun setKey(provider: SportsProviderId, key: String?) = withContext(io) {
        val k = when (provider) {
            SportsProviderId.FOOTBALL_DATA -> FD_KEY
            SportsProviderId.THESPORTSDB -> TSDB_KEY
            SportsProviderId.ESPN -> return@withContext // keyless: use setEspnEnabled
            SportsProviderId.MLB_STATS, SportsProviderId.NHL_WEB -> return@withContext // keyless: use setLeagueFeedsEnabled
        }
        if (key.isNullOrBlank()) secrets.remove(k) else secrets.put(k, key.trim())
        providerCache = null
        synchronized(memory) { memory.clear() }
        refreshKeys()
    }

    suspend fun isConfigured(): Boolean = providers().isNotEmpty()

    private var headlineCache: Triple<Long, List<TickerFeed>, List<TickerItem.Headline>>? = null

    /**
     * Score ticker entries for [feeds] from ESPN's public site data (empty when ESPN is switched off): each
     * league's games today, live first, followed by one of the league's headlines. Headlines are fetched at
     * most every 10 minutes; scores on every call. A league that fails is left out rather than failing all.
     */
    suspend fun ticker(feeds: Set<TickerFeed>, now: Long = System.currentTimeMillis()): List<TickerItem> = withContext(io) {
        val espn = providers().filterIsInstance<EspnProvider>().firstOrNull() ?: return@withContext emptyList()
        val scoreFeeds = TickerFeed.entries.filter { it in feeds && it.espnPath != null }
        val scores = coroutineScope { scoreFeeds.map { f -> async { runCatching { espn.tickerScores(f) }.getOrDefault(emptyList()) } }.awaitAll() }
        val headlines = if (TickerFeed.NEWS !in feeds) emptyList() else {
            val sources = scoreFeeds.ifEmpty { listOf(TickerFeed.NFL, TickerFeed.NBA) }
            headlineCache?.takeIf { (at, src, _) -> src == sources && now - at < 10 * 60_000 }?.third ?: run {
                val logos = scoreFeeds.zip(scores).associate { (f, list) -> f to list.firstOrNull()?.leagueLogo }
                val fresh = coroutineScope {
                    sources.map { f -> async { runCatching { espn.headlines(f, 2) }.getOrDefault(emptyList()).map { TickerItem.Headline(f, logos[f], it) } } }.awaitAll()
                }.flatten()
                headlineCache = Triple(now, sources, fresh)
                fresh
            }
        }
        val byFeed = headlines.groupBy { it.feed }
        buildList {
            // Leagues with games on right now come first; otherwise the viewer's order.
            scoreFeeds.zip(scores).sortedBy { (_, list) -> if (list.any { it.state == TickerItem.State.LIVE }) 0 else 1 }
                .forEach { (f, list) -> addAll(list); byFeed[f]?.firstOrNull()?.let(::add) }
            // Headlines not placed after a league (second headlines, or news without scores) go at the end.
            addAll(headlines.filter { h -> h !in this })
        }
    }

    private suspend fun providers(): List<SportsProvider> {
        val fd = secrets.get(FD_KEY)
        val ts = secrets.get(TSDB_KEY)
        val espn = settings.espnEnabled.first()
        val leagueFeeds = settings.leagueFeedsEnabled.first()
        val sig = "${fd?.hashCode()}:${ts?.hashCode()}:$espn:$leagueFeeds"
        providerCache?.takeIf { it.first == sig }?.let { return it.second }
        val list = listOfNotNull(
            if (espn) EspnProvider(http, base = endpoints.espn) else null,
            if (leagueFeeds) com.magstrem.data.sports.MlbProvider(http, endpoints.mlb) else null,
            if (leagueFeeds) com.magstrem.data.sports.NhlProvider(http, endpoints.nhl) else null,
            fd?.let { FootballDataProvider(http, it, endpoints.footballData) },
            ts?.let { TheSportsDbProvider(http, it, endpoints.sportsDbV1, endpoints.sportsDbV2) },
        )
        providerCache = sig to list
        return list
    }

    private suspend fun provider(fixtureOrLeagueId: String): SportsProvider? {
        val name = fixtureOrLeagueId.substringBefore(':')
        return providers().firstOrNull { it.id.name == name }
    }

    /** Fixtures on a local date, from every configured provider, de-duplicated. */
    suspend fun fixtures(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<Fixture> = withContext(io) {
        val today = LocalDate.now(zone)
        val ttl = when {
            date == today -> TimeUnit.MINUTES.toMillis(5)
            date.isBefore(today) -> TimeUnit.HOURS.toMillis(6)
            else -> TimeUnit.MINUTES.toMillis(30)
        }
        val all = providers().flatMap { p ->
            cachedList("fx:${p.id}:$date:${zone.id}", ttl) { p.fixtures(date, zone) }
        }
        dedupe(all).sortedBy { it.startMillis }
    }

    suspend fun live(): List<Fixture> = withContext(io) {
        dedupe(providers().flatMap { p -> memoize("live:${p.id}", LIVE_TTL) { guarded { p.live() } }.orEmpty() })
    }

    suspend fun detail(fixtureId: String): FixtureDetail? = withContext(io) {
        val p = provider(fixtureId) ?: return@withContext null
        memoize("detail:$fixtureId", LIVE_TTL) { guarded { p.detail(fixtureId) } }
    }

    /**
     * The game's detail for Fan View, with the reason when there is none: like [detail] (answers kept [LIVE_TTL]),
     * but a failure is thrown as a [SportsException] (network, HTTP, malformed or changed data) instead of null, so
     * the panel can tell "no answer" from "an answer it cannot read".
     */
    suspend fun liveDetail(fixtureId: String): FixtureDetail = withContext(io) {
        val p = provider(fixtureId) ?: throw SportsException("No sports source for this game", SportsException.Kind.NOT_FOUND)
        memoize("detail:$fixtureId", LIVE_TTL) {
            try {
                p.detail(fixtureId).also { _lastError.value = null }
            } catch (e: SportsException) {
                Log.w(TAG, "sports provider: ${e.kind}")
                _lastError.value = e.message
                throw e
            }
        }!!
    }

    /**
     * A team's badge from TheSportsDB, for teams whose source publishes no logo. Uses the TheSportsDB key the viewer
     * set up (none is built in): without one the answer is [TeamLogoResolver.Lookup.Unavailable].
     */
    suspend fun teamBadge(team: String, league: String?): TeamLogoResolver.Lookup = withContext(io) {
        val tsdb = providers().filterIsInstance<TheSportsDbProvider>().firstOrNull() ?: return@withContext TeamLogoResolver.Lookup.Unavailable
        try {
            tsdb.teamBadge(team, league)?.let { TeamLogoResolver.Lookup.Found(it) } ?: TeamLogoResolver.Lookup.NotFound
        } catch (e: SportsException) {
            Log.w(TAG, "team badge lookup: ${e.kind}")
            TeamLogoResolver.Lookup.Unavailable
        }
    }

    suspend fun standings(leagueId: String): List<StandingRow> = withContext(io) {
        val p = provider(leagueId) ?: return@withContext emptyList()
        val key = "table:$leagueId"
        dao.cached(key)?.takeIf { System.currentTimeMillis() - it.fetchedAt < TABLE_TTL }?.let { return@withContext SportsCodec.decodeTable(it.json) }
        val rows = guarded { p.standings(leagueId) } ?: return@withContext dao.cached(key)?.let { SportsCodec.decodeTable(it.json) }.orEmpty()
        dao.putCache(SportsCacheEntity(key, SportsCodec.encodeTable(rows), System.currentTimeMillis()))
        rows
    }

    suspend fun searchTeams(query: String): List<Team> = withContext(io) {
        providers().flatMap { p -> guarded { p.searchTeams(query) }.orEmpty() }
    }

    // ---------------- favourites ----------------

    fun observeFavorites(): Flow<List<FavoriteTeam>> = profiles.activeProfileId.flatMapLatest { pid ->
        dao.observeFavorites(pid).map { l -> l.map { FavoriteTeam(SportsProviderId.valueOf(it.provider), it.teamId, it.name, it.badgeUrl) } }
    }

    suspend fun toggleFavorite(team: Team): Boolean = withContext(io) {
        val pid = profiles.activeId()
        val provider = team.id.substringBefore(':')
        val exists = dao.favorites(pid).any { it.provider == provider && it.teamId == team.id }
        if (exists) dao.removeFavorite(pid, provider, team.id) else dao.addFavorite(FavoriteTeamEntity(pid, provider, team.id, team.name, team.badgeUrl, System.currentTimeMillis()))
        !exists
    }

    /** True if [team] is a favourite, by id or (across providers) by normalised name. */
    fun isFavorite(team: Team, favorites: List<FavoriteTeam>): Boolean =
        favorites.any { it.teamId == team.id || norm(it.name) == norm(team.name) }

    // ---------------- reminders ----------------

    fun observeReminderIds(): Flow<Set<String>> = profiles.activeProfileId.flatMapLatest { pid ->
        dao.observeReminders(pid, System.currentTimeMillis()).map { l -> l.map { it.fixtureId }.toSet() }
    }

    /** Toggles a kick-off reminder (5 minutes before). Returns true if a reminder now exists. */
    suspend fun toggleReminder(f: Fixture): Boolean = withContext(io) {
        val pid = profiles.activeId()
        dao.reminder(pid, f.id)?.let { existing ->
            dao.deleteReminder(existing.id)
            WorkManager.getInstance(context).cancelUniqueWork(workName(existing.id))
            return@withContext false
        }
        if (f.startMillis <= System.currentTimeMillis()) return@withContext false
        val id = dao.addReminder(MatchReminderEntity(profileId = pid, fixtureId = f.id, title = f.title, league = f.league.name, startMillis = f.startMillis, createdAt = System.currentTimeMillis()))
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(id), ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<MatchReminderWorker>()
                .setInitialDelay((f.startMillis - LEAD_MS - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(MatchReminderWorker.KEY_ID to id)).build(),
        )
        true
    }

    internal suspend fun reminderById(id: Long) = withContext(io) { dao.reminderById(id) }

    // ---------------- where to watch ----------------

    /**
     * "Fix channel": from now on [fixture]'s games for [teamName] (or, with null, every game of its league) are on
     * [channel], before anything the matcher would guess. Kept in Room per profile; survives playlist refreshes.
     */
    suspend fun fixChannel(fixture: Fixture, teamName: String?, channel: Channel) = withContext(io) {
        dao.upsertOverride(
            SportsChannelOverrideEntity(
                profileId = profiles.activeId(), league = fixture.league.name, teamName = teamName.orEmpty(),
                channelKey = "${channel.playlistId}:${channel.remoteId}", createdAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Forgets the correction for [teamName] (null: the league-wide one) in [fixture]'s league, and the channel this
     * game remembers: back to what the guide and the channel names say.
     */
    suspend fun clearFix(fixture: Fixture, teamName: String?) = withContext(io) {
        dao.deleteOverride(profiles.activeId(), fixture.league.name, teamName.orEmpty())
        saveRemembered(remembered() - gameKey(fixture))
    }

    /** The channel the viewer fixed for [fixture] (either team's, else its league's); null when none or it is gone. */
    suspend fun fixedChannel(fixture: Fixture): Channel? = withContext(io) {
        val teams = listOf(fixture.home.name, fixture.away.name)
        dao.overridesFor(profiles.activeId(), fixture.league.name, teams).firstNotNullOfOrNull { o ->
            val pid = o.channelKey.substringBefore(':').toLongOrNull() ?: return@firstNotNullOfOrNull null
            runCatching { channels.channelByRemoteId(pid, o.channelKey.substringAfter(':')) }.getOrNull()
        }
    }

    /** Channels the viewer just chose for a game, waiting for their picture: channel id to the game and when. */
    private val chosen = java.util.concurrent.ConcurrentHashMap<Long, Pair<String, Long>>()

    /** The viewer picked [channelId] to watch [fixture]. The game remembers it once its picture is on ([played]). */
    fun chosenFor(fixture: Fixture, channelId: Long) { chosen[channelId] = gameKey(fixture) to System.currentTimeMillis() }

    /** [channelId] shows a picture: the game it was just chosen for, if any, starts on it from now on. */
    suspend fun played(channelId: Long) {
        val (game, at) = chosen.remove(channelId) ?: return
        if (System.currentTimeMillis() - at > CHOSEN_FOR_MS) return
        withContext(io) {
            if (profiles.isPrivateViewing()) return@withContext
            val c = channels.channel(channelId) ?: return@withContext
            saveRemembered(remembered() - game + (game to "${c.playlistId}:${c.remoteId}"))
        }
    }

    /** One game whichever provider described it: its teams and its start. */
    private fun gameKey(f: Fixture) = "${norm(f.home.name)}|${norm(f.away.name)}|${f.startMillis / (15 * 60_000)}"

    private suspend fun rememberedKey() = "remembered-channels:${profiles.activeId()}"

    /** Game to channel ("playlistId:remoteId"), oldest first. */
    private suspend fun remembered(): Map<String, String> =
        dao.cached(rememberedKey())?.json.orEmpty().lineSequence().mapNotNull { l -> l.split('\t', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    private suspend fun saveRemembered(games: Map<String, String>) = dao.putCache(
        SportsCacheEntity(rememberedKey(), games.entries.toList().takeLast(REMEMBERED_GAMES).joinToString("\n") { "${it.key}\t${it.value}" }, System.currentTimeMillis()),
    )

    /**
     * Channels showing [fixture], from guide/channel-name evidence only. Searches every playlist; stream
     * versions are collapsed to their primary channel.
     */
    suspend fun whereToWatch(fixture: Fixture): List<ChannelSuggestion> = watchable(listOf(fixture))[fixture.id].orEmpty()

    /**
     * Channels for many fixtures at once: the channel list is grouped once and the guide is read once for the
     * whole time span, so a Home screen with a dozen live games costs one pass, not a dozen.
     */
    suspend fun watchable(fixtures: List<Fixture>): Map<String, List<ChannelSuggestion>> = withContext(io) {
        if (fixtures.isEmpty()) return@withContext emptyMap()
        val allPlaylists = playlists.observe().first()
        val primaryOf = HashMap<Pair<Long, String>, Channel>()
        val logical = allPlaylists.flatMap { pl ->
            LogicalChannels.group(channels.zapList(pl.id)).onEach { lc -> lc.variants.forEach { v -> primaryOf[v.playlistId to v.remoteId] = lc.primary } }
        }
        if (logical.isEmpty()) return@withContext emptyMap()
        val sportsChannels = logical.map { SportsChannel(it.primary.id, it.primary.name, it.primary.number, it.primary.logoUrl, it.primary.categoryName, it.variants.firstNotNullOfOrNull { v -> v.health?.lastVideo }) }
        val nowMs = System.currentTimeMillis()
        val from = minOf(fixtures.minOf { it.startMillis } - 30 * 60_000, if (fixtures.any { it.status.isLive }) nowMs - 60_000 else Long.MAX_VALUE)
        val to = maxOf(fixtures.maxOf { it.startMillis } + 120 * 60_000, if (fixtures.any { it.status.isLive }) nowMs + 60_000 else Long.MIN_VALUE)
        val fixes = settings.current().guideFixes
        val guideAll = epgDao.programmesAround(from - fixes.widestMillis(), to + fixes.widestMillis()).correctedWithin(fixes, from, to).mapNotNull { p ->
            val ch = primaryOf[p.playlistId to p.remoteId] ?: return@mapNotNull null
            SportsGuideEntry(ch.id, p.title, p.subTitle, p.description, p.categories?.split('\n').orEmpty(), p.startMillis, p.stopMillis)
        }
        val feeds = settings.sportsFeeds.first().toSet()
        val byId = logical.associateBy { it.primary.id }
        val matcher = FixtureChannelMatcher(feeds)
        val now = System.currentTimeMillis()
        // The viewer's own corrections come first and replace the matcher's guesses for that game.
        val fixed = fixtures.associate { f -> f.id to fixedChannel(f) }
        val remembered = remembered()
        val all = fixtures.associate { fixture ->
            fixed[fixture.id]?.let { c ->
                val primary = primaryOf[c.playlistId to c.remoteId] ?: c
                return@associate fixture.id to listOf(ChannelSuggestion(primary.id, primary.name, primary.number, primary.logoUrl, 1.0, MatchEvidence.STRONG, "Your choice (Fix channel)", false))
            }
            val window = guideAll.filter {
                (it.stopMillis > fixture.startMillis - 30 * 60_000 && it.startMillis < fixture.startMillis + 120 * 60_000) ||
                    (fixture.status.isLive && it.startMillis <= now && it.stopMillis > now)
            }
            val found = matcher.match(fixture, sportsChannels, window, now).mapNotNull { m ->
                val c = byId[m.channelId]?.primary ?: return@mapNotNull null
                ChannelSuggestion(c.id, c.name, c.number, c.logoUrl, m.confidence, m.evidence, m.reason, m.fromGuide)
            }
            // The channel this very game played on last time comes first, with the evidence there is for it: when the
            // guide has since put another game there, that game still takes it (below).
            val last = remembered[gameKey(fixture)]?.let { key ->
                key.substringBefore(':').toLongOrNull()?.let { pid -> primaryOf[pid to key.substringAfter(':')] }
            }
            fixture.id to if (last == null) found else {
                val known = found.firstOrNull { it.channelId == last.id }
                listOf(
                    known?.copy(reason = WORKED, evidence = if (known.evidence == MatchEvidence.POSSIBLE) MatchEvidence.LIKELY else known.evidence)
                        ?: ChannelSuggestion(last.id, last.name, last.number, last.logoUrl, 0.6, MatchEvidence.LIKELY, WORKED),
                ) + found.filter { it.channelId != last.id }
            }
        }
        // A channel shows one game at a time: when two simultaneous fixtures claim it, the one with the stronger
        // evidence (usually the guide naming the teams) keeps it.
        val best = HashMap<Long, Double>()
        fixtures.filter { it.status.isLive }.forEach { f -> all[f.id].orEmpty().forEach { s -> best.merge(s.channelId, s.confidence, ::maxOf) } }
        all.mapValues { (id, list) ->
            val live = fixtures.firstOrNull { it.id == id }?.status?.isLive == true
            if (!live) list else list.filter { it.confidence >= (best[it.channelId] ?: 0.0) }
        }
    }

    /**
     * The live fixture most likely on [channel] right now (for the player overlay). Only STRONG or LIKELY
     * evidence counts: a wrong scoreboard over the wrong match is worse than none.
     */
    suspend fun liveFixtureOn(channel: Channel): Fixture? = withContext(io) {
        val now = System.currentTimeMillis()
        val live = live().ifEmpty { return@withContext null }
        // A game the viewer fixed to this channel wins over anything the guide suggests.
        live.firstOrNull { f -> fixedChannel(f)?.let { it.playlistId == channel.playlistId && it.remoteId == channel.remoteId } == true }?.let { return@withContext it }
        val fixes = settings.current().guideFixes
        val guide = epgDao.programmesAround(now - 60_000 - fixes.widestMillis(), now + 60_000 + fixes.widestMillis()).correctedWithin(fixes, now - 60_000, now + 60_000)
            .filter { it.playlistId == channel.playlistId && it.remoteId == channel.remoteId }
            .map { SportsGuideEntry(channel.id, it.title, it.subTitle, it.description, it.categories?.split('\n').orEmpty(), it.startMillis, it.stopMillis) }
        val me = listOf(SportsChannel(channel.id, channel.name, channel.number, channel.logoUrl, channel.categoryName, channel.health?.lastVideo))
        // Score every live fixture and keep the best: a channel the provider lists as broadcaster (LIKELY) must
        // not beat the game the channel's own guide names (STRONG), or the overlay shows the wrong match.
        live.mapNotNull { f ->
            // The guide programme started before kick-off typically; widen to the actual kick-off.
            FixtureChannelMatcher().match(f, me, guide.map { it.copy(startMillis = minOf(it.startMillis, f.startMillis)) })
                .filter { it.evidence != MatchEvidence.POSSIBLE }.maxByOrNull { it.confidence }?.let { f to it.confidence }
        }.maxByOrNull { it.second }?.first
    }

    private val fanViewCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String?, Long>>()

    /**
     * The live game on [channel] for Fan View, or null (then Fan View is not offered). The programme on now is read
     * from the guide and its title (else description) matched to a live game by its two teams ([SportsMatcher]);
     * failing that, the broadcaster / guide evidence the score bug uses ([liveFixtureOn]). The answer is kept for the
     * rest of the programme (a "no game" for 5 minutes, as a game may still start).
     */
    suspend fun fanViewGame(channel: Channel, now: Long = System.currentTimeMillis()): Fixture? = withContext(io) {
        val fixes = settings.current().guideFixes
        val programme = epgDao.programmesAround(now - 60_000 - fixes.widestMillis(), now + 60_000 + fixes.widestMillis()).correctedWithin(fixes, now - 60_000, now + 60_000)
            .firstOrNull { it.playlistId == channel.playlistId && it.remoteId == channel.remoteId && it.startMillis <= now && it.stopMillis > now }
        val key = "${channel.id}|${programme?.startMillis}"
        val live = live()
        fanViewCache[key]?.takeIf { it.second > now }?.let { (id, _) -> return@withContext id?.let { i -> live.firstOrNull { it.id == i } } }
        val found = programme?.let { com.magstrem.core.matching.SportsMatcher.match(it.title, it.description, live, now) }
            ?: runCatching { liveFixtureOn(channel) }.getOrNull()
        fanViewCache[key] = found?.id to (if (found != null) (programme?.stopMillis ?: (now + 30 * 60_000)) else now + 5 * 60_000)
        found
    }

    // ---------------- internals ----------------

    /**
     * Same match from several providers: keep the richest. ESPN publishes clocks, stats and broadcasters; then
     * the league's own feed (MLB, NHL); then football-data.org for football; then TheSportsDB. Broadcasters from
     * every copy are merged in, the league's own list first: it names each regional network.
     */
    private fun dedupe(list: List<Fixture>): List<Fixture> = list
        .groupBy { "${norm(it.home.name)}|${norm(it.away.name)}|${it.startMillis / (15 * 60_000)}" }
        .map { (_, same) ->
            val best = same.minByOrNull { f ->
                when {
                    f.id.startsWith(SportsProviderId.ESPN.name) -> 0
                    f.id.startsWith(SportsProviderId.MLB_STATS.name) || f.id.startsWith(SportsProviderId.NHL_WEB.name) -> 1
                    f.sport == Sport.SOCCER && f.id.startsWith(SportsProviderId.FOOTBALL_DATA.name) -> 1
                    else -> 2
                }
            }!!
            val league = same.filter { it.id.startsWith(SportsProviderId.MLB_STATS.name) || it.id.startsWith(SportsProviderId.NHL_WEB.name) }
            best.copy(broadcasts = (league + (same - league.toSet())).flatMap { it.broadcasts }.distinctBy { it.name.lowercase() })
        }

    private fun norm(name: String) = NameNormalizer.normalize(name).tokens.filter { it !in setOf("fc", "afc", "cf", "sc", "ac", "club") }.joinToString(" ")

    private suspend fun cachedList(key: String, ttl: Long, load: () -> List<Fixture>): List<Fixture> =
        listLocks.getOrPut(key) { kotlinx.coroutines.sync.Mutex() }.withLock { cachedListOnce(key, ttl, load) }

    private suspend fun cachedListOnce(key: String, ttl: Long, load: () -> List<Fixture>): List<Fixture> {
        val cached = dao.cached(key)
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt < ttl) return SportsCodec.decodeFixtures(cached.json)
        val fresh = guarded(load) ?: return cached?.let { SportsCodec.decodeFixtures(it.json) }.orEmpty() // stale beats nothing when offline
        dao.putCache(SportsCacheEntity(key, SportsCodec.encodeFixtures(fresh), System.currentTimeMillis()))
        return fresh
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> memoize(key: String, ttl: Long, load: () -> T?): T? = synchronized(memoLocks.getOrPut(key) { Any() }) {
        synchronized(memory) { memory[key] }?.takeIf { System.currentTimeMillis() - it.first < ttl }?.let { return it.second as T }
        val v = load() ?: return null
        synchronized(memory) { memory[key] = System.currentTimeMillis() to v }
        v
    }

    private fun <T> guarded(block: () -> T): T? = try {
        block().also { _lastError.value = null }
    } catch (e: SportsException) {
        Log.w(TAG, "sports provider: ${e.kind}")
        _lastError.value = e.message
        null
    }

    companion object {
        private const val TAG = "MagSports"
        const val FD_KEY = "sports:footballdata"
        const val TSDB_KEY = "sports:thesportsdb"
        const val LEAD_MS = 5 * 60_000L
        private const val LIVE_TTL = 30_000L
        /** [ChannelSuggestion.reason] of the channel a game remembers. */
        const val WORKED = "Worked last time"

        /** A channel chosen for a game has this long to show its picture. */
        private const val CHOSEN_FOR_MS = 5 * 60_000L
        private const val REMEMBERED_GAMES = 50
        private val TABLE_TTL = TimeUnit.HOURS.toMillis(6)
        fun workName(id: Long) = "match-reminder-$id"
    }
}
