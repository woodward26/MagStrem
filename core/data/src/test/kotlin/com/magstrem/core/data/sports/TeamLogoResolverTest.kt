package com.magstrem.core.data.sports

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.model.League
import com.magstrem.core.model.Team
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Team logos: the source's own first, else TheSportsDB once per team (kept in Room), else none (monogram). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TeamLogoResolverTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), MagStremDatabase::class.java).allowMainThreadQueries().build()
    private val nba = League("ESPN:basketball/nba", "NBA")
    private val lakers = Team("ESPN:basketball/nba:t13", "Los Angeles Lakers")
    private var now = 1_000_000L
    private val calls = mutableListOf<String>()
    private var answer: TeamLogoResolver.Lookup = TeamLogoResolver.Lookup.Found("https://img.example/lal.png")
    private fun resolver() = TeamLogoResolver({ t, l -> calls += "$t|$l"; answer }, db.sportsDao(), { now })

    @After fun close() = db.close()

    @Test fun `the source's own logo needs no lookup`() = runBlocking {
        assertThat(resolver().logo(lakers.copy(badgeUrl = "https://espn.example/lal.png"), nba)).isEqualTo("https://espn.example/lal.png")
        assertThat(calls).isEmpty()
    }

    @Test fun `a badge is looked up once per team and league, then read from Room, even by a new resolver`() = runBlocking {
        assertThat(resolver().logo(lakers, nba)).isEqualTo("https://img.example/lal.png")
        answer = TeamLogoResolver.Lookup.Unavailable // would fail now: never asked again
        now += 365L * 24 * 60 * 60_000
        assertThat(resolver().logo(lakers.copy(name = "Los Angeles  LAKERS "), nba)).isEqualTo("https://img.example/lal.png") // same team, after a restart
        assertThat(calls).containsExactly("Los Angeles Lakers|NBA")
        assertThat(db.sportsDao().cached(TeamLogoResolver.cacheKey(lakers, nba))!!.json).isEqualTo("https://img.example/lal.png")
        // Same name in another league is another team.
        resolver().logo(lakers, League("x", "Summer League"))
        assertThat(calls).hasSize(2)
    }

    @Test fun `no such team is remembered for a week, a failed lookup is retried after half an hour and never stored`() = runBlocking {
        val r = resolver()
        answer = TeamLogoResolver.Lookup.NotFound
        assertThat(r.logo(lakers, nba)).isNull()
        assertThat(r.logo(lakers, nba)).isNull()
        assertThat(calls).hasSize(1)
        now += TeamLogoResolver.NOT_FOUND_RETRY_MS
        answer = TeamLogoResolver.Lookup.Unavailable // no network, or no TheSportsDB key
        assertThat(r.logo(lakers, nba)).isNull()
        assertThat(calls).hasSize(2)
        assertThat(r.logo(lakers, nba)).isNull()
        assertThat(calls).hasSize(2) // not hammered
        now += TeamLogoResolver.FAILURE_RETRY_MS
        answer = TeamLogoResolver.Lookup.Found("https://img.example/lal.png")
        assertThat(r.logo(lakers, nba)).isEqualTo("https://img.example/lal.png")
        assertThat(calls).hasSize(3)
    }
}
