package com.magstrem.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChannelDaoTest {
    private lateinit var db: MagStremDatabase
    private val P = DEFAULT_PROFILE_ID
    private val dao get() = db.channelDao()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MagStremDatabase::class.java)
            .addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun channel(playlistId: Long, gen: Long, remoteId: String, number: Int, categoryId: Long? = null) = ChannelEntity(
        playlistId = playlistId, generation = gen, remoteId = remoteId, number = number, name = "Ch $remoteId",
        categoryId = categoryId, logoUrl = null, streamUrl = "http://x/$remoteId", tvgId = null, tvgName = null,
        variantKey = remoteId, qualityRank = 0, userAgent = null, referrer = null, headersJson = null, catchupDays = null, sortOrder = number,
    )

    @Test fun `only the active generation is visible and activation drops old rows`() = runBlocking {
        val pl = db.playlistDao().insert(PlaylistEntity(name = "P", type = "M3U_URL", epgUrlHint = null, userAgent = null, autoRefreshHours = 24, lastRefreshedAt = null, lastError = null, createdAt = 0))
        dao.insertChannels(listOf(channel(pl, 1, "a", 1), channel(pl, 1, "b", 2)))
        dao.activateGeneration(pl, 1, 100)

        // A refresh in progress (generation 2) must not leak into queries.
        dao.insertChannels(listOf(channel(pl, 2, "a", 1)))
        assertThat(dao.channelsOf(pl, P).map { it.remoteId }).containsExactly("a", "b").inOrder()

        dao.activateGeneration(pl, 2, 200)
        assertThat(dao.channelsOf(pl, P).map { it.remoteId }).containsExactly("a")
        assertThat(db.playlistDao().observeAll().first().single().channelCount).isEqualTo(1)
    }

    @Test fun `favorites and hidden flags are keyed by stable id`() = runBlocking {
        val pl = db.playlistDao().insert(PlaylistEntity(name = "P", type = "M3U_URL", epgUrlHint = null, userAgent = null, autoRefreshHours = 24, lastRefreshedAt = null, lastError = null, createdAt = 0))
        dao.insertChannels(listOf(channel(pl, 1, "a", 1), channel(pl, 1, "b", 2)))
        dao.activateGeneration(pl, 1, 100)
        assertThat(dao.toggleFavorite(P, pl, "b", 5)).isTrue()
        dao.upsertPref(ChannelPrefEntity(P, pl, "a", isHidden = true))
        assertThat(dao.channelsOf(pl, P).map { it.remoteId }).containsExactly("b")
        assertThat(dao.observeFavorites(P).first().single().remoteId).isEqualTo("b")
        dao.markWatched(P, pl, "b", 10)
        assertThat(dao.observeRecent(5, P).first().single().isFavorite).isTrue() // watch keeps favorite flag
        assertThat(dao.toggleFavorite(P, pl, "b", 6)).isFalse()
    }

    @Test fun `deleting a playlist cascades`() = runBlocking {
        val pl = db.playlistDao().insert(PlaylistEntity(name = "P", type = "M3U_URL", epgUrlHint = null, userAgent = null, autoRefreshHours = 24, lastRefreshedAt = null, lastError = null, createdAt = 0))
        val cat = dao.insertCategory(CategoryEntity(playlistId = pl, generation = 1, remoteId = "News", name = "News", sortOrder = 0))
        dao.insertChannels(listOf(channel(pl, 1, "a", 1, cat)))
        dao.activateGeneration(pl, 1, 1)
        dao.toggleFavorite(P, pl, "a", 1)
        db.playlistDao().delete(pl)
        assertThat(dao.channelsOf(pl, P)).isEmpty()
        assertThat(dao.observeFavorites(P).first()).isEmpty()
        assertThat(dao.observeCategories(pl, P).first()).isEmpty()
    }

    @Test fun `prefs are isolated per profile`() = runBlocking {
        val pl = db.playlistDao().insert(PlaylistEntity(name = "P", type = "M3U_URL", epgUrlHint = null, userAgent = null, autoRefreshHours = 24, lastRefreshedAt = null, lastError = null, createdAt = 0))
        val kids = db.profileDao().insert(ProfileEntity(name = "Kids", colorIndex = 1, createdAt = 1))
        dao.insertChannels(listOf(channel(pl, 1, "a", 1), channel(pl, 1, "b", 2)))
        dao.activateGeneration(pl, 1, 1)
        dao.toggleFavorite(P, pl, "a", 1)
        dao.setHidden(kids, pl, "b", true)
        assertThat(dao.observeFavorites(kids).first()).isEmpty()
        assertThat(dao.channelsOf(pl, kids).map { it.remoteId }).containsExactly("a")
        assertThat(dao.channelsOf(pl, P).map { it.remoteId }).containsExactly("a", "b")
        assertThat(dao.observeHidden(kids).first().single().remoteId).isEqualTo("b")
        db.profileDao().delete(kids)
        assertThat(dao.pref(kids, pl, "b")).isNull() // cascade
    }

    @Test fun `an unchanged source status is not written, so nothing watching the sources wakes up`() = runBlocking {
        val id = db.mediaSourceDao().insert(MediaSourceEntity(type = "XTREAM", name = "VOD", baseUrl = null, userId = null, playlistId = null, createdAt = 0))
        val emissions = java.util.concurrent.atomic.AtomicInteger()
        val watcher = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { db.mediaSourceDao().observeAll().collect { emissions.incrementAndGet() } }
        kotlinx.coroutines.delay(500)
        val before = emissions.get()
        repeat(5) { db.mediaSourceDao().setError(id, null) } // already null: no change
        kotlinx.coroutines.delay(500)
        assertThat(emissions.get()).isEqualTo(before)
        db.mediaSourceDao().setError(id, "Unreachable") // a real change is still seen
        kotlinx.coroutines.delay(500)
        assertThat(emissions.get()).isGreaterThan(before)
        watcher.cancel()
    }
}
