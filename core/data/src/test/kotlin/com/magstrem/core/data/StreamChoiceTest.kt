package com.magstrem.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.StreamQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StreamChoiceTest {
    private lateinit var db: MagStremDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var choice: StreamChoice

    private fun ch(id: Long, q: StreamQuality) = Channel(id, 1, "r$id", id.toInt(), "Sports ${q.label}", null, null, null, null, null, "sports", q, false, null)
    private val lc = LogicalChannel(ch(1, StreamQuality.UHD), listOf(ch(1, StreamQuality.UHD), ch(2, StreamQuality.FHD), ch(3, StreamQuality.HD)))

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        settings = SettingsRepository(context)
        choice = StreamChoice(context, settings, ProfileRepository(db.profileDao(), settings, Dispatchers.IO))
    }

    @After fun tearDown() = runBlocking {
        settings.setKeyed("throughput_${choice.networkKind()}", null)
        lc.variants.forEach { choice.setPinned(it, false) }
        db.close()
    }

    @Test fun `pinned beats measured throughput, which beats the default order`() = runBlocking {
        assertThat(choice.choose(lc).id).isEqualTo(1) // nothing known: grouping order (4K first)

        choice.recordThroughput(8_000) // ~8 Mbit/s: 4K and FHD do not fit an 80 % budget
        assertThat(choice.estimateKbps()).isEqualTo(8_000)
        assertThat(choice.choose(lc).id).isEqualTo(3)
        choice.recordThroughput(100) // too small to be a real sample: ignored
        assertThat(choice.estimateKbps()).isEqualTo(8_000)

        choice.setPinned(lc.variants[1], true)
        assertThat(choice.choose(lc).id).isEqualTo(2)
        choice.setPinned(lc.variants[1], false)
        assertThat(choice.choose(lc).id).isEqualTo(3)
    }

    @Test fun `a version that failed while another worked is passed over for half an hour, unless it is pinned`() = runBlocking {
        var now = 1_000_000L
        val failed = FailedVersions { now }
        val choice = StreamChoice(ApplicationProvider.getApplicationContext(), settings, ProfileRepository(db.profileDao(), settings, Dispatchers.IO), failed)
        failed.worked(2, instead = setOf(1L, 2L))
        assertThat(failed.recent()).containsExactly(1L)
        assertThat(choice.choose(lc).id).isEqualTo(2)
        choice.setPinned(lc.variants[0], true)
        assertThat(choice.choose(lc).id).isEqualTo(1)
        choice.setPinned(lc.variants[0], false)
        // Played after all, or half an hour later: first again.
        failed.worked(1, instead = emptySet())
        assertThat(choice.choose(lc).id).isEqualTo(1)
        failed.worked(2, instead = setOf(1L))
        now += 30 * 60_000L
        assertThat(failed.recent()).isEmpty()
        assertThat(choice.choose(lc).id).isEqualTo(1)
    }
}
