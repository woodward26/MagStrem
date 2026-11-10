package com.magstrem.tv

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil3.request.allowHardware
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.di.EndpointsModule
import com.magstrem.core.data.media.MediaEndpoints
import com.magstrem.core.data.media.MetadataEndpoints
import com.magstrem.core.data.sports.SportsEndpoints
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SecretStoreModule
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.inject.Inject

/**
 * Renders the real app to PNG at 1920×1080 (960×540 dp at xhdpi) with Robolectric's native graphics, so screens
 * can be reviewed without a TV. The app is seeded through its real repositories with [DemoContent] served from
 * a local server. Files go to app/build/screenshots/. Video surfaces are blank.
 */
@OptIn(ExperimentalTestApi::class)
@HiltAndroidTest
@UninstallModules(EndpointsModule::class, SecretStoreModule::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = HiltTestApplication::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ScreenshotTest {
    companion object {
        // The recorded ESPN day is 8 Nov 2026 in US Eastern time: render "today" as that evening.
        init { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York")) }
    }

    private val server = MockWebServer().apply { start() }
    init { server.dispatcher = DemoContent.dispatcher { server.url("/").toString() } }

    @BindValue @JvmField val sportsEndpoints = SportsEndpoints(espn = server.url("/espn/"))
    @BindValue @JvmField val mediaEndpoints = MediaEndpoints(plexApi = server.url("/plex/"))
    @BindValue @JvmField val metadataEndpoints = MetadataEndpoints()
    /** Robolectric has no Android Keystore. */
    @BindValue @JvmField val secrets: SecretStore = object : SecretStore {
        private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String): String? = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    private val hilt = HiltAndroidRule(this)
    private val compose = createAndroidComposeRule<MainActivity>()
    private val workManager = object : org.junit.rules.ExternalResource() {
        override fun before() = WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext<Context>())
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(hilt).around(workManager).around(compose)

    @Inject lateinit var playlists: PlaylistRepository
    @Inject lateinit var epg: EpgRepository
    @Inject lateinit var mediaSources: com.magstrem.core.data.media.MediaSourceRepository

    private val out = File("build/screenshots").apply { mkdirs() }

    @After fun stop() = server.close()

    private fun waitFor(text: String, timeout: Long = 15_000) =
        compose.waitUntil(timeout) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun press(key: Key, times: Int = 1) = repeat(times) { compose.onRoot().performKeyInput { pressKey(key) }; compose.waitForIdle() }

    private fun focused(): String = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().joinToString { n ->
        n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString() + "|" +
            n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }.joinToString() + "@" + n.boundsInRoot
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun seed() = runBlocking {
        // A TV is never in touch mode; Robolectric starts in it, and touch mode refuses programmatic focus.
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        // Hardware bitmaps cannot be drawn into the off-screen capture, and Robolectric has no ImageDecoder:
        // decode artwork in software with BitmapFactory for the renders.
        coil3.SingletonImageLoader.setUnsafe { ctx -> coil3.ImageLoader.Builder(ctx).allowHardware(false).components { add(coil3.decode.BitmapFactoryDecoder.Factory()) }.build() }
        hilt.inject()
        val id = playlists.addM3u("Demo IPTV", server.url("/playlist.m3u").toString(), server.url("/guide.xml").toString(), null)
        System.err.println("SEED playlist refresh: " + playlists.refresh(id))
        System.err.println("SEED guide refresh: " + epg.refreshAll())
        System.err.println("SEED add-on: " + runCatching { mediaSources.addAddon(server.url("/addon/manifest.json").toString()) })
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val probe = runCatching { coil3.SingletonImageLoader.get(ctx).execute(coil3.request.ImageRequest.Builder(ctx).data(server.url("/art/poster-0.jpg").toString()).build()) }
        System.err.println("SEED coil: " + probe.map { r -> (r as? coil3.request.ErrorResult)?.throwable?.stackTraceToString()?.take(1500) ?: "ok ${r.image?.width}x${r.image?.height}" })
    }

    private val rail = listOf("Home", "Live guide", "Sports", "Live TV", "On demand", "Recordings", "Search", "Sources & settings")

    /** Opens a section the way a viewer does: Back to Home, Left into the rail, down to the item, OK. */
    private fun open(section: String) {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle()
        press(Key.DirectionLeft)
        press(Key.DirectionUp, rail.size)
        press(Key.DirectionDown, rail.indexOf(section))
        press(Key.DirectionCenter)
        Thread.sleep(400)
        compose.waitForIdle()
    }

    @Test fun `welcome screen`() {
        waitFor("Add playlist")
        shot("00-welcome")
    }

    @Test fun `main screens with demo content`() {
        seed()
        waitFor("LIVE NOW", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        System.err.println("FOCUSED after seed: " + focused())
        shot("01-home")
        // Billboard: Right past the last button of each live-game slide reaches the artwork slide.
        repeat(12) { if (compose.onAllNodesWithText("On now ·", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty()) press(Key.DirectionRight) }
        Thread.sleep(1500); compose.waitForIdle()
        System.err.println("FOCUSED on artwork slide: " + focused())
        shot("01b-home-artwork")
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        shot("01c-home-rows")
        press(Key.DirectionUp)
        press(Key.DirectionLeft, 3)
        System.err.println("FOCUSED after left: " + focused())
        shot("02-rail-open")
        press(Key.DirectionRight)
        System.err.println("FOCUSED after right: " + focused())
        open("Live guide")
        waitFor("Sports only")
        Thread.sleep(1200); compose.waitForIdle()
        System.err.println("FOCUSED in guide: " + focused())
        shot("03-guide")
        press(Key.DirectionDown, 3)
        press(Key.DirectionRight)
        Thread.sleep(1200); compose.waitForIdle()
        shot("04-guide-moved")
        open("Sports")
        waitFor("HUB", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        System.err.println("FOCUSED in sports: " + focused())
        shot("05-sports")
        waitFor("Lakers", 20_000)
        compose.onAllNodesWithText("Lakers", substring = true).onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("TEAM STATS", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        shot("05b-match-centre")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        open("Live TV")
        Thread.sleep(500)
        shot("06-live-tv")
        press(Key.DirectionRight, 3)
        Thread.sleep(600); compose.waitForIdle()
        System.err.println("FOCUSED in live tv: " + focused())
        shot("06b-live-tv-moved")
        open("On demand")
        waitFor("DEMAND", 20_000)
        waitFor("Sintel", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        shot("09-on-demand")
        System.err.println("FOCUSED entering on demand: " + focused())
        press(Key.DirectionRight) // from the source list into the poster grid
        Thread.sleep(300); compose.waitForIdle()
        System.err.println("FOCUSED in on demand: " + focused())
        shot("09b-on-demand-focused")
        press(Key.DirectionCenter)
        waitFor("SINTEL", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        System.err.println("FOCUSED on title page: " + focused())
        shot("10-title-page")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        open("Home")
        waitFor("Watch live")
        Thread.sleep(500); compose.waitForIdle()
        press(Key.DirectionCenter) // Watch live
        Thread.sleep(1500); compose.waitForIdle()
        if (focused().startsWith("Watch live")) { press(Key.DirectionCenter); Thread.sleep(1500); compose.waitForIdle() }
        Thread.sleep(4500); compose.waitForIdle() // let the tune banner hide
        System.err.println("FOCUSED in player: " + focused())
        shot("07-player")
        press(Key.DirectionCenter) // HUD
        Thread.sleep(800); compose.waitForIdle()
        System.err.println("FOCUSED in hud: " + focused())
        shot("08-player-hud")
    }
}
