package com.magstrem.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.LeftPlace
import com.magstrem.core.model.StartUp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StartUpSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = PreferenceDataStoreFactory.create(scope = TestScope(UnconfinedTestDispatcher())) { tmp.newFile("s.preferences_pb") }

    @Test fun `opens on Home and carries on unfinished titles by default`() = runTest {
        val s = SettingsRepository(store()).settings.first()
        assertThat(s.startUp).isEqualTo(StartUp.HOME)
        assertThat(s.continueUnfinished).isTrue()
    }

    @Test fun `the old resume-last-channel switch becomes the last channel choice until a new choice is made`() = runTest {
        val ds = store()
        ds.edit { it[booleanPreferencesKey("autoplay_last")] = true }
        val repo = SettingsRepository(ds)
        assertThat(repo.settings.first().startUp).isEqualTo(StartUp.LAST_CHANNEL)
        repo.setStartUp(StartUp.AS_LEFT)
        assertThat(repo.settings.first().startUp).isEqualTo(StartUp.AS_LEFT)
    }

    @Test fun `where the viewer left off is kept and can be cleared`() = runTest {
        val repo = SettingsRepository(store())
        assertThat(repo.leftPlace()).isNull()
        repo.setLeftPlace(LeftPlace.Live(42, paused = true))
        assertThat(repo.leftPlace()).isEqualTo(LeftPlace.Live(42, paused = true))
        repo.setLeftPlace(LeftPlace.Title("movie:7:a:b"))
        assertThat(repo.leftPlace()).isEqualTo(LeftPlace.Title("movie:7:a:b"))
        repo.setLeftPlace(null)
        assertThat(repo.leftPlace()).isNull()
    }
}
