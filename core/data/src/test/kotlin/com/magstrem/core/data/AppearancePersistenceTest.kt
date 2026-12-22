package com.magstrem.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.AccentSource
import com.magstrem.core.model.AppearanceSettings
import com.magstrem.core.model.HomeRowDensity
import com.magstrem.core.model.OsdPosition
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Appearance is written to disk as one value (it survives the app being killed) and Reset is the canonical default. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppearancePersistenceTest {
    @Test fun `appearance is on disk, read back whole, and reset to the canonical default`() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsRepository(context)
        val chosen = AppearanceSettings(themeId = "amber_warmth", accent = AccentSource.Custom(0x12ABEF), homeRows = HomeRowDensity.SIX_UP, osdPosition = OsdPosition.BOTTOM, fontScale = 1.1f)
        settings.setAppearance(chosen)
        settings.setOsdTimeoutSeconds(0)
        assertThat(settings.current().appearance).isEqualTo(chosen)
        assertThat(settings.current().osdTimeoutSeconds).isEqualTo(0) // stays until dismissed
        // On disk, not only in memory: the preferences file holds the encoded value a restarted process decodes.
        // One store serves the whole process, so its file is in the folder of whichever test opened it first: the one
        // written last is it.
        val file = File(System.getProperty("java.io.tmpdir")!!).listFiles { f -> f.name.startsWith("robolectric") }!!.asSequence()
            .flatMap { it.walkTopDown() }.filter { it.isFile && it.name.endsWith(".preferences_pb") }.maxBy { it.lastModified() }
        val raw = String(file.readBytes(), Charsets.ISO_8859_1)
        val stored = Regex("theme=[^\\u0000-\\u001f]*").find(raw)!!.value
        assertThat(AppearanceSettings.decode(stored)).isEqualTo(chosen)
        // Partial update keeps everything else.
        settings.updateAppearance { it.copy(parallax = false) }
        assertThat(settings.current().appearance).isEqualTo(chosen.copy(parallax = false))
        // The whole screen width is on by default, kept when turned off, and on for a value stored before it existed.
        assertThat(AppearanceSettings.Default.fullWidth).isTrue()
        settings.updateAppearance { it.copy(fullWidth = false) }
        assertThat(settings.current().appearance.fullWidth).isFalse()
        assertThat(AppearanceSettings.decode(AppearanceSettings.Default.copy(fullWidth = false).encode()).fullWidth).isFalse()
        assertThat(AppearanceSettings.decode("theme=lumen;density=STANDARD").fullWidth).isTrue()
        // Reset writes exactly the canonical default.
        settings.setAppearance(AppearanceSettings.Default)
        assertThat(settings.current().appearance).isEqualTo(AppearanceSettings.Default)
        settings.setOsdTimeoutSeconds(4)
    }
}
