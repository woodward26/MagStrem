package com.magstrem.core.data.media

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.database.MediaSourceEntity
import com.magstrem.core.datastore.SettingsRepository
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
class MyListRepositoryTest {
    private lateinit var db: MagStremDatabase
    private lateinit var profiles: ProfileRepository
    private lateinit var list: MyListRepository
    private var source = 0L

    @Before fun setUp() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        val settings = SettingsRepository(context)
        profiles = ProfileRepository(db.profileDao(), settings, Dispatchers.IO)
        profiles.switchTo(1)
        list = MyListRepository(db.savedTitleDao(), profiles, Dispatchers.IO)
        source = db.mediaSourceDao().insert(MediaSourceEntity(type = "JELLYFIN", name = "Home", baseUrl = null, userId = null, playlistId = null, createdAt = 1))
    }

    @After fun tearDown() { runBlocking { profiles.switchTo(1) }; db.close() }

    private fun film(id: String, title: String) = MediaItem(MediaKey(source, id), MediaType.MOVIE, title, year = 2010, posterUrl = "p/$id.jpg")

    @Test fun `toggle adds then removes, and the list is last added first`() = runBlocking<Unit> {
        assertThat(list.toggle(film("a", "Sintel"), now = 1)).isTrue()
        assertThat(list.toggle(film("b", "Tears of Steel"), now = 2)).isTrue()
        assertThat(list.observe().first().map { it.title }).containsExactly("Tears of Steel", "Sintel").inOrder()
        assertThat(list.observeSaved(MediaKey(source, "a")).first()).isTrue()
        assertThat(list.observe().first().first().posterUrl).isEqualTo("p/b.jpg")

        assertThat(list.toggle(film("a", "Sintel"), now = 3)).isFalse()
        assertThat(list.isSaved(MediaKey(source, "a"))).isFalse()
        assertThat(list.observe().first().map { it.title }).containsExactly("Tears of Steel")
    }

    @Test fun `episodes, folders, recordings and catch-up cannot be saved`() = runBlocking<Unit> {
        assertThat(list.toggle(MediaItem(MediaKey(source, "e"), MediaType.EPISODE, "Pilot"))).isFalse()
        assertThat(list.toggle(MediaItem(MediaKey(source, "f"), MediaType.FOLDER, "Films"))).isFalse()
        assertThat(list.toggle(MediaItem(MediaKey.recording(4), MediaType.MOVIE, "Recorded"))).isFalse()
        assertThat(list.observeSaved(MediaKey.recording(4)).first()).isFalse()
        assertThat(list.observe().first()).isEmpty()
        assertThat(MyListRepository.canSave(MediaItem(MediaKey(source, "s"), MediaType.SERIES, "Show"))).isTrue()
        assertThat(MyListRepository.canSave(MediaItem(MediaKey(source, "v"), MediaType.VIDEO, "Clip"))).isTrue()
    }

    @Test fun `each profile has its own list, and removing a source empties it`() = runBlocking<Unit> {
        list.toggle(film("a", "Sintel"))
        val kid = profiles.create("Kids", 2)
        profiles.switchTo(kid)
        assertThat(list.observe().first()).isEmpty()
        list.toggle(film("b", "Big Buck Bunny"))
        profiles.switchTo(1)
        assertThat(list.observe().first().map { it.title }).containsExactly("Sintel")

        db.mediaSourceDao().delete(source)
        assertThat(list.observe().first()).isEmpty()
    }
}
