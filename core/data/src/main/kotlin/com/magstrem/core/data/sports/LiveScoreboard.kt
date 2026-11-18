package com.magstrem.core.data.sports

import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.model.ChannelSuggestion
import com.magstrem.core.model.FavoriteTeam
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.MatchEvidence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Games on now, by the viewer's channel that shows each one. [myTeams] are the channels showing a game of
 * one of the viewer's favourite teams. Empty when no sports source is set up.
 */
data class LiveBoard(val byChannel: Map<Long, Fixture> = emptyMap(), val myTeams: Set<Long> = emptySet()) {
    companion object { val EMPTY = LiveBoard() }
}

/**
 * One shared view of live games for the channel list, the guide and the player, refreshed every minute while
 * something on screen uses it (the sports repository caches its own calls, so this adds no extra traffic).
 * A game is placed on a channel only on firm or likely evidence from the guide (never on a guess).
 */
@Singleton
class LiveScoreboard @Inject constructor(
    private val sports: SportsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val logos: TeamLogoResolver,
) {
    val board: StateFlow<LiveBoard> = flow {
        while (true) {
            emit(if (runCatching { sports.isConfigured() }.getOrDefault(false)) {
                val live = runCatching { sports.live() }.getOrDefault(emptyList())
                val watch = runCatching { sports.watchable(live) }.getOrDefault(emptyMap())
                val favourites = runCatching { sports.observeFavorites().first() }.getOrDefault(emptyList())
                val board = index(live, watch, favourites) { team, favs -> sports.isFavorite(team, favs) }
                // Logos for the games placed on channels (the guide and lists show them): the source's own, else
                // TheSportsDB's badge (kept in Room, so this is a lookup once per team, a cache read after).
                val filled = HashMap<String, Fixture>()
                board.copy(byChannel = board.byChannel.mapValues { (_, f) -> filled[f.id] ?: logos.withLogos(f).also { filled[f.id] = it } })
            } else LiveBoard.EMPTY)
            delay(REFRESH_MS)
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), LiveBoard.EMPTY)

    companion object {
        const val REFRESH_MS = 60_000L

        /** Pure: which game each channel shows (the most confident suggestion wins), and which are the viewer's teams'. */
        fun index(
            live: List<Fixture>,
            watch: Map<String, List<ChannelSuggestion>>,
            favourites: List<FavoriteTeam>,
            isFavourite: (com.magstrem.core.model.Team, List<FavoriteTeam>) -> Boolean,
        ): LiveBoard {
            val best = HashMap<Long, Pair<Double, Fixture>>()
            val mine = HashSet<Long>()
            for (f in live) {
                if (!f.status.isLive) continue
                val ours = favourites.isNotEmpty() && (isFavourite(f.home, favourites) || isFavourite(f.away, favourites))
                for (s in watch[f.id].orEmpty()) {
                    if (s.evidence == MatchEvidence.POSSIBLE) continue
                    val current = best[s.channelId]
                    if (current == null || s.confidence > current.first) best[s.channelId] = s.confidence to f
                    if (ours) mine += s.channelId
                }
            }
            return LiveBoard(best.mapValues { it.value.second }, mine)
        }
    }
}
