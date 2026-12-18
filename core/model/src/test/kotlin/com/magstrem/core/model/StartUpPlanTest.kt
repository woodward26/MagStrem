package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StartUpPlanTest {
    private val away = StartUpPlan.AWAY_MS

    @Test fun `places survive storing`() {
        listOf(LeftPlace.Live(42), LeftPlace.Live(7, paused = true), LeftPlace.Title("3|movie|mv1"), LeftPlace.Section("Live guide")).forEach {
            assertThat(LeftPlace.decode(it.encode())).isEqualTo(it)
        }
        assertThat(LeftPlace.decode(null)).isNull()
        assertThat(LeftPlace.decode("live:x")).isNull()
        assertThat(LeftPlace.decode("nonsense")).isNull()
    }

    @Test fun `a short break leaves everything as it was`() {
        StartUp.entries.forEach { s ->
            assertThat(StartUpPlan.decide(s, true, LeftPlace.Section("Sports"), 5, cold = false, awayMs = away - 1)).isEqualTo(StartAction.Stay)
        }
    }

    @Test fun `Home - started on Home, and back to Home after five minutes away`() {
        assertThat(StartUpPlan.decide(StartUp.HOME, true, LeftPlace.Section("Sports"), 5, cold = true)).isEqualTo(StartAction.Stay)
        assertThat(StartUpPlan.decide(StartUp.HOME, true, LeftPlace.Live(5), 5, cold = false, awayMs = away)).isEqualTo(StartAction.Home)
    }

    @Test fun `the last channel - plays it at start and after a while away, unless it is already on`() {
        assertThat(StartUpPlan.decide(StartUp.LAST_CHANNEL, true, LeftPlace.Section("Movies"), 5, cold = true)).isEqualTo(StartAction.Live(5))
        assertThat(StartUpPlan.decide(StartUp.LAST_CHANNEL, true, LeftPlace.Section("Movies"), 5, cold = false, awayMs = away)).isEqualTo(StartAction.Live(5))
        assertThat(StartUpPlan.decide(StartUp.LAST_CHANNEL, true, LeftPlace.Live(5), 5, cold = false, awayMs = away)).isEqualTo(StartAction.Stay)
        // Never watched anything yet: Home.
        assertThat(StartUpPlan.decide(StartUp.LAST_CHANNEL, true, null, null, cold = true)).isEqualTo(StartAction.Stay)
        assertThat(StartUpPlan.decide(StartUp.LAST_CHANNEL, true, LeftPlace.Section("Movies"), null, cold = false, awayMs = away)).isEqualTo(StartAction.Home)
    }

    @Test fun `where you left off - the section, the channel or the title it was on`() {
        assertThat(StartUpPlan.decide(StartUp.AS_LEFT, true, LeftPlace.Section("Sports"), 5, cold = true)).isEqualTo(StartAction.Section("Sports"))
        assertThat(StartUpPlan.decide(StartUp.AS_LEFT, true, LeftPlace.Live(9), 5, cold = true)).isEqualTo(StartAction.Live(9))
        assertThat(StartUpPlan.decide(StartUp.AS_LEFT, false, LeftPlace.Title("k"), 5, cold = true)).isEqualTo(StartAction.Title("k"))
        // Coming back to a running app: it already shows where it was left.
        assertThat(StartUpPlan.decide(StartUp.AS_LEFT, true, LeftPlace.Section("Sports"), 5, cold = false, awayMs = away * 10)).isEqualTo(StartAction.Stay)
    }

    @Test fun `an unfinished film carries on whatever the start-up choice`() {
        // After a restart it reopens; coming back, the player still holds it.
        assertThat(StartUpPlan.decide(StartUp.HOME, true, LeftPlace.Title("k"), 5, cold = true)).isEqualTo(StartAction.Title("k"))
        assertThat(StartUpPlan.decide(StartUp.LAST_CHANNEL, true, LeftPlace.Title("k"), 5, cold = true)).isEqualTo(StartAction.Title("k"))
        assertThat(StartUpPlan.decide(StartUp.HOME, true, LeftPlace.Title("k"), 5, cold = false, awayMs = away)).isEqualTo(StartAction.Stay)
        // Switched off: the start-up choice wins.
        assertThat(StartUpPlan.decide(StartUp.HOME, false, LeftPlace.Title("k"), 5, cold = false, awayMs = away)).isEqualTo(StartAction.Home)
        assertThat(StartUpPlan.decide(StartUp.LAST_CHANNEL, false, LeftPlace.Title("k"), 5, cold = true)).isEqualTo(StartAction.Live(5))
    }

    @Test fun `a paused channel carries on in the running app, not after a restart`() {
        assertThat(StartUpPlan.decide(StartUp.HOME, true, LeftPlace.Live(5, paused = true), 5, cold = false, awayMs = away)).isEqualTo(StartAction.Stay)
        assertThat(StartUpPlan.decide(StartUp.HOME, true, LeftPlace.Live(5, paused = true), 5, cold = true)).isEqualTo(StartAction.Stay)
        assertThat(StartUpPlan.decide(StartUp.HOME, true, LeftPlace.Live(5, paused = false), 5, cold = false, awayMs = away)).isEqualTo(StartAction.Home)
    }

    @Test fun `the live guide choice opens the guide, and leaves it alone when it is already showing`() {
        val guide = StartAction.Section(StartUpPlan.GUIDE_SECTION)
        assertThat(StartUpPlan.decide(StartUp.GUIDE, false, null, null, cold = true)).isEqualTo(guide)
        assertThat(StartUpPlan.decide(StartUp.GUIDE, false, LeftPlace.Live(3), 3, cold = false, awayMs = StartUpPlan.AWAY_MS)).isEqualTo(guide)
        assertThat(StartUpPlan.decide(StartUp.GUIDE, false, LeftPlace.Section(StartUpPlan.GUIDE_SECTION), null, cold = false, awayMs = StartUpPlan.AWAY_MS)).isEqualTo(StartAction.Stay)
        assertThat(StartUpPlan.decide(StartUp.GUIDE, false, LeftPlace.Live(3), 3, cold = false, awayMs = 1_000)).isEqualTo(StartAction.Stay)
        // An unfinished film still carries on first.
        assertThat(StartUpPlan.decide(StartUp.GUIDE, true, LeftPlace.Title("t"), null, cold = true)).isEqualTo(StartAction.Title("t"))
    }
}
