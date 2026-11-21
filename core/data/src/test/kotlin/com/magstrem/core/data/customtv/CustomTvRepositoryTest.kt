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
            }
        }
    }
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
}
