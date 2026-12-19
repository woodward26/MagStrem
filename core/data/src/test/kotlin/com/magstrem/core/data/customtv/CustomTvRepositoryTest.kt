package com.magstrem.core.data.customtv

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CustomTvRepositoryTest {
    private lateinit var db: MagStremDatabase
    private val min = 60_000L
    private fun film(id: String, title: String, runtimeMin: Long?, type: MediaType = MediaType.MOVIE) =
        MediaItem(MediaKey(1, id), type, title, runtimeMs = runtimeMin?.let { it * min }, genres = listOf("Horror"))

    private val films = listOf(film("a", "The Fog", 90), film("b", "Night Shift", 100), film("c", "Fog Island", null), film("s", "A Series", null, MediaType.SERIES))
    private var asked = 0
    private val source = object : CustomTvTitles {
        override suspend fun titles(recipe: ChannelRecipe): List<MediaItem> {
            asked++
            return when (recipe) {
                is ChannelRecipe.Genre -> films
                is ChannelRecipe.Keyword -> films.filter { it.title.lowercase().contains(recipe.word.lowercase()) }
                is ChannelRecipe.Folder -> emptyList()
                is ChannelRecipe.Series -> episodes
            }
        }
    }
    private fun ep(s: Int, e: Int, min: Long?) = MediaItem(MediaKey(1, "e$s-$e"), MediaType.EPISODE, "Episode $e", runtimeMs = min?.let { it * this.min }, seasonNumber = s, episodeNumber = e)
    private val episodes = listOf(ep(1, 1, 30), ep(1, 2, 30), ep(1, 3, null), ep(2, 1, 30))
    private lateinit var repo: CustomTvRepository
    private var now = 1_700_000_000_000L

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), MagStremDatabase::class.java).allowMainThreadQueries().build()
        repo = CustomTvRepository(db.customChannelDao(), source, Dispatchers.IO).also { it.clock = { now } }
    }

    @After fun tearDown() = db.close()

    @Test fun `a channel loops its films from the moment it is made, landing mid-film`() = runBlocking {
        val id = repo.create("Horror nights", ChannelRecipe.Genre("Horror"))
        val ch = repo.channel(id)!!
        assertThat(ch.epochMs).isEqualTo(now)
        val lineup = repo.lineup(ch)
        assertThat(lineup.map { it.id }).containsExactly("1:a", "1:b", "1:c") // playable titles only
        assertThat(lineup.first { it.id == "1:c" }.estimated).isTrue() // no runtime: 100 min, marked approximate

        // 25 minutes in: the first title of the loop, 25 minutes into it.
        val on = repo.onNow(ch, now + 25 * min)!!
        assertThat(on.item.key.encode()).isEqualTo(lineup.first().id)
        assertThat(on.offsetMs).isEqualTo(25 * min)
        assertThat(on.next!!.entry.id).isEqualTo(lineup[1].id)
        // The guide: back-to-back slots, same answer every time (lineup cached: one look-up).
        val guide = repo.schedule(ch, now, now + 6 * 60 * min)
        assertThat(guide.first().startMs).isEqualTo(now)
        guide.zipWithNext().forEach { (x, y) -> assertThat(y.startMs).isEqualTo(x.stopMs) }
        assertThat(asked).isEqualTo(1)
        Unit
    }

    @Test fun `keyword, rename, delete, and a recipe that matches nothing`() = runBlocking {
        val fog = repo.create("", ChannelRecipe.Keyword(" fog "))
        val ch = repo.channel(fog)!!
        assertThat(ch.name).isEqualTo("Films with \"fog\" in the title") // empty name: the recipe's summary
        assertThat(repo.lineup(ch).map { it.id }).containsExactly("1:a", "1:c")
        repo.rename(fog, "Foggy")
        assertThat(repo.observe().first().single().name).isEqualTo("Foggy")

        val none = repo.channel(repo.create("Nothing", ChannelRecipe.Keyword("zzz")))!!
        assertThat(repo.onNow(none)).isNull()
        repo.delete(fog)
        assertThat(repo.observe().first().map { it.name }).containsExactly("Nothing")
        Unit
    }

    @Test fun `a series channel plays every episode in order from S1 E1, looping`() = runBlocking {
        val id = repo.create("", ChannelRecipe.Series(1, "s9", "Harbour Lights", shuffled = false))
        val ch = repo.channel(id)!!
        assertThat(ch.recipe).isEqualTo(ChannelRecipe.Series(1, "s9", "Harbour Lights", false)) // kept as it was made
        assertThat(ch.name).isEqualTo("Every episode of Harbour Lights, in order")
        val lineup = repo.lineup(ch)
        assertThat(lineup.map { it.title }).containsExactly("S1 E1\u2003Episode 1", "S1 E2\u2003Episode 2", "S1 E3\u2003Episode 3", "S2 E1\u2003Episode 1").inOrder()
        assertThat(lineup[2].durationMs).isEqualTo(45 * min) // no length listed: 45 min, marked approximate
        assertThat(lineup[2].estimated).isTrue()
        assertThat(repo.onNow(ch, now + 10 * min)!!.item.key.itemId).isEqualTo("e1-1")
        assertThat(repo.onNow(ch, now + 70 * min)!!.item.key.itemId).isEqualTo("e1-3") // 30 + 30 min in
        // After the last episode (30 + 30 + 45 + 30 = 135 min) it starts again from S1 E1.
        assertThat(repo.onNow(ch, now + 136 * min)!!.item.key.itemId).isEqualTo("e1-1")
        Unit
    }

    @Test fun `a shuffled series channel keeps its order and comes back shuffled`() = runBlocking {
        val id = repo.create("Lights all night", ChannelRecipe.Series(1, "s9", "Harbour Lights", shuffled = true))
        val ch = repo.channel(id)!!
        assertThat((ch.recipe as ChannelRecipe.Series).shuffled).isTrue()
        assertThat(ch.name).isEqualTo("Lights all night")
        assertThat(repo.lineup(ch).map { it.id }).containsExactlyElementsIn(episodes.map { it.key.encode() })
        assertThat(repo.lineup(ch, refresh = true)).isEqualTo(repo.lineup(ch))
        Unit
    }

    @Test fun `episodes in order across seasons, specials left out`() = runBlocking {
        fun season(n: Int) = MediaItem(MediaKey(1, "s/$n"), MediaType.SEASON, "Season $n", seasonNumber = n)
        val bySeason = mapOf(
            1 to listOf(ep(1, 2, 30), ep(1, 1, 30)),
            2 to listOf(ep(2, 1, 30)),
            0 to listOf(ep(0, 1, 30)),
        )
        val out = LibraryCustomTvTitles.episodesInOrder(listOf(season(2), season(0), season(1))) { bySeason.getValue(it.seasonNumber!!) }
        assertThat(out.map { it.key.itemId }).containsExactly("e1-1", "e1-2", "e2-1").inOrder()
        // A source that lists episodes straight under the series.
        assertThat(LibraryCustomTvTitles.episodesInOrder(listOf(ep(1, 2, 30), ep(1, 1, 30))) { emptyList() }.map { it.key.itemId })
            .containsExactly("e1-1", "e1-2").inOrder()
    }
}
