package com.magstrem.core.data.sports

import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.ScoreAlert
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Pure state diff: what changed in favourite-team matches between two polls. */
object ScoreDiff {
    fun alerts(previous: Map<String, Fixture>, current: List<Fixture>, isFavorite: (Fixture) -> Boolean): List<ScoreAlert> =
        current.filter(isFavorite).mapNotNull { now ->
            val before = previous[now.id] ?: return@mapNotNull null // first sighting: no alert (avoids a burst on app start)
            val score = "${now.home.name} ${now.homeScore ?: 0}–${now.awayScore ?: 0} ${now.away.name}"
            val clock = now.clock?.let { " ($it)" } ?: ""
            when {
                (now.homeScore ?: 0) > (before.homeScore ?: 0) -> ScoreAlert(now.id, now.title, "GOAL ${now.home.name}! $score$clock")
                (now.awayScore ?: 0) > (before.awayScore ?: 0) -> ScoreAlert(now.id, now.title, "GOAL ${now.away.name}! $score$clock")
                before.status == MatchStatus.SCHEDULED && now.status.isLive -> ScoreAlert(now.id, now.title, "Kick-off: ${now.title}")
                before.status != MatchStatus.FINISHED && now.status == MatchStatus.FINISHED -> ScoreAlert(now.id, now.title, "Full time: $score")
                else -> null
            }
        }
}

/**
 * While the app is in the foreground, polls live matches once a minute (only if the profile follows a
 * team) and emits score alerts for favourite-team matches. Background push is deliberately not done:
 * it would mean polling third-party APIs around the clock.
 */
@Singleton
class ScoreAlertMonitor @Inject constructor(
    private val sports: SportsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val _alerts = MutableSharedFlow<ScoreAlert>(extraBufferCapacity = 8)
    val alerts: SharedFlow<ScoreAlert> = _alerts.asSharedFlow()
    private var job: Job? = null
    private val last = HashMap<String, Fixture>()

    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                runCatching {
                    val favorites = sports.observeFavorites().first()
                    if (favorites.isNotEmpty() && sports.isConfigured()) {
                        val live = sports.live()
                        val isFav: (Fixture) -> Boolean = { f -> sports.isFavorite(f.home, favorites) || sports.isFavorite(f.away, favorites) }
                        ScoreDiff.alerts(last, live, isFav).forEach { _alerts.tryEmit(it) }
                        live.forEach { last[it.id] = it }
                    }
                }
                delay(60_000)
            }
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }
}
