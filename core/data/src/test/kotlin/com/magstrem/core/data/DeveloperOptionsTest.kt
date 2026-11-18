package com.magstrem.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.sports.FanViewDataProvider
import com.magstrem.core.data.sports.LiveSportsDataProvider
import com.magstrem.core.data.sports.SimulatedGame
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.LiveGameFeed
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The "Simulate Live Sports Data" developer option: debug builds only, and the simulated game it feeds. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeveloperOptionsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun `in a release build the option reads off, whatever is stored, and cannot be switched on`() = runBlocking<Unit> {
        val settings = SettingsRepository(context)
        settings.setSimulateLiveSports(true) // e.g. restored from a backup made on a debug build
        val release = DeveloperOptions(available = false, settings = settings)
        assertThat(release.simulateLiveSports.first()).isFalse()
        assertThat(release.simulatingLiveSports()).isFalse()
        settings.setSimulateLiveSports(false)
        release.setSimulateLiveSports(true)
        assertThat(settings.simulateLiveSports.first()).isFalse() // the setter did nothing
    }

    @Test fun `in a debug build it switches on and off`() = runBlocking<Unit> {
        val settings = SettingsRepository(context)
        val debug = DeveloperOptions(available = true, settings = settings)
        assertThat(debug.simulatingLiveSports()).isFalse() // off by default
        debug.setSimulateLiveSports(true)
        assertThat(debug.simulatingLiveSports()).isTrue()
        assertThat(debug.simulateLiveSports.first()).isTrue()
        debug.setSimulateLiveSports(false)
        assertThat(debug.simulatingLiveSports()).isFalse()
    }

    @Test fun `the simulated game moves every 5 seconds without any network, real games still go to the live sources`() = runTest {
        var liveCalls = 0
        val live = LiveSportsDataProvider({ liveCalls++; FixtureDetail(SimulatedGame.fixture.copy(id = "ESPN:x:1", status = com.magstrem.core.model.MatchStatus.FINISHED)) }, 15_000, { 0L })
        val provider = FanViewDataProvider(live)
        val times = mutableListOf<Long>()
        val states = mutableListOf<com.magstrem.core.model.LiveGameState>()
        val job = launch { provider.getLiveGame(SimulatedGame.ID).take(4).collect { times += currentTime; states += (it as LiveGameFeed.Live).state } }
        advanceTimeBy(16_000)
        job.join()
        assertThat(times).containsExactly(0L, 5_000L, 10_000L, 15_000L).inOrder()
        assertThat(states.zipWithNext().all { (a, b) -> a.baseball != b.baseball }).isTrue() // a new pitch each time
        assertThat(states.first().homeColorHex).isEqualTo("#0b4f8a") // the made-up teams carry colours
        assertThat(liveCalls).isEqualTo(0)
        assertThat(provider.getPlayerStats(SimulatedGame.ID).take(1).toList().single()).isNotEmpty()
        // A real game id is not simulated.
        assertThat(provider.getLiveGame("ESPN:x:1").first()).isInstanceOf(LiveGameFeed.Live::class.java)
        assertThat(liveCalls).isEqualTo(1)
    }
}
