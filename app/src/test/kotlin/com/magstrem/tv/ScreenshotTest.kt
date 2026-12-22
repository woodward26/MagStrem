package com.magstrem.tv

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil3.request.allowHardware
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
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
import kotlinx.coroutines.flow.first
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import mockwebserver3.MockWebServer
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlin.math.roundToInt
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

    /** Robolectric puts the JVM's own zone back after each test: set Eastern again before every one, so "today" is the
     *  same day for the demo data whatever the hour (late evening Eastern is already tomorrow in UTC). */
    @org.junit.Before fun easternTime() { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York")) }

    private val server = MockWebServer().apply { start() }
    init { server.dispatcher = DemoContent.dispatcher { server.url("/").toString() } }

    @BindValue @JvmField val sportsEndpoints = SportsEndpoints(espn = server.url("/espn/"), mlb = server.url("/mlb/"), nhl = server.url("/nhl/"))
    @BindValue @JvmField val mediaEndpoints = MediaEndpoints(plexApi = server.url("/plex/"))
    @BindValue @JvmField val metadataEndpoints = MetadataEndpoints(tmdbApi = server.url("/tmdb/3/"), tmdbImages = server.url("/tmdbimg/").toString())
    @BindValue @JvmField val weTrakrEndpoints = com.magstrem.core.data.wetrakr.WeTrakrEndpoints(base = server.url("/wetrakr/"))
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
        override fun before() {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            // A TV declares leanback, and Compose scrolls focused items differently when it is present.
            org.robolectric.Shadows.shadowOf(ctx.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK, true)
            WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(TestWatchdog()).around(hilt).around(workManager).around(OnboardingRule()).around(compose)

    @Inject lateinit var playlists: PlaylistRepository
    @Inject lateinit var epg: EpgRepository
    @Inject lateinit var mediaSources: com.magstrem.core.data.media.MediaSourceRepository
    @Inject lateinit var settings: com.magstrem.core.datastore.SettingsRepository
    @Inject lateinit var dev: com.magstrem.core.data.DeveloperOptions
    @Inject lateinit var vault: com.magstrem.core.data.ByokCredentialStore
    @Inject lateinit var highlightsRepo: com.magstrem.core.data.highlights.HighlightsRepository
    @Inject lateinit var customTv: com.magstrem.core.data.customtv.CustomTvRepository
    @Inject lateinit var channelRepo: com.magstrem.core.data.ChannelRepository
    @Inject lateinit var libraryRepo: com.magstrem.core.data.media.LibraryRepository
    @Inject lateinit var progressRepo: com.magstrem.core.data.media.ProgressRepository
    @Inject lateinit var myListRepo: com.magstrem.core.data.media.MyListRepository
    @Inject lateinit var updateChecker: com.magstrem.core.data.UpdateChecker
    @Inject lateinit var appUpdater: com.magstrem.core.data.AppUpdater
    @Inject lateinit var phonePicks: com.magstrem.core.data.PhonePicks
    @Inject lateinit var recorder: com.magstrem.core.data.recording.RecordingRepository
    @Inject lateinit var reminderRepo: com.magstrem.core.data.ReminderRepository
    @Inject lateinit var sportsRepo: com.magstrem.core.data.sports.SportsRepository

    private val out = File("build/screenshots").apply { mkdirs() }

    @After fun stop() {
        // The title page hero test turns add-on links first on; settings outlive the test, so a failure there must not
        // leave it on for the next tests.
        if (DemoContent.sintelImdb) runCatching { runBlocking { settings.setVodLinks(com.magstrem.core.model.VodLinks.PROVIDER_FIRST) } }
        DemoContent.serveLive = false; DemoContent.stallLive = false; DemoContent.radioLive = false; DemoContent.playFilm = false; DemoContent.promo = false; DemoContent.sintelImdb = false; DemoContent.holdFirstDetails = null; server.close()
    }

    /** From the guide's grid to its groups: Back (back to now first when the cursor is away from it), only while the grid has focus. */
    private fun guideToGroups() = repeat(3) { if (focused().startsWith("|@")) { press(Key.Back); Thread.sleep(300); compose.waitForIdle(); System.err.println("GROUPS-BACK focused=" + focused()) } }

    /** The GitHub runner (CI=true) has 2 cores and runs these UI tests several times slower than a workstation. */
    private val ciSlowdown = if (System.getenv("CI") == "true") 3 else 1
    private fun waitMs(ms: Long) = ms * ciSlowdown

    private fun waitFor(text: String, timeout: Long = 15_000) =
        runCatching { compose.waitUntil(timeout * ciSlowdown) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            // What was on screen instead, to read the failure without re-running.
            runCatching { shot("zz-waitfor-failed") }
            throw it
        }.getOrThrow()

    /**
     * OK on the guide's cursor until the channel is full screen: with "play in the guide window first" (the default)
     * the first OK plays it in the window and a second OK goes full screen.
     */
    private fun okFullScreen() {
        press(Key.DirectionCenter)
        Thread.sleep(700); compose.waitForIdle()
        if (compose.onAllNodesWithText("Live TV", substring = true).fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodesWithText("Watch", substring = false).fetchSemanticsNodes().isEmpty()
        ) press(Key.DirectionCenter)
    }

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

    private fun seed(guidePath: String = "/guide.xml") = runBlocking {
        // A TV is never in touch mode; Robolectric starts in it, and touch mode refuses programmatic focus.
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        // Hardware bitmaps cannot be drawn into the off-screen capture, and Robolectric has no ImageDecoder:
        // decode artwork in software with BitmapFactory for the renders.
        // Images come only from the local demo server: artwork URLs in recorded feeds (league logos) are not fetched.
        val localOnly = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            if (chain.request().url.host != "localhost" && chain.request().url.host != "127.0.0.1") throw java.io.IOException("no network in tests")
            chain.proceed(chain.request())
        }.build()
        coil3.SingletonImageLoader.setUnsafe { ctx ->
            coil3.ImageLoader.Builder(ctx).allowHardware(false).components {
                add(coil3.decode.BitmapFactoryDecoder.Factory())
                add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { localOnly }))
            }.build()
        }
        hilt.inject()
        // Settings outlive a test: the one that chooses mpv must not leave it on for a later one that plays a film.
        settings.setVodEngine(com.magstrem.core.model.VodEngine.STANDARD)
        val id = playlists.addM3u("Demo IPTV", server.url("/playlist.m3u").toString(), server.url(guidePath).toString(), null)
        System.err.println("SEED playlist refresh: " + playlists.refresh(id))
        System.err.println("SEED guide refresh: " + epg.refreshAll())
        System.err.println("SEED add-on: " + runCatching { mediaSources.addAddon(server.url("/addon/manifest.json").toString()) })
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val probe = runCatching { coil3.SingletonImageLoader.get(ctx).execute(coil3.request.ImageRequest.Builder(ctx).data(server.url("/art/poster-0.jpg").toString()).build()) }
        System.err.println("SEED coil: " + probe.map { r -> (r as? coil3.request.ErrorResult)?.throwable?.stackTraceToString()?.take(1500) ?: "ok ${r.image?.width}x${r.image?.height}" })
    }

    private val rail = listOf("Home", "Live guide", "Catch-up", "Sports", "Movies", "TV Shows", "Recordings", "Search", "Sources & settings")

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

    @Test fun `picture-in-picture only when turned on, offered by the TV and video is playing`() {
        waitFor("Add playlist")
        hilt.inject()
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        fun leave(): Boolean {
            var inPip = false
            compose.activityRule.scenario.onActivity { a -> instrumentation.callActivityOnUserLeaving(a); inPip = a.isInPictureInPictureMode }
            return inPip
        }
        org.robolectric.Shadows.shadowOf(ctx.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        compose.activityRule.scenario.onActivity { it.pip.eligible = true }
        assertThat(leave()).isFalse() // off by default

        runBlocking { settings.setPictureInPicture(true) }
        compose.waitUntil(5_000) { var w = false; compose.activityRule.scenario.onActivity { w = it.pipWanted }; w }
        compose.activityRule.scenario.onActivity { it.pip.eligible = false }
        assertThat(leave()).isFalse() // nothing playing

        org.robolectric.Shadows.shadowOf(ctx.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE, false)
        compose.activityRule.scenario.onActivity { it.pip.eligible = true }
        assertThat(leave()).isFalse() // the TV does not offer it

        org.robolectric.Shadows.shadowOf(ctx.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        assertThat(leave()).isTrue()
        compose.activityRule.scenario.onActivity { it.onPictureInPictureModeChanged(true, it.resources.configuration) }
        compose.activityRule.scenario.onActivity { assertThat(it.pip.active).isTrue() }
    }

    /** Puts the cursor on the control showing [text] and presses OK, as the remote would. */
    private fun activate(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text).onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.waitForIdle()
    }

    @Test fun `first launch - setup wizard finds an M3U from a pasted link, tests it and imports it`() {
        waitFor("IPTV playlist", 20_000)
        Thread.sleep(600); compose.waitForIdle()
        shot("01a-setup-welcome")
        press(Key.DirectionCenter) // "IPTV playlist" has the cursor
        waitFor("What did your provider give you?")
        // A MAC portal is explained, not attempted.
        activate("MAC portal (Stalker)")
        waitFor("MAC portals are not supported", 5_000)
        shot("01b-setup-type")
        // "I'm not sure": paste the address; the wizard works out it is an M3U and moves on.
        val fields = compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())
        fields[0].performTextReplacement(server.url("/playlist.m3u").toString())
        activate("Work it out")
        waitFor("Your M3U link", 10_000)
        assertThat(compose.onAllNodesWithText("The address ends in .m3u.").fetchSemanticsNodes()).isNotEmpty()
        shot("01c-setup-details")
        // An empty address is caught before any request, with the reason.
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement("")
        activate("Test connection")
        waitFor("Enter the address", 5_000)
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement(server.url("/nothing-here.m3u").toString())
        activate("Test connection")
        waitFor("HTTP 404", 10_000) // the real failure, not "invalid input"
        shot("01d-setup-test-failed")
        activate("Change details")
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement(server.url("/playlist.m3u").toString())
        activate("Test connection")
        waitFor("M3U playlist found", 10_000)
        shot("01e-setup-test-ok")
        activate("Next")
        waitFor("TV guide", 5_000)
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement(server.url("/playlist.m3u").toString())
        activate("Test guide")
        waitFor("Not an XMLTV guide", 10_000) // a playlist is not a guide
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement(server.url("/guide.xml").toString())
        activate("Test guide")
        waitFor("XMLTV guide found", 10_000)
        shot("01f-setup-guide")
        activate("Next")
        waitFor("Ready to add", 5_000)
        shot("01g-setup-review")
        activate("Add playlist")
        waitFor("Playlist added", 10_000)
        // Saved before importing, so a failed import never loses what was typed; the import runs in WorkManager.
        hilt.inject()
        val saved = runBlocking { playlists.observe().first() }
        assertThat(saved).hasSize(1)
        assertThat(runBlocking { settings.onboardingDone.first() }).isTrue()
        runBlocking { playlists.refresh(saved.single().id) } // what the worker does
        waitFor("Imported 12 channels.", 10_000)
        shot("01h-setup-done")
        activate("Start watching")
        waitFor("1 playlist", 20_000) // Home, with the new playlist
        assertThat(compose.onAllNodesWithText("Playlist added").fetchSemanticsNodes()).isEmpty()
    }

    @Test fun `first launch - Down walks every setup screen top to bottom, add-ons and keys open their screens and come back`() {
        waitFor("IPTV playlist", 20_000)
        Thread.sleep(600); compose.waitForIdle()
        fun at() = focusedNode().label()
        compose.waitUntil(5_000) { runCatching { at().startsWith("IPTV playlist") }.getOrDefault(false) }
        // The start list: one line at a time, in order, both ways; nothing below the last line.
        val lines = listOf("IPTV playlist", "Stremio add-ons", "TMDB API key", "More API keys", "Skip for now")
        lines.drop(1).forEach { assertWithMessage("Down").that(step(Key.DirectionDown).label()).startsWith(it) }
        assertThat(step(Key.DirectionDown).label()).startsWith("Skip for now")
        lines.dropLast(1).reversed().forEach { assertWithMessage("Up").that(step(Key.DirectionUp).label()).startsWith(it) }
        shot("01i-setup-start-list")
        fun back() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        // An add-on: the same entry screen as Settings; Back returns to the list, on the same line.
        step(Key.DirectionDown); press(Key.DirectionCenter)
        waitFor("Add Stremio add-on", 5_000)
        back()
        waitFor("IPTV playlist", 5_000)
        compose.waitUntil(5_000) { runCatching { at().startsWith("Stremio add-ons") }.getOrDefault(false) }
        // Your own TMDB key, then the other keys.
        step(Key.DirectionDown); press(Key.DirectionCenter)
        waitFor("Add TMDB API key", 5_000)
        back()
        waitFor("IPTV playlist", 5_000)
        compose.waitUntil(5_000) { runCatching { at().startsWith("TMDB API key") }.getOrDefault(false) }
        step(Key.DirectionDown); press(Key.DirectionCenter)
        waitFor("API keys & scrobbling", 5_000)
        back()
        waitFor("IPTV playlist", 5_000)
        compose.waitUntil(5_000) { runCatching { at().startsWith("More API keys") }.getOrDefault(false) }
        // The playlist: each line of the type screen in turn, then the details, without jumping about.
        repeat(3) { step(Key.DirectionUp) }
        assertThat(at()).startsWith("IPTV playlist")
        press(Key.DirectionCenter)
        waitFor("What did your provider give you?")
        compose.waitUntil(5_000) { runCatching { at().startsWith("Xtream Codes") }.getOrDefault(false) }
        assertThat(step(Key.DirectionDown).label()).startsWith("M3U link")
        assertThat(step(Key.DirectionDown).label()).startsWith("MAC portal")
        assertThat(step(Key.DirectionDown).label()).contains("Paste any address your provider sent")
        assertThat(step(Key.DirectionDown).label()).startsWith("Work it out")
        press(Key.DirectionCenter) // nothing pasted: it says what to do, and the cursor stays put
        waitFor("Paste or type the address first, then choose Work it out.", 5_000)
        assertThat(at()).startsWith("Work it out")
        assertThat(step(Key.DirectionUp).label()).contains("Paste any address your provider sent")
        assertThat(step(Key.DirectionUp).label()).startsWith("MAC portal")
        assertThat(step(Key.DirectionUp).label()).startsWith("M3U link")
        assertThat(step(Key.DirectionUp).label()).startsWith("Xtream Codes")
        press(Key.DirectionCenter)
        waitFor("Your Xtream Codes login", 5_000)
        compose.waitUntil(5_000) { runCatching { at().contains("Server address") }.getOrDefault(false) }
        // Passing over empty fields flags nothing, so the lines below never move while the cursor goes down.
        assertThat(step(Key.DirectionDown).label()).contains("Username")
        assertThat(step(Key.DirectionDown).label()).contains("Password")
        assertThat(step(Key.DirectionDown).label()).contains("Name (optional)")
        assertThat(step(Key.DirectionDown).label()).startsWith("Test connection")
        assertThat(compose.onAllNodesWithText("Enter the", substring = true).fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("Paste or type the address first", substring = true).fetchSemanticsNodes()).isEmpty() // the last screen's note stays there
        shot("01j-setup-details-walk")
        assertThat(step(Key.DirectionUp).label()).contains("Name (optional)")
        assertThat(step(Key.DirectionUp).label()).contains("Password")
        assertThat(step(Key.DirectionUp).label()).contains("Username")
        assertThat(step(Key.DirectionUp).label()).contains("Server address")
    }

    @Test fun `search - voice only with a recogniser, and a spoken query fills the field and searches`() {
        seed()
        waitFor("Live now", 20_000)
        open("Search")
        waitFor("Search channels and programmes", 10_000)
        assertThat(compose.onAllNodesWithText("Voice").fetchSemanticsNodes()).isEmpty() // no recogniser on this TV: no button
        shot("13a-search-no-voice")
        // A TV with a recogniser: the button appears.
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val recogniser = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply { packageName = "com.example.speech"; name = "Recognizer"; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.example.speech" } }
        }
        org.robolectric.Shadows.shadowOf(ctx.packageManager).addResolveInfoForIntent(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH), recogniser)
        open("Home"); open("Search")
        waitFor("Voice", 10_000)
        activate("Voice")
        // The recogniser was asked, with a web-search model and no partial results; it answers with a transcript.
        var started: android.content.Intent? = null
        compose.activityRule.scenario.onActivity { a -> started = org.robolectric.Shadows.shadowOf(a).nextStartedActivityForResult?.intent }
        assertThat(started?.action).isEqualTo(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        assertThat(started?.getStringExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL)).isEqualTo(android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        assertThat(started?.getBooleanExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)).isFalse()
        val answer = android.content.Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS, arrayListOf("HBO", "h b o"))
        compose.activityRule.scenario.onActivity { a -> org.robolectric.Shadows.shadowOf(a).receiveResult(started!!, android.app.Activity.RESULT_OK, answer) }
        waitFor("HBO", 10_000)
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Channels (", substring = true).fetchSemanticsNodes().isNotEmpty() } // the search ran with what was said
        shot("13b-search-voice-result")
        // Cancelled: the field is left alone and a short note says so.
        activate("Voice")
        compose.activityRule.scenario.onActivity { a ->
            val again = org.robolectric.Shadows.shadowOf(a).nextStartedActivityForResult.intent
            org.robolectric.Shadows.shadowOf(a).receiveResult(again, android.app.Activity.RESULT_CANCELED, null)
        }
        waitFor("Didn't catch that", 5_000)
        assertThat(compose.onAllNodesWithText("Channels (", substring = true).fetchSemanticsNodes()).isNotEmpty()
    }

    @Test fun `key entry - phone, paste and typed, checked before saving`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sources & settings")
        Thread.sleep(600); compose.waitForIdle()
        step(Key.DirectionRight)
        scrollToText("Media servers")
        activate("Media servers")
        waitFor("Add add-on", 10_000)
        Thread.sleep(1000); compose.waitForIdle()
        // Along the button row with the remote, as a viewer does: Jellyfin, Plex, SMB, add-on.
        compose.onAllNodesWithText("Add Jellyfin / Emby").onFirst().requestFocus()
        compose.waitForIdle()
        var guard = 0
        while (!focusedNode().label().contains("Add add-on") && guard++ < 6) step(Key.DirectionRight)
        press(Key.DirectionCenter)
        waitFor("Add Stremio add-on", 10_000)
        Thread.sleep(600); compose.waitForIdle()
        // The phone tab is the default; this test machine has no LAN address, so it says so and points elsewhere.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Pairing is not available", substring = true).fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("Scan with your phone's camera").fetchSemanticsNodes().isNotEmpty() }
        shot("14a-key-entry-phone")
        // Typed: masked, revealed only on request; an unconfigured address is refused with the reason, nothing saved.
        activate("Type it")
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement("https://user:pass@addon.example/manifest.json")
        val passwordField = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Password)
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction() and passwordField).fetchSemanticsNodes()).hasSize(1) // masked
        // Reveal shows the value for 10 s, then masks it again (the test clock is held to see both).
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Show for 10 s").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithText("Show for 10 s").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(200)
        assertThat(compose.onAllNodesWithText("Hide").fetchSemanticsNodes()).hasSize(1) // shown
        shot("14d-key-entry-typed-revealed")
        compose.mainClock.advanceTimeBy(10_500)
        assertThat(compose.onAllNodesWithText("Show for 10 s").fetchSemanticsNodes()).hasSize(1) // masked again after 10 s
        compose.mainClock.autoAdvance = true
        activate("Save")
        waitFor("Addresses with a user name and password in them (user:pass@) are not accepted", 10_000)
        shot("14e-key-entry-invalid")
        // Paste: an empty clipboard says so; a copied address is checked, then saved.
        fun tap(text: String) {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText(text).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        tap("Paste")
        waitFor("The TV's clipboard is empty.", 5_000)
        shot("14b-key-entry-paste-empty")
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("addon", server.url("/shows/manifest.json").toString() + "\n"))
        tap("Type it"); tap("Paste")
        tap("Paste and check")
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Saved.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertThat(compose.onAllNodesWithText("Demo Shows: stream sources", substring = true).fetchSemanticsNodes().isEmpty()).isTrue() // a catalog add-on: rows, not streams
        assertThat(compose.onAllNodesWithText("Demo Shows: 1 catalog row", substring = true).fetchSemanticsNodes()).isNotEmpty()
        shot("14c-key-entry-saved")
    }

    @Test fun `first launch - the setup address field types with the remote's keyboard, never the TV's`() {
        waitFor("IPTV playlist", 20_000)
        Thread.sleep(600); compose.waitForIdle()
        press(Key.DirectionCenter)
        waitFor("What did your provider give you?")
        val field = "Paste any address your provider sent"
        compose.onAllNodesWithContentDescription(field).onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter) // OK on the field: the keyboard, under it
        waitFor("TV keyboard", 5_000)
        waitFor("https://", 2_000) // an address: the URL row
        // The cursor lands on the first letter; type with the D-pad: "q", then "w".
        compose.waitUntil(5_000) { focused().startsWith("q|") }
        press(Key.DirectionCenter)
        press(Key.DirectionRight); press(Key.DirectionCenter)
        // A shortcut from the URL row: up to it, OK.
        press(Key.DirectionUp); press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("qw", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("36-dpad-keyboard")
        val typed = compose.onAllNodesWithContentDescription(field).fetchSemanticsNodes().first()
            .config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString()
        assertThat(typed).startsWith("qw")
        // The TV's own keyboard never came up.
        val imm = ApplicationProvider.getApplicationContext<Context>().getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        assertThat(org.robolectric.Shadows.shadowOf(imm).isSoftInputVisible).isFalse()
        // Back closes the keyboard and leaves the cursor on the field, with what was typed.
        press(Key.Back)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("TV keyboard").fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(5_000) { focused().contains(field) }
        assertThat(compose.onAllNodesWithText("What did your provider give you?").fetchSemanticsNodes()).isNotEmpty() // still on this step
    }

    @Test fun `welcome screen`() {
        waitFor("Add playlist")
        shot("00-welcome")
    }

    @Test fun `main screens with demo content`() {
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        System.err.println("FOCUSED after seed: " + focused())
        shot("01-home")
        // Billboard: Right past the last button of each live-game slide reaches the artwork slide.
        repeat(12) { if (compose.onAllNodesWithText("On now").fetchSemanticsNodes().isEmpty()) press(Key.DirectionRight) }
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
        waitFor("Live TV")
        Thread.sleep(1200); compose.waitForIdle()
        System.err.println("FOCUSED in guide: " + focused())
        shot("03-guide")
        // Left past the first programme moves into the categories beside the channels, on the group shown.
        repeat(4) { if (!focused().startsWith("All channels")) press(Key.DirectionLeft) }
        Thread.sleep(500); compose.waitForIdle()
        System.err.println("FOCUSED in guide categories: " + focused())
        check(focused().startsWith("All channels")) { "Left from the guide should reach the categories, got ${focused()}" }
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        shot("03b-guide-categories")
        press(Key.DirectionRight) // back to the grid, group unchanged
        Thread.sleep(600); compose.waitForIdle()
        check(!focused().startsWith("Sports")) { "Right should return to the grid, got ${focused()}" }
        // The groups fold away while browsing the grid; the line above the guide names the group shown; Left brings them back.
        fun groupsWidth() = compose.onAllNodesWithText("All channels").fetchSemanticsNodes().maxOfOrNull { it.boundsInRoot.width } ?: 0f
        Thread.sleep(600); compose.waitForIdle()
        check(groupsWidth() < 1f) { "the groups column should fold away in the grid, width ${groupsWidth()}" }
        assertThat(compose.onAllNodesWithText("\u2003", substring = true).fetchSemanticsNodes()).isNotEmpty()
        shot("03c-guide-groups-folded")
        // ESPN has a catch-up archive, so Left walks back in time there; Back (to now, then the groups) brings them back.
        repeat(4) { if (groupsWidth() < 100f) { press(Key.Back); Thread.sleep(300); compose.waitForIdle() } }
        Thread.sleep(700); compose.waitForIdle()
        check(groupsWidth() > 100f) { "Back should unfold the groups, width ${groupsWidth()}, focused ${focused()}" }
        press(Key.DirectionRight)
        Thread.sleep(700); compose.waitForIdle()
        // A look of the viewer's own: no numbers, compact rows, three hours, start times, one-line header.
        runBlocking {
            settings.setGuideLook(com.magstrem.core.model.GuideLook(channelNumbers = false, rowSize = com.magstrem.core.model.GuideRowSize.COMPACT,
                hoursOnScreen = 3f, startTimes = true, header = com.magstrem.core.model.GuideHeaderMode.COMPACT))
        }
        Thread.sleep(1200); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("101").fetchSemanticsNodes()).isEmpty()
        shot("03d-guide-custom-look")
        runBlocking { settings.setGuideLook(com.magstrem.core.model.GuideLook()) }
        Thread.sleep(1200); compose.waitForIdle()
        press(Key.DirectionDown, 3)
        press(Key.DirectionRight)
        Thread.sleep(1200); compose.waitForIdle()
        shot("04-guide-moved")
        // A working guide: channels the provider has no listings for show name blocks, with no warning strip.
        assertThat(compose.onAllNodesWithText("Check guide source", substring = true).fetchSemanticsNodes()).isEmpty()
        // Find a programme: from the groups column, type part of a title, pick it, and the grid is on it.
        guideToGroups()
        Thread.sleep(700); compose.waitForIdle()
        var findGuard = 0
        // "More" is at the top of the groups column.
        while (!focused().startsWith("Find a programme") && findGuard++ < 24) press(Key.DirectionUp)
        check(focused().startsWith("Find a programme")) { "Up the groups column should reach Find a programme, got ${focused()}" }
        press(Key.DirectionCenter)
        waitFor("Part of the title", 5_000)
        compose.onNodeWithContentDescription("Part of the title").performTextInput("dune")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Type at least two letters.").fetchSemanticsNodes().isEmpty() && compose.onAllNodesWithText("Searching…").fetchSemanticsNodes().isEmpty()
        }
        Thread.sleep(300); compose.waitForIdle()
        shot("03e-guide-search")
        // (A real remote's Down leaves the field for the first result; the test harness's keys are not a D-pad
        // device to the text field, so the result takes focus directly.)
        compose.onAllNodesWithText("HBO\u2003", substring = true).onFirst().requestFocus()
        compose.waitForIdle()
        check(focused().contains("Dune")) { "the first result should be the film, got ${focused()}" }
        press(Key.DirectionCenter)
        Thread.sleep(1500); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Part of the title").fetchSemanticsNodes()).isEmpty()
        // The group changed from Kids to all channels for it, and the header shows the programme the cursor is now on.
        assertThat(compose.onAllNodesWithText("Dune: Part Two").fetchSemanticsNodes()).isNotEmpty()
        assertThat(compose.onAllNodesWithText("HBO", substring = true).fetchSemanticsNodes()).isNotEmpty()
        shot("03f-guide-search-result")
        open("Sports")
        waitFor("Hub", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        System.err.println("FOCUSED in sports: " + focused())
        shot("05-sports")
        waitFor("Lakers", 20_000)
        // The featured game's scoreboard opens its match centre (the window beside it goes full screen).
        // The app keeps ESPN to 60 requests a minute; after the guide and home, the hub's day of games (two Eastern days
        // × 14 leagues) can wait for that window to open, so allow longer than a minute.
        val scoreboard = runCatching { compose.waitUntil(90_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Scoreboard")).fetchSemanticsNodes().isNotEmpty() } }
        check(scoreboard.isSuccess) {
            shot("zz-sports-no-scoreboard")
            "no Scoreboard in Sports; focused ${focused()}; texts " + compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
                .mapNotNull { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.firstOrNull()?.text }.take(40)
        }
        compose.onNodeWithContentDescription("Scoreboard").requestFocus()
        press(Key.DirectionCenter)
        waitFor("Team stats", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        shot("05b-match-centre")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        shot("09-on-demand")
        System.err.println("FOCUSED entering on demand: " + focused())
        press(Key.DirectionRight) // from the groups into the browse page: the hero's buttons
        Thread.sleep(300); compose.waitForIdle()
        press(Key.DirectionDown) // the first shelf
        Thread.sleep(400); compose.waitForIdle()
        System.err.println("FOCUSED in on demand: " + focused())
        shot("09b-on-demand-focused")
        press(Key.DirectionCenter)
        waitFor("More from your library", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        System.err.println("FOCUSED on title page: " + focused())
        shot("10-title-page")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        // Movies and TV Shows are separate tabs: the demo source has films only, and the TV Shows tab says so.
        waitFor("Sintel", 20_000)
        open("TV Shows")
        waitFor("No TV shows in your sources", 20_000) // its only shows source is off; the films-only add-on is not offered here
        assertThat(compose.onAllNodesWithText("Sintel").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("Manage sources").fetchSemanticsNodes()).isNotEmpty()
        shot("09c-tv-shows-empty")
        open("Movies")
        waitFor("Sintel", 20_000)
        // Into the player from the guide: OK on what is on now plays that channel full screen.
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(4500); compose.waitForIdle() // let the tune banner hide
        System.err.println("FOCUSED in player: " + focused())
        shot("07-player")
        // Left while just watching: the channel list over the picture, the cursor on the channel playing.
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Guide").fetchSemanticsNodes().isEmpty() }
        press(Key.DirectionLeft)
        runCatching { compose.waitUntil(10_000) { compose.onAllNodesWithText("Groups").fetchSemanticsNodes().isNotEmpty() && focused().contains("Playing") } }.onFailure {
            throw AssertionError("Left in the player should open the channel list on the channel playing. Focused: ${focused()}", it)
        }
        Thread.sleep(600); compose.waitForIdle()
        shot("07b-player-channel-list")
        // The card over the picture shows the guide's programme for the channel playing (it has guide data), never the
        // empty state; Right reaches its Watch button, Left returns to the channel.
        assertThat(compose.onAllNodesWithText("No guide data").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("Watching").fetchSemanticsNodes()).isNotEmpty()
        val playingRow = focused()
        press(Key.DirectionRight)
        Thread.sleep(400); compose.waitForIdle()
        if (!playingRow.contains("versions")) {
            check(focused().startsWith("Watching")) { "Right on a channel should reach the card's Watch, got ${focused()}" }
            shot("07b2-player-channel-list-watch")
            press(Key.DirectionLeft)
            Thread.sleep(400); compose.waitForIdle()
            check(focused().substringBefore("@") == playingRow.substringBefore("@")) { "Left from Watch should return to the channel, got ${focused()}" }
        } else { press(Key.Back); Thread.sleep(400); compose.waitForIdle() }
        // Left: the groups, on the group the list belongs to (the playing channel's).
        press(Key.DirectionLeft)
        Thread.sleep(400); compose.waitForIdle()
        val firstGroup = focused().substringBefore(",").substringBefore("|")
        System.err.println("FOCUSED group: " + focused())
        assertThat(compose.onAllNodes(androidx.compose.ui.test.isSelected() and androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()).isNotEmpty()
        // Down to another group: its channels follow once the cursor rests; the cursor stays on the groups.
        press(Key.DirectionDown)
        Thread.sleep(500); compose.waitForIdle()
        // (The playing channel's group may be the last one: then go up instead.)
        if (focused().startsWith(firstGroup)) { press(Key.DirectionUp); Thread.sleep(500); compose.waitForIdle() }
        val group = focused().substringBefore(",").substringBefore("|")
        assertThat(group).isNotEqualTo(firstGroup)
        // Right enters that group's channels; Down once.
        press(Key.DirectionRight)
        Thread.sleep(500); compose.waitForIdle()
        System.err.println("FOCUSED channel in $group: " + focused())
        val channelsShown = compose.onAllNodesWithText("No channels here.").fetchSemanticsNodes().isEmpty() &&
            compose.onAllNodesWithText("No favourites yet", substring = true).fetchSemanticsNodes().isEmpty()
        if (channelsShown) {
            press(Key.DirectionDown)
            Thread.sleep(300); compose.waitForIdle()
            val channel = focused()
            // Left goes back to that same group, not to the top of the list.
            press(Key.DirectionLeft)
            Thread.sleep(400); compose.waitForIdle()
            assertThat(focused()).startsWith(group)
            // And Right returns to the channel left there.
            press(Key.DirectionRight)
            Thread.sleep(500); compose.waitForIdle()
            assertThat(focused()).isEqualTo(channel)
        }
        shot("07c-player-channel-list-group")
        // Back closes the list and leaves the picture alone.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        Thread.sleep(800); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Groups").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isEmpty() // still in the player
        press(Key.DirectionRight) // controls
        Thread.sleep(800); compose.waitForIdle()
        System.err.println("FOCUSED in hud: " + focused())
        assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isEmpty()
        // Zone 1 first: play/pause in the middle; Down reaches the row of pills (zone 2), Up comes back.
        check(focused().contains("Pause") || focused().contains("Play")) { "the controls should open on play/pause, got ${focused()}" }
        // A notice (here: Fan View is on offer) never covers the score bug, clock and crests included.
        val scoreBug = compose.onAllNodesWithTag("score-bug").fetchSemanticsNodes()
        val notices = compose.onAllNodesWithTag("player-notice").fetchSemanticsNodes()
        check(scoreBug.isNotEmpty() && notices.isNotEmpty()) { "expected the score bug and the Fan View notice on screen (score ${scoreBug.size}, notices ${notices.size})" }
        notices.forEach { n ->
            check(!n.boundsInRoot.overlaps(scoreBug.first().boundsInRoot)) { "the notice ${n.boundsInRoot} covers the score bug ${scoreBug.first().boundsInRoot}" }
        }
        shot("08-player-hud")
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        assertThat(focused()).startsWith("Guide")
        shot("08c-player-hud-pills")
        press(Key.DirectionUp)
        Thread.sleep(400); compose.waitForIdle()
        check(focused().contains("Pause") || focused().contains("Play")) { "Up from the pills should return to play/pause, got ${focused()}" }
        // Back with the controls up hides them, never the player; the picture stays.
        press(Key.Back)
        Thread.sleep(600); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isEmpty()
        shot("08d-player-osd-hidden")
        // Back to the guide: the channel keeps playing in the guide's window, handed back without a new connection.
        repeat(3) {
            if (compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty()) {
                compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                Thread.sleep(600); compose.waitForIdle()
            }
        }
        waitFor("Live TV", 10_000)
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Playing in the preview")).fetchSemanticsNodes().isNotEmpty() }
        shot("08b-guide-after-full-screen")
    }

    /**
     * The three planes of the live guide with a channel playing in its window: the channel grid, the categories and the
     * menu. Left walks out one plane at a time, Right walks back in to the plane it left, and the picture stays up
     * and playing the whole way.
     */
    /** media3's Player interface, by name (the app module does not compile against media3; player classes may be non-public). */
    private val playerApi: Class<*> by lazy { Class.forName("androidx.media3.common.Player") }

    @Test fun `guide planes - grid, categories and menu keep the picture playing`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        // Watch a channel, then Back: it keeps playing in the guide's window.
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(1500); compose.waitForIdle()
        repeat(4) {
            if (compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty()) {
                compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                Thread.sleep(600); compose.waitForIdle()
            }
        }
        waitFor("Live TV", 10_000)
        val playing = androidx.compose.ui.test.hasContentDescription("Playing in the preview")
        compose.waitUntil(5_000) { compose.onAllNodes(playing).fetchSemanticsNodes().isNotEmpty() }
        fun pictureWidth() = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("guide-picture")).fetchSemanticsNodes().maxOfOrNull { it.boundsInRoot.width } ?: 0f
        fun groupsWidth() = compose.onAllNodesWithText("All channels").fetchSemanticsNodes().maxOfOrNull { it.boundsInRoot.width } ?: 0f
        // The guide's video view on screen, and its player still set to play (looked up by name: the app module does not see media3).
        fun previewPlaying(): Boolean {
            var ok = false
            compose.activityRule.scenario.onActivity { a ->
                fun walk(v: android.view.View) {
                    if (v.javaClass.simpleName == "PlayerView" && v.isAttachedToWindow && v.width > 0) {
                        val player = runCatching { v.javaClass.getMethod("getPlayer").invoke(v) }.getOrNull()
                        if (player != null) {
                            val wants = runCatching { playerApi.getMethod("getPlayWhenReady").invoke(player) as Boolean }.getOrDefault(false)
                            // Set to play (the demo's short stream reconnects, so the state itself comes and goes).
                            if (wants) ok = true
                        }
                    }
                    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
                }
                walk(a.window.decorView)
            }
            return ok
        }
        fun settle(ms: Long = 900) { Thread.sleep(ms); compose.waitForIdle() }

        check(previewPlaying()) { "the channel should be playing in the guide's window on arrival" }
        // Down the grid: the header stays, picture and all (it no longer folds while browsing).
        press(Key.DirectionDown, 4)
        settle()
        check(pictureWidth() > 100f) { "the picture should stay up while browsing the grid, width ${pictureWidth()}" }
        val gridRow = focused()

        // Left out of the grid: the categories, on the group shown, and the picture is back.
        repeat(6) { if (!focused().startsWith("All channels")) press(Key.DirectionLeft) }
        settle()
        check(focused().startsWith("All channels")) { "Left from the grid should reach the categories, got ${focused()}" }
        check(pictureWidth() > 100f) { "outside the grid the picture should show, width ${pictureWidth()}" }
        check(previewPlaying()) { "the channel should still be playing in the guide" }
        shot("03l-guide-planes-categories")

        // Left again: the menu, on Live guide. The categories stay where they were and the picture keeps playing.
        press(Key.DirectionLeft)
        settle()
        check(focused().contains("Live guide")) { "Left from the categories should reach the menu on Live guide, got ${focused()}" }
        check(groupsWidth() > 100f) { "the categories should stay open while the menu has focus, width ${groupsWidth()}" }
        check(pictureWidth() > 100f) { "the picture should stay up while the menu has focus, width ${pictureWidth()}" }
        check(previewPlaying()) { "moving to the menu should not stop the channel" }
        assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isNotEmpty() // still on the guide
        shot("03m-guide-planes-menu")

        // Up and Down in the menu only move in the menu (nothing opens without OK); the channel keeps playing.
        press(Key.DirectionDown); settle(400); press(Key.DirectionUp); settle(400)
        check(focused().contains("Live guide")) { "Up/Down in the menu should come back to Live guide, got ${focused()}" }
        check(previewPlaying()) { "moving in the menu should not stop the channel" }

        // Right: back to the categories (the plane it came from), not the grid.
        press(Key.DirectionRight)
        settle()
        check(focused().startsWith("All channels")) { "Right from the menu should return to the categories, got ${focused()}" }

        // Right again: the grid, on the row left there; the header folds again.
        press(Key.DirectionRight)
        settle()
        check(focused().substringBefore("@") == gridRow.substringBefore("@")) { "Right from the categories should return to the grid row, got ${focused()} (was $gridRow)" }
        check(previewPlaying()) { "the channel should still be playing" }

        // From the grid straight to the menu and back: Right lands in the grid again.
        repeat(6) { if (!focused().contains("Live guide")) press(Key.DirectionLeft) }
        settle()
        check(focused().contains("Live guide")) { "Left twice from the grid should reach the menu, got ${focused()}" }
        press(Key.DirectionRight)
        settle()
        check(focused().startsWith("All channels")) { "Right from the menu goes back into the categories it passed through, got ${focused()}" }
        check(previewPlaying())
    }

    /**
     * The guide's remote, as a printed-guide style TV guide behaves: OK plays the channel in the guide's window and
     * the viewer stays; OK on it again goes full screen; holding OK opens the options; Back from another time comes
     * back to now before it leaves the grid; typing a number goes to that channel.
     */
    @Test fun `guide remote - OK previews then full screen, hold OK for options, Back to now, numbers jump`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        compose.waitUntil(5_000) { focused().startsWith("|@") } // the grid has the cursor
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun settle(ms: Long = 700) { Thread.sleep(ms); compose.waitForIdle() }
        val playing = androidx.compose.ui.test.hasContentDescription("Playing in the preview")

        // OK: the channel starts in the window; the guide stays, the cursor's row is the one playing.
        press(Key.DirectionCenter)
        settle(1500)
        check(shown("Live TV")) { "the first OK should keep the guide on screen" }
        compose.waitUntil(5_000) { compose.onAllNodes(playing).fetchSemanticsNodes().isNotEmpty() }
        shot("03n-guide-ok-preview")

        // Hold OK: the options for the channel (as the Menu key opens them), not full screen.
        compose.onRoot().performKeyInput { keyDown(Key.DirectionCenter) }
        compose.onRoot().performKeyPress(androidx.compose.ui.input.key.KeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER, 1)))
        compose.onRoot().performKeyInput { keyUp(Key.DirectionCenter) }
        settle()
        check(shown("Live TV")) { "holding OK should not leave the guide" }
        check(shown("Favourites")) { "holding OK should open the channel's options" }
        shot("03o-guide-hold-ok")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
        check(!shown("Add to Favourites") && !shown("Remove from Favourites")) { "Back should close the options" }

        // Right into later programmes, then Back: the cursor comes back to now and stays in the grid.
        // (The header's title, beside the picture, names the programme under the cursor.)
        fun headerTitle() = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("guide-header-title"), useUnmergedTree = true).fetchSemanticsNodes()
            .firstNotNullOfOrNull { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.firstOrNull()?.text }
        compose.waitUntil(5_000) { focused().startsWith("|@") }
        val onNow = headerTitle()
        press(Key.DirectionRight, 3)
        settle()
        val later = headerTitle()
        check(later != onNow) { "Right should move to a later programme (header $later, was $onNow)" }
        press(Key.Back)
        settle()
        check(focused().startsWith("|@")) { "Back from a later programme should stay in the grid (back to now), got ${focused()}" }
        check(headerTitle() == onNow) { "after Back the header should show the programme on now again: ${headerTitle()} (expected $onNow)" }
        // From now, Back goes on to the categories as before.
        press(Key.Back)
        settle()
        check(focused().startsWith("All channels")) { "Back from now should reach the categories, got ${focused()}" }
        press(Key.DirectionRight)
        settle()

        // Typing 1 0 5 goes to channel 105 after a short pause.
        compose.onRoot().performKeyInput { pressKey(Key(android.view.KeyEvent.KEYCODE_1)); pressKey(Key(android.view.KeyEvent.KEYCODE_0)); pressKey(Key(android.view.KeyEvent.KEYCODE_5)) }
        compose.waitForIdle()
        check(shown("105_")) { "the number being typed should show" }
        // The jump comes after a short pause for more digits (the test clock moves while it waits).
        compose.waitUntil(5_000) { !shown("105_") }
        settle()
        check(shown("105  ")) { "typing 105 should put the cursor on channel 105 (its number in the header)" }

        // OK on the channel already in the window goes full screen (the second OK of the first channel is tested by
        // the helper the other tests use); here: OK twice on 105.
        press(Key.DirectionCenter)
        settle(800)
        check(shown("Live TV")) { "OK on a channel not in the window plays it there first" }
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { !shown("Live TV") }
    }

    /**
     * OK on the channel already playing in the guide's window: full screen takes that player over. No second request
     * for the stream (a re-tune would show black and a spinner while it starts again; many accounts allow one
     * connection), and no loading spinner on the way.
     */
    private fun playerViews(v: android.view.View): List<androidx.media3.ui.PlayerView> = when (v) {
        is androidx.media3.ui.PlayerView -> listOf(v)
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { playerViews(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Every video view on screen with the player it shows. */
    private fun players(): List<Pair<androidx.media3.ui.PlayerView, androidx.media3.common.Player?>> {
        var out = emptyList<Pair<androidx.media3.ui.PlayerView, androidx.media3.common.Player?>>()
        compose.activityRule.scenario.onActivity { a -> out = playerViews(a.window.decorView).map { it to it.player } }
        return out
    }

    /** The SurfaceHolder a player draws into (ExoPlayerImpl's own field), to tell which screen has the picture. */
    private fun boundHolder(p: Any?): Any? {
        var c: Class<*>? = p?.javaClass
        while (c != null) {
            runCatching { return c.getDeclaredField("surfaceHolder").apply { isAccessible = true }.get(p) }
            c = c.superclass
        }
        return null
    }

    /**
     * The host has no video decoders, so the window's stream stops at once: the case of a preview the provider has
     * closed (or that lost its sound focus) while its last picture is still on screen. OK on it must not take that
     * dead player over: before this, full screen kept it and nothing played. Taking over a preview that plays, on
     * the same connection, is covered with real playback in core:player (PlaybackStressTest).
     */
    @Test fun `guide hand-off - OK on the channel in the window plays full screen, and a window that stopped is opened again, not taken over`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        compose.waitUntil(5_000) { focused().startsWith("|@") }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun live() = DemoContent.requested.filter { it.startsWith("/live/") }
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Playing in the preview")).fetchSemanticsNodes().isNotEmpty() }
        repeat(40) { Thread.sleep(100); compose.waitForIdle() }
        val before = live()
        check(before.isNotEmpty()) { "the window should have opened the stream" }
        val (windowView, window) = players().single()
        check(window?.playbackState == androidx.media3.common.Player.STATE_ENDED) { "on the host the window's stream stops at once (state ${window?.playbackState})" }
        val windowHolder = (windowView.videoSurfaceView as android.view.SurfaceView).holder
        val frame = compose.onNodeWithTag("guide-picture").fetchSemanticsNode().boundsInWindow
        assertWithMessage("the picture sits in the guide's window").that(windowView.width).isWithin(2).of(frame.width.roundToInt())
        var screen = 0 to 0
        compose.activityRule.scenario.onActivity { a -> screen = a.window.decorView.width to a.window.decorView.height }
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { !shown("Live TV") }
        repeat(20) { Thread.sleep(100); compose.waitForIdle() }
        val after = live()
        val (view, full) = players().single()
        assertWithMessage("full screen's player").that(full).isNotSameInstanceAs(window)
        assertWithMessage("the stopped window's player is let go").that((window as androidx.media3.exoplayer.ExoPlayer).isReleased).isTrue()
        assertWithMessage("full screen opens the channel itself (requests before: $before)").that(after.size).isEqualTo(before.size + 1)
        assertWithMessage("full screen draws into the picture").that(boundHolder(full)).isSameInstanceAs((view.videoSurfaceView as android.view.SurfaceView).holder)
        assertWithMessage("which fills the screen").that(view.width to view.height).isEqualTo(screen)
    }

    /**
     * OK on a window whose channel is still opening (the host has no decoders, so a stream that holds back its picture
     * is the way to keep a window on its way to playing): full screen takes that very player over, on the same picture.
     * The app has one video view: it only grows from the window to the screen, so the surface the decoder draws into
     * never changes and nothing is opened again.
     */
    @Test fun `guide hand-off - OK on the window grows the same picture to full screen, same player, same surface`() {
        DemoContent.stallLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        compose.waitUntil(5_000) { focused().startsWith("|@") }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun live() = DemoContent.requested.filter { it.startsWith("/live/") }
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Playing in the preview")).fetchSemanticsNodes().isNotEmpty() }
        repeat(10) { Thread.sleep(100); compose.waitForIdle() }
        val before = live()
        check(before.isNotEmpty()) { "the window should have opened the stream" }
        val (windowView, window) = players().single()
        val state = window?.playbackState
        check(state == androidx.media3.common.Player.STATE_BUFFERING) { "the window's channel should still be opening (state $state)" }
        val windowHolder = (windowView.videoSurfaceView as android.view.SurfaceView).holder
        val frame = compose.onNodeWithTag("guide-picture").fetchSemanticsNode().boundsInWindow
        assertWithMessage("the picture sits in the guide's window").that(windowView.width).isWithin(2).of(frame.width.roundToInt())
        var screen = 0 to 0
        compose.activityRule.scenario.onActivity { a -> screen = a.window.decorView.width to a.window.decorView.height }
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { !shown("Live TV") }
        repeat(10) { Thread.sleep(100); compose.waitForIdle() }
        val (view, full) = players().single()
        assertWithMessage("full screen keeps the window's player").that(full).isSameInstanceAs(window)
        assertWithMessage("nothing is opened again (requests before: $before)").that(live()).isEqualTo(before)
        assertWithMessage("the same video view").that(view).isSameInstanceAs(windowView)
        assertWithMessage("the same surface").that((view.videoSurfaceView as android.view.SurfaceView).holder).isSameInstanceAs(windowHolder)
        assertWithMessage("the player still draws into it").that(boundHolder(full)).isSameInstanceAs(windowHolder)
        assertWithMessage("it fills the screen").that(view.width to view.height).isEqualTo(screen)
    }

    /**
     * A quick double OK on another channel while the window still plays the first one: the second OK arrives before the
     * new channel's address is known. Full screen opens it, and the guide's window must drop its own attempt: a second
     * player opened behind full screen takes the provider's connection and the sound, which pauses full screen on a
     * still picture without sound.
     */
    @Test fun `guide - a quick double OK on another channel opens it once, full screen only`() {
        DemoContent.stallLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        compose.waitUntil(5_000) { focused().startsWith("|@") }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun live() = DemoContent.requested.filter { it.startsWith("/live/") }
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Playing in the preview")).fetchSemanticsNodes().isNotEmpty() }
        repeat(10) { Thread.sleep(100); compose.waitForIdle() }
        val first = live()
        check(first.isNotEmpty()) { "the window should have opened the first channel" }
        press(Key.DirectionDown)
        Thread.sleep(500); compose.waitForIdle()
        // The screen change takes its time, as on a TV (the test clock would end it before the database can answer).
        compose.mainClock.autoAdvance = false
        // Both presses in one go on the main thread, so nothing the first one started can answer in between.
        compose.activityRule.scenario.onActivity { a ->
            repeat(2) {
                for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP))
                    a.dispatchKeyEvent(android.view.KeyEvent(action, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
            }
        }
        repeat(15) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(50)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.mainClock.autoAdvance = true
        compose.waitUntil(15_000) { !shown("Live TV") }
        repeat(15) { Thread.sleep(100); compose.waitForIdle() }
        val opened = live().drop(first.size)
        assertWithMessage("the second channel is asked for once (first: $first)").that(opened).hasSize(1)
        assertWithMessage("and it is another channel").that(opened.single()).isNotEqualTo(first.last())
        assertWithMessage("players running").that(com.magstrem.core.player.LivePlayerController.liveCount.get()).isEqualTo(1)
        assertWithMessage("full screen wants to play").that(players().single().second?.playWhenReady).isTrue()
    }

    /**
     * The guide stays on screen while it changes to full screen. An OK that reaches it then must not start a window again:
     * a second player behind full screen takes the sound and the provider's connection (full screen stands still, silent).
     */
    @Test fun `guide - an OK that still reaches the guide after it handed its picture over starts nothing`() {
        DemoContent.stallLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        compose.waitUntil(5_000) { focused().startsWith("|@") }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun live() = DemoContent.requested.filter { it.startsWith("/live/") }
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Playing in the preview")).fetchSemanticsNodes().isNotEmpty() }
        repeat(10) { Thread.sleep(100); compose.waitForIdle() }
        val before = live()
        val window = players().single().second
        compose.mainClock.autoAdvance = false
        // A quick double OK: the first press hands the picture over, the second lands on the guide on its way out.
        compose.activityRule.scenario.onActivity { a ->
            val center = android.view.KeyEvent.KEYCODE_DPAD_CENTER
            repeat(2) { for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) a.dispatchKeyEvent(android.view.KeyEvent(action, center)) }
        }
        repeat(15) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(50)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.mainClock.autoAdvance = true
        compose.waitUntil(15_000) { !shown("Live TV") }
        repeat(15) { Thread.sleep(100); compose.waitForIdle() }
        assertWithMessage("opened again").that(live()).isEqualTo(before)
        assertWithMessage("players running").that(com.magstrem.core.player.LivePlayerController.liveCount.get()).isEqualTo(1)
        assertWithMessage("full screen has the window's player").that(players().single().second).isSameInstanceAs(window)
    }

    @Test fun `player - a picture stopped by something else says why, and OK goes on`() = withDecoders {
        DemoContent.radioLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        compose.waitUntil(5_000) { focused().startsWith("|@") }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun note() = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("player-paused-note")).fetchSemanticsNodes().isNotEmpty()
        fun playing(): Boolean { var p = false; val l = players(); compose.activityRule.scenario.onActivity { p = l.singleOrNull()?.second?.isPlaying == true }; return p }
        fun until(what: String, ok: () -> Boolean) {
            repeat(150) { if (ok()) return; org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(50); compose.waitForIdle() }
            var state = ""
            val l = players()
            compose.activityRule.scenario.onActivity { state = l.joinToString { (_, p) -> "state ${p?.playbackState} wanted ${p?.playWhenReady} at ${p?.currentPosition} of ${p?.bufferedPosition} suppressed ${p?.playbackSuppressionReason} error ${p?.playerError?.errorCodeName}" } }
            throw AssertionError("not reached: $what ($state; opened ${DemoContent.requested.count { it.startsWith("/live/") }})")
        }
        okFullScreen()
        until("full screen") { !shown("Live TV") }
        until("it plays") { playing() }
        // Past the first seconds, in which full screen carries on by itself, and with the controls gone.
        until("the controls hide") { org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); compose.mainClock.advanceTimeBy(1_000); android.os.SystemClock.elapsedRealtime() > 0 && !shown("Record") && !shown("Ch ") }
        org.robolectric.shadows.ShadowLooper.idleMainLooper(6, java.util.concurrent.TimeUnit.SECONDS)
        until("it still plays") { playing() }
        assertThat(note()).isFalse()
        val audio = org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(android.media.AudioManager::class.java))
        compose.runOnIdle { audio.lastAudioFocusRequest.listener.onAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS) }
        until("the note") { note() }
        assertThat(shown("Another app took over the sound.")).isTrue()
        for (theme in com.magstrem.core.designsystem.ThemePresets.all) {
            compose.runOnIdle { com.magstrem.core.designsystem.ActiveTheme.tokens = theme }
            compose.waitForIdle()
            shot("94-player-paused-note-${theme.id}")
        }
        compose.runOnIdle { com.magstrem.core.designsystem.ActiveTheme.tokens = com.magstrem.core.designsystem.ThemePresets.Lumen }
        press(Key.DirectionCenter)
        until("it goes on") { playing() && !note() }
        assertWithMessage("OK did not open the channel list as well").that(shown("All channels")).isFalse()
    }

    @Test fun `guide - Back from full screen keeps the picture in the window, holding Back stops it`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        compose.waitUntil(5_000) { focused().startsWith("|@") } // the grid has the cursor
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun settle(ms: Long = 700) { Thread.sleep(ms); compose.waitForIdle() }
        val playing = androidx.compose.ui.test.hasContentDescription("Playing in the preview")
        fun previewPlaying() = compose.onAllNodes(playing).fetchSemanticsNodes().isNotEmpty()
        fun fullScreen() {
            press(Key.DirectionCenter); settle(1500) // the window (or straight to full screen when it already plays there)
            if (shown("Live TV")) press(Key.DirectionCenter)
            compose.waitUntil(15_000) { !shown("Live TV") }
            settle(1200)
        }
        // A press of Back: back in the guide with the channel still playing in its window.
        fullScreen()
        val fullView = players().single().first
        press(Key.Back)
        compose.waitUntil(15_000) { shown("Live TV") }
        settle(1200)
        assertWithMessage("a press of Back keeps the channel in the window").that(previewPlaying()).isTrue()
        // The same picture, only smaller: the very view full screen had, now the size of the guide's window.
        val backView = players().single().first
        assertWithMessage("Back keeps the same video view").that(backView).isSameInstanceAs(fullView)
        val frame = compose.onNodeWithTag("guide-picture").fetchSemanticsNode().boundsInWindow
        assertWithMessage("and it is back in the window").that(backView.width).isWithin(2).of(frame.width.roundToInt())
        // Held: back in the guide, nothing playing.
        fullScreen()
        compose.onRoot().performKeyInput { keyDown(Key.Back); advanceEventTime(1_200); keyUp(Key.Back) }
        compose.waitUntil(15_000) { shown("Live TV") }
        settle(1200)
        assertWithMessage("holding Back stops the stream").that(previewPlaying()).isFalse()
        shot("03p-guide-after-hold-back")
    }

    /**
     * Group options, held OK on a group in the guide: the channel order (Name A–Z puts CBS first in Sports), the
     * playlist's guide time, a new name, and hiding the group (it moves to Hidden groups, from where it comes back).
     */
    @Test fun `guide favourites - opens on Favourites with only those channels, All channels one press up`() {
        seed()
        runBlocking {
            val pid = playlists.observe().first().first().id
            val all = channelRepo.observeAllChannels(pid).first()
            listOf("ESPN", "CBS").forEach { n -> all.firstOrNull { it.name == n }?.let { channelRepo.toggleFavorite(it) } }
        }
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        // Only the two favourites: CBS's programme is there, channel 102 is not; the header names the group.
        compose.waitUntil(10_000) { shown("60 Minutes") && !shown("Sky Sports Premier League") }
        assertThat(shown("Favourites")).isTrue()
        // Left to the groups: on Favourites; Up: All channels and every channel again.
        repeat(4) { if (!focused().startsWith("Favourites")) press(Key.DirectionLeft) }
        Thread.sleep(600); compose.waitForIdle()
        check(focused().startsWith("Favourites")) { "the groups should rest on Favourites, got ${focused()}" }
        shot("03q-guide-favourites")
        press(Key.DirectionUp)
        Thread.sleep(800); compose.waitForIdle()
        check(focused().startsWith("All channels")) { "Up from Favourites should reach All channels, got ${focused()}" }
        compose.waitUntil(10_000) { shown("Sky Sports Premier League") || compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Sky Sports Premier League")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** A recording at a set time from the guide's channel options, then one by word on the Recordings screen, all with the remote. */
    @Test fun `recordings - at a set time from the guide, and by word with its matches shown first`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun planned() = offMain { recorder.observe().first() }.filter { it.state == com.magstrem.core.model.RecordingState.SCHEDULED }

        press(Key.Menu)
        waitFor("Record at a set time", 5_000)
        compose.onAllNodesWithText("Record at a set time").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Records exactly these times", 5_000)
        // Opens on its button; Up walks the length, start and day in turn. A day later, an hour and a quarter long.
        compose.waitUntil(5_000) { focused().startsWith("Record|") }
        press(Key.DirectionUp)
        check(focused().contains("15 min")) { "Up from Record should reach the length, got ${focused()}" }
        press(Key.DirectionRight); press(Key.DirectionCenter)
        compose.onNodeWithTag("timed-length").assertTextEquals("1 h 15 min")
        press(Key.DirectionUp, 2)
        check(focused().startsWith("Day before")) { "Up twice from the length should reach the day, got ${focused()}" }
        press(Key.DirectionRight); press(Key.DirectionCenter)
        compose.onNodeWithTag("timed-day").assertTextEquals("Tomorrow")
        shot("03r-record-set-time")
        press(Key.DirectionDown, 3)
        check(focused().startsWith("Record|")) { "Down from the day should come back to Record, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(8_000) { planned().isNotEmpty() }
        val r = planned().single()
        assertThat(r.title).isEqualTo(r.channelName)
        assertThat(r.recordUntil - r.recordFrom).isEqualTo(75 * 60_000L)
        // The panel is gone and the grid has the remote again.
        compose.waitUntil(5_000) { !shown("Records exactly these times") && focused().startsWith("|@") }

        open("Recordings")
        waitFor("Record by word", 10_000)
        compose.onAllNodesWithText("Record by word").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Whole words in a programme's title", 5_000)
        compose.onNodeWithContentDescription("Word or name").performTextInput("news")
        compose.waitUntil(8_000) { shown("from the guide now") }
        // What was typed is readable while the cursor is on the field (dark text on the light focus fill).
        val typed = compose.onNodeWithContentDescription("Word or name").captureToImage().asAndroidBitmap()
        val inside = (typed.width / 100 until typed.width / 8).flatMap { x -> (typed.height / 4 until typed.height * 3 / 4).map { y -> androidx.core.graphics.ColorUtils.calculateLuminance(typed.getPixel(x, y)) } }
        assertWithMessage("contrast inside the focused field").that(inside.max() - inside.min()).isGreaterThan(0.4)
        shot("08d-record-by-word")
        // OK opens the keys; Back closes only them and keeps the word. Back again closes the panel, saves nothing, and
        // lands on the row it came from.
        press(Key.DirectionCenter)
        waitFor("Done", 5_000)
        press(Key.Back)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Done").fetchSemanticsNodes().isEmpty() }
        assertThat(shown("from the guide now")).isTrue()
        compose.waitUntil(5_000) { focused().contains("Word or name") }
        press(Key.Back)
        compose.waitUntil(5_000) { focused().startsWith("Record by word") }
        assertThat(offMain { recorder.observeRules().first() }).isEmpty()
        press(Key.DirectionCenter)
        waitFor("Whole words in a programme's title", 5_000)
        compose.onNodeWithContentDescription("Word or name").performTextInput("news")
        compose.waitUntil(8_000) { shown("from the guide now") }
        compose.onAllNodesWithText("Record these").onFirst().requestFocus()
        press(Key.DirectionCenter)
        compose.waitUntil(8_000) { focused().startsWith("Record by word") }
        // The rule is listed further down, with a button to stop it.
        scrollToText("Stop word", 8_000)
        waitFor("Every programme with this word in its title", 5_000)
        shot("08e-word-rule")
        val rule = offMain { recorder.observeRules().first() }.single()
        assertThat(rule.byWord).isTrue()
        assertThat(planned().count { it.seriesRuleId == rule.id }).isGreaterThan(0)
    }

    @Test fun `a reminder opens its channel by itself only when that is on, counting down first, and Back stops it`() {
        // The settings store outlives a test.
        try { reminderSwitches() } finally { offMain { settings.setReminderSwitches(false) }; com.magstrem.core.common.Breadcrumbs.playing = null }
    }

    private fun reminderSwitches() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun playing() = com.magstrem.core.common.Breadcrumbs.playing?.first
        val pid = offMain { playlists.observe().first() }.first().id
        val channel = offMain { channelRepo.zapList(pid) }.first()
        // What the reminder job sends when a programme is about to start.
        @Suppress("UNCHECKED_CAST")
        val alerts = reminderRepo.javaClass.getDeclaredField("_alerts").apply { isAccessible = true }.get(reminderRepo) as kotlinx.coroutines.flow.MutableSharedFlow<com.magstrem.core.model.Reminder>
        var id = 1L
        fun due() = check(alerts.tryEmit(com.magstrem.core.model.Reminder(id++, channel.playlistId, channel.remoteId, channel.name, "Evening News", System.currentTimeMillis() + 5_000, System.currentTimeMillis() + 3_600_000)))

        // Off (the default): only told.
        due()
        waitFor("Press OK to watch. Back to dismiss", 5_000)
        press(Key.Back)
        compose.waitUntil(5_000) { !shown("Evening News") }

        offMain { settings.setReminderSwitches(true) }
        due()
        waitFor("Opens in", 5_000)
        shot("01r-reminder-switches")
        press(Key.Back)
        compose.waitUntil(5_000) { !shown("Opens in") }
        compose.mainClock.advanceTimeBy(20_000); compose.waitForIdle()
        assertWithMessage("Back stops the switch").that(playing()).isNull()

        due()
        waitFor("Opens in", 5_000)
        compose.waitUntil(waitMs(40_000)) { compose.waitForIdle(); playing() == channel.id }
        compose.waitUntil(5_000) { !shown("Opens in") }
        // Already on that channel: nothing to say.
        due()
        Thread.sleep(500); compose.waitForIdle()
        assertThat(shown("Opens in")).isFalse()
    }

    @Test fun `guide groups - hold OK for options - order, guide time, rename, hide and show again`() {
        // The settings store outlives a test: put the group back as the playlist gives it for the tests after this one.
        try { guideGroups() } finally { offMain { settings.updateGuideFixes { com.magstrem.core.model.GuideFixes() } } }
    }

    private fun guideGroups() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun settle(ms: Long = 700) { Thread.sleep(ms); compose.waitForIdle() }
        fun holdOk() = compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)

        // Into the groups (Back: Left walks back in time on a catch-up channel), down to Sports, OK: the grid shows Sports
        // in its playlist order (ESPN first).
        guideToGroups()
        repeat(6) { if (!focused().startsWith("All channels")) press(Key.DirectionUp) }
        settle()
        press(Key.DirectionDown)
        settle()
        check(focused().startsWith("Sports")) { "Down from All channels should reach Sports, got ${focused()}" }
        press(Key.DirectionCenter)
        settle(1200)
        check(shown("101  ESPN")) { "Sports should open on ESPN (playlist order)" }

        // Back to the group, hold OK: its options.
        repeat(4) { if (!focused().startsWith("Sports")) press(Key.DirectionLeft) }
        settle()
        holdOk()
        waitFor("Channel order", 5_000)
        shot("03p-guide-group-options")
        // Order: default → Playlist order → Channel number → Name A–Z.
        repeat(3) { press(Key.DirectionCenter); settle(400) }
        check(shown("Name A–Z")) { shot("zz-group-order"); "three OKs on Channel order should reach Name A–Z, focused ${focused()}" }
        check(shown("103  CBS")) { "Name A–Z should put CBS first in Sports" }

        // The playlist's guide time: Right along the buttons to +30 min, shown in the panel; No change puts it back.
        // (Focus into the row of buttons lands on its first, −30 min.)
        compose.onAllNodesWithText("−30 min").onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionRight)
        check(focused().startsWith("+30 min")) { "Right from −30 min should reach +30 min, got ${focused()}" }
        press(Key.DirectionCenter)
        // The setting is saved, then read back: wait for the panel to show it rather than a fixed time.
        runCatching { compose.waitUntil(8_000) { shown("+30 min. For a guide") } }
        check(shown("+30 min. For a guide")) { "the panel should say the guide is moved by 30 minutes" }
        press(Key.DirectionRight)
        check(focused().startsWith("No change")) { "Right from +30 min should reach No change, got ${focused()}" }
        press(Key.DirectionCenter)
        runCatching { compose.waitUntil(8_000) { shown("No change. For a guide") } }
        check(shown("No change. For a guide")) { "No change should put the guide time back" }

        // A new name, shown in the groups list.
        compose.onNodeWithContentDescription("Name shown").performTextInput("Sport & games")
        settle()
        press(Key.Back)
        settle()
        check(!shown("Channel order")) { "Back should close the group options" }
        check(shown("Sport & games")) { "the group should show its new name" }

        // Hide it: gone from the list, listed under Hidden groups, and shown again from there.
        repeat(4) { if (!focused().startsWith("Sport & games")) press(Key.DirectionLeft) }
        settle()
        holdOk()
        waitFor("Hide this group", 5_000)
        compose.onAllNodesWithText("Hide this group").onFirst().requestFocus()
        press(Key.DirectionCenter)
        settle(1000)
        check(!shown("Sport & games")) { "a hidden group should leave the list" }
        // The group shown was hidden, so the list is back on All channels, with focus on it (not lost in the grid).
        runCatching { compose.waitUntil(5_000) { focused().startsWith("All channels") } }
        check(focused().startsWith("All channels")) { "hiding a group should put focus back on the groups, got ${focused()}" }
        // The hidden list is saved, then read back: wait for its row before walking down to it.
        runCatching { compose.waitUntil(8_000) { shown("Hidden groups (1)") } }
        // At the end of the groups list (after More): Down until it.
        repeat(24) { if (!focused().startsWith("Hidden groups")) { press(Key.DirectionDown); Thread.sleep(120) } }
        compose.waitForIdle()
        check(focused().startsWith("Hidden groups (1)")) { "the list should offer the hidden group at its end, got ${focused()}" }
        press(Key.DirectionCenter)
        waitFor("Show", 5_000)
        compose.onAllNodesWithText("Show").onFirst().requestFocus()
        press(Key.DirectionCenter)
        settle(1000)
        press(Key.Back)
        settle()
        check(!shown("Hidden groups (")) { "with nothing hidden, the Hidden groups line goes" }
        // Back closes the options and returns to the groups list; up it, the group is back under its new name.
        check(focused().let { f -> f.isNotBlank() && !f.startsWith("|@") }) { "closing the options should return to the groups list, got ${focused()}" }
        repeat(24) { if (!shown("Sport & games")) { press(Key.DirectionUp); Thread.sleep(120) } }
        check(shown("Sport & games")) { "Show should bring the group back" }
    }

    @Test fun `settings - backup servers for a playlist - typed, checked, saved, cleared`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        press(Key.DirectionRight)
        var guard = 0
        while (!focused().startsWith("Demo IPTV,") && guard++ < 14) press(Key.DirectionDown)
        press(Key.DirectionDown)
        guard = 0
        while (!focused().startsWith("Backup servers") && guard++ < 4) press(Key.DirectionRight)
        check(focused().startsWith("Backup servers")) { "the playlist's buttons should offer Backup servers, got ${focused()}" }
        press(Key.DirectionCenter)
        waitFor("Up to five, separated by commas", 5_000)
        val field = compose.onNodeWithContentDescription("Backup servers")
        // Something that is no server address: named, nothing saved.
        field.performTextInput("ftp://nope")
        field.performImeAction() // Done on the field saves
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Not a server address: ftp://nope").fetchSemanticsNodes().isNotEmpty() }
        field.performTextClearance()
        field.performTextInput("http://backup-one.example:8080, backup-two.example, backup-two.example")
        field.performImeAction() // Done on the field saves
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Saved 2 backup servers.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("12c-settings-backup-servers")
        // Emptied and saved: none.
        field.performTextClearance()
        field.performImeAction() // Done on the field saves
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No backup servers.").fetchSemanticsNodes().isNotEmpty() }
    }

    // ---- D-pad rules (see TvFocus.kt). The harness declares leanback, so scrolling follows focus as on a TV. ----

    private fun focusedNode(): androidx.compose.ui.semantics.SemanticsNode =
        compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().let { n ->
            check(n.size == 1) { "expected one focused item, found ${n.size}: ${focused()}" }
            n.single()
        }

    private fun androidx.compose.ui.semantics.SemanticsNode.label(): String =
        (config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } +
            config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }).joinToString(", ")

    /** Whether [n] is one of the side rail's items (each carries its section's name), not something on the screen. */
    private fun isRailItem(n: androidx.compose.ui.semantics.SemanticsNode) =
        n.boundsInRoot.left < 200f && n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }.any { it in rail }

    /** Focusable items on the same line as [n], in the screen area right of the rail, left to right. */
    private fun line(n: androidx.compose.ui.semantics.SemanticsNode) =
        compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Focused)).fetchSemanticsNodes()
            // Same line, and the same kind of item (similar height): a side list beside a wall is not part of the wall's line.
            .filter {
                kotlin.math.abs(it.boundsInRoot.center.y - n.boundsInRoot.center.y) < 14f && it.boundsInRoot.width > 1f && !isRailItem(it) &&
                    kotlin.math.abs(it.boundsInRoot.height - n.boundsInRoot.height) < n.boundsInRoot.height * 0.3f
            }
            .sortedBy { it.boundsInRoot.left }

    /** One press; returns the focused item, which must be whole on screen (never cut off by an edge). */
    private fun step(key: Key): androidx.compose.ui.semantics.SemanticsNode {
        press(key)
        Thread.sleep(40); compose.waitForIdle()
        val n = focusedNode()
        val b = n.boundsInRoot
        assertWithMessage("focused item is cut off: ${n.label()} at $b (size ${n.size})").that(b.left >= 0f && b.top >= 0f && b.right <= 1920f && b.bottom <= 1080f && b.width >= n.size.width - 2 && b.height >= n.size.height - 2).isTrue()
        System.err.println("STEP ${key.keyCode.shr(32)}: ${n.label().take(70)} @ $b")
        return n
    }

    /** Waits for a row in a scrolling pane, scrolling the pane to it (rows further down are not composed until then). */
    private fun scrollToText(text: String, timeoutMs: Long = 5_000) = compose.waitUntil(timeoutMs) {
        val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
        lists.fetchSemanticsNodes().indices.any { i -> runCatching { lists[i].performScrollToNode(androidx.compose.ui.test.hasText(text)) }.isSuccess }
    }

    private fun assertFirstOfLine(n: androidx.compose.ui.semantics.SemanticsNode, what: String) =
        assertWithMessage("$what: landed on '${n.label()}', the line starts with '${line(n).first().label()}'").that(n.label()).isEqualTo(line(n).first().label())

    /**
     * Densities and themes rendered: six cards per row on Home (the dense option), compact channel rows,
     * a comfortable guide with two-line titles, and a ring-focus theme.
     */
    @Test fun `appearance - six per row, compact channel rows, comfortable guide, ring theme`() {
        seed()
        runBlocking {
            settings.updateAppearance { it.copy(themeId = "classic_teal", homeRows = com.magstrem.core.model.HomeRowDensity.SIX_UP, channelRows = com.magstrem.core.model.ChannelRowDensity.COMPACT) }
            settings.setGuideLook(com.magstrem.core.model.GuideLook(rowSize = com.magstrem.core.model.GuideRowSize.LARGE))
        }
        waitFor("Live now", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        assertWithMessage("stored").that(runBlocking { settings.current().appearance.themeId }).isEqualTo("classic_teal")
        assertWithMessage("theme applied").that(com.magstrem.core.designsystem.ActiveTheme.tokens.id).isEqualTo("classic_teal")
        step(Key.DirectionDown) // into the first shelf
        val card = focusedNode()
        // Cards of this shelf fully on screen: exactly six fit between the safe-area paddings.
        val shelf = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Focused)).fetchSemanticsNodes()
            .filter { kotlin.math.abs(it.boundsInRoot.center.y - card.boundsInRoot.center.y) < 14f && kotlin.math.abs(it.size.width - card.size.width) < 8 }
        // The side margin (the small edge with the whole width in use) at the screen density in use.
        val pad = com.magstrem.core.designsystem.Spacing.SafeHorizontal.value * compose.density.density * com.magstrem.core.model.ScreenDensity.STANDARD.scale
        val visible = shelf.filter { it.boundsInRoot.left >= 0f && it.boundsInRoot.right <= 1920f - pad + 4f }
        assertWithMessage("cards on the first shelf: ${shelf.map { it.boundsInRoot }}").that(visible.size).isEqualTo(6)
        shot("30-home-six-up-classic-teal")
        open("Live guide")
        Thread.sleep(1500); compose.waitForIdle()
        shot("31-guide-comfortable")
        // Settings → Appearance & themes: the cursor on a theme previews it in the card beside the list only.
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        compose.onAllNodesWithText("Appearance & themes").onFirst().requestFocus()
        compose.waitForIdle()
        waitFor("Amber Warmth")
        compose.onAllNodesWithText("Amber Warmth").onFirst().requestFocus()
        Thread.sleep(400); compose.waitForIdle()
        waitFor("Preview. OK to use it")
        assertWithMessage("previewing leaves the app's theme alone").that(com.magstrem.core.designsystem.ActiveTheme.tokens.id).isEqualTo("classic_teal")
        shot("32-settings-appearance-preview")
        runBlocking { settings.setAppearance(com.magstrem.core.model.AppearanceSettings.Default); settings.setGuideLook(com.magstrem.core.model.GuideLook()) }
    }

    /**
     * No focus traps (Apple TV rule): on every main screen, every press leaves exactly one focused item, whole on
     * screen, and from anywhere Left keeps going until it reaches the side menu, from where Right goes back in.
     */
    @Test fun `no focus traps - every press keeps focus on screen, Left always reaches the menu`() {
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        val walk = listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionRight, Key.DirectionDown, Key.DirectionRight, Key.DirectionUp,
            Key.DirectionDown, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionDown, Key.DirectionRight)
        val report = mutableListOf<String>()
        for (screen in listOf("Home", "Live guide", "Movies", "Sports", "Sources & settings")) {
            open(screen)
            Thread.sleep(1200); compose.waitForIdle()
            step(Key.DirectionRight)
            walk.forEachIndexed { i, key ->
                step(key) // asserts one focused item, whole on screen
                if (i % 4 == 3) {
                    var n = 0
                    while (focusedNode().label() !in rail && n < 45) { press(Key.DirectionLeft); n++ }
                    assertWithMessage("$screen: Left from step $i never reached the menu (stuck on '${focusedNode().label()}')").that(focusedNode().label()).isIn(rail)
                    report += "$screen step $i: menu after $n presses"
                    step(Key.DirectionRight)
                }
            }
        }
        System.err.println("NO-TRAP " + report.joinToString(" | "))
    }

    @Test fun `API keys - masked keys, statuses, phone QR, and keys removed from the TV`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        // API keys live in the "Backup & keys" area of the settings rail.
        compose.onAllNodesWithText("Backup & keys").onFirst().requestFocus()
        compose.waitForIdle()
        waitFor("API keys & scrobbling")
        compose.onAllNodesWithText("API keys & scrobbling").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Paste keys from your phone", 15_000)
        // Nothing configured: every service says so; the phone QR is offered (or why it cannot be).
        assertThat(compose.onAllNodesWithText("Not configured").fetchSemanticsNodes().size).isAtLeast(2) // the third card may be below the fold
        // A key saved (as the phone would) shows only as a mask.
        runBlocking { vault.setTmdb("3f1e2d4c5b6a7980a8f9", null) }
        waitFor("API key ••••a8f9", 10_000)
        assertThat(compose.onAllNodesWithText("3f1e2d4c5b6a7980a8f9", substring = true).fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("Saved, not tested").fetchSemanticsNodes()).isNotEmpty()
        Thread.sleep(600); compose.waitForIdle()
        shot("13-api-keys")
        compose.onAllNodesWithText("Clear key").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("TMDB key removed", 10_000)
        assertThat(compose.onAllNodesWithText("API key ••••a8f9").fetchSemanticsNodes()).isEmpty()
    }

    /** Watches focus for [ms] after a press: the side menu (which opens whenever it has focus) must never take it. */
    private fun assertMenuStaysShut(what: String, ms: Long = 3_000) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            Thread.sleep(100); compose.waitForIdle()
            val n = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
            assertWithMessage("$what: the side menu took focus (${focused()})").that(n.any(::isRailItem)).isFalse()
        }
        assertWithMessage("$what: nothing focused").that(compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()).isNotEmpty()
    }

    @Test fun `first launch - OK on TMDB API key opens its entry screen with the cursor on it, the side menu stays shut`() {
        waitFor("IPTV playlist", 20_000)
        Thread.sleep(600); compose.waitForIdle()
        fun at() = focusedNode().label()
        compose.waitUntil(5_000) { runCatching { at().startsWith("IPTV playlist") }.getOrDefault(false) }
        repeat(2) { step(Key.DirectionDown) }
        assertThat(at()).startsWith("TMDB API key")
        press(Key.DirectionCenter)
        waitFor("Add TMDB API key", 5_000)
        assertMenuStaysShut("OK on TMDB API key in setup")
        System.err.println("AFTER SETUP OK: ${focused()}")
    }

    @Test fun `movies - OK on Add TMDB key opens its entry screen with the cursor on it, the side menu stays shut`() {
        seed()
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        // As the viewer gets there: Down from the top of the page until the button has the cursor.
        var n = 0
        press(Key.DirectionRight); Thread.sleep(300); compose.waitForIdle() // from the page's side list into the shelves
        while (!focused().contains("Add TMDB key") && n++ < 15) { press(Key.DirectionDown); Thread.sleep(150); compose.waitForIdle() }
        System.err.println("BEFORE MOVIES OK: ${focused()}")
        assertThat(focused()).contains("Add TMDB key")
        press(Key.DirectionCenter)
        waitFor("Add TMDB API key", 5_000)
        assertMenuStaysShut("OK on Add TMDB key in Movies")
        System.err.println("AFTER MOVIES OK: ${focused()}")
    }

    @Test fun `API keys - focus goes straight from the add-key line to the key screen, never left with nowhere to be`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        compose.onAllNodesWithText("Backup & keys").onFirst().requestFocus()
        compose.waitForIdle()
        waitFor("API keys & scrobbling")
        compose.onAllNodesWithText("API keys & scrobbling").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Add the TMDB key from your phone", 15_000)
        Thread.sleep(600); compose.waitForIdle()
        compose.onAllNodesWithText("Add the TMDB key from your phone").onFirst().requestFocus()
        compose.waitForIdle()
        // Frame by frame through the screen change: with nothing focused, whatever picks focus up next decides where
        // the remote is (on a TV that was the side menu, which opens when it has focus).
        compose.mainClock.autoAdvance = false
        val lost = mutableListOf<Int>()
        try {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
            repeat(90) { frame ->
                compose.mainClock.advanceTimeByFrame()
                val n = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
                if (n.isEmpty()) lost += frame
                assertWithMessage("frame $frame: the side menu took focus (${focused()})").that(n.any(::isRailItem)).isFalse()
            }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        waitFor("Add TMDB API key", 5_000)
        System.err.println("LOST FRAMES: $lost; now ${focused()}")
        assertWithMessage("frames with nothing focused after OK").that(lost).isEmpty()
        assertThat(focused()).startsWith("Phone")
    }

    @Test fun `API keys - with a TMDB key saved, OK on the add-key line lands on Edit, the side menu stays shut`() {
        seed()
        runBlocking { vault.setTmdb("3f1e2d4c5b6a7980a8f9", null) }
        waitFor("Live now", 20_000)
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        compose.onAllNodesWithText("Backup & keys").onFirst().requestFocus()
        compose.waitForIdle()
        waitFor("API keys & scrobbling")
        compose.onAllNodesWithText("API keys & scrobbling").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Add the TMDB key from your phone", 15_000)
        Thread.sleep(600); compose.waitForIdle()
        System.err.println("ON KEYS SCREEN: ${focused()}")
        compose.onAllNodesWithText("Add the TMDB key from your phone").onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter)
        waitFor("Add TMDB API key", 5_000)
        assertMenuStaysShut("OK on the add-key line with a key saved")
        System.err.println("AFTER SAVED OK: ${focused()}")
    }

    @Test fun `API keys - OK on the TMDB key line or field stays on the screen, the side menu never opens`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        compose.onAllNodesWithText("Backup & keys").onFirst().requestFocus()
        compose.waitForIdle()
        waitFor("API keys & scrobbling")
        compose.onAllNodesWithText("API keys & scrobbling").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Add the TMDB key from your phone", 15_000)
        Thread.sleep(600); compose.waitForIdle()
        // The field on the TMDB card: OK opens the remote keyboard under it, with a key under the cursor.
        compose.onAllNodesWithContentDescription("API key (v3)", substring = true).onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter)
        assertMenuStaysShut("OK on the API key field")
        System.err.println("AFTER FIELD OK: ${focused()}")
        press(Key.Back)
        Thread.sleep(400); compose.waitForIdle()
        // The line that opens the key entry screen: it opens with its first choice focused.
        compose.onAllNodesWithText("Add the TMDB key from your phone").onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter)
        waitFor("Add TMDB API key", 5_000)
        assertMenuStaysShut("OK on the add-key line")
        System.err.println("AFTER ENTRY OK: ${focused()}")
    }

    @Test fun `guide without guide data - placeholders, the fallback strip and the guide source panel`() {
        // A new playlist whose guide address does not answer (404).
        seed(guidePath = "/missing-guide.xml")
        // The demo playlist names a working guide in its own header too: switch that one off.
        runBlocking { epg.observeSources().first().filter { it.lastError == null }.forEach { epg.setSourceEnabled(it.id, false) } }
        waitFor("Live now", 20_000)
        open("Live guide")
        // The guide itself is the problem here, so the strip says what is wrong.
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Check guide source", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertThat(compose.onAllNodesWithText("Guide address failed", substring = true).fetchSemanticsNodes()).isNotEmpty()
        Thread.sleep(1200); compose.waitForIdle()
        // Every row is filled with placeholder blocks named after the channel; nothing claims to be a programme.
        assertThat(compose.onAllNodesWithText("Guide address failed", substring = true).fetchSemanticsNodes()).isNotEmpty()
        assertThat(compose.onAllNodesWithText("No information").fetchSemanticsNodes()).isEmpty()
        shot("03g-guide-fallback")
        compose.onAllNodesWithText("Check guide source", substring = true).onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Update guide now", 10_000)
        Thread.sleep(600); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Failed:", substring = true).fetchSemanticsNodes()).isNotEmpty()
        shot("03h-guide-source-panel")
        // Back closes the panel, not the guide.
        press(Key.Back)
        Thread.sleep(600); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Update guide now").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("Check guide source", substring = true).fetchSemanticsNodes()).isNotEmpty()
    }

    @Test fun `guide adaptive header - a sports group shows the live scores and next games beside the preview`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        shot("03j-guide-header-open")
        // Left to the groups, down to Sports, OK: the header becomes a scoreboard.
        press(Key.DirectionLeft)
        Thread.sleep(600); compose.waitForIdle()
        repeat(10) { if (!focused().startsWith("Sports")) { press(Key.DirectionDown); Thread.sleep(150) } }
        check(focused().startsWith("Sports")) { "the groups should include Sports, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live now").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(1500); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("LAL", substring = true).fetchSemanticsNodes()).isNotEmpty()
        shot("03k-guide-sports-header")
        // Back to All channels: the plain header again.
        guideToGroups()
        Thread.sleep(600); compose.waitForIdle()
        repeat(10) { if (!focused().startsWith("All channels")) { press(Key.DirectionUp); Thread.sleep(150) } }
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Live now").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun `guide polish - ESPN focused with the header folded, ended programmes dimmed, the NOW line and its ruler pill`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        // Down to BBC One (catch-up), back one programme into its archive, then up to ESPN: the other rows show
        // their ended programmes dimmed, and the cursor stays on the same time.
        repeat(9) { press(Key.DirectionDown) }
        Thread.sleep(600); compose.waitForIdle()
        press(Key.MediaRewind)
        Thread.sleep(600); compose.waitForIdle()
        repeat(9) { press(Key.DirectionUp) }
        Thread.sleep(1200); compose.waitForIdle()
        val selected = compose.onAllNodes(androidx.compose.ui.test.isSelected() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("ESPN") or androidx.compose.ui.test.hasContentDescription("ESPN")))
        assertThat(selected.fetchSemanticsNodes()).isNotEmpty()
        // The header has folded to its title line: the description under it is gone.
        shot("03i-guide-polish-espn")
    }

    @Test fun `recent channels - Down from the pills reaches the TV Guide card, Up returns, OK on a channel tunes in place`() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        // Watch ESPN, then Sky Sports: ESPN becomes a recent channel.
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { !shown("Live TV") }
        Thread.sleep(1500); compose.waitForIdle()
        // Watched long enough to count: wait until it is on the recent channels. Under Robolectric the main thread only
        // runs while the test lets it (waitForIdle), so the wait pumps it rather than pausing.
        fun espnRecent() = runBlocking { channelRepo.observeRecent(5).first().any { it.name == "ESPN" } }
        var waited = 0
        while (!espnRecent() && waited++ < 50) { Thread.sleep(200); compose.waitForIdle() }
        check(espnRecent()) { "ESPN should be on the recent channels after watching it" }
        repeat(3) {
            if (!shown("Live TV")) { compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; Thread.sleep(600); compose.waitForIdle() }
        }
        waitFor("Live TV", 10_000)
        Thread.sleep(800); compose.waitForIdle()
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { !shown("Live TV") }
        Thread.sleep(4500); compose.waitForIdle()
        // The controls: play/pause, Down to the pills, Down again to the recent row on its TV Guide card.
        press(Key.DirectionRight)
        Thread.sleep(800); compose.waitForIdle()
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        assertThat(focused()).startsWith("Guide")
        press(Key.DirectionDown)
        Thread.sleep(600); compose.waitForIdle()
        check(focused().startsWith("TV Guide")) { "Down from the pills should reach the TV Guide card, got ${focused()}" }
        assertThat(compose.onAllNodesWithText("Recent channels", substring = true).fetchSemanticsNodes()).isNotEmpty()
        shot("08e-player-recent-channels")
        // Up returns to the pills; Down again, Right to ESPN (the most recent), OK tunes it without leaving the player.
        press(Key.DirectionUp)
        Thread.sleep(400); compose.waitForIdle()
        assertThat(focused()).startsWith("Guide")
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        press(Key.DirectionRight)
        Thread.sleep(400); compose.waitForIdle()
        check(focused().contains("ESPN")) { "Right from TV Guide should reach the most recent channel, got ${focused()}" }
        press(Key.DirectionCenter)
        Thread.sleep(1500); compose.waitForIdle()
        assertThat(shown("Live TV")).isFalse() // still in the player, not the guide
        // Sky Sports is now the recent one, ESPN is playing.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Sky Sports Premier League", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `catch-up in the side menu - opens the catch-up guide, Left goes back to the menu, the label reads in every theme`() {
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        open("Catch-up")
        waitFor("Catch-up channels", 15_000)
        Thread.sleep(1500); compose.waitForIdle()
        // The cursor goes into the guide, on the first catch-up channel (the demo's BBC One).
        check(focused().contains("BBC One")) { "Catch-up from the menu should land on BBC One, got ${focused()}" }
        assertThat(compose.onAllNodesWithText("BBC One\u2003Today").fetchSemanticsNodes()).isNotEmpty()
        // Left from the channels goes back to the menu, on Catch-up.
        press(Key.DirectionLeft)
        Thread.sleep(400); compose.waitForIdle()
        assertThat(compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription("Catch-up")).fetchSemanticsNodes()).isNotEmpty()
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            // The menu row with the cursor: the Catch-up icon and its name on the open panel.
            val label = compose.onNode(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription("Catch-up")).captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the menu's Catch-up label should read against the panel").that(textContrast(label)).isGreaterThan(0.4f)
            shot(if (id == "lumen") "16e-rail-catchup" else "16e-rail-catchup-$id")
        }
        setThemeWhileRunning("lumen")
        // Right goes back into the guide.
        press(Key.DirectionRight)
        Thread.sleep(600); compose.waitForIdle()
        check(focused().contains("BBC One")) { "Right from the menu should return to the guide, got ${focused()}" }
    }

    @Test fun `catch-up guide - three panes, Right and Left between them, the date rail keeps the cursor, OK plays from the archive`() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String, sub: Boolean = false) = compose.onAllNodesWithText(t, substring = sub).fetchSemanticsNodes().isNotEmpty()
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        // Left to the groups, up to "Catch-up guide" in More at the top of the list, OK.
        press(Key.DirectionLeft)
        Thread.sleep(600); compose.waitForIdle()
        repeat(40) { if (!focused().startsWith("Catch-up guide")) { press(Key.DirectionUp); Thread.sleep(80) } }
        check(focused().startsWith("Catch-up guide")) { "More at the top should hold Catch-up guide, got ${focused()}" }
        press(Key.DirectionCenter)
        waitFor("Catch-up channels", 15_000)
        Thread.sleep(1500); compose.waitForIdle()
        // BBC One is the demo's catch-up channel: the cursor starts on it.
        check(focused().contains("BBC One")) { "the catch-up guide should open on BBC One, got ${focused()}" }
        // Right into the day's programmes, on the programme on now; Up to an aired one (Replay).
        press(Key.DirectionRight)
        Thread.sleep(600); compose.waitForIdle()
        val onNow = focused()
        System.err.println("FOCUSED catch-up list: $onNow")
        repeat(4) { if (compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasContentDescription("Replay"))).fetchSemanticsNodes().isEmpty()) { press(Key.DirectionUp); Thread.sleep(200) } }
        compose.waitForIdle()
        System.err.println("FOCUSED replay: " + focused())
        shot("16a-catchup-guide-past")
        // Right to the date rail, on Today; Down to Yesterday: the list changes, the cursor stays on the rail.
        press(Key.DirectionRight)
        Thread.sleep(500); compose.waitForIdle()
        check(focused().startsWith("Today")) { "Right from the list should reach the date rail on Today, got ${focused()}" }
        press(Key.DirectionDown)
        Thread.sleep(1200); compose.waitForIdle()
        check(focused().startsWith("Yesterday")) { "Down on the rail should move to Yesterday, got ${focused()}" }
        assertThat(shown("BBC One\u2003Yesterday")).isTrue()
        shot("16b-catchup-guide-rail")
        // Back up to Today and Left into the list again: today's list runs on under "Tomorrow" when the guide has it.
        press(Key.DirectionUp)
        Thread.sleep(1200); compose.waitForIdle()
        press(Key.DirectionLeft)
        Thread.sleep(500); compose.waitForIdle()
        repeat(12) { if (!shown("Tomorrow")) { press(Key.DirectionDown); Thread.sleep(150) } }
        System.err.println("Tomorrow divider shown: " + shown("Tomorrow"))
        shot("16c-catchup-guide-tomorrow")
        // OK on an aired programme plays it from the archive: back to the channels and in again lands on the
        // programme on now; the one above it has aired.
        press(Key.DirectionLeft)
        Thread.sleep(400); compose.waitForIdle()
        press(Key.DirectionRight)
        Thread.sleep(600); compose.waitForIdle()
        check(focused().contains("Live")) { "entering the list should land on the programme on now, got ${focused()}" }
        press(Key.DirectionUp)
        Thread.sleep(400); compose.waitForIdle()
        // Just after midnight the programme on now is today's first (it began yesterday), so nothing aired sits above it
        // today: the archive playback below is then checked on another run.
        if (!focused().contains("Replay") && java.time.LocalTime.now().hour == 0) {
            System.err.println("Catch-up guide: just after midnight, nothing aired above the programme on now today; replay not checked")
            return
        }
        check(focused().contains("Replay")) { "the programme before the one on now should be replayable, got ${focused()}" }
        System.err.println("FOCUSED before OK: " + focused())
        press(Key.DirectionCenter)
        Thread.sleep(2000); compose.waitForIdle()
        System.err.println("AFTER OK catch-up shown=" + shown("Catch-up channels") + " focused=" + focused())
        compose.waitUntil(20_000) { shown("Start over") || shown("Can't play this from the archive") }
        assertThat(shown("Catch-up channels")).isFalse()
    }

    @Test fun `fix channel - the viewer picks the channel for a game and the match page lists it first, as their choice`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sports")
        waitFor("Hub", 20_000)
        waitFor("Lakers", 20_000)
        compose.onNodeWithContentDescription("Scoreboard").requestFocus()
        press(Key.DirectionCenter)
        waitFor("Team stats", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        // Up from the broadcasts to the row of buttons, then Right to "Fix channel".
        // (Up from the broadcasts can reach the game window in the corner first: Left from it reaches the buttons.)
        repeat(14) { if (!focused().startsWith("Fix channel")) { press(if (focused().contains("Game window")) Key.DirectionLeft else if (it < 3) Key.DirectionUp else Key.DirectionRight); Thread.sleep(150) } }
        System.err.println("FOCUSED before fix: " + focused())
        check(focused().startsWith("Fix channel")) { "should reach the Fix channel button, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Remembered for", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("BBC One").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(600); compose.waitForIdle()
        shot("05c-fix-channel")
        // BBC One (nothing in its guide says basketball) for the home team's games.
        repeat(15) { if (!focused().contains("BBC One")) { press(Key.DirectionDown); Thread.sleep(100) } }
        check(focused().contains("BBC One")) { "Down through the list should reach BBC One, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Your choice (Fix channel)").fetchSemanticsNodes().isNotEmpty() }
        assertThat(compose.onAllNodesWithText("Remembered for", substring = true).fetchSemanticsNodes()).isEmpty()
        shot("05d-fix-channel-saved")
    }

    @Test fun `sports hub - the filter chips narrow the games to one sport, and Live now to games in progress`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sports")
        waitFor("Hub", 20_000)
        compose.waitUntil(90_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Scoreboard")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(800); compose.waitForIdle()
        fun rowTexts() = compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.firstOrNull()?.text }
        compose.onAllNodesWithText("All").onFirst().requestFocus(); compose.waitForIdle()
        repeat(6) { if (!focused().startsWith("Ice hockey")) { press(Key.DirectionRight); Thread.sleep(200); compose.waitForIdle() } }
        check(focused().startsWith("Ice hockey")) { "Right along the chips should reach Ice hockey, got ${focused()}" }
        press(Key.DirectionCenter)
        Thread.sleep(800); compose.waitForIdle()
        shot("05f-sports-filter-hockey")
        // The rows and the game at the top follow the filter: hockey only, the basketball game gone from the window.
        compose.waitUntil(10_000) { rowTexts().none { it.contains("Lakers") || it.contains("Timberwolves") } }
        assertThat(rowTexts().any { it.contains("Jets") || it.contains("Maple Leafs") || it.contains("Flames") }).isTrue()
        // Basketball: the Lakers game is back at the top.
        repeat(3) { if (!focused().startsWith("Basketball")) { press(Key.DirectionLeft); Thread.sleep(200); compose.waitForIdle() } }
        check(focused().startsWith("Basketball")) { "Left from Ice hockey should reach Basketball, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { rowTexts().any { it.contains("Lakers") } && rowTexts().none { it.contains("Maple Leafs") } }
        // Live now: games in progress only, none scheduled for later.
        repeat(6) { if (!focused().startsWith("Live now")) { press(Key.DirectionLeft); Thread.sleep(200); compose.waitForIdle() } }
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { rowTexts().none { it.contains("Pelicans") || it.contains("Heat") } }
    }

    @Test fun `sports hub - the game plays top left beside its scoreboard, its channels below, full screen and Back keep it playing`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Sports")
        waitFor("Hub", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        // The featured game is live with a channel: it starts in the window, the scoreboard beside it, the channels below.
        compose.waitUntil(60_000) { shown("Playing above") }
        compose.waitUntil(20_000) { focused().contains("Game window") }
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Scoreboard")).fetchSemanticsNodes()).isNotEmpty()
        assertThat(shown("of your channels")).isTrue()
        Thread.sleep(1200); compose.waitForIdle()
        shot("05-sports-hub")
        val playing = compose.onAllNodesWithText("Playing above", substring = true).fetchSemanticsNodes().first()
            .config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString()

        // Right from the window: the scoreboard; Down: the channels showing the game; further down: the chips and rows.
        press(Key.DirectionRight)
        check(focused().contains("Scoreboard")) { "Right from the window should reach the scoreboard, got ${focused()}" }
        press(Key.DirectionDown)
        check(focused().contains("Playing above")) { "Down from the scoreboard should reach the channel playing in the window, got ${focused()}" }
        repeat(6) { if (!focused().startsWith("All")) { press(Key.DirectionDown); Thread.sleep(150) } }
        check(focused().startsWith("All")) { "the chips should follow the channels, got ${focused()}" }
        press(Key.DirectionDown)
        Thread.sleep(500); compose.waitForIdle()
        shot("05a-sports-hub-rows")

        // Back up to the window, OK: full screen, the window's player going along.
        compose.onNodeWithContentDescription("Game window").requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { !shown("Sports Hub") }
        Thread.sleep(1500); compose.waitForIdle()
        // Back: the hub again, the same channel still playing in the window, the games below.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Hub", 15_000)
        compose.waitUntil(15_000) { shown("Playing above") }
        val after = compose.onAllNodesWithText("Playing above", substring = true).fetchSemanticsNodes().first()
            .config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString()
        assertThat(after).isEqualTo(playing)
        assertThat(shown("Live now")).isTrue()
        assertThat(shown("can't be played")).isFalse()
    }

    @Test fun `match centre - a game in progress plays in the middle column on its best channel, a broadcast or any other channel switches it, OK goes full screen and Back keeps it playing`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        open("Sports")
        waitFor("Hub", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        compose.waitUntil(90_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Scoreboard")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Scoreboard").requestFocus()
        val before = DemoContent.requested.size
        press(Key.DirectionCenter)
        waitFor("Team stats", 20_000)
        // The game is live: the window plays the first (best) of the channels showing it, marked in the list.
        compose.waitUntil(30_000) { shown("In the window") }
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Game window")).fetchSemanticsNodes()).isNotEmpty()
        compose.waitUntil(20_000) { compose.waitForIdle(); DemoContent.requested.drop(before).any { it == "/live/espn.us.ts" } }
        // Three columns of one width: team stats on the left; the window in the middle with the broadcasts right under
        // it; recent plays at the top of the right column, above win probability.
        fun at(t: String) = compose.onAllNodesWithText(t).onFirst().fetchSemanticsNode().boundsInRoot
        val win = compose.onNodeWithContentDescription("Game window").fetchSemanticsNode().boundsInRoot
        val teamStats = at("Team stats")
        val yours = at("Your broadcasts")
        val plays = at("Recent plays")
        val chances = at("Win probability")
        assertThat(win.left).isGreaterThan(teamStats.right)
        assertThat(win.bottom).isAtMost(yours.top)
        assertThat(yours.top - win.bottom).isLessThan(40f)
        assertThat(plays.left).isGreaterThan(win.right)
        assertThat(plays.top).isLessThan(win.top)
        assertThat(plays.bottom).isAtMost(chances.top)
        assertThat(kotlin.math.abs(plays.left - chances.left)).isLessThan(1f)
        assertThat(kotlin.math.abs((plays.left - yours.left) - (yours.left - teamStats.left))).isLessThan(2f)
        assertThat(shown("Other channels")).isTrue()
        Thread.sleep(1000); compose.waitForIdle()
        shot("05g-match-centre-window")
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(400); compose.waitForIdle()
            val row = compose.onAllNodesWithText("In the window", substring = true).onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the channel in the window should read").that(textContrast(row)).isGreaterThan(0.25f)
            if (id != "lumen") shot("05g-match-centre-window-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(400); compose.waitForIdle()

        // Other channels: any channel of the viewer's plays in the window; nothing is fixed for the teams.
        repeat(6) { if (!focused().startsWith("Other channels")) { press(Key.DirectionDown); Thread.sleep(150) } }
        check(focused().startsWith("Other channels")) { "Down through the broadcasts should reach Other channels, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { shown("Plays in the window") }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("BBC One").fetchSemanticsNodes().isNotEmpty() }
        assertThat(shown("Remembered for")).isFalse()
        Thread.sleep(600); compose.waitForIdle()
        shot("05h-match-centre-other-channels")
        repeat(15) { if (!focused().contains("BBC One")) { press(Key.DirectionDown); Thread.sleep(100) } }
        check(focused().contains("BBC One")) { "Down through the list should reach BBC One, got ${focused()}" }
        val beforePick = DemoContent.requested.size
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { !shown("Plays in the window") }
        compose.waitUntil(20_000) { compose.waitForIdle(); DemoContent.requested.drop(beforePick).any { it == "/live/bbcone.uk.ts" } }
        assertThat(shown("Your choice (Fix channel)")).isFalse()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("BBC One").fetchSemanticsNodes().isNotEmpty() }
        // Its picture is on (no decoder draws one here, so the test says so): this game remembers the channel.
        runBlocking {
            val bbc = playlists.observe().first().flatMap { channelRepo.zapList(it.id) }.first { it.name == "BBC One" }
            sportsRepo.played(bbc.id)
        }

        // Back on the best broadcast: OK plays it in the window again; OK once more goes full screen with that player.
        compose.onAllNodes(androidx.compose.ui.test.hasText("ESPN") and androidx.compose.ui.test.hasClickAction()).onFirst().requestFocus()
        compose.waitForIdle()
        check("ESPN" in focused().substringBefore('|').split(", ")) { "the best broadcast should take the cursor, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(20_000) { shown("In the window") }
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { !shown("Team stats") }
        Thread.sleep(1500); compose.waitForIdle()
        // Back: the match centre again, the same channel still in the window.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Team stats", 15_000)
        compose.waitUntil(15_000) { shown("In the window") }
        assertThat(shown("can't be played")).isFalse()

        // Leaving and opening the game again: it starts on the channel that worked last time, above the best guess.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Hub", 15_000)
        compose.waitUntil(90_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Scoreboard")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Scoreboard").requestFocus()
        val beforeAgain = DemoContent.requested.size
        press(Key.DirectionCenter)
        waitFor("Team stats", 20_000)
        compose.waitUntil(30_000) { shown("In the window") }
        compose.waitUntil(20_000) { compose.waitForIdle(); DemoContent.requested.drop(beforeAgain).any { it == "/live/bbcone.uk.ts" } }
        assertThat(at("BBC One").top).isLessThan(at("ESPN").top)
        // Two channels leave no room for a line of match facts: no empty box with only its heading.
        assertThat(shown("Match facts")).isFalse()
        Thread.sleep(600); compose.waitForIdle()
        shot("05i-match-centre-remembered")
    }

    @Test fun `highlights - YouTube and add-on replays in one grid with their badges`() {
        seed()
        runBlocking {
            mediaSources.addAddon(server.url("/sports/manifest.json").toString())
            vault.setYoutube("demo-youtube-key")
        }
        highlightsRepo.searchEndpoint = server.url("/youtube/v3/search")
        waitFor("Live now", 20_000)
        open("Sports")
        waitFor("Hub", 20_000)
        waitFor("Lakers", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        // Down from the game window to the chips (on All), Right to Highlights, OK.
        repeat(6) { if (!focused().startsWith("All")) { press(Key.DirectionDown); Thread.sleep(200) } }
        repeat(4) { if (!focused().startsWith("Highlights")) { press(Key.DirectionRight); Thread.sleep(150) } }
        check(focused().startsWith("Highlights")) { "the chips should reach Highlights, got ${focused()}" }
        press(Key.DirectionCenter)
        runCatching { compose.waitUntil(45_000) { compose.onAllNodesWithText("YouTube").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithText("Add-on").fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            shot("05e-debug")
            val texts = compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true)).fetchSemanticsNodes().map { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString() }.filter { t -> t.isNotBlank() }.take(20)
            throw AssertionError("focused=${focused()} texts=$texts requests=${DemoContent.requested.filter { r -> r.contains("youtube") || r.startsWith("/sports/") }}", it)
        }
        assertThat(compose.onAllNodesWithText("Lakers v Pistons: full game replay").fetchSemanticsNodes()).isNotEmpty()
        assertThat(compose.onAllNodesWithText("| Highlights", substring = true).fetchSemanticsNodes()).isNotEmpty()
        // The key goes to YouTube's search only: never into a request to anything else.
        assertThat(DemoContent.requested.filter { it.startsWith("/youtube/") }).isNotEmpty()
        Thread.sleep(800); compose.waitForIdle()
        shot("05e-sports-highlights")
    }

    @Test fun `catch-up - Left on a catch-up channel walks back in time, Back returns to now then the categories, the archive opens from the details`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        // Down to BBC One (the tenth channel), whose row reaches back two days.
        repeat(9) { press(Key.DirectionDown) }
        Thread.sleep(800); compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("BBC One").fetchSemanticsNodes().isNotEmpty() }
        // Left from the programme on now walks back into what has aired (the channel has an archive): the cursor stays
        // in the grid, on a programme marked as playable from the archive.
        press(Key.DirectionLeft)
        Thread.sleep(800); compose.waitForIdle()
        check(!focused().startsWith("All channels")) { "Left on a catch-up channel should walk back in time, got ${focused()}" }
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Catch-up")).fetchSemanticsNodes()).isNotEmpty()
        shot("03e-guide-catchup-left")
        // Back returns to now; Back again moves to the categories and stays in the guide.
        press(Key.Back)
        Thread.sleep(800); compose.waitForIdle()
        check(!focused().startsWith("All channels")) { "Back in the archive should return to now, got ${focused()}" }
        press(Key.Back)
        Thread.sleep(800); compose.waitForIdle()
        check(focused().startsWith("All channels")) { "Back in the grid should move to the categories, got ${focused()}" }
        assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isNotEmpty() // still the guide
        // The archive: the details (Menu) offer the earlier programmes; OK on one plays it from the archive.
        press(Key.DirectionRight)
        Thread.sleep(800); compose.waitForIdle()
        press(Key.Menu)
        waitFor("Earlier programmes", 5_000)
        shot("03e2-guide-details-earlier")
        compose.onAllNodesWithText("Earlier programmes").onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter)
        Thread.sleep(800); compose.waitForIdle()
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Catch-up")).fetchSemanticsNodes()).isNotEmpty()
        shot("03e-guide-catchup")
        // In the archive Back returns the cursor to now, still in the grid.
        press(Key.Back)
        Thread.sleep(600); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isNotEmpty()
        check(!focused().startsWith("All channels")) { "Back in the archive should return to now in the grid, got ${focused()}" }
        // Into the archive again and OK: the aired programme opens in the catch-up player, not the live one.
        press(Key.MediaRewind)
        Thread.sleep(600); compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Start over").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("Can't play this from the archive").fetchSemanticsNodes().isNotEmpty()
        }
        assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isEmpty()
        Thread.sleep(500); compose.waitForIdle()
        if (compose.onAllNodesWithText("Can't play this from the archive").fetchSemanticsNodes().isEmpty()) {
            // An ended programme: the amber badge, how far behind live, Jump to live on the right and the description.
            // The controls fill in as the archive stream reports its position: wait for them, not a fixed time.
            compose.waitUntil(10_000) {
                listOf("Catch-up", "Jump to live").all { t -> compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() } &&
                    compose.onAllNodesWithText("from live", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            // The position line ("12:04 / 58:00") follows once the archive stream reports its length.
            compose.waitUntil(10_000) { compose.onAllNodesWithText("/ ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
        shot("03f-catchup-player")
        // Back peels the controls first, then leaves, landing on the guide again (never Home). When the archive could
        // not be played, the first Back leaves.
        val failed = compose.onAllNodesWithText("Can't play this from the archive").fetchSemanticsNodes().isNotEmpty()
        press(Key.Back)
        Thread.sleep(1_000); compose.waitForIdle()
        if (!failed) {
            assertThat(compose.onAllNodesWithText("Start over").fetchSemanticsNodes()).isEmpty()
            assertThat(compose.onAllNodesWithText("Live TV").fetchSemanticsNodes()).isEmpty()
            press(Key.Back)
        }
        waitFor("Live TV", 20_000)
        // The guide comes back with the cursor where it was, in the archive: Back returns it to now; Back from the grid
        // then moves to the categories; Back again leaves the guide, to Home.
        Thread.sleep(800); compose.waitForIdle()
        press(Key.Back)
        Thread.sleep(600); compose.waitForIdle()
        check(!focused().startsWith("All channels")) { "Back in the archive should return to now in the grid, got ${focused()}" }
        press(Key.Back)
        Thread.sleep(800); compose.waitForIdle()
        check(focused().startsWith("All channels")) { "Back in the grid should move to the categories, got ${focused()}" }
        press(Key.Back)
        // Out of the guide (to the screen it was opened from).
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun `multiview picker - glass panel beside the windows, Left to the groups, Right to the channels, Left closes`() {
        seed()
        // From a channel's actions in the full-screen list, "Watch in MultiView".
        enterMultiView()
        // (Robolectric's TV has no spare decoders: MultiView offers one window.) Hold OK on it: Change channel.
        fun openPicker() {
            compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
            waitFor("Change channel", 5_000)
            compose.onAllNodesWithText("Change channel").onFirst().requestFocus()
            press(Key.DirectionCenter)
        }
        openPicker()
        waitFor("Add to MultiView", 5_000)
        Thread.sleep(600); compose.waitForIdle()
        shot("32-multiview-picker")
        val groups = listOf("All", "Sports", "Entertainment", "Movies", "News", "Kids")
        fun onGroup() = groups.any { focused().startsWith("$it|") || focused().startsWith("$it,") }
        check(!onGroup() && focused().isNotBlank()) { "the picker should open on the first channel, got ${focused()}" }
        // Left: the groups; Down: the next group (its channels follow); Right: back into the channels.
        press(Key.DirectionLeft)
        Thread.sleep(400); compose.waitForIdle()
        check(focused().startsWith("All")) { "Left in the channels should reach the groups, got ${focused()}" }
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        check(onGroup()) { "Down in the groups should stay in the groups, got ${focused()}" }
        shot("32b-multiview-picker-group")
        press(Key.DirectionRight)
        Thread.sleep(400); compose.waitForIdle()
        check(!onGroup()) { "Right in the groups should reach the channels, got ${focused()}" }
        // Left twice: the groups, then out of the picker, back to the windows.
        press(Key.DirectionLeft)
        Thread.sleep(300); compose.waitForIdle()
        press(Key.DirectionLeft)
        Thread.sleep(600); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Add to MultiView").fetchSemanticsNodes()).isEmpty()
        // Back from the picker closes it too, never MultiView itself.
        Thread.sleep(400); compose.waitForIdle()
        openPicker()
        waitFor("Add to MultiView", 5_000)
        press(Key.Back)
        Thread.sleep(600); compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Add to MultiView").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("OK: sound", substring = true).fetchSemanticsNodes()).isNotEmpty()
    }

    @Test fun `multiview window menu - holding OK on a window opens its options and stays there, the held key never presses Change channel`() {
        seed()
        enterMultiView()
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        compose.waitUntil(5_000) { focused().contains("OK: sound") }
        // A held OK, as a remote sends it: the press, repeats while held (the long press opens the menu and moves the
        // cursor onto its first button, which then receives the remaining repeats), and the release.
        fun repeatDown(n: Int) = compose.onRoot().performKeyPress(androidx.compose.ui.input.key.KeyEvent(
            android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER, n)))
        compose.onRoot().performKeyInput { keyDown(Key.DirectionCenter) }
        repeatDown(1)
        compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle()
        for (n in 2..6) { repeatDown(n); compose.waitForIdle() }
        compose.onRoot().performKeyInput { keyUp(Key.DirectionCenter) }
        Thread.sleep(500); compose.waitForIdle()
        check(shown("Sound from this window")) { "holding OK should open the window's options; focused ${focused()}" }
        assertThat(shown("Add to MultiView")).isFalse()
        check(focused().startsWith("Change channel")) { "the options open on Change channel, got ${focused()}" }
        shot("32g-multiview-window-menu")
        // A fresh OK then presses Change channel: the picker.
        press(Key.DirectionCenter)
        waitFor("Add to MultiView", 5_000)
    }

    @Test fun `multiview bar - Up from a top window opens Layout, Refresh and Exit, Layout keeps the cursor, Down and Back close the bar, not MultiView`() {
        seed()
        enterMultiView()
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        // On opening, the bar shows by itself for a few seconds (gone by now under the test clock, or soon), then gives
        // the picture back.
        compose.waitUntil(15_000) { !shown("Layout:") }
        // The window in the top row says how to reach the bar.
        runCatching { compose.waitUntil(5_000) { focused().contains("Up: layout, refresh, exit") } }.onFailure {
            shot("zz-multiview-bar-hint")
            throw AssertionError("focused=${focused()}", it)
        }
        shot("32e-multiview-bar-hidden")
        // Up: the bar opens with the cursor on Layout.
        press(Key.DirectionUp)
        compose.waitUntil(5_000) { focused().startsWith("Layout:") }
        assertThat(shown("Exit")).isTrue()
        Thread.sleep(400); compose.waitForIdle()
        shot("32f-multiview-bar")
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(400); compose.waitForIdle()
            val button = compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the focused Layout button should read").that(textContrast(button)).isGreaterThan(0.25f)
            val exit = compose.onAllNodesWithText("Exit").onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: Exit on the bar should read").that(textContrast(exit)).isGreaterThan(0.25f)
            if (id != "lumen") shot("32f-multiview-bar-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(400); compose.waitForIdle()
        check(focused().startsWith("Layout:")) { "the theme change should leave the cursor on Layout, got ${focused()}" }
        // OK on Layout: the next layout, the cursor still on the button.
        val before = focused().substringBefore('|')
        press(Key.DirectionCenter)
        Thread.sleep(600); compose.waitForIdle()
        check(focused().startsWith("Layout:")) { "Layout should keep the cursor, got ${focused()}" }
        assertThat(focused().substringBefore('|')).isNotEqualTo(before)
        // Down: the bar closes and the cursor is back on the window.
        press(Key.DirectionDown)
        compose.waitUntil(5_000) { !shown("Layout:") }
        compose.waitUntil(5_000) { focused().contains("OK: sound") }
        // Up again, then Back: the bar closes; MultiView stays.
        press(Key.DirectionUp)
        compose.waitUntil(5_000) { focused().startsWith("Layout:") }
        press(Key.Back)
        compose.waitUntil(5_000) { !shown("Layout:") }
        Thread.sleep(400); compose.waitForIdle()
        assertThat(shown("OK: sound")).isTrue()
        // The Menu key opens it too.
        press(Key.Menu)
        compose.waitUntil(5_000) { focused().startsWith("Layout:") }
    }

    /**
     * The focused channel in the player's channel list: focused, takes a long press, and sits right of the groups
     * column (a group row takes a long press too, and has focus for a moment as the list opens).
     */
    private fun focusedChannelRow(): androidx.compose.ui.test.SemanticsMatcher {
        val width = compose.onRoot().fetchSemanticsNode().size.width
        return androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) and
            androidx.compose.ui.test.SemanticsMatcher("in the channel column") { it.boundsInRoot.left > width * 0.25f }
    }

    /** From the guide: a channel full screen, its actions in the channel list, "Watch in MultiView"; ends on its window. */
    private fun enterMultiView() {
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(4500); compose.waitForIdle()
        val focusedChannel = focusedChannelRow()
        // The list opens with the cursor on the channel playing. Under load the cursor sometimes stays on the player
        // (nothing focused in the list): close the list and open it again, at most twice more.
        var onChannel = false
        repeat(3) { attempt ->
            if (onChannel) return@repeat
            if (attempt > 0 && compose.onAllNodesWithText("Groups").fetchSemanticsNodes().isNotEmpty()) {
                System.err.println("enterMultiView: channel list without a focused channel (focus on ${focused()}); opening it again")
                press(Key.Back); Thread.sleep(1500); compose.waitForIdle()
            }
            press(Key.DirectionLeft)
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Groups").fetchSemanticsNodes().isNotEmpty() }
            onChannel = runCatching { compose.waitUntil(10_000) { compose.onAllNodes(focusedChannel).fetchSemanticsNodes().isNotEmpty() } }.isSuccess
        }
        check(onChannel) { "the channel list should open on the channel playing; focus is on: ${focused()}" }
        compose.waitForIdle()
        compose.onAllNodes(focusedChannel).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        waitFor("Watch in MultiView", 5_000)
        compose.onAllNodesWithText("Watch in MultiView").onFirst().requestFocus()
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { compose.onAllNodesWithText("OK: sound", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `multiview 2 - a film plays in a window from where it was left, with its own controls, search and the channel search bar`() {
        seed()
        // A film add-on whose film has a stream; the film is half-watched (Continue Watching at 42:18).
        val night = runBlocking {
            val id = mediaSources.addAddon(server.url("/night/manifest.json").toString())
            val item = libraryRepo.item(com.magstrem.core.model.MediaKey(id, "movie|mv1"))
            progressRepo.save(item, 2_538_000, 5_700_000, com.magstrem.data.mediaservers.PlaybackState.PROGRESS)
            item
        }
        enterMultiView()
        fun windowMenu() {
            compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
            waitFor("Sound from this window", 5_000)
        }
        fun pickerOpen() = compose.onAllNodesWithText("Add to MultiView").fetchSemanticsNodes().isNotEmpty()
        fun tab(name: String) {
            // The tabs row hands focus to its first tab; Right walks to the one wanted, as on a remote.
            compose.onAllNodesWithText(name).onFirst().requestFocus()
            Thread.sleep(200); compose.waitForIdle()
            repeat(5) { if (!focused().startsWith(name)) press(Key.DirectionRight) }
            check(focused().startsWith(name)) { "the $name tab should have focus, got ${focused()}" }
            press(Key.DirectionCenter)
            Thread.sleep(400); compose.waitForIdle()
        }
        // A live window's menu: no seeking, a refresh, and the picker.
        windowMenu()
        waitFor("Live, seeking is off", 5_000)
        assertThat(compose.onAllNodesWithText("Refresh window").fetchSemanticsNodes()).isNotEmpty()
        compose.onAllNodesWithText("Change channel").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Add to MultiView", 5_000)
        Thread.sleep(600); compose.waitForIdle()
        // The channel search bar: "bbc" leaves BBC One.
        tab("All channels")
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextReplacement("bbc")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Disney Channel").fetchSemanticsNodes().isEmpty() }
        assertThat(compose.onAllNodesWithText("BBC One").fetchSemanticsNodes()).isNotEmpty()
        shot("58-multiview-find-channel")
        // Movies & series: what is in progress, and where it picks up.
        tab("Movies & series")
        waitFor("Resumes at 42:18", 10_000)
        shot("59-multiview-in-progress")
        // Search: one field for channels, films and series.
        tab("Search")
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextReplacement("night")
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Night Train (2021)").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(400); compose.waitForIdle()
        shot("60-multiview-search")
        // The film from the results: it opens in the window at its saved place.
        compose.onAllNodesWithText("Night Train (2021)").onFirst().requestFocus()
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { !pickerOpen() }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Night Train (2021). OK: sound", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // Its menu: how far through, −10 s, Pause / Play, +10 s; a refresh keeps the place.
        windowMenu()
        waitFor("Change title", 5_000)
        waitFor("42:18", 5_000)
        for (b in listOf("−10 s", "+10 s", "Refresh (keeps your place)")) assertThat(compose.onAllNodesWithText(b).fetchSemanticsNodes()).isNotEmpty()
        compose.waitUntil(5_000) { focused().startsWith("Pause") || focused().startsWith("Play") }
        assertThat(compose.onAllNodesWithText("Live, seeking is off").fetchSemanticsNodes()).isEmpty()
        shot("61-multiview-film-menu")
        compose.onAllNodesWithText("+10 s").onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("42:28", 5_000)
        compose.onAllNodesWithText("Refresh (keeps your place)").onFirst().requestFocus()
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Change title").fetchSemanticsNodes().isEmpty() }
        // Reopened two seconds back, so nothing is missed.
        Thread.sleep(800); compose.waitForIdle()
        windowMenu()
        waitFor("42:26", 5_000)
        // Leaving MultiView saves the place to Continue Watching.
        press(Key.Back)
        Thread.sleep(400); compose.waitForIdle()
        press(Key.Back)
        compose.waitUntil(20_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val saved = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { progressRepo.resolve(night) }
            saved != null && saved.positionMs in 2_545_000L..2_548_000L
        }
    }

    @Test fun `multiview 3 - a film from the IPTV provider plays from an add-on link first, so the account's stream stays free`() {
        seed()
        DemoContent.requested.clear()
        enterMultiView()
        // An IPTV account allowing one stream, with a film half-watched (Continue Watching at 20:00), and an add-on
        // that finds links by IMDb id. The provider gives no IMDb id: the add-on's catalogue gives it, by title and year.
        val (provider, linksId) = offMain {
            val playlistId = playlists.addXtream("Demo provider", server.url("/").toString(), "demo", "demo")
            mediaSources.ensureXtreamSources()
            val linksId = mediaSources.addAddon(server.url("/links/manifest.json").toString())
            val source = mediaSources.all().first { it.type == com.magstrem.core.model.MediaSourceType.XTREAM }
            val film = libraryRepo.item(com.magstrem.core.model.MediaKey(source.id, "m501.mkv"))
            progressRepo.save(film, 1_200_000, 5_700_000, com.magstrem.data.mediaservers.PlaybackState.PROGRESS)
            Triple(playlistId, source.id, film) to linksId
        }
        try {
            fun windowMenu() {
                compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
                waitFor("Sound from this window", 5_000)
            }
            fun menuButton(label: String) {
                // The menu puts focus on Pause / Play as it opens; the button is focused once that has settled.
                compose.waitUntil(5_000) { focused().startsWith("Pause") || focused().startsWith("Play") }
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText(label, substring = true).onFirst().requestFocus()
                    Thread.sleep(100); compose.waitForIdle()
                    focused().startsWith(label)
                }
                press(Key.DirectionCenter)
                compose.waitUntil(5_000) { compose.onAllNodesWithText("Sound from this window").fetchSemanticsNodes().isEmpty() }
            }
            windowMenu()
            compose.onAllNodesWithText("Change channel").onFirst().requestFocus()
            press(Key.DirectionCenter)
            waitFor("Add to MultiView", 5_000)
            Thread.sleep(600); compose.waitForIdle()
            compose.onAllNodesWithText("Movies & series").onFirst().requestFocus()
            Thread.sleep(200); compose.waitForIdle()
            repeat(5) { if (!focused().startsWith("Movies & series")) press(Key.DirectionRight) }
            press(Key.DirectionCenter)
            waitFor("Resumes at 20:00", 10_000)
            compose.onAllNodesWithText("EN - Night Train", substring = true).onFirst().requestFocus()
            press(Key.DirectionCenter)
            compose.waitUntil(30_000) { compose.onAllNodesWithText("EN - Night Train (2021). OK: sound", substring = true).fetchSemanticsNodes().isNotEmpty() }
            // The 1080p add-on link plays, at the saved place; the 4K one is kept to fall back on, the torrent is not
            // used (its debrid service needs a go-ahead on the title page), and the provider's copy was not opened.
            assertThat(DemoContent.requested).contains("/links/stream/movie/tt7000001.json")
            assertThat(DemoContent.requested).contains("/film/links-1080.mp4")
            assertThat(DemoContent.requested).doesNotContain("/film/links-4k.mp4")
            assertThat(DemoContent.requested).doesNotContain("/movie/demo/demo/501.mkv")
            windowMenu()
            waitFor("Playing an add-on link: Demo Links\u20031080p. Your IPTV streams stay free.", 5_000)
            waitFor("20:00", 5_000)
            waitFor("Try another link (2 more)", 5_000)
            compose.waitUntil(5_000) { focused().startsWith("Pause") || focused().startsWith("Play") }
            shot("62-multiview-addon-link")
            // Another link: the 4K one, at the same place; then the provider's own copy, which uses the account's stream.
            menuButton("Try another link")
            compose.waitUntil(15_000) { "/film/links-4k.mp4" in DemoContent.requested }
            compose.waitUntil(15_000) { compose.onAllNodesWithText("EN - Night Train (2021). OK: sound", substring = true).fetchSemanticsNodes().isNotEmpty() }
            windowMenu()
            waitFor("Playing an add-on link: Demo Links\u20034K. Your IPTV streams stay free.", 5_000)
            waitFor("Try another link (1 more)", 5_000)
            menuButton("Try another link")
            // (The test machine's player may not fetch a third file while the two stalled links still hold their
            // connections; the window's menu shows the provider's copy was opened in their place.)
            compose.waitUntil(15_000) { compose.onAllNodesWithText("EN - Night Train (2021). OK: sound", substring = true).fetchSemanticsNodes().isNotEmpty() }
            windowMenu()
            waitFor("Playing from your IPTV provider (uses one of its streams)", 5_000)
            waitFor("20:00", 5_000)
            assertThat(compose.onAllNodesWithText("Try another link", substring = true).fetchSemanticsNodes()).isEmpty()
        } finally {
            offMain {
                playlists.delete(provider.first)
                mediaSources.delete(provider.second)
                mediaSources.delete(linksId)
            }
        }
    }

    @Test fun `backup source - a stream answering 404 switches to the same channel from another playlist, inside the player`() {
        seed()
        runBlocking {
            val id = playlists.addM3u("Backup IPTV", server.url("/backup/playlist.m3u").toString(), server.url("/guide.xml").toString(), null)
            playlists.refresh(id); epg.refreshAll()
        }
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("All channels", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        DemoContent.requested.clear()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("All channels").fetchSemanticsNodes().isEmpty() }
        // The main playlist's stream answers 404; the player opens the backup playlist's copy of the same channel.
        // (The player's retries and the stall wait are timed on the main looper's clock, which Robolectric moves only
        // when told: move it on in steps, as the TV's clock would.)
        repeat(40) {
            if (DemoContent.requested.none { it.startsWith("/backup/live/") }) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
                Thread.sleep(300); compose.waitForIdle()
            }
        }
        runCatching { compose.waitUntil(20_000) { compose.waitForIdle(); DemoContent.requested.any { it.startsWith("/backup/live/") } } }.onFailure {
            throw AssertionError("no backup stream opened; requests: ${DemoContent.requested.filter { r -> r.contains("live") }}; texts: ${compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true)).fetchSemanticsNodes().take(15).map { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString() }}", it)
        }
        val opened = DemoContent.requested.toList().filter { it.contains("/live/") }
        System.err.println("STREAMS opened: $opened")
        assertThat(opened.first()).doesNotContain("/backup/")
        assertThat(opened.first { it.startsWith("/backup/live/") }).endsWith(opened.first().substringAfterLast('/'))
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Switched to backup source", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertThat(compose.onAllNodesWithText("All channels").fetchSemanticsNodes()).isEmpty() // still in the player
        shot("34-player-backup-source")
    }

    @Test fun `record in the player writes from the playing stream - no second connection, REC shown, Stop ends it`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        DemoContent.requested.clear() // the log is shared by every test in this run
        open("Live guide")
        waitFor("All channels", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        // The guide's preview may already be playing the channel (and reconnecting to the demo's short stream):
        // OK hands its connection to the player. What matters is below: recording opens no connection of its own.
        compose.waitUntil(5_000) { focused().startsWith("|@") } // the grid (no text of its own) has the cursor
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("All channels").fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(15_000) { compose.waitForIdle(); DemoContent.requested.any { it.startsWith("/live/") } }
        Thread.sleep(2500); compose.waitForIdle()
        val streamsBefore = DemoContent.requested.filter { it.startsWith("/live/") }
        assertThat(streamsBefore).isNotEmpty()

        press(Key.DirectionRight) // controls
        compose.waitUntil(30_000) { compose.onAllNodesWithText("Record").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(800); compose.waitForIdle()
        press(Key.DirectionDown) // the pills
        Thread.sleep(300); compose.waitForIdle()
        var n = 0
        while (focused().substringBefore('|') != "Record" && n < 16) { press(Key.DirectionRight); n++ }
        check(focused().substringBefore('|') == "Record") { "should reach Record, got ${focused()}" }
        press(Key.DirectionCenter)
        waitFor("REC", 10_000)
        waitFor("no second connection", 5_000)
        Thread.sleep(2500); compose.waitForIdle()
        shot("35-player-recording")
        // Recording added no request: still the one connection the player opened.
        assertThat(DemoContent.requested.filter { it.startsWith("/live/") }).isEqualTo(streamsBefore)

        // The pill now stops it; the file is kept.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Stop recording").fetchSemanticsNodes().isNotEmpty() }
        if (focused().substringBefore('|') != "Stop recording") { press(Key.DirectionRight); Thread.sleep(300); compose.waitForIdle() }
        n = 0
        while (focused().substringBefore('|') != "Stop recording" && n < 16) { press(Key.DirectionLeft); n++ }
        check(focused().substringBefore('|') == "Stop recording") { "should be on Stop recording, got ${focused()}" }
        press(Key.DirectionCenter)
        // The notice stays a few seconds: note it whenever it is up while REC goes away. (This harness has no video
        // decoders, so its player ends at once and the file stays empty: the bytes themselves are checked against a
        // real ExoPlayer in core/player TapRecordingTest. Here: the flow, and that no second connection is opened.)
        var saved = false
        val seen = LinkedHashSet<String>()
        runCatching {
            compose.waitUntil(15_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText("ecording", substring = true)).fetchSemanticsNodes()
                    .forEach { n -> seen += n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString() }
                if (compose.onAllNodesWithText("ecording of \"", substring = true).fetchSemanticsNodes().isNotEmpty()) saved = true
                saved && compose.onAllNodesWithText("REC").fetchSemanticsNodes().isEmpty()
            }
        }.onFailure { throw AssertionError("saved=$saved rec=${compose.onAllNodesWithText("REC").fetchSemanticsNodes().size} focused=${focused()} seen=$seen", it) }
        assertThat(DemoContent.requested.filter { it.startsWith("/live/") }).isEqualTo(streamsBefore)
    }

    @Test fun `my channels - a channel made from the film library is on air mid-film, with what comes next`() {
        seed()
        waitFor("Live now", 20_000)
        // The demo library's films (from the add-on catalogue); a channel of the ones with "e" in the title.
        open("Movies")
        waitFor("Sintel", 20_000)
        runBlocking { customTv.create("Demo cinema", com.magstrem.core.data.customtv.ChannelRecipe.Keyword("e")) }
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        press(Key.DirectionLeft) // the groups
        Thread.sleep(600); compose.waitForIdle()
        repeat(40) { if (!focused().startsWith("My channels")) { press(Key.DirectionUp); Thread.sleep(80) } } // More is at the top
        check(focused().startsWith("My channels")) { "the groups should list My channels, got ${focused()}" }
        press(Key.DirectionCenter)
        waitFor("Demo cinema", 10_000)
        waitFor("On now", 10_000)
        waitFor("Coming up", 5_000)
        assertThat(compose.onAllNodesWithText("Now:", substring = true).fetchSemanticsNodes()).isNotEmpty()
        shot("37-my-channels")
        // New channel: the form, with the genres of the library and a word field.
        activate("New channel")
        waitFor("Or a word in the title", 5_000)
        shot("37b-new-channel")
        press(Key.Back)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Or a word in the title").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun `title page hero - the title's logo, where it streams, resume progress and quality badges, in every theme`() {
        seed()
        DemoContent.sintelImdb = true
        runBlocking {
            vault.setTmdb("3f1e2d4c5b6a7980a8f9", null)
            // Put back at the end of the test, and by @After if the test fails before that.
            settings.setVodLinks(com.magstrem.core.model.VodLinks.ADDONS_FIRST)
            mediaSources.addAddon(server.url("/openlinks/manifest.json").toString())
        }
        waitFor("Live now", 20_000)
        fun shown(t: String, sub: Boolean = false) = compose.onAllNodesWithText(t, substring = sub).fetchSemanticsNodes().isNotEmpty()
        open("Movies")
        waitFor("Sintel", 20_000)
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Sintel") and androidx.compose.ui.test.hasClickAction()).onFirst()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Mark watched", 20_000)
        // Sintel (14 min) watched to 9 min: Resume with 5 min left. Recorded on its page (from Movies, a film in
        // progress would play straight from Continue watching), and read again as the page comes back to the front.
        runBlocking {
            val films = mediaSources.all().first { it.name == "Demo Films" }
            val sintel = libraryRepo.item(com.magstrem.core.model.MediaKey(films.id, "movie|demo0"))
            progressRepo.save(sintel, 9 * 60_000L, 14 * 60_000L, com.magstrem.data.mediaservers.PlaybackState.PROGRESS)
        }
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitForIdle()
        // TMDB's logo for the title stands in for its name, and reads as the name.
        waitFor("On Lumen Plus", 20_000)
        val logo = compose.onAllNodes(androidx.compose.ui.test.hasText("Sintel") and androidx.compose.ui.test.hasClickAction().not()).fetchSemanticsNodes()
            .maxByOrNull { it.boundsInRoot.height }
        assertWithMessage("the title's logo, about 104 dp tall").that(logo?.boundsInRoot?.height ?: 0f).isGreaterThan(90f)
        assertThat(shown("Streaming info from JustWatch")).isTrue() // TMDB's streaming data is JustWatch's, credited
        // The cursor lands on Resume, with what is left and how far in.
        compose.waitUntil(10_000) { focused().startsWith("Resume") }
        assertThat(focused()).contains("5 min left")
        // The add-on link Play picks names a 4K Dolby Vision file with Atmos: badges, and where they come from.
        waitFor("Dolby Vision", 20_000)
        assertThat(shown("4K")).isTrue()
        assertThat(shown("Dolby Atmos")).isTrue()
        assertThat(shown("5.1")).isTrue()
        assertThat(shown("Play uses a link from Open Links", sub = true)).isTrue()
        Thread.sleep(800); compose.waitForIdle()
        shot("10e-title-hero")
        for (id in listOf("midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            shot("10e-title-hero-$id")
        }
        setThemeWhileRunning("lumen")
        // Settings outlive a test's database here: put the link order back for the tests after this one.
        runBlocking { settings.setVodLinks(com.magstrem.core.model.VodLinks.PROVIDER_FIRST) }
    }

    @Test fun `title page - details that arrive late, from before the film was watched, do not put Play back over Resume`() {
        seed()
        val late = java.util.concurrent.CountDownLatch(1)
        runBlocking { vault.setTmdb("3f1e2d4c5b6a7980a8f9", null) }
        try {
            waitFor("Live now", 20_000)
            open("Movies")
            waitFor("Sintel", 20_000)
            DemoContent.holdFirstDetails = late
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Sintel") and androidx.compose.ui.test.hasClickAction()).onFirst()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitFor("Mark watched", 20_000)
            compose.waitUntil(20_000) { compose.waitForIdle(); DemoContent.holdFirstDetails == null } // its details are on their way
            // Watched to 9 of 14 minutes, then back on the page: it reads the film again, and that answer comes first.
            runBlocking {
                val films = mediaSources.all().first { it.name == "Demo Films" }
                val sintel = libraryRepo.item(com.magstrem.core.model.MediaKey(films.id, "movie|demo0"))
                progressRepo.save(sintel, 9 * 60_000L, 14 * 60_000L, com.magstrem.data.mediaservers.PlaybackState.PROGRESS)
            }
            compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
            compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            waitFor("On Lumen Plus", 20_000)
            waitFor("5 min left", 20_000)
            late.countDown()
            Thread.sleep(1_500); compose.waitForIdle(); Thread.sleep(500); compose.waitForIdle()
            assertThat(compose.onAllNodesWithText("5 min left", substring = true).fetchSemanticsNodes()).isNotEmpty()
        } finally { late.countDown() }
    }

    @Test fun `profiles - an actor from the cast, filmography with library badges and filters, a title and back, the studio and a genre`() {
        seed()
        runBlocking { vault.setTmdb("3f1e2d4c5b6a7980a8f9", null) }
        waitFor("Live now", 20_000)
        fun shown(t: String, sub: Boolean = false) = compose.onAllNodesWithText(t, substring = sub).fetchSemanticsNodes().isNotEmpty()
        fun click(m: androidx.compose.ui.test.SemanticsMatcher) {
            compose.waitUntil(20_000) { compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(m).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        fun back() { compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle(); Thread.sleep(500); compose.waitForIdle() }
        val clickable = androidx.compose.ui.test.hasClickAction()

        open("Movies")
        waitFor("Sintel", 20_000)
        click(androidx.compose.ui.test.hasContentDescription("Sintel") and clickable)
        // TMDB (here the demo server's stand-in) credits Mara Quill; her circle opens her page.
        scrollToText("Mara Quill", 30_000)
        click(androidx.compose.ui.test.hasContentDescription("Mara Quill") and clickable)
        waitFor("Filmography", 20_000)
        compose.waitUntil(5_000) { focused().startsWith("Follow") } // the first stop: Follow
        assertThat(shown("Utrecht, Netherlands")).isTrue()
        assertThat(shown("Late Talk Tonight")).isFalse() // talk shows are not a filmography
        assertThat(shown("2 in your library", sub = true)).isTrue() // Sintel and Tears of Steel are in the demo library
        Thread.sleep(600); compose.waitForIdle()
        shot("60-actor-overview")
        scrollToText("In your library", 10_000)
        assertThat(shown("In library")).isTrue()
        Thread.sleep(400); compose.waitForIdle()
        shot("60a-actor-known-for")
        scrollToText("Read more") // the biography is above: back up to it
        activate("Read more")
        waitFor("Show less")
        shot("60b-actor-biography")
        // Up from the biography walks back through the tabs to the actions.
        var ups = 0
        while (!focused().startsWith("Follow") && ups++ < 6) press(Key.DirectionUp)
        assertThat(focused()).startsWith("Follow")
        press(Key.DirectionCenter)
        waitFor("Following", 5_000)

        // Down from the actions to the tabs, Right to Filmography, OK.
        press(Key.DirectionDown)
        assertThat(focused()).startsWith("Overview")
        press(Key.DirectionRight)
        assertThat(focused()).startsWith("Filmography")
        press(Key.DirectionCenter)
        waitFor("Sort: Popular")
        assertThat(shown("Directing")).isTrue() // she also directed one
        Thread.sleep(600); compose.waitForIdle()
        shot("61-actor-filmography")
        assertThat(shown("TV shows")).isTrue() // the series is in the list too
        // Down from the tabs to the filters, Right to "In library", OK.
        press(Key.DirectionDown)
        assertThat(focused()).startsWith("All")
        var rights = 0
        while (!focused().startsWith("In library") && rights++ < 8) press(Key.DirectionRight)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { !shown("Elephants Dream") }
        assertThat(shown("Tears of Steel")).isTrue()

        // A title in the library opens its page; Back lands on it again, the filter kept.
        val tears = androidx.compose.ui.test.hasContentDescription("Tears of Steel") and clickable
        compose.onAllNodes(tears).onFirst().requestFocus(); compose.waitForIdle()
        press(Key.DirectionCenter)
        waitFor("Mark watched", 20_000)
        back()
        waitFor("Sort: Popular", 10_000)
        compose.waitUntil(5_000) { focused().contains("Tears of Steel") }
        assertThat(shown("Elephants Dream")).isFalse()

        // Back to Sintel's page: its studio and genres open their own pages.
        back()
        scrollToText("Explore", 20_000)
        click(androidx.compose.ui.test.hasText("Lumen Open Pictures") and clickable)
        waitFor("Amsterdam, Netherlands", 20_000)
        assertThat(shown("A made-up studio", sub = true)).isTrue()
        assertThat(shown("Read more")).isFalse() // a short description is shown whole, with no button
        Thread.sleep(600); compose.waitForIdle()
        shot("62-studio")
        back()
        scrollToText("Explore", 20_000)
        click(androidx.compose.ui.test.hasText("Animation") and clickable)
        waitFor("Genre", 20_000)
        // The viewer's own animated films first (Sintel, Big Buck Bunny), then TMDB's popular ones.
        waitFor("Big Buck Bunny", 10_000)
        assertThat(shown("2 in your library", sub = true)).isTrue()
        Thread.sleep(600); compose.waitForIdle()
        shot("63-genre")
    }

    @Test fun `sources - the same channel from another playlist, switched in place without leaving the player`() {
        seed()
        // A second playlist carrying the same channels (a backup provider), with the same guide.
        runBlocking {
            val id = playlists.addM3u("Backup IPTV", server.url("/playlist.m3u").toString(), server.url("/guide.xml").toString(), null)
            playlists.refresh(id); epg.refreshAll()
        }
        waitFor("Live now", 20_000)
        open("Live guide")
        // (Waits on the groups as well as the guide line above them.)
        waitFor("All channels", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("All channels").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(4500); compose.waitForIdle()
        fun openSources(): String {
            press(Key.DirectionRight) // controls, on play/pause
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Sources: ", substring = true).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(800); compose.waitForIdle()
            press(Key.DirectionDown) // the pills
            Thread.sleep(300); compose.waitForIdle()
            var n = 0
            while (!focused().startsWith("Sources") && n < 12) { press(Key.DirectionRight); n++ }
            check(focused().startsWith("Sources")) { "should reach the Sources pill, got ${focused()}" }
            press(Key.DirectionCenter)
            compose.waitUntil(5_000) { compose.onAllNodesWithText("IPTV\u2003", substring = true).fetchSemanticsNodes().isNotEmpty() }
            return if (compose.onAllNodesWithText("Backup IPTV\u2003", substring = true).fetchSemanticsNodes().isNotEmpty()) "Backup IPTV" else "Demo IPTV"
        }
        val other = openSources()
        shot("33-player-sources")
        compose.onAllNodesWithText("$other\u2003", substring = true).onFirst().requestFocus()
        press(Key.DirectionCenter)
        Thread.sleep(1500); compose.waitForIdle()
        // Still the player (no guide, no new screen) and the panel closed.
        assertThat(compose.onAllNodesWithText("All channels").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("This channel in your other playlists", substring = true).fetchSemanticsNodes()).isEmpty()
        // Now the playlist that was playing is the other source.
        val otherNow = openSources()
        assertThat(otherNow).isNotEqualTo(other)
    }

    @Test fun `search - a misspelt name finds close spellings when nothing matches as typed`() {
        seed()
        waitFor("Live now", 20_000)
        open("Search")
        waitFor("Search channels and programmes", 10_000)
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement("Disnay")
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Close spellings", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Disney Channel", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("13c-search-typo")
        // Spelled right: ordinary results, no "close spellings" note.
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement("Disney")
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Close spellings", substring = true).fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Disney Channel", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `search - a programme title finds the channel showing it now, at the top, though the channel's name has no such word`() {
        seed()
        waitFor("Live now", 20_000)
        // Whichever Disney Channel show is on air now (its name has none of these words).
        val onAir = listOf("Bluey", "Moana", "Mickey Mouse").first { t ->
            runBlocking { epg.searchProgrammes(t) }.any { it.channelName == "Disney Channel" && it.programme.startMillis <= System.currentTimeMillis() && it.programme.stopMillis > System.currentTimeMillis() }
        }
        open("Search")
        waitFor("Search channels and programmes", 10_000)
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement(onAir)
        compose.waitUntil(20_000) { compose.onAllNodesWithText("On now (", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Disney Channel\u2003until", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertThat(compose.onAllNodesWithText("Channels showing it right now").fetchSemanticsNodes()).isNotEmpty()
        // On now comes before everything else found.
        val nowTop = compose.onAllNodesWithText("On now (", substring = true).onFirst().fetchSemanticsNode().boundsInRoot.top
        for (other in listOf("Upcoming (", "Channels (", "Movies & TV shows (")) {
            compose.onAllNodesWithText(other, substring = true).fetchSemanticsNodes().firstOrNull()?.let { assertThat(it.boundsInRoot.top).isGreaterThan(nowTop) }
        }
        // OK on the card tunes to the channel.
        compose.onAllNodesWithText("Disney Channel\u2003until", substring = true).onFirst().requestFocus()
        Thread.sleep(300); compose.waitForIdle()
        shot("13e-search-on-now")
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(400); compose.waitForIdle()
            val card = compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the focused on-now card should read").that(textContrast(card)).isGreaterThan(0.25f)
            if (id != "lumen") shot("13e-search-on-now-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(300); compose.waitForIdle()
        val beforeOk = focused()
        com.magstrem.core.common.Breadcrumbs.clear()
        // Seen only on the CI machine: no tune-in request within 20 s of OK. Samples what the main thread is doing
        // meanwhile, so a failure says where it waits.
        val main = Thread.currentThread()
        val samples = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val watch = Thread {
            try {
                while (true) {
                    Thread.sleep(2_500)
                    samples += main.stackTrace.take(14).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                }
            } catch (_: InterruptedException) {}
        }.apply { isDaemon = true; start() }
        press(Key.DirectionCenter)
        try {
            compose.waitUntil(20_000) { compose.onAllNodesWithText("Search channels and programmes").fetchSemanticsNodes().isEmpty() }
            runCatching { compose.waitUntil(20_000) { compose.waitForIdle(); DemoContent.requested.any { it == "/live/disney.us.ts" } } }.onFailure {
                watch.interrupt()
                val busy = Thread.getAllStackTraces().filter { (t, s) ->
                    t.state != Thread.State.WAITING && t.state != Thread.State.TIMED_WAITING && s.any { f -> f.className.startsWith("com.magstrem") }
                }.map { (t, s) -> "${t.name}[${t.state}]: " + s.take(12).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" } }
                val texts = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("text") { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text) }, useUnmergedTree = true)
                    .fetchSemanticsNodes().take(25).map { n -> n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString() }
                val crumbs = com.magstrem.core.common.Breadcrumbs.snapshot()
                shot("zz-search-after-ok")
                throw AssertionError(
                    "before OK focused=$beforeOk; now focused=${focused()}\nrequests=${DemoContent.requested.toList().takeLast(15)}\n" +
                        "breadcrumbs=$crumbs\nscreen=$texts\nmain thread every 2.5 s:\n${samples.joinToString("\n")}\nbusy app threads:\n${busy.joinToString("\n")}",
                    it,
                )
            }
        } finally { watch.interrupt() }
    }

    @Test fun `search - programmes in three lists, on now, catch-up and upcoming, in every theme - OK on catch-up plays it from the archive`() {
        seed()
        waitFor("Live now", 20_000)
        open("Search")
        waitFor("Search channels and programmes", 10_000)
        // "the": BBC One's afternoon (aired, in its two-day archive) and programmes on now and still to come.
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextReplacement("the")
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Upcoming (", substring = true).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodesWithText("Catch-up (", substring = true).fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("On now (", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // The cursor on a catch-up result (the test field keeps the arrows under Robolectric's text input).
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Escape to the Country").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Escape to the Country").onFirst().requestFocus()
        Thread.sleep(300); compose.waitForIdle()
        check(focused().contains("Escape to the Country")) { "a catch-up result should take the cursor, got ${focused()}" }
        assertThat(compose.onAllNodesWithText("Catch-up (", substring = true).fetchSemanticsNodes()).isNotEmpty()
        assertThat(compose.onAllNodesWithText("Catch-up").fetchSemanticsNodes()).isNotEmpty() // the row's badge
        // The programme lists read in every theme: the focused result stands out from its background.
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            runBlocking { settings.updateAppearance { it.copy(themeId = id) } }
            Thread.sleep(500); compose.waitForIdle()
            assertWithMessage("theme applied").that(com.magstrem.core.designsystem.ActiveTheme.tokens.id).isEqualTo(id)
            val row = compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().captureToImage().asAndroidBitmap()
            // Its text against its own background. (A spread between the 10th and 90th percentile pixels missed a light row
            // whose condensed title covers under a tenth of it, though it read clearly; the text measure counts small text.)
            assertWithMessage("$id: the focused catch-up result should stand out").that(textContrast(row)).isGreaterThan(0.25f)
            shot("13d-search-programmes-$id")
        }
        runBlocking { settings.updateAppearance { it.copy(themeId = "lumen") } }
        Thread.sleep(400); compose.waitForIdle()
        // OK plays it from the archive, in the catch-up player.
        press(Key.DirectionCenter)
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Start over").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("Can't play this from the archive").fetchSemanticsNodes().isNotEmpty()
        }
        assertThat(compose.onAllNodesWithText("Search channels and programmes").fetchSemanticsNodes()).isEmpty()
    }

    @Test fun `updates - About downloads and installs a new version, Home offers a downloaded one, in every theme`() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        val themes = listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")
        fun theme(id: String) {
            runBlocking { settings.updateAppearance { it.copy(themeId = id) } }
            Thread.sleep(500); compose.waitForIdle()
            assertWithMessage("theme applied").that(com.magstrem.core.designsystem.ActiveTheme.tokens.id).isEqualTo(id)
        }
        val base = com.magstrem.core.data.UpdateChecker.DOWNLOAD_PREFIX + "v9.9.0/"
        try {
            // Nothing is downloaded in the test: automatic updates off, and every step is shown, not run.
            runBlocking { settings.setAutoUpdate(false); settings.settings.first { !it.autoUpdate } }
            Thread.sleep(500); compose.waitForIdle() // the activity has seen it before a release appears
            updateChecker.showForTest(com.magstrem.core.data.UpdateStatus.Available(
                "9.9.0", "https://github.com/woodward26/MagStrem/releases/tag/v9.9.0",
                apkUrl = base + "magstrem-ai-9.9.0.apk", apkName = "magstrem-ai-9.9.0.apk", apkBytes = 41_000_000, sumsUrl = base + "SHA256SUMS",
            ))
            open("Sources & settings")
            waitFor("Playlists & sources", 10_000)
            activate("About")
            waitFor("Update available: v9.9.0", 10_000)
            waitFor("Download and install v9.9.0", 5_000)
            assertThat(shown("Install updates automatically")).isTrue()
            assertThat(shown("scan the code to get it on your phone")).isTrue() // the QR code stays as the other way
            // While downloading: how far it has got, readable in every theme.
            appUpdater.showForTest(com.magstrem.core.data.UpdateInstall.Downloading("9.9.0", 42))
            waitFor("Downloading v9.9.0… 42%", 5_000)
            for (id in themes) {
                theme(id)
                val panel = compose.onNodeWithTag("update-install").captureToImage().asAndroidBitmap()
                assertWithMessage("$id: the download's progress should read against the pane").that(luminanceSpread(panel)).isGreaterThan(0.25f)
                shot("65-settings-update-downloading-$id")
            }
            theme("lumen")
            // Android's one-time permission, then ready to install.
            appUpdater.showForTest(com.magstrem.core.data.UpdateInstall.NeedsPermission("9.9.0"))
            waitFor("Allow installs from MagStrem", 5_000)
            appUpdater.showForTest(com.magstrem.core.data.UpdateInstall.Ready("9.9.0"))
            waitFor("Install v9.9.0 now", 5_000)
            // Home offers the downloaded update in a card: readable in every theme, Back leaves it for later.
            appUpdater.showForTest(com.magstrem.core.data.UpdateInstall.Idle) // (the rail's OK would install it)
            open("Home")
            waitFor("Live now", 10_000)
            appUpdater.showForTest(com.magstrem.core.data.UpdateInstall.Ready("9.9.0"))
            waitFor("MagStrem 9.9.0 is ready to install", 10_000)
            assertThat(shown("Press OK to install. Back for later")).isTrue()
            for (id in themes) {
                theme(id)
                val card = compose.onNodeWithTag("update-prompt").captureToImage().asAndroidBitmap()
                // Its text covers a small share of the card: the brightest text against the card's middle tone.
                assertWithMessage("$id: the update card should read against its glass").that(textContrast(card)).isGreaterThan(0.4f)
                shot("65b-home-update-ready-$id")
            }
            theme("lumen")
            press(Key.Back)
            compose.waitUntil(5_000) { !shown("is ready to install") }
            assertThat(shown("Live now")).isTrue() // still Home
        } finally {
            appUpdater.showForTest(com.magstrem.core.data.UpdateInstall.Idle)
            updateChecker.showForTest(null)
            runBlocking { settings.setAutoUpdate(true); settings.updateAppearance { it.copy(themeId = "lumen") } }
        }
    }

    @Test fun `start-up - after a long break the app opens Home or the last channel as chosen, a short break changes nothing`() {
        seed()
        waitFor("Live now", 20_000)
        val scenario = compose.activityRule.scenario
        fun awayAndBack() {
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            Thread.sleep(300)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            Thread.sleep(800); compose.waitForIdle()
        }
        try {
            runBlocking { settings.setStartUp(com.magstrem.core.model.StartUp.HOME) }
            open("Movies")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Live now").fetchSemanticsNodes().isEmpty() }
            // A short break: still on Movies.
            StartUpTiming.awayAfterMs = 60 * 60_000L
            awayAndBack()
            assertThat(compose.onAllNodesWithText("Live now").fetchSemanticsNodes()).isEmpty()
            // A long one (the test treats any break as long): Home.
            StartUpTiming.awayAfterMs = 0
            awayAndBack()
            waitFor("Live now", 10_000)
            // The last channel: the player opens on it.
            val channel = runBlocking {
                val pid = playlists.observe().first().first().id
                channelRepo.zapList(pid).first { it.name == "BBC One" }
            }
            runBlocking {
                settings.setLastChannel(channel.id)
                settings.setStartUp(com.magstrem.core.model.StartUp.LAST_CHANNEL)
            }
            awayAndBack()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Live now").fetchSemanticsNodes().isEmpty() }
            waitFor("BBC One", 10_000)
            shot("64-start-up-last-channel")
        } finally {
            StartUpTiming.awayAfterMs = com.magstrem.core.model.StartUpPlan.AWAY_MS
        }
    }

    @Test fun `timeshift - the player's pill turns it off and on for the channel, saying what that means`() {
        seed()
        runBlocking { settings.setTimeshiftMinutes(30) }
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(1500); compose.waitForIdle()
        press(Key.DirectionRight)
        Thread.sleep(600); compose.waitForIdle()
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        var guard = 0
        while (!focused().startsWith("Timeshift") && guard++ < 14) { press(Key.DirectionRight); Thread.sleep(150); compose.waitForIdle() }
        check(focused().startsWith("Timeshift: on")) { "the Timeshift pill should be in the row, on, got ${focused()}" }
        shot("63b-player-timeshift-pill")
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Timeshift: off").fetchSemanticsNodes().isNotEmpty() }
        waitFor("Timeshift off: live only", 5_000)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Timeshift: on").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `player subtitles - one Subtitles pill holds the tracks and AI captions, no separate pills`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(1500); compose.waitForIdle()
        press(Key.DirectionRight)
        Thread.sleep(600); compose.waitForIdle()
        press(Key.DirectionDown)
        Thread.sleep(400); compose.waitForIdle()
        fun shown(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        // The row has one Subtitles pill; CC, CC sync and AI captions are no longer pills of their own.
        assertThat(shown("AI captions")).isFalse()
        assertThat(shown("CC")).isFalse()
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            // From the picture: the controls, then their row of pills.
            if (compose.onAllNodesWithText("Recent channels", substring = true).fetchSemanticsNodes().isNotEmpty()) { press(Key.Back); Thread.sleep(500); compose.waitForIdle() }
            press(Key.DirectionRight); Thread.sleep(600); compose.waitForIdle()
            press(Key.DirectionDown); Thread.sleep(400); compose.waitForIdle()
            var guard = 0
            while (!focused().startsWith("Subtitles") && guard++ < 14) { press(Key.DirectionRight); Thread.sleep(150); compose.waitForIdle() }
            check(focused().startsWith("Subtitles")) { "$id: the Subtitles pill should be in the row, got ${focused()}" }
            press(Key.DirectionCenter)
            waitFor("AI captions", 5_000)
            assertThat(shown("Off")).isTrue()
            Thread.sleep(400); compose.waitForIdle()
            val hint = compose.onAllNodesWithText("Captions made from the sound", substring = true).onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the AI captions hint should read against the panel").that(textContrast(hint)).isGreaterThan(0.4f)
            shot(if (id == "lumen") "63c-player-subtitles-panel" else "63c-player-subtitles-panel-$id")
            press(Key.Back); Thread.sleep(400); compose.waitForIdle()
            check(!shown("AI captions")) { "$id: the panel should close on Back" }
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(500); compose.waitForIdle()
        if (compose.onAllNodesWithText("Recent channels", substring = true).fetchSemanticsNodes().isNotEmpty()) { press(Key.Back); Thread.sleep(500); compose.waitForIdle() }
        press(Key.DirectionRight); Thread.sleep(600); compose.waitForIdle()
        press(Key.DirectionDown); Thread.sleep(400); compose.waitForIdle()
        var guard = 0
        while (!focused().startsWith("Subtitles") && guard++ < 14) { press(Key.DirectionRight); Thread.sleep(150); compose.waitForIdle() }
        press(Key.DirectionCenter)
        waitFor("AI captions", 5_000)
        // AI captions answer from the same panel: with no caption source set up, it says where to choose one.
        compose.onAllNodesWithText("AI captions").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Choose a caption source in Settings → AI live captions", 5_000)
    }

    @Test fun `mpv chosen as player - a TV where it cannot run offers the standard player, which then plays`() {
        seed()
        runBlocking { settings.setVodEngine(com.magstrem.core.model.VodEngine.MPV) }
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        press(Key.DirectionRight) // the hero's buttons
        Thread.sleep(300); compose.waitForIdle()
        press(Key.DirectionDown) // the first shelf
        Thread.sleep(300); compose.waitForIdle()
        press(Key.DirectionCenter)
        waitFor("More from your library", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        compose.onAllNodesWithText("Play").onFirst().requestFocus()
        press(Key.DirectionCenter)
        // The test machine has no mpv build for its processor: the same path as a TV without one.
        waitFor("Can't play this with mpv", 15_000)
        waitFor("Play with the standard player", 5_000)
        shot("11-mpv-unavailable")
        compose.waitUntil(5_000) { focused().startsWith("Play with the standard player") }
        press(Key.DirectionCenter)
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Can't play this with mpv").fetchSemanticsNodes().isEmpty() }
        // Now the standard player has it (its controls). The test machine cannot fetch the demo film, so it then
        // fails too, and offers mpv back: the way out of a file the standard player cannot decode.
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Start over").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("Try with mpv").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Try with mpv").fetchSemanticsNodes().isNotEmpty() }
        shot("11b-standard-offers-mpv")
    }

    @Test fun `d-pad - home rows move one item per press and remember their place`() {
        seed()
        waitFor("Live now", 20_000)
        // Rows that load from the network (recently added titles) arrive a moment later; walk a settled page. (That row
        // starts below the screen, so it is not composed yet: give the local server's add-on catalogue time to land.)
        Thread.sleep(5000); compose.waitForIdle()
        val hero = focusedNode()
        val heroLabel = hero.label(); val heroTop = hero.boundsInRoot.top
        assertFirstOfLine(hero, "start")

        // Down from the billboard: the first card of the first row, not whichever card is nearest.
        val first = step(Key.DirectionDown)
        assertFirstOfLine(first, "first row")
        val rowTop = first.boundsInRoot.top

        // Right walks the row one card at a time; Left walks back through exactly the same cards.
        val forward = mutableListOf(first.label())
        repeat(5) { val n = step(Key.DirectionRight); assertThat(n.boundsInRoot.top).isWithin(12f).of(rowTop); forward += n.label() }
        assertWithMessage("Right skipped or repeated a card: $forward").that(forward.toSet()).hasSize(6)
        val back = mutableListOf(forward.last())
        repeat(5) { back += step(Key.DirectionLeft).label() }
        assertThat(back).isEqualTo(forward.reversed())

        // Right at the end of a row stays in the row.
        repeat(20) { step(Key.DirectionRight) }
        val end = focusedNode().label()
        assertThat(step(Key.DirectionRight).label()).isEqualTo(end)
        assertThat(focusedNode().boundsInRoot.top).isWithin(12f).of(rowTop)

        // Down: the next row starts at its first card. Up: back to the card this row was left on.
        val below = step(Key.DirectionDown)
        assertFirstOfLine(below, "second row")
        assertThat(step(Key.DirectionUp).label()).isEqualTo(end)
        assertThat(step(Key.DirectionDown).label()).isEqualTo(below.label())

        // To the bottom of the page and back up: every row is entered at its first or remembered item, and
        // the billboard comes back whole with its first button focused and the page at its very top.
        var last = below.label()
        repeat(6) { val n = step(Key.DirectionDown); if (n.label() != last) { assertFirstOfLine(n, "row further down"); last = n.label() } }
        repeat(10) { step(Key.DirectionUp) }
        val home = focusedNode()
        assertThat(home.label()).isEqualTo(heroLabel)
        assertThat(home.boundsInRoot.top).isWithin(12f).of(heroTop)

        // Left at the start of a row goes to the side rail, and Right comes back to where the viewer was.
        fun inRail() = isRailItem(focusedNode())
        press(Key.DirectionLeft); compose.waitForIdle()
        assertWithMessage("Left from the billboard's first button should reach the rail, got ${focused()}").that(inRail()).isTrue()
        assertThat(step(Key.DirectionRight).label()).isEqualTo(heroLabel)
        // The row below is re-entered where it was left (its far end); Left walks back to its first card, then to the rail.
        var card = step(Key.DirectionDown).label()
        var presses = 0
        while (presses++ < 15) { press(Key.DirectionLeft); compose.waitForIdle(); if (inRail()) break; card = focusedNode().label() }
        assertWithMessage("Left from a row's first card should reach the rail, got ${focused()}").that(inRail()).isTrue()
        val reentered = step(Key.DirectionRight)
        assertThat(reentered.label()).isEqualTo(card)
        assertFirstOfLine(reentered, "row re-entered from the rail")
    }

    @Test fun `guide - Right straight after moving to a group opens that group and the grid stays put`() {
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(1000); compose.waitForIdle()
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        fun shown(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        repeat(4) { if (!focused().startsWith("All channels")) press(Key.DirectionLeft) }
        Thread.sleep(500); compose.waitForIdle()
        assertThat(focused()).startsWith("All channels")
        // Down to News and Right at once, before the pause that previews a group is over, then Down to its second channel.
        var downs = 0
        while (!focused().startsWith("News") && downs++ < 8) compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        // Give any late group change time to land: the grid must still show News with the cursor on its second channel.
        Thread.sleep(1_500); compose.waitForIdle()
        compose.waitUntil(5_000) { shown("CNN") && !shown("ESPN") }
        val cursorRow = compose.onAllNodes(androidx.compose.ui.test.isSelected() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("CNN")))
            .fetchSemanticsNodes()
        assertWithMessage("the cursor should stay on CNN, the second News channel (focused: ${focused()})").that(cursorRow).isNotEmpty()
        // The cursor is in the grid, not back in the groups.
        assertThat(focused()).doesNotContain("News")
    }

    @Test fun `guide - changing channel full screen then Back puts the guide cursor on the channel now playing, even in another group`() {
        DemoContent.serveLive = true
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(1000); compose.waitForIdle()
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        fun shown(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        fun cursorOn(name: String) = compose.onAllNodes(androidx.compose.ui.test.isSelected() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText(name)))
            .fetchSemanticsNodes().isNotEmpty()
        repeat(4) { if (!focused().startsWith("All channels")) press(Key.DirectionLeft) }
        Thread.sleep(500); compose.waitForIdle()
        var downs = 0
        while (!focused().startsWith("News") && downs++ < 8) press(Key.DirectionDown)
        press(Key.DirectionRight)
        Thread.sleep(1_500); compose.waitForIdle()
        compose.waitUntil(waitMs(5_000)) { shown("CNN") && !shown("ESPN") }
        // OK plays the channel in the window, OK again goes full screen with it.
        press(Key.DirectionCenter)
        Thread.sleep(1_500); compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.waitUntil(waitMs(15_000)) { !shown("Live TV") }
        Thread.sleep(1_500); compose.waitForIdle()
        // Full screen: channel 101 (ESPN, in Sports, not in News) by its number.
        compose.onRoot().performKeyInput { pressKey(Key(android.view.KeyEvent.KEYCODE_1)); pressKey(Key(android.view.KeyEvent.KEYCODE_0)); pressKey(Key(android.view.KeyEvent.KEYCODE_1)) }
        compose.waitUntil(waitMs(10_000)) { compose.onAllNodesWithText("ESPN").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(2_000); compose.waitForIdle()
        var backs = 0
        while (!shown("Live TV") && backs++ < 4) { press(Key.Back); Thread.sleep(800); compose.waitForIdle() }
        compose.waitUntil(waitMs(10_000)) { shown("Live TV") }
        compose.waitUntil(waitMs(10_000)) { cursorOn("ESPN") }
        shot("03z-guide-back-follows-channel")
        assertWithMessage("the guide cursor should be on ESPN, the channel playing (focused: ${focused()})").that(cursorOn("ESPN")).isTrue()
    }

    /** Share of pixels in the middle of [b] (the central [frac] of each side) brighter than [min] luminance. */
    private fun brightShare(b: Bitmap, frac: Float = 0.5f, min: Float = 0.55f): Float {
        val x0 = (b.width * (1 - frac) / 2).toInt(); val y0 = (b.height * (1 - frac) / 2).toInt()
        var bright = 0; var all = 0
        for (y in y0 until b.height - y0) for (x in x0 until b.width - x0) {
            val c = b.getPixel(x, y)
            val l = (0.2126f * android.graphics.Color.red(c) + 0.7152f * android.graphics.Color.green(c) + 0.0722f * android.graphics.Color.blue(c)) / 255f
            all++; if (l > min) bright++
        }
        return if (all == 0) 0f else bright.toFloat() / all
    }

    /** Spread between the darker and lighter tenth of [b]'s pixels by luminance: text that reads has a wide one. */
    /** Text against its panel when the text is a small share of the pixels: near-brightest minus the middle tone. */
    private fun textContrast(b: Bitmap): Float {
        val l = ArrayList<Float>(b.width * b.height)
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val c = b.getPixel(x, y)
            l += (0.2126f * android.graphics.Color.red(c) + 0.7152f * android.graphics.Color.green(c) + 0.0722f * android.graphics.Color.blue(c)) / 255f
        }
        l.sort()
        return if (l.isEmpty()) 0f else kotlin.math.abs(l[(l.size * 0.99f).toInt().coerceAtMost(l.size - 1)] - l[l.size / 2]).let { hi ->
            maxOf(hi, kotlin.math.abs(l[l.size / 2] - l[(l.size * 0.01f).toInt()]))
        }
    }

    private fun luminanceSpread(b: Bitmap): Float {
        val l = ArrayList<Float>(b.width * b.height)
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val c = b.getPixel(x, y)
            l += (0.2126f * android.graphics.Color.red(c) + 0.7152f * android.graphics.Color.green(c) + 0.0722f * android.graphics.Color.blue(c)) / 255f
        }
        l.sort()
        return if (l.isEmpty()) 0f else l[(l.size * 0.9f).toInt().coerceAtMost(l.size - 1)] - l[(l.size * 0.1f).toInt()]
    }

    @Test fun `player controls - in every theme the notice keeps clear of the score, the pills fade at the edge, the focused pill reads`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(1500); compose.waitForIdle()
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            runBlocking { settings.updateAppearance { it.copy(themeId = id) } }
            Thread.sleep(500); compose.waitForIdle()
            assertWithMessage("theme applied").that(com.magstrem.core.designsystem.ActiveTheme.tokens.id).isEqualTo(id)
            // Controls up, the cursor on the first pill (Back first puts away controls left up by the last theme).
            if (compose.onAllNodesWithText("Recent channels", substring = true).fetchSemanticsNodes().isNotEmpty()) { press(Key.Back); Thread.sleep(500); compose.waitForIdle() }
            press(Key.DirectionRight)
            Thread.sleep(600); compose.waitForIdle()
            press(Key.DirectionDown)
            Thread.sleep(400); compose.waitForIdle()
            check(focused().startsWith("Guide")) { "$id: the first pill should have the cursor, got ${focused()}" }
            val score = compose.onAllNodesWithTag("score-bug").fetchSemanticsNodes()
            compose.onAllNodesWithTag("player-notice").fetchSemanticsNodes().forEach { n ->
                score.forEach { s -> check(!n.boundsInRoot.overlaps(s.boundsInRoot)) { "$id: the notice ${n.boundsInRoot} covers the score bug ${s.boundsInRoot}" } }
            }
            val pill = compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().captureToImage().asAndroidBitmap()
            // Measured 0.34 (Classic Teal: light label on a dark pill with a ring) to 0.82 (Lumen); text that vanished is near 0.
            assertWithMessage("$id: the focused pill's label should stand out from its background").that(luminanceSpread(pill)).isGreaterThan(0.25f)
            shot("63-player-controls-$id")
        }
    }

    @Test fun `stream statistics - in every theme the frame-rate row is shown and reads`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        Thread.sleep(1500); compose.waitForIdle()
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            assertWithMessage("theme applied").that(com.magstrem.core.designsystem.ActiveTheme.tokens.id).isEqualTo(id)
            // The controls' Stats pill opens the statistics.
            if (compose.onAllNodesWithText("Recent channels", substring = true).fetchSemanticsNodes().isNotEmpty()) { press(Key.Back); Thread.sleep(500); compose.waitForIdle() }
            press(Key.DirectionRight); Thread.sleep(600); compose.waitForIdle()
            press(Key.DirectionDown); Thread.sleep(400); compose.waitForIdle()
            var steps = 0
            while (!focused().startsWith("Stats") && steps++ < 20) { press(Key.DirectionRight); Thread.sleep(150); compose.waitForIdle() }
            check(focused().startsWith("Stats")) { "$id: no Stats pill, focused ${focused()}" }
            press(Key.DirectionCenter)
            runCatching { compose.waitUntil(10_000) { compose.onAllNodesWithText("Stream statistics").fetchSemanticsNodes().isNotEmpty() } }.onFailure {
                shot("66-player-stats-FAILED-$id")
                throw AssertionError("$id: statistics did not open; focused=${focused()} hud=${compose.onAllNodesWithText("Recent channels", substring = true).fetchSemanticsNodes().size}", it)
            }
            Thread.sleep(400); compose.waitForIdle()
            val row = compose.onAllNodesWithText("Frame rate").fetchSemanticsNodes()
            check(row.isNotEmpty()) { "$id: no Frame rate row" }
            check(row.first().boundsInRoot.bottom < 1080f) { "$id: the Frame rate row is off screen: ${row.first().boundsInRoot}" }
            val label = compose.onAllNodesWithText("Frame rate").onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the Frame rate label should read against the panel").that(textContrast(label)).isGreaterThan(0.4f)
            shot("66-player-stats-$id")
            // Put the panel and the controls away for the next theme.
            press(Key.Back); Thread.sleep(400); compose.waitForIdle()
            if (compose.onAllNodesWithText("Recent channels", substring = true).fetchSemanticsNodes().isNotEmpty()) { press(Key.Back); Thread.sleep(400); compose.waitForIdle() }
            check(compose.onAllNodesWithText("Stream statistics").fetchSemanticsNodes().isEmpty()) { "$id: statistics still open" }
        }
        // Settings live for the whole test process: put the theme back for the tests that follow.
        setThemeWhileRunning("lumen")
    }

    /**
     * Saves the theme from a background thread while the main thread keeps running: a blocking save on the main
     * thread can wait for work queued there and hang the test.
     */
    private fun setThemeWhileRunning(id: String) {
        val save = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { settings.updateAppearance { it.copy(themeId = id) } }
        compose.waitUntil(20_000) { save.isCompleted && com.magstrem.core.designsystem.ActiveTheme.tokens.id == id }
    }

    @Test fun `OLED Black - sidebar icons stay visible under the cursor, QR codes sit on white, main screens`() {
        seed()
        runBlocking { settings.updateAppearance { it.copy(themeId = "oled_black") } }
        waitFor("Live now", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        assertWithMessage("theme applied").that(com.magstrem.core.designsystem.ActiveTheme.tokens.id).isEqualTo("oled_black")
        shot("40-oled-home")
        // Into the sidebar and down to Live guide: the focused item's icon must be light on the black rail.
        press(Key.DirectionLeft)
        press(Key.DirectionUp, rail.size)
        press(Key.DirectionDown, 1)
        Thread.sleep(600); compose.waitForIdle()
        val item = compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription("Live guide", substring = true))
        compose.waitUntil(waitMs(5_000)) { item.fetchSemanticsNodes().isNotEmpty() }
        val icon = item.onFirst().captureToImage().asAndroidBitmap()
        shot("41-oled-rail-focused")
        assertWithMessage("the focused sidebar icon should be light on OLED Black").that(brightShare(icon, frac = 0.4f)).isGreaterThan(0.04f)
        press(Key.DirectionCenter)
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        shot("42-oled-guide")
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        shot("43-oled-settings")
        step(Key.DirectionRight)
        scrollToText("Media servers")
        activate("Media servers")
        waitFor("Add add-on", 10_000)
        Thread.sleep(800); compose.waitForIdle()
        compose.onAllNodesWithText("Add Jellyfin / Emby").onFirst().requestFocus()
        compose.waitForIdle()
        var guard = 0
        while (!focusedNode().label().contains("Add add-on") && guard++ < 6) step(Key.DirectionRight)
        press(Key.DirectionCenter)
        waitFor("Add Stremio add-on", 10_000)
        Thread.sleep(600); compose.waitForIdle()
        compose.onAllNodesWithText("Where do I get this?").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        Thread.sleep(800); compose.waitForIdle()
        compose.waitUntil(waitMs(5_000)) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("qr-code"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val qr = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("qr-code"), useUnmergedTree = true).onFirst().captureToImage().asAndroidBitmap()
        shot("44-oled-addon-qr")
        assertWithMessage("the QR code needs a light background to be seen and scanned").that(brightShare(qr, frac = 1f)).isGreaterThan(0.3f)
    }

    /** Moves into the rail from wherever the cursor is (without Back) and opens [section]. */
    private fun railTo(section: String) {
        // A page coming back puts the cursor on what was opened from it; let that land before moving.
        Thread.sleep(800); compose.waitForIdle()
        var guard = 0
        fun inRail() = rail.any { r -> compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription(r)).fetchSemanticsNodes().isNotEmpty() }
        while (!inRail() && guard++ < 8) { press(Key.DirectionLeft); compose.waitForIdle() }
        check(inRail()) { "could not reach the rail: ${focused()}" }
        press(Key.DirectionUp, rail.size)
        press(Key.DirectionDown, rail.indexOf(section))
        press(Key.DirectionCenter)
        Thread.sleep(400); compose.waitForIdle()
    }

    /** Runs [body] on a machine whose decoders take every common format, as a TV's do (the test machine has none). */
    private fun withDecoders(body: () -> Unit) = androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()
        .apply(object : org.junit.runners.model.Statement() { override fun evaluate() = body() }, org.junit.runner.Description.EMPTY).evaluate()

    @Test fun `film player - badges, chapters and round buttons over the picture, all reached with the remote`() = withDecoders {
        DemoContent.playFilm = true
        seed()
        waitFor("Live now", 20_000)
        offMain {
            playlists.addXtream("Demo provider", server.url("/").toString(), "demo", "demo")
            mediaSources.ensureXtreamSources()
            mediaSources.addAddon(server.url("/links/manifest.json").toString())
        }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        val film = androidx.compose.ui.test.hasContentDescription("Night Train", substring = true) and androidx.compose.ui.test.hasClickAction()
        open("Movies")
        compose.waitUntil(30_000) {
            val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
            lists.fetchSemanticsNodes().indices.any { i -> runCatching { lists[i].performScrollToNode(film) }.isSuccess } ||
                compose.onAllNodes(film).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(film).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Sources", 20_000)
        compose.waitUntil(30_000) { shown("Night Train 1080p WEB-DL") }
        compose.onAllNodesWithText("Night Train 1080p WEB-DL", substring = true).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        // The test film runs ten minutes and the title is listed at ninety-five: the player asks first.
        waitFor("This may be the wrong file", 30_000)
        press(Key.DirectionCenter)

        // OK brings the controls. What the badges say comes from the file (its name says 1080p; the picture is 4K).
        fun wake() { if (compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Chapters")).fetchSemanticsNodes().isEmpty()) press(Key.DirectionCenter) }
        runCatching { compose.waitUntil(15_000) { wake(); shown("10bit") } }.onFailure { shot("zz-film-player-failed"); throw it }
        for (badge in listOf("4K", "WEB-DL", "SDR", "10bit", "HEVC", "Dolby Digital+", "5.1")) {
            assertWithMessage("badge $badge").that(compose.onAllNodesWithText(badge).fetchSemanticsNodes()).hasSize(1)
        }
        assertThat(shown("Scene 1")).isTrue()
        shot("70-film-player")

        // The row, from the first button to the last; each says what it does while it has the cursor.
        fun at(label: String) = focused().contains("|$label")
        fun walk(vararg labels: String) { for (l in labels) { check(at(l)) { "expected $l, got ${focused()}" }; assertWithMessage("$l is written out").that(shown(l)).isTrue(); press(Key.DirectionRight) } }
        // Paused, so that the controls do not hide by themselves.
        compose.waitUntil(5_000) { at("Pause") }
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { at("Play") }
        press(Key.DirectionRight)
        walk("Back 10 s", "Ahead 30 s", "Subtitles", "Audio", "Chapters", "MultiView", "More")
        check(at("More")) { "Right stops at the end of the row, got ${focused()}" }

        // Chapters: the list opens on the one playing, OK jumps, and the cursor is back on the button it came from.
        press(Key.DirectionLeft, 2)
        press(Key.DirectionCenter)
        waitFor("Between stations", 5_000)
        assertThat(shown("Chapter 5")).isTrue()
        shot("70b-film-player-chapters")
        compose.waitUntil(5_000) { focused().contains("Scene 1") }
        press(Key.DirectionDown, 3)
        check(focused().contains("Daylight")) { "three down from the first chapter, got ${focused()}" }
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { !shown("Between stations") && shown("Daylight") && shown("5:3") }
        runCatching { compose.waitUntil(5_000) { at("Chapters") } }.onFailure { throw AssertionError("the cursor should be back on Chapters, it is on ${focused()}", it) }

        // More: everything else, in words with its present value. OK changes it in place; Back returns to the button.
        press(Key.DirectionRight, 2)
        press(Key.DirectionCenter)
        waitFor("Start over", 5_000)
        for (row in listOf("Speed", "Volume boost", "Picture", "Audio sync", "Decoder")) assertWithMessage(row).that(shown(row)).isTrue()
        compose.waitUntil(5_000) { focused().contains("Start over") }
        press(Key.DirectionDown)
        check(focused().contains("Speed") && focused().contains("1×")) { focused() }
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { focused().contains("Speed") && focused().contains("1.25×") }
        shot("70c-film-player-more")
        press(Key.Back)
        compose.waitUntil(5_000) { !shown("Start over") && at("More") }

        // Every theme: the badges and the times read against the picture, the button under the cursor stands out.
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(400); compose.waitForIdle()
            compose.waitUntil(10_000) { wake(); shown("10bit") }
            for (badge in listOf("4K", "10bit", "Dolby Digital+")) {
                val image = compose.onAllNodesWithText(badge).onFirst().captureToImage().asAndroidBitmap()
                assertWithMessage("$id: $badge should read against the picture").that(textContrast(image)).isGreaterThan(0.4f)
            }
            if (id != "lumen") shot("70-film-player-$id")
        }
        setThemeWhileRunning("lumen")
        press(Key.Back)
        compose.waitUntil(5_000) { !shown("10bit") }
    }

    @Test fun `title page sources - an IPTV film with no IMDb id gets add-on links found by title and year, plain torrents point to the add-on's debrid settings`() {
        seed()
        waitFor("Live now", 20_000)
        // The provider's film has no IMDb id and there is no TMDB key; the add-on's own search catalogue knows the title.
        offMain {
            playlists.addXtream("Demo provider", server.url("/").toString(), "demo", "demo")
            mediaSources.ensureXtreamSources()
            mediaSources.addAddon(server.url("/links/manifest.json").toString())
        }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        val film = androidx.compose.ui.test.hasContentDescription("Night Train", substring = true) and androidx.compose.ui.test.hasClickAction()
        open("Movies")
        compose.waitUntil(30_000) {
            val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
            lists.fetchSemanticsNodes().indices.any { i -> runCatching { lists[i].performScrollToNode(film) }.isSuccess } ||
                compose.onAllNodes(film).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(film).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Sources", 20_000)
        // Both web links from the add-on, beside the provider's own copy; the torrent is hidden and the switch says why.
        compose.waitUntil(30_000) { shown("Night Train 2160p HDR") }
        assertThat(shown("Night Train 1080p WEB-DL")).isTrue()
        assertThat(shown("1 plain torrent link hidden")).isTrue()
        assertThat(shown("sent plain torrent links, without debrid")).isTrue()
        assertThat(shown("no key needed in MagStrem")).isTrue()
        assertThat(shown("Add-on links need this title's IMDb id")).isFalse()
        assertThat(DemoContent.requested.any { it.startsWith("/links/stream/movie/tt7000001") }).isTrue()
        shot("10g-title-addon-links")
        // The note about plain torrents reads in every theme.
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            val note = compose.onAllNodesWithText("sent plain torrent links", substring = true).onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the plain-torrent note should read against the page").that(textContrast(note)).isGreaterThan(0.4f)
            if (id != "lumen") shot("10g-title-addon-links-$id")
        }
        setThemeWhileRunning("lumen")
    }

    @Test fun `settings - private DNS and user agent drop-downs - open on the current choice, pick with OK, Back closes`() {
        seed()
        waitFor("Live now", 20_000)
        try {
            open("Sources & settings")
            Thread.sleep(800); compose.waitForIdle()
            var guard = 0
            while (focusedNode().label() != "Player & buffering" && guard++ < 12) step(Key.DirectionDown)
            assertThat(focusedNode().label()).isEqualTo("Player & buffering")
            step(Key.DirectionRight)
            scrollToText("Private DNS")
            guard = 0
            while (!focusedNode().label().startsWith("Private DNS") && guard++ < 30) step(Key.DirectionDown)
            assertThat(focusedNode().label()).startsWith("Private DNS")
            assertThat(focusedNode().label()).endsWith(", Off") // off by default
            // OK opens the list under the row, on the current choice.
            press(Key.DirectionCenter); Thread.sleep(300); compose.waitForIdle()
            assertThat(focusedNode().label()).startsWith("Off, This TV's own DNS")
            for (p in com.magstrem.core.model.DnsProvider.entries) assertThat(compose.onAllNodesWithText(p.detail).fetchSemanticsNodes()).isNotEmpty()
            shot("12f-settings-dns-choices")
            assertThat(step(Key.DirectionDown).label()).startsWith("Cloudflare (1.1.1.1)")
            // Back closes the list unchanged, back on the row.
            press(Key.Back); Thread.sleep(300); compose.waitForIdle()
            assertThat(focusedNode().label()).startsWith("Private DNS")
            assertThat(focusedNode().label()).endsWith(", Off")
            assertThat(compose.onAllNodesWithText("Quad9 (9.9.9.10)").fetchSemanticsNodes()).isEmpty()
            // Pick one: the row shows it, the setting is saved and focus is back on the row.
            press(Key.DirectionCenter); Thread.sleep(300); compose.waitForIdle()
            repeat(3) { step(Key.DirectionDown) }
            assertThat(focusedNode().label()).startsWith("Quad9 (9.9.9.10)")
            press(Key.DirectionCenter); Thread.sleep(300); compose.waitForIdle()
            assertThat(focusedNode().label()).startsWith("Private DNS")
            assertThat(focusedNode().label()).endsWith(", Quad9 (9.9.9.10)")
            compose.waitUntil(5_000) { runBlocking { settings.settings.first().dnsProvider } == com.magstrem.core.model.DnsProvider.QUAD9 }
            // The user agent, just below: same drop-down.
            assertThat(step(Key.DirectionDown).label()).startsWith("User agent")
            assertThat(focusedNode().label()).endsWith(", MagStrem (default)")
            press(Key.DirectionCenter); Thread.sleep(300); compose.waitForIdle()
            assertThat(focusedNode().label()).startsWith("MagStrem (default), ${com.magstrem.core.common.HttpIdentity.APP_DEFAULT}")
            assertThat(step(Key.DirectionDown).label()).startsWith("VLC media player, VLC/3.0.21")
            press(Key.DirectionCenter); Thread.sleep(300); compose.waitForIdle()
            assertThat(focusedNode().label()).endsWith(", VLC media player")
            compose.waitUntil(5_000) { runBlocking { settings.settings.first().userAgent } == com.magstrem.core.model.UserAgentChoice.VLC }
            assertThat(com.magstrem.core.common.HttpIdentity.current).isEqualTo(com.magstrem.core.model.UserAgentChoice.VLC.value)
            // Open again: the choices read in every theme.
            press(Key.DirectionCenter); Thread.sleep(300); compose.waitForIdle()
            assertThat(focusedNode().label()).startsWith("VLC media player")
            shot("12g-settings-user-agent-choices")
            for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
                setThemeWhileRunning(id)
                Thread.sleep(500); compose.waitForIdle()
                for (t in listOf("MagStrem (default)", "VLC media player", "Kodi")) { // on screen: plain, picked + focused, plain
                    val img = compose.onAllNodesWithText(t).onFirst().captureToImage().asAndroidBitmap()
                    assertWithMessage("$id: the '$t' choice should read against the page").that(textContrast(img)).isGreaterThan(0.4f)
                }
                if (id != "lumen") shot("12g-settings-user-agent-choices-$id")
            }
            setThemeWhileRunning("lumen")
            press(Key.Back); Thread.sleep(300); compose.waitForIdle()
            assertThat(focusedNode().label()).startsWith("User agent")
        } finally {
            com.magstrem.core.common.HttpIdentity.chosen = null
        }
    }

    @Test fun `title page sources - with no way to find the IMDb id, the add-on note says how to get links`() {
        seed()
        waitFor("Live now", 20_000)
        // A link add-on that cannot search, and no TMDB key: add-ons cannot be asked, and the page says so.
        offMain {
            playlists.addXtream("Demo provider", server.url("/").toString(), "demo", "demo")
            mediaSources.ensureXtreamSources()
            mediaSources.addAddon(server.url("/scraper/manifest.json").toString())
        }
        val film = androidx.compose.ui.test.hasContentDescription("Night Train", substring = true) and androidx.compose.ui.test.hasClickAction()
        open("Movies")
        compose.waitUntil(30_000) {
            val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
            lists.fetchSemanticsNodes().indices.any { i -> runCatching { lists[i].performScrollToNode(film) }.isSuccess } ||
                compose.onAllNodes(film).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(film).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Sources", 20_000)
        waitFor("Add-on links need this title's IMDb id", 30_000)
    }

    @Test fun `title page sources - with the viewer's TMDB key, an IPTV film's IMDb id comes from TMDB, link add-ons are asked, and each add-on's answer is shown`() {
        seed()
        waitFor("Live now", 20_000)
        // An IPTV film with no IMDb id, the viewer's TMDB key, a debrid-style scraper (links by IMDb id only, no search)
        // and an add-on that fails today.
        runBlocking { vault.setTmdb("3f1e2d4c5b6a7980a8f9", null) }
        offMain {
            playlists.addXtream("Demo provider", server.url("/").toString(), "demo", "demo")
            mediaSources.ensureXtreamSources()
            mediaSources.addAddon(server.url("/scraper/manifest.json").toString())
            mediaSources.addAddon(server.url("/broken/manifest.json").toString())
        }
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        val film = androidx.compose.ui.test.hasContentDescription("Night Train", substring = true) and androidx.compose.ui.test.hasClickAction()
        open("Movies")
        compose.waitUntil(30_000) {
            val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
            lists.fetchSemanticsNodes().indices.any { i -> runCatching { lists[i].performScrollToNode(film) }.isSuccess } ||
                compose.onAllNodes(film).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(film).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Sources", 20_000)
        compose.waitUntil(30_000) { shown("[RD+] 2160p") }
        assertThat(shown("[RD+] 1080p")).isTrue()
        // The key was really used: TMDB was asked with it, found the film, and gave the IMDb id the scraper was asked with.
        assertThat(DemoContent.tmdbKeyed).contains("search/movie")
        assertThat(DemoContent.tmdbKeyed).contains("movie/9100")
        assertThat(DemoContent.requested.any { it == "/scraper/stream/movie/tt7000001.json" }).isTrue()
        assertThat(shown("Add-on links need this title's IMDb id")).isFalse()
        // What each add-on said, and where the id came from.
        compose.waitUntil(20_000) { shown("Demo Broken: the add-on returned HTTP 500") }
        assertThat(shown("Add-ons asked with IMDb tt7000001 (from TMDB)")).isTrue()
        assertThat(shown("Demo Scraper: 2 links in")).isTrue()
        shot("10h-title-addon-answers")
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            val lines = compose.onAllNodesWithText("Demo Broken: the add-on returned HTTP 500", substring = true).onFirst().captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the add-on answers should read against the page").that(textContrast(lines)).isGreaterThan(0.4f)
            if (id != "lumen") shot("10h-title-addon-answers-$id")
        }
        setThemeWhileRunning("lumen")
    }

    @Test fun `title page extras - TMDB invitation, trailer sound and ducking, YouTube hand-off, stream test, row editor`() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        fun tap(t: String) { compose.waitUntil(10_000) { shown(t) }; compose.onAllNodesWithText(t).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); compose.waitForIdle() }
        open("Movies")
        waitFor("Sintel", 20_000)
        // No TMDB key: the invitation, below the shelves' start. Not now is final.
        scrollToText("Add a TMDB key", 15_000)
        Thread.sleep(400); compose.waitForIdle()
        shot("09c-tmdb-invite")
        tap("Not now")
        compose.waitUntil(5_000) { !shown("Add a TMDB key") }
        assertThat(runBlocking { settings.tmdbBannerDismissed.first() }).isTrue()

        // Sintel's title page: its trailer file plays in the panel.
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Sintel") and androidx.compose.ui.test.hasClickAction()).onFirst()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("More from your library", 20_000)
        waitFor("Trailer", 20_000)
        tap("Trailer")
        waitFor("Back to the title", 10_000)
        // Expanded: ducked focus taken, sound on, everything else lowered to 15% (not paused).
        assertThat(shown("Mute")).isTrue()
        assertThat(com.magstrem.core.common.PlaybackDuck.scale.value).isEqualTo(0.15f)
        assertThat(compose.onAllNodesWithText("Trailer\u2003Demo Films").fetchSemanticsNodes()).isNotEmpty()
        shot("10d-trailer-expanded")
        // Mute by hand, then Back: collapsed behind the title, silent, the rest back to full volume.
        tap("Mute")
        waitFor("Sound on", 5_000)
        assertThat(com.magstrem.core.common.PlaybackDuck.scale.value).isEqualTo(1f)
        tap("Sound on")
        assertThat(com.magstrem.core.common.PlaybackDuck.scale.value).isEqualTo(0.15f)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.waitUntil(5_000) { !shown("Back to the title") }
        assertThat(com.magstrem.core.common.PlaybackDuck.scale.value).isEqualTo(1f)
        assertThat(shown("Expand trailer")).isTrue()
        assertThat(shown("More from your library")).isTrue() // still on the title page

        // Stream test from a source's details (hold OK): an answer in words, never the address.
        val provider = androidx.compose.ui.test.hasText("Demo Films", substring = true, ignoreCase = true)
        val longPress = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) and
            (provider or androidx.compose.ui.test.hasAnyDescendant(provider))
        compose.waitUntil(15_000) { compose.onAllNodes(longPress).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(longPress).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        tap("Test stream")
        compose.waitUntil(20_000) { shown("Test again") }
        assertThat(compose.onAllNodesWithText(server.hostName, substring = true).fetchSemanticsNodes()).isEmpty()
        shot("10e-stream-test")
        tap("Close")

        // Tears of Steel has only a YouTube trailer: the button says so and hands it to the YouTube app.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle(); Thread.sleep(600); compose.waitForIdle()
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Tears of Steel") and androidx.compose.ui.test.hasClickAction()).onFirst()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Trailer on YouTube", 20_000)
        tap("Trailer on YouTube")
        var started: android.content.Intent? = null
        compose.activityRule.scenario.onActivity { a -> started = org.robolectric.Shadows.shadowOf(a.application).nextStartedActivity }
        assertThat(started?.data?.toString()).isEqualTo("vnd.youtube:R6MlUcmOul8")

        // Row editor: Movies' rows in order; moving one is kept as the order.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        railTo("Sources & settings")
        Thread.sleep(600); compose.waitForIdle()
        step(Key.DirectionRight)
        scrollToText("Media servers")
        activate("Media servers")
        waitFor("Rows on Movies", 10_000)
        tap("Rows on Movies")
        waitFor("Continue watching", 15_000) // the app's own rows first
        Thread.sleep(600); compose.waitForIdle()
        shot("15-row-editor")
        val before = runBlocking { settings.rowOrder(com.magstrem.core.model.VodContentType.MOVIE).first() }
        assertThat(before).isEmpty()
        compose.onAllNodesWithText("Up").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) // no-op on the first row
        compose.onAllNodesWithText("Down").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        for (i in 1..10) { Thread.sleep(300); compose.waitForIdle() } // the write runs on the main looper
        compose.waitUntil(5_000) { runBlocking { settings.rowOrder(com.magstrem.core.model.VodContentType.MOVIE).first() }.isNotEmpty() }
        val order = runBlocking { settings.rowOrder(com.magstrem.core.model.VodContentType.MOVIE).first() }
        assertThat(order.take(2)).containsExactly("mylist", "continue").inOrder() // My list is the app's second row
        assertThat(order.any { it.startsWith("catalog:") && it.endsWith(":movie|featured") }).isTrue() // the add-on's catalog row is listed too
        scrollToText("Featured films", 15_000)
        runBlocking { settings.setRowOrder(com.magstrem.core.model.VodContentType.MOVIE, emptyList()); settings.setTmdbBannerDismissed(false) }
    }

    @Test fun `performance check - About opens it, Quick runs the real readers on made-up data and shows each stage`() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        open("Sources & settings")
        waitFor("Playlists & sources", 10_000)
        activate("About")
        waitFor("Performance check", 10_000)
        compose.onAllNodesWithText("Performance check").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("Nothing is sent anywhere", 10_000)
        compose.onAllNodesWithText("Quick", substring = true).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitUntil(300_000) { shown("of a guide refresh") }
        listOf("of a playlist refresh", "playlist: read + database", "guide: read", "10,000", "Saved as", "App heap limit").forEach { assertThat(shown(it)).isTrue() }
        Thread.sleep(300); compose.waitForIdle()
        shot("50-performance-check")
    }

    @Test fun `developer option - Simulate Live Sports Data feeds Fan View a moving made-up game on any channel`() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        val developer = dev
        // Settings lists Developer options in a debug build only.
        open("Sources & settings")
        waitFor("Playlists & sources", 10_000)
        assertThat(shown("Developer options")).isEqualTo(developer.available)
        assertThat(developer.available).isTrue() // unit tests run the debug build
        activate("Developer options")
        waitFor("Simulate Live Sports Data", 10_000)
        shot("48-developer-options")
        compose.onAllNodesWithText("Simulate Live Sports Data").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        for (i in 1..10) { Thread.sleep(300); compose.waitForIdle() } // the write runs on the main looper
        compose.waitUntil(5_000) { runBlocking { developer.simulatingLiveSports() } }
        // Any channel now offers the simulated game.
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(60_000) { shown("Live stats for Lakeside Owls at Riverside Comets") }
        compose.onRoot().performKeyInput { pressKey(Key(android.view.KeyEvent.KEYCODE_PROG_GREEN)) }
        compose.waitUntil(60_000) { shown("Pitching") && shown("RIV") }
        // The data moves: the count chip changes within a couple of 5-second ticks.
        fun count() = compose.onAllNodesWithText(" out", substring = true).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } }.firstOrNull { Regex("""\d-\d\u2003\d out""").containsMatchIn(it) }
        val first = count()
        assertThat(first).isNotNull()
        compose.waitUntil(15_000) { count().let { it != null && it != first } }
        Thread.sleep(500); compose.waitForIdle()
        shot("49-fan-view-simulated")
        runBlocking { developer.setSimulateLiveSports(false) }
    }

    @Test fun `fan view - a matched game is offered, green opens it beside the picture, Back steps out without leaving`() {
        seed()
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        // ESPN's guide has "NBA Basketball: Los Angeles Lakers at Detroit Pistons" on now; ESPN's feed has the game live.
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        okFullScreen()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
        // Matched from the programme title: offered once, with how to open it.
        compose.waitUntil(40_000) { shown("Live stats for") }
        assertThat(shown("Lakers")).isTrue()
        shot("42-fan-view-offer")
        // The green key opens it: the picture narrows, the game's panels appear.
        compose.onRoot().performKeyInput { pressKey(Key(android.view.KeyEvent.KEYCODE_PROG_GREEN)) }
        compose.waitUntil(60_000) { shown("Players") && shown("Game") }
        // The real NBA play-by-play draws the shot chart: its list and chips name the teams by abbreviation.
        compose.waitUntil(60_000) { shown("Shots") && shown("LAL FG") }
        Thread.sleep(1500); compose.waitForIdle()
        shot("43-fan-view-nba")
        // Right goes from the picture into the column beside it.
        press(Key.DirectionRight)
        Thread.sleep(300); compose.waitForIdle()
        val inPanel = focused()
        assertThat(inPanel).isNotEmpty()
        assertThat(focusedNode().boundsInRoot.left).isGreaterThan(1248f * 0.9f) // the right-hand column (65 % split)
        // Back: to the picture, not out of the player; the panels stay.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertThat(shown("Players")).isTrue()
        // Back again: Fan View closes, still watching (the guide is not back).
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.waitUntil(5_000) { !shown("Players") }
        assertThat(shown("Live TV")).isFalse()
        // And the controls offer it again.
        press(Key.DirectionRight)
        compose.waitUntil(5_000) { shown("Fan View") }
    }

    @Test fun `movies - Menu or hold OK on a poster opens its quick menu - My list, watched, details - and the title page shows My list, in every theme`() {
        fun shown(t: String, sub: Boolean = false) = compose.onAllNodesWithText(t, substring = sub).fetchSemanticsNodes().isNotEmpty()
        seed()
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        step(Key.DirectionRight) // the hero's buttons
        step(Key.DirectionDown) // first shelf
        val poster = step(Key.DirectionRight).label()
        // The Menu key opens the card's menu with the cursor on its first entry.
        press(Key.Menu)
        waitFor("Add to My list", 10_000)
        compose.waitUntil(5_000) { focused().startsWith("Add to My list") }
        assertThat(shown("Mark watched")).isTrue()
        assertThat(shown("Details")).isTrue()
        assertThat(shown("Remove from Continue watching")).isFalse()
        // The cursor stays in the menu: Left and Right go nowhere, Down past the last entry stays on it.
        press(Key.DirectionLeft); press(Key.DirectionRight)
        assertThat(focused()).startsWith("Add to My list")
        shot("40a-title-menu")
        for (id in listOf("midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            shot("40a-title-menu-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(300); compose.waitForIdle()
        press(Key.DirectionCenter) // Add to My list
        runCatching { compose.waitUntil(10_000) { !shown("Add to My list") && runCatching { focusedNode().label() == poster }.getOrDefault(false) } }.onFailure {
            System.err.println("MENU closed? shown=${shown("Add to My list")} focused=${focused()} poster=$poster list=${runBlocking { myListRepo.observe().first() }.map { it.title }}")
            shot("zz-menu-after"); throw it
        }
        assertThat(poster).contains(runBlocking { myListRepo.observe().first() }.single().title)
        // The list is a row of the tab now, above the shelf the cursor is on: Up reaches it, on the saved film.
        press(Key.DirectionUp)
        waitFor("My list", 10_000)
        compose.waitUntil(5_000) { runCatching { focusedNode().label() == poster }.getOrDefault(false) }
        shot("40c-my-list-row")
        // Holding OK opens the same menu, now offering to take it off the list; Mark watched records it as watched.
        compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        waitFor("Remove from My list", 10_000)
        press(Key.DirectionDown)
        assertThat(focused()).startsWith("Mark watched")
        press(Key.DirectionDown, 3) // Details is the last entry, and the cursor stays there
        assertThat(focused()).startsWith("Details")
        press(Key.DirectionUp)
        press(Key.DirectionCenter) // Mark watched
        compose.waitUntil(10_000) { !shown("Mark watched") }
        val film = runBlocking { myListRepo.observe().first() }.single()
        compose.waitUntil(10_000) { runBlocking { progressRepo.resolve(film)?.completed } == true }
        // Back closes the menu without doing anything.
        compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        waitFor("Mark unwatched", 10_000)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { !shown("Mark unwatched") }
        assertThat(shown("Sintel", sub = true)).isTrue()
        // The title page has the same choice as a button.
        compose.waitUntil(10_000) { runCatching { focusedNode().label() == poster }.getOrDefault(false) }
        press(Key.DirectionCenter)
        waitFor("On My list", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        shot("40b-title-page-on-my-list")
    }

    @Test fun `movies - taking a title off My list from its own row keeps the cursor in that row`() {
        seed()
        val addon = runBlocking { mediaSources.all() }.first { it.type == com.magstrem.core.model.MediaSourceType.ADDON }
        fun film(id: String, title: String) = com.magstrem.core.model.MediaItem(com.magstrem.core.model.MediaKey(addon.id, id), com.magstrem.core.model.MediaType.MOVIE, title)
        runBlocking { myListRepo.toggle(film("tt2285752", "Tears of Steel"), now = 1); myListRepo.toggle(film("tt1727587", "Sintel"), now = 2) }
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("My list", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        step(Key.DirectionRight) // the hero's buttons
        step(Key.DirectionDown) // the first shelf: My list, the title saved last first
        compose.waitUntil(5_000) { focused().contains("Sintel") }
        press(Key.Menu)
        waitFor("Remove from My list", 10_000)
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { runBlocking { myListRepo.observe().first() }.map { it.title } == listOf("Tears of Steel") }
        runCatching { compose.waitUntil(10_000) { focused().contains("Tears of Steel") } }.onFailure {
            System.err.println("MOVIES REMOVE focused=${focused()}"); shot("zz-movies-remove-after"); throw it
        }
    }

    @Test fun `home - My list is a Home row, and Menu or hold OK on its titles opens the quick menu, the cursor coming back to the card`() {
        fun shown(t: String, sub: Boolean = false) = compose.onAllNodesWithText(t, substring = sub).fetchSemanticsNodes().isNotEmpty()
        seed()
        val addon = runBlocking { mediaSources.all() }.first { it.type == com.magstrem.core.model.MediaSourceType.ADDON }
        fun film(id: String, title: String, year: Int, art: Int) = com.magstrem.core.model.MediaItem(
            com.magstrem.core.model.MediaKey(addon.id, id), com.magstrem.core.model.MediaType.MOVIE, title, year = year,
            posterUrl = server.url("/art/poster-$art.jpg").toString(),
        )
        val sintel = film("tt1727587", "Sintel", 2010, 0)
        val tears = film("tt2285752", "Tears of Steel", 2012, 1)
        runBlocking { myListRepo.toggle(tears, now = 1); myListRepo.toggle(sintel, now = 2) }
        waitFor("Live now", 20_000)
        waitFor("My list", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        // Down from the billboard until the cursor is on the list's first title (the one saved last).
        var downs = 0
        while (!focused().contains("Sintel") && downs++ < 8) { press(Key.DirectionDown); Thread.sleep(150); compose.waitForIdle() }
        assertThat(focused()).contains("Sintel")
        // Right to the second title, so landing back on it means something.
        press(Key.DirectionRight)
        compose.waitUntil(5_000) { focused().contains("Tears of Steel") }
        val card = focused().substringBefore("@")
        // The Menu key opens its menu on the first entry.
        press(Key.Menu)
        waitFor("Remove from My list", 10_000)
        compose.waitUntil(5_000) { focused().startsWith("Remove from My list") }
        assertThat(shown("Mark watched")).isTrue()
        assertThat(shown("Details")).isTrue()
        shot("41a-home-title-menu")
        for (id in listOf("midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            shot("41a-home-title-menu-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(300); compose.waitForIdle()
        assertThat(focused()).startsWith("Remove from My list")
        // Mark watched: the menu closes, the film is recorded as watched, and the cursor is back on its card.
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        runCatching { compose.waitUntil(10_000) { !shown("Mark watched") && focused().substringBefore("@") == card } }.onFailure {
            System.err.println("HOME MENU closed? focused=${focused()} card=$card"); shot("zz-home-menu-after"); throw it
        }
        compose.waitUntil(10_000) { runBlocking { progressRepo.resolve(tears)?.completed } == true }
        // Holding OK opens the same menu; Back closes it without doing anything, the cursor still on the card.
        compose.onAllNodes(androidx.compose.ui.test.isFocused()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        waitFor("Mark unwatched", 10_000)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { !shown("Mark unwatched") && focused().substringBefore("@") == card }
        // Remove from My list: the title leaves the row, and the cursor stays in the row, on the title left there.
        press(Key.Menu)
        waitFor("Remove from My list", 10_000)
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { runBlocking { myListRepo.observe().first() }.map { it.title } == listOf("Sintel") }
        runCatching { compose.waitUntil(10_000) { !shown("Remove from My list") && focused().contains("Sintel") } }.onFailure {
            System.err.println("HOME REMOVE focused=${focused()}"); shot("zz-home-remove-after"); throw it
        }
        shot("41b-home-my-list-after-remove")
    }

    @Test fun `movies and tv shows - each tab keeps its own back stack and the poster it left`() {
        seed()
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        step(Key.DirectionRight) // the hero's buttons
        step(Key.DirectionDown) // first shelf
        val opened = step(Key.DirectionRight).label() // a poster that is not the first, so landing on it means something
        press(Key.DirectionCenter)
        waitFor("More from your library", 20_000)
        Thread.sleep(600); compose.waitForIdle()
        // Over to TV Shows from the title page, through the rail: its own (empty) tab, not the Movies title page.
        railTo("TV Shows")
        waitFor("No TV shows in your sources", 20_000) // its only shows source is off; the films-only add-on is not offered here
        assertThat(compose.onAllNodesWithText("More from your library").fetchSemanticsNodes()).isEmpty()
        // Back to Movies: its back stack comes back as it was left, on the title page.
        railTo("Movies")
        waitFor("More from your library", 20_000)
        // Back from the title returns to the Movies tab, on the poster that was opened.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { runCatching { focusedNode().label() == opened }.getOrDefault(false) }
        assertThat(focusedNode().label()).isEqualTo(opened)
        assertThat(compose.onAllNodesWithText("No TV shows in this playlist").fetchSemanticsNodes()).isEmpty()
    }

    @Test fun `side rail - hides once a section is chosen, Left at the screen's edge brings it back`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("ESPN", 20_000)
        compose.waitUntil(10_000) { !rail.any { r -> compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription(r)).fetchSemanticsNodes().isNotEmpty() } }
        Thread.sleep(600); compose.waitForIdle()
        fun railRight() = compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Live guide"), useUnmergedTree = true)
            .fetchSemanticsNodes().maxOf { it.boundsInRoot.right }
        shot("02b-rail-hidden-in-guide")
        // The guide has the remote: the rail is off the left edge, and the screen starts close to it.
        assertThat(railRight()).isAtMost(1f)
        // Left at the guide's first column goes to its groups first; keep going left until the rail has the remote.
        var guard = 0
        fun inRail() = rail.any { r -> compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription(r)).fetchSemanticsNodes().isNotEmpty() }
        while (!inRail() && guard++ < 8) { press(Key.DirectionLeft); compose.waitForIdle() }
        check(inRail()) { "could not reach the rail: ${focused()}" }
        Thread.sleep(500); compose.waitForIdle()
        shot("02c-rail-back")
        assertThat(railRight()).isGreaterThan(30f)
        // Right hands the remote back to the screen, and the rail goes again.
        press(Key.DirectionRight)
        compose.waitUntil(10_000) { !inRail() }
        Thread.sleep(500); compose.waitForIdle()
        assertThat(railRight()).isAtMost(1f)
    }

    @Test fun `remote - OK pressed twice fast opens a title once, so one Back returns`() {
        seed()
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        step(Key.DirectionRight) // the hero's buttons
        step(Key.DirectionDown) // first shelf
        val opened = step(Key.DirectionRight).label()
        // Two quick presses, as a heavy thumb or a bouncing button sends them: the second lands before the title page.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter); pressKey(Key.DirectionCenter) }
        waitFor("More from your library", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("More from your library").fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(10_000) { runCatching { focusedNode().label() == opened }.getOrDefault(false) }
        assertThat(focusedNode().label()).isEqualTo(opened)
    }

    @Test fun `tv shows - series details list seasons and episodes, movie details none, a source switched off empties the tab`() {
        seed()
        val shows = runBlocking { mediaSources.addAddon(server.url("/shows/manifest.json").toString()) }
        waitFor("Live now", 20_000)
        open("TV Shows")
        waitFor("The Lighthouse Keepers", 20_000)
        assertThat(compose.onAllNodesWithText("Sintel").fetchSemanticsNodes()).isEmpty() // no film in TV Shows
        Thread.sleep(1200); compose.waitForIdle()
        assertThat(step(Key.DirectionRight).label()).contains("Episodes") // a series' hero offers its episodes, not Play
        // The shows' row arrives after the hero under load: wait for it, as a viewer would, before going down.
        // ("Featured shows" alone also names the collection in the side panel, which can come first.)
        waitFor("From Demo Shows", 20_000)
        step(Key.DirectionDown) // the shelf
        press(Key.DirectionCenter)
        waitFor("Season 2", 20_000)
        waitFor("Episode 3", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        shot("10b-series-details")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() } // back to the TV Shows tab
        compose.waitForIdle()
        // The same title page for a film: no seasons, no episodes.
        railTo("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        step(Key.DirectionRight)
        val film = step(Key.DirectionDown).label()
        press(Key.DirectionCenter)
        waitFor("More from your library", 20_000)
        assertThat(compose.onAllNodesWithText("Season 1").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("Episode 1").fetchSemanticsNodes()).isEmpty()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { focused().contains(film.substringAfterLast(", ")) } // back on the film it opened (its label may lead with the rating chip)
        // Switched off for TV Shows in Settings: the open tab gathers again and says it has nothing; Movies is untouched.
        runBlocking { settings.setVodSourceEnabled(shows, com.magstrem.core.model.VodContentType.SERIES, false) }
        railTo("TV Shows")
        waitFor("No TV shows in your sources", 20_000) // its only shows source is off; the films-only add-on is not offered here
        assertThat(compose.onAllNodesWithText("The Lighthouse Keepers").fetchSemanticsNodes()).isEmpty()
        railTo("Movies")
        waitFor("Sintel", 20_000)
        runBlocking { settings.setVodSourceEnabled(shows, com.magstrem.core.model.VodContentType.SERIES, true) }
    }

    @Test fun `add-ons - their own settings area - what each adds, its rows, which links play, order of sources`() {
        seed()
        val shows = runBlocking { mediaSources.addAddon(server.url("/shows/manifest.json").toString()) }
        // Settings outlive a test's database here: start from both tabs on and the order as added.
        runBlocking {
            com.magstrem.core.model.VodContentType.entries.forEach { t -> settings.setVodSourceEnabled(shows, t, true) }
            settings.setSourceOrder(emptyList())
        }
        waitFor("Live now", 20_000)
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        assertThat(focusedNode().label()).isEqualTo("Playlists & sources")
        // Down the settings menu: Add-ons is the next area, shown at once.
        assertThat(step(Key.DirectionDown).label()).isEqualTo("Add-ons")
        waitFor("Installed add-ons", 10_000)
        compose.waitUntil(15_000) { shown("1 Movies row") && shown("1 TV Shows row") } // what each one adds, from its manifest
        Thread.sleep(600); compose.waitForIdle()
        shot("12d-settings-addons")
        // Each add-on's catalogs are its rows, on their own tab.
        assertThat(shown("Featured films")).isTrue()
        assertThat(shown("Featured shows")).isTrue()
        assertThat(shown("Row on Movies")).isTrue()
        assertThat(shown("Row on TV Shows")).isTrue()
        // Into the area with the remote: the first line is its actions, the install button first.
        assertThat(step(Key.DirectionRight).label()).isEqualTo("Install an add-on")

        // Which links play: cycles provider first → add-ons first → only provider → only add-ons, stored at once.
        scrollToText("Play films and episodes from")
        compose.onAllNodesWithText("Play films and episodes from").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        for (i in 1..10) { Thread.sleep(300); compose.waitForIdle() } // the write runs on the main looper
        compose.waitUntil(5_000) { runBlocking { settings.vodLinks.first() } == com.magstrem.core.model.VodLinks.ADDONS_FIRST }
        waitFor("Both, add-on links first", 5_000)

        // Order of sources: the shows add-on moved to the top of the order is first on TV Shows' panel.
        scrollToText("Order of sources on Movies and TV Shows")
        Thread.sleep(400); compose.waitForIdle()
        shot("12e-settings-addons-order")
        val before = runBlocking { settings.sourceOrder.first() }
        compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Demo Shows", substring = true) and androidx.compose.ui.test.hasText(".", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        repeat(3) {
            // "Up" beside the shows add-on's line in the order list (each line is "n.  Name").
            val lines = compose.onAllNodesWithText(".  ", substring = true).fetchSemanticsNodes().map { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString { t -> t.text } }
            val at = lines.indexOfFirst { it.endsWith("Demo Shows") }
            if (at > 0) {
                compose.onAllNodesWithText("Up")[at].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
                for (i in 1..6) { Thread.sleep(300); compose.waitForIdle() }
            }
        }
        compose.waitUntil(5_000) { runBlocking { settings.sourceOrder.first() }.firstOrNull() == shows }
        assertWithMessage("order before: $before").that(runBlocking { settings.sourceOrder.first() }.first()).isEqualTo(shows)
        railTo("TV Shows")
        waitFor("The Lighthouse Keepers", 20_000)
        // The tab lists only sources with shows: the films-only add-on is not offered there.
        compose.waitUntil(10_000) { shown("Demo Shows") }
        assertThat(compose.onAllNodesWithText("Demo Films").fetchSemanticsNodes()).isEmpty()
        railTo("Movies")
        waitFor("Featured films", 20_000)
        assertThat(compose.onAllNodesWithText("Demo Shows").fetchSemanticsNodes()).isEmpty()
        runBlocking { settings.setSourceOrder(emptyList()); settings.setVodLinks(com.magstrem.core.model.VodLinks.PROVIDER_FIRST) }
    }

    @Test fun `movies - the poster wall keeps the focused row's titles in sight, and search finds films`() {
        seed()
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Featured films", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        // Down the glass panel to the collection, as on the remote.
        compose.waitUntil(10_000) { focused().contains("Search") } // the tab opens on its group panel
        repeat(6) { if (!focused().contains("Featured films")) step(Key.DirectionDown) }
        assertThat(focused()).contains("Featured films")
        press(Key.DirectionCenter)
        waitFor("Tears of Steel", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        val firstRowTop = step(Key.DirectionRight).boundsInRoot.top // into the wall
        val movedDown = step(Key.DirectionDown).boundsInRoot.top > firstRowTop + 20f // the next row, when the wall has one
        Thread.sleep(900); compose.waitForIdle()
        shot("09d-movies-wall")
        // The focused poster's title is on screen, whole, not under the bottom edge.
        val title = focusedNode().label().substringAfterLast(", ").ifBlank { focusedNode().label() }
        val shownTitle = compose.onAllNodesWithText(title, substring = true).fetchSemanticsNodes()
            .map { it.boundsInRoot }.firstOrNull { it.height > 0 }
        if (shownTitle != null) assertThat(shownTitle.bottom).isAtMost(compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom)
        // The row above has scrolled away whole: no caption of it is left over the focused row (a short wall too).
        // (Six demo films fit one row once the rail hides; then there is no row below and nothing to check.)
        if (movedDown) {
            val strays = compose.onAllNodesWithText("Tears of Steel").fetchSemanticsNodes().filter { it.boundsInRoot.height > 0 }
            assertThat(strays).isEmpty()
        }
        // Search in the tab: the field takes the cursor, typing finds films, only films.
        step(Key.DirectionLeft) // back to the group panel
        repeat(12) { if (!focused().contains("Search")) step(Key.DirectionUp) }
        assertThat(focused()).contains("Search")
        press(Key.DirectionCenter)
        waitFor("Search movies", 10_000)
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("tears")
        waitFor("found for", 20_000)
        waitFor("Tears of Steel", 10_000)
        Thread.sleep(800); compose.waitForIdle()
        shot("09e-movies-search")
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("zzzz-nothing")
        waitFor("Nothing found", 20_000)
    }

    @Test fun `tv shows - a series becomes a 24-7 channel from its title page`() {
        seed()
        runBlocking { mediaSources.addAddon(server.url("/shows/manifest.json").toString()) }
        waitFor("Live now", 20_000)
        open("TV Shows")
        waitFor("The Lighthouse Keepers", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        waitFor("From Demo Shows", 20_000) // the row itself, not the side panel's collection of the same name
        step(Key.DirectionRight)
        step(Key.DirectionDown)
        press(Key.DirectionCenter)
        waitFor("Season 2", 20_000)
        waitFor("24/7 channel", 10_000)
        Thread.sleep(600); compose.waitForIdle()
        // From Play along the hero's buttons to 24/7 channel, as on the remote.
        compose.waitUntil(10_000) { focused().contains("Play S1 E1") }
        step(Key.DirectionRight) // Sources
        assertThat(step(Key.DirectionRight).label()).contains("My list")
        assertThat(step(Key.DirectionRight).label()).contains("24/7 channel")
        press(Key.DirectionCenter)
        waitFor("In order from S1 E1", 10_000)
        compose.waitUntil(5_000) { focused().contains("In order from S1 E1") } // the panel takes the cursor
        shot("10c-series-channel-ask")
        press(Key.DirectionCenter)
        waitFor("Channel made", 20_000)
        // The first episode is on from the moment the channel is made.
        assertThat(compose.onAllNodesWithText("On now: S1 E1", substring = true).fetchSemanticsNodes()).isNotEmpty()
        compose.waitUntil(5_000) { focused().contains("Watch now") }
        shot("10d-series-channel-made")
        val made = runBlocking { customTv.observe().first() }
        assertThat(made.map { it.name }).contains("The Lighthouse Keepers 24/7")
        step(Key.DirectionRight)
        press(Key.DirectionCenter) // Done
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Channel made").fetchSemanticsNodes().isEmpty() }
        runBlocking { made.forEach { customTv.delete(it.id) } }
    }

    /**
     * Programme colours: off by default; Customise guide turns them on and shows what each colour means; the guide's
     * programmes then carry their kind (from the guide's categories, else the channel's group), said to accessibility
     * services and drawn as a faint tint with a stronger edge in the kind's colour.
     */
    @Test fun `guide colours - programmes softly coloured by kind, turned on in Customise guide, with a legend`() {
        seed()
        try {
            waitFor("Live now", 20_000)
            open("Live guide")
            waitFor("Live TV", 20_000)
            Thread.sleep(1200); compose.waitForIdle()
            fun kind(k: String) = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, k)).fetchSemanticsNodes()
            check(kind("Sport").isEmpty() && kind("News").isEmpty()) { "programmes should not be coloured until the option is on" }

            // Groups, up to Customise guide, OK.
            repeat(4) { if (!focused().startsWith("All channels")) press(Key.DirectionLeft) }
            var ups = 0
            while (!focused().startsWith("Customise guide") && ups++ < 10) press(Key.DirectionUp)
            check(focused().startsWith("Customise guide")) { "should reach Customise guide, got ${focused()}" }
            press(Key.DirectionCenter)
            waitFor("Guide appearance", 10_000)
            scrollToText("Colour programmes by type")
            activate("Colour programmes by type")
            // The legend: every kind, by name.
            for (label in com.magstrem.core.model.ProgrammeType.entries.map { it.label }) waitFor(label, 5_000)
            Thread.sleep(400); compose.waitForIdle()
            shot("03s-guide-colours-setting")

            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitFor("Live TV", 10_000)
            Thread.sleep(1000); compose.waitForIdle()
            // The demo's groups are Sports, News, Movies, Kids and Entertainment; its games also carry the category Sports.
            // What is drawn: the edge at a programme's left is in its kind's colour (green for sport, blue for news).
            val density = compose.density.density
            fun edge(k: String): Int {
                val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
                val n = kind(k).first { it.boundsInRoot.width > 60f && it.boundsInRoot.left >= 0f && it.boundsInRoot.bottom <= bmp.height }
                val b = n.boundsInRoot
                return bmp.getPixel((b.left + 4.5f * density).toInt(), b.center.y.toInt())
            }
            fun red(c: Int) = android.graphics.Color.red(c)
            fun green(c: Int) = android.graphics.Color.green(c)
            fun blue(c: Int) = android.graphics.Color.blue(c)
            check(kind("Sport").isNotEmpty()) { "the sports channels at the top should be coloured" }
            shot("03t-guide-colours")
            val sport = edge("Sport")
            check(green(sport) > red(sport) + 40 && green(sport) > blue(sport)) { "a sport programme's edge should be green, was #${Integer.toHexString(sport)}" }

            // Down the channels: the demo's other groups (News, Movies, Kids, Entertainment) give the other kinds.
            if (focused().startsWith("Customise guide")) { press(Key.DirectionRight); Thread.sleep(400); compose.waitForIdle() }
            val seen = mutableSetOf<String>()
            var news: Int? = null
            var downs = 0
            while (seen.size < 5 && downs++ < 30) {
                for (k in listOf("Sport", "News", "Films", "Kids", "Shows")) if (kind(k).isNotEmpty()) seen += k
                if (news == null && kind("News").isNotEmpty()) news = edge("News")
                press(Key.DirectionDown)
                Thread.sleep(150); compose.waitForIdle()
            }
            check(seen.size == 5) { "every kind in the demo should be coloured, saw $seen" }
            shot("03u-guide-colours-lower")
            val n = checkNotNull(news)
            check(blue(n) > red(n) + 40 && blue(n) > green(n)) { "a news programme's edge should be blue, was #${Integer.toHexString(n)}" }
        } finally {
            // The settings store outlives a test.
            offMain { settings.setGuideLook(com.magstrem.core.model.GuideLook()) }
        }
    }

    /**
     * The score ticker's options: hidden over a channel unless asked; then shown over it at the place chosen, stepping
     * aside for the player's controls; see-through; the guide keeps clear of it at the top as at the bottom.
     */
    @Test fun `ticker - over a live channel when asked, at the top or a corner, see-through, out of the way of the controls`() {
        seed()
        try {
            waitFor("Live now", 20_000)
            fun label() = compose.onAllNodesWithText("Latest scores").fetchSemanticsNodes()
            compose.waitUntil(20_000) { label().isNotEmpty() } // on Home, as before
            runBlocking { settings.setTickerLook(com.magstrem.core.model.TickerLook(opacity = com.magstrem.core.model.TickerOpacity.LOW, position = com.magstrem.core.model.TickerPosition.TOP)) }
            open("Live guide")
            waitFor("Live TV", 20_000)
            Thread.sleep(1200); compose.waitForIdle()
            // At the top, and the guide starts below it.
            compose.waitUntil(10_000) { label().isNotEmpty() && label().first().boundsInRoot.top < 60f }
            val tickerBottom = label().first().boundsInRoot.bottom
            val header = compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().first().boundsInRoot
            check(header.top >= tickerBottom) { "the guide should start below a ticker at the top: header at ${header.top}, ticker ends at $tickerBottom" }
            shot("50-ticker-top-guide")

            // Full screen: no ticker until it is asked for over channels.
            okFullScreen()
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Live TV").fetchSemanticsNodes().isEmpty() }
            Thread.sleep(1500); compose.waitForIdle()
            check(label().isEmpty()) { "the ticker should stay off over a channel unless asked" }
            offMain { settings.setTickerLook(com.magstrem.core.model.TickerLook(opacity = com.magstrem.core.model.TickerOpacity.LOW, position = com.magstrem.core.model.TickerPosition.TOP, overChannels = true)) }
            compose.waitUntil(10_000) { label().isNotEmpty() }
            check(label().first().boundsInRoot.top < 60f) { "over the channel, at the top: ${label().first().boundsInRoot}" }
            shot("51-ticker-over-channel-top")

            // The player's controls: the ticker steps aside, and comes back when they close.
            press(Key.DirectionRight)
            compose.waitUntil(5_000) { label().isEmpty() }
            press(Key.Back)
            compose.waitUntil(15_000) { label().isNotEmpty() }

            // In the bottom right corner: a shorter box on the right, above the bottom edge.
            offMain { settings.setTickerLook(com.magstrem.core.model.TickerLook(opacity = com.magstrem.core.model.TickerOpacity.MEDIUM, position = com.magstrem.core.model.TickerPosition.BOTTOM_RIGHT, overChannels = true)) }
            compose.waitUntil(5_000) { label().isNotEmpty() && label().first().boundsInRoot.left > 960f }
            val b = label().first().boundsInRoot
            check(b.bottom < 1080f - 10f && b.top > 900f) { "a corner ticker sits at the bottom, inside the edge: $b" }
            shot("52-ticker-over-channel-corner")
        } finally {
            // The settings store outlives a test.
            offMain { settings.setTickerLook(com.magstrem.core.model.TickerLook()) }
        }
    }

    /**
     * The whole screen width (the default): Home's rows keep only a small edge and the guide runs to both sides of the
     * TV. The switch in Appearance & themes brings back the margins, for TVs that crop the picture's edges.
     */
    @Test fun `whole width - screens run to the sides by default, the margins come back with the switch off`() {
        seed()
        try {
            waitFor("Live now", 20_000)
            Thread.sleep(1200); compose.waitForIdle()
            val dp = compose.density.density * com.magstrem.core.model.ScreenDensity.STANDARD.scale // pixels per dp
            fun homeEdge(): Float {
                step(Key.DirectionDown) // into the first shelf
                return line(focusedNode()).first().boundsInRoot.left
            }
            fun guideEdges(): Pair<Float, Float> {
                waitFor("Live TV", 20_000)
                Thread.sleep(1200); compose.waitForIdle()
                val picture = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("guide-picture")).fetchSemanticsNodes().first().boundsInRoot
                val right = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Focused)).fetchSemanticsNodes()
                    .filter { it.boundsInRoot.width > 1f && it.boundsInRoot.top > picture.bottom }.maxOf { it.boundsInRoot.right }
                return picture.left to right
            }
            check(com.magstrem.core.designsystem.ScreenEdges.fullWidth) { "the whole width is the default" }
            val wideHome = homeEdge()
            check(wideHome < 16f * dp) { "Home's first card should start at the small edge, at $wideHome px" }
            shot("53-whole-width-home")
            open("Live guide")
            val (wideLeft, wideRight) = guideEdges()
            check(wideLeft < 2f * dp) { "the guide should start at the screen's left edge, at $wideLeft px" }
            check(wideRight > 1920f - 4f * dp) { "the guide should reach the screen's right edge, ends at $wideRight px" }
            shot("54-whole-width-guide")
            for ((section, name) in listOf("Movies" to "54c-whole-width-movies", "Sports" to "54d-whole-width-sports", "Search" to "54e-whole-width-search")) {
                open(section)
                Thread.sleep(1500); compose.waitForIdle()
                shot(name)
            }

            // Settings → Appearance & themes → the switch.
            open("Sources & settings")
            Thread.sleep(800); compose.waitForIdle()
            shot("54b-whole-width-settings")
            compose.onAllNodesWithText("Appearance & themes").onFirst().requestFocus()
            compose.waitForIdle()
            scrollToText("Use the whole screen width")
            activate("Use the whole screen width")
            compose.waitUntil(5_000) { !com.magstrem.core.designsystem.ScreenEdges.fullWidth }
            assertWithMessage("stored").that(offMain { settings.current().appearance.fullWidth }).isFalse()
            Thread.sleep(500); compose.waitForIdle()
            shot("55-whole-width-switch-off")

            // The margins are back: Home's rows start well in from the edge, and the guide stops short of both sides.
            open("Home")
            Thread.sleep(1200); compose.waitForIdle()
            val safeHome = homeEdge()
            check(safeHome > 48f * dp) { "with the switch off Home's rows keep the margin, first card at $safeHome px" }
            open("Live guide")
            val (safeLeft, safeRight) = guideEdges()
            check(safeLeft > 30f * dp && safeRight < 1920f - 40f * dp) { "with the switch off the guide keeps the margins: $safeLeft to $safeRight px" }
            shot("56-margins-guide")
        } finally {
            // The settings store outlives a test. Written off the main thread: a settings read the app started there
            // holds the store until that thread runs again (a stall seen on the CI machine).
            offMain { settings.setAppearance(com.magstrem.core.model.AppearanceSettings.Default) }
        }
    }

    /**
     * The side menu opens as a panel over the screen: every section with its icon and name, the one under the remote
     * filled. It starts on the section on screen; Right closes it and returns to the screen.
     */
    @Test fun `side menu - Left opens a panel with every section named, Right returns to the screen`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        val dp = compose.density.density * com.magstrem.core.model.ScreenDensity.STANDARD.scale
        var guard = 0
        while (!isRailItem(focusedNode()) && guard++ < 8) { press(Key.DirectionLeft); Thread.sleep(200); compose.waitForIdle() }
        val item = focusedNode()
        check(isRailItem(item)) { "Left should reach the side menu, got ${focused()}" }
        assertWithMessage("the menu opens on the section on screen").that(item.label()).isEqualTo("Live guide")
        // A panel row wide enough for the name beside the icon, every section listed.
        assertWithMessage("menu row width ${item.boundsInRoot.width}").that(item.boundsInRoot.width).isGreaterThan(180f * dp)
        val rows = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Focused)).fetchSemanticsNodes().filter { isRailItem(it) }
        assertWithMessage("menu rows: ${rows.map { it.label() }}").that(rows.map { it.label() }).containsAtLeastElementsIn(rail)
        assertWithMessage("rows fully on screen").that(rows.all { it.boundsInRoot.left >= 0f && it.boundsInRoot.top >= 0f && it.boundsInRoot.bottom <= 1080f }).isTrue()
        Thread.sleep(400); compose.waitForIdle()
        shot("57-side-menu-open")
        press(Key.DirectionDown)
        Thread.sleep(300); compose.waitForIdle()
        assertThat(focusedNode().label()).isEqualTo("Catch-up")
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        Thread.sleep(500); compose.waitForIdle()
        check(!isRailItem(focusedNode())) { "Right should return to the screen, got ${focused()}" }
        waitFor("Live TV")
    }

    /** Exit is the menu's last row, under the sections and a line, fully on screen; it reads in every theme; OK closes the app. */
    @Test fun `side menu - Exit is the last row, reads in every theme, and OK closes the app`() {
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        var guard = 0
        while (!isRailItem(focusedNode()) && guard++ < 8) { press(Key.DirectionLeft); Thread.sleep(200); compose.waitForIdle() }
        check(isRailItem(focusedNode())) { "Left should reach the side menu, got ${focused()}" }
        val exitFocused = androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription("Exit")
        repeat(rail.size + 2) {
            if (compose.onAllNodes(exitFocused).fetchSemanticsNodes().isEmpty()) { press(Key.DirectionDown); Thread.sleep(150); compose.waitForIdle() }
        }
        val exit = compose.onAllNodes(exitFocused).fetchSemanticsNodes().singleOrNull()
        checkNotNull(exit) { "Down from the last section should reach Exit, got ${focused()}" }
        val settingsRow = compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Sources & settings")).fetchSemanticsNodes().first()
        assertWithMessage("Exit under the last section").that(exit.boundsInRoot.top).isGreaterThan(settingsRow.boundsInRoot.bottom)
        assertWithMessage("Exit fully on screen: ${exit.boundsInRoot}").that(exit.boundsInRoot.bottom).isAtMost(1080f)
        // Down stops on Exit (nothing below it).
        press(Key.DirectionDown)
        Thread.sleep(200); compose.waitForIdle()
        assertThat(compose.onAllNodes(exitFocused).fetchSemanticsNodes()).isNotEmpty()
        for (id in listOf("lumen", "midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            val label = compose.onNode(exitFocused).captureToImage().asAndroidBitmap()
            assertWithMessage("$id: the menu's Exit label should read against the panel").that(textContrast(label)).isGreaterThan(0.4f)
            shot(if (id == "lumen") "57b-side-menu-exit" else "57b-side-menu-exit-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(300); compose.waitForIdle()
        assertThat(compose.activity.isFinishing).isFalse()
        press(Key.DirectionCenter)
        assertWithMessage("OK on Exit closes the app").that(compose.activity.isFinishing).isTrue()
    }

    /**
     * Pictures for sharing the app (a post, the README): the demo with made-up channel names (see [DemoContent.promo]).
     * Skipped unless MAGSTREM_PROMO=1: it walks screens the other tests already check and only takes pictures.
     */
    @Test fun `promo pictures - home, guide, side menu, sports hub, match centre and films with made-up channel names`() {
        org.junit.Assume.assumeTrue("promo pictures only on request", System.getenv("MAGSTREM_PROMO") == "1")
        DemoContent.promo = true
        try {
            seed()
            waitFor("Live now", 20_000)
            Thread.sleep(1500); compose.waitForIdle()
            shot("promo-01-home")

            open("Live guide")
            waitFor("Live TV", 20_000)
            offMain { settings.setGuideLook(com.magstrem.core.model.GuideLook(typeColours = true)) }
            Thread.sleep(1500); compose.waitForIdle()
            shot("promo-02-guide")
            // Further down: the other kinds of programme, each in its own colour.
            press(Key.DirectionDown, 8)
            Thread.sleep(1200); compose.waitForIdle()
            shot("promo-02b-guide-mixed")
            press(Key.DirectionUp, 8)
            Thread.sleep(800); compose.waitForIdle()

            var guard = 0
            while (!isRailItem(focusedNode()) && guard++ < 8) { press(Key.DirectionLeft); Thread.sleep(200); compose.waitForIdle() }
            Thread.sleep(400); compose.waitForIdle()
            shot("promo-03-side-menu")
            press(Key.DirectionRight)
            Thread.sleep(400); compose.waitForIdle()

            DemoContent.serveLive = true
            open("Sports")
            waitFor("Hub", 20_000)
            fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
            compose.waitUntil(90_000) { shown("Playing above") }
            Thread.sleep(1500); compose.waitForIdle()
            shot("promo-04-sports-hub")
            compose.onNodeWithContentDescription("Scoreboard").requestFocus()
            press(Key.DirectionCenter)
            waitFor("Team stats", 20_000)
            Thread.sleep(800); compose.waitForIdle()
            shot("promo-05-match-centre")
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            DemoContent.serveLive = false

            open("Movies")
            waitFor("Sintel", 20_000)
            Thread.sleep(1500); compose.waitForIdle()
            shot("promo-06-movies")
        } finally {
            DemoContent.promo = false
            offMain { settings.setGuideLook(com.magstrem.core.model.GuideLook()) }
        }
    }

    /**
     * A settings write while a channel plays: run off the test's main thread, and the main thread kept running while it
     * is waited for. A settings read the app started on the main thread can hold the store until the main thread runs
     * again; blocking it (runBlocking) or waiting without running it deadlocks the test (never the app, whose main
     * thread never stops).
     */
    private fun <T> offMain(work: suspend () -> T): T {
        val box = java.util.concurrent.atomic.AtomicReference<Result<T>?>(null)
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { box.set(runCatching { work() }) }
        try {
            // A bounded number of main-thread tasks per check: idle() would run forever if a task keeps posting itself
            // (playback is running), and nothing could interrupt it.
            val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            compose.waitUntil(10_000) {
                repeat(50) { if (!main.isIdle) main.runOneTask() }
                box.get() != null
            }
        } finally { job.cancel() }
        return box.get()!!.getOrThrow()
    }

    /** A held key as the remote sends it: one press, [repeats] repeated presses, then the release. */
    private fun hold(key: Key, repeats: Int, firstPressToo: Boolean = true) {
        val code = key.nativeKeyCode
        fun send(action: Int, repeat: Int) {
            compose.onRoot().performKeyPress(androidx.compose.ui.input.key.KeyEvent(android.view.KeyEvent(0L, 0L, action, code, repeat)))
            compose.waitForIdle()
        }
        if (firstPressToo) send(android.view.KeyEvent.ACTION_DOWN, 0)
        for (r in 1..repeats) send(android.view.KeyEvent.ACTION_DOWN, r)
        send(android.view.KeyEvent.ACTION_UP, 0)
        Thread.sleep(300); compose.waitForIdle()
    }

    /**
     * A held arrow walks through a panel but never out of it (HeldKeys): the guide's groups, the guide's grid and
     * both halves of Settings keep the cursor while the key repeats, and a fresh press still crosses as before.
     */
    @Test fun `held arrows - stay inside the guide's groups and grid and the Settings panes, a fresh press crosses`() {
        seed()
        waitFor("Live now", 20_000)
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        repeat(4) { if (!focused().startsWith("All channels")) press(Key.DirectionLeft) }
        Thread.sleep(500); compose.waitForIdle()
        check(focused().startsWith("All channels")) { "should start on the groups, got ${focused()}" }

        // On the groups, a held Right (a hold that began in the menu) and a held Left stay on the groups.
        hold(Key.DirectionRight, 4, firstPressToo = false)
        check(focused().startsWith("All channels")) { "a held Right must not leave the groups, got ${focused()}" }
        hold(Key.DirectionLeft, 4, firstPressToo = false)
        check(focused().startsWith("All channels")) { "a held Left must not open the menu, got ${focused()}" }

        // A fresh Right reaches the channels; two more go to later programmes.
        press(Key.DirectionRight)
        Thread.sleep(400); compose.waitForIdle()
        check(!focused().startsWith("All channels")) { "a fresh Right should reach the channels, got ${focused()}" }
        press(Key.DirectionRight, 2)
        Thread.sleep(300); compose.waitForIdle()
        // Holding Left walks back to now and stops there: neither the groups nor the menu.
        hold(Key.DirectionLeft, 8)
        val onNow = focused()
        check(!onNow.startsWith("All channels") && !onNow.contains("Live guide")) { "a held Left must stop in the grid, got $onNow" }
        // Let go and press again: the groups.
        press(Key.DirectionLeft)
        Thread.sleep(500); compose.waitForIdle()
        check(focused().startsWith("All channels")) { "a fresh Left from now should reach the groups, got ${focused()}" }
        shot("03r-guide-held-left-stops")

        // Settings: the cursor arrives on the list of areas.
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        assertThat(focusedNode().label()).isEqualTo("Playlists & sources")
        // Held Right or Left on the areas stays there (no pane, no menu).
        hold(Key.DirectionRight, 4, firstPressToo = false)
        assertThat(focusedNode().label()).isEqualTo("Playlists & sources")
        hold(Key.DirectionLeft, 4, firstPressToo = false)
        assertThat(focusedNode().label()).isEqualTo("Playlists & sources")
        // A fresh Right enters the pane; walk to the playlist row's own buttons.
        step(Key.DirectionRight)
        var guard = 0
        while (!focusedNode().label().startsWith("Demo IPTV,") && guard++ < 14) step(Key.DirectionDown)
        assertThat(step(Key.DirectionDown).label()).isEqualTo("Refresh")
        assertThat(step(Key.DirectionRight).label()).startsWith("Auto-refresh: ")
        // A held Left walks back along the row and stops at its start, inside the pane.
        hold(Key.DirectionLeft, 5)
        assertThat(focusedNode().label()).isEqualTo("Refresh")
        // On a whole-width line (the playlist itself), a held Left stays too.
        assertThat(step(Key.DirectionUp).label()).startsWith("Demo IPTV,")
        hold(Key.DirectionLeft, 3, firstPressToo = false)
        assertThat(focusedNode().label()).startsWith("Demo IPTV,")
        // A fresh Left goes back to the areas, as before.
        assertThat(step(Key.DirectionLeft).label()).isEqualTo("Playlists & sources")
    }

    @Test fun `d-pad - live guide, on demand and settings`() {
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(1000); compose.waitForIdle()

        // Live guide: moving over a category shows its channels in the grid; the cursor stays on the categories.
        open("Live guide")
        waitFor("Live TV", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        fun shown(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        assertThat(shown("ESPN")).isTrue()
        repeat(4) { if (!focused().startsWith("All channels")) press(Key.DirectionLeft) }
        Thread.sleep(500); compose.waitForIdle()
        assertThat(focused()).startsWith("All channels")
        var downs = 0
        while (!focused().startsWith("News") && downs++ < 8) press(Key.DirectionDown)
        assertThat(focused()).startsWith("News")
        compose.waitUntil(5_000) { shown("CNN") && !shown("ESPN") }
        assertThat(focused()).startsWith("News")
        // Nothing plays while browsing: the guide's picture window stays empty until something was watched full screen.
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Playing in the preview")).fetchSemanticsNodes()).isEmpty()
        // Back up to All channels brings every channel back.
        while (!focused().startsWith("All channels") && downs-- > -8) press(Key.DirectionUp)
        runCatching { compose.waitUntil(5_000) { shown("ESPN") } }.onFailure { throw AssertionError("All channels did not come back. Focused: ${focused()}, CNN shown: ${shown("CNN")}", it) }
        // The channel menu of the old Live TV screen lives in the guide's details panel (Menu, or OK on a later show).
        press(Key.DirectionRight)
        Thread.sleep(500); compose.waitForIdle()
        // Channel Down turns a page of channels and stops on the last one, however few are left; Channel Up comes
        // back to the first.
        // The guide's cursor is the selected cell (the grid itself holds focus); the category stays selected too.
        fun texts(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } + n.children.flatMap(::texts)
        fun cursor() = compose.onAllNodes(androidx.compose.ui.test.isSelected(), useUnmergedTree = true).fetchSemanticsNodes()
            .joinToString(" | ") { texts(it).joinToString(", ") }
        val firstRow = cursor()
        repeat(4) { press(Key.ChannelDown); Thread.sleep(200); compose.waitForIdle() }
        val lastRow = cursor()
        assertWithMessage("Channel Down should move down the guide").that(lastRow).isNotEqualTo(firstRow)
        // ...to the last channel of All channels, even with less than a page left.
        assertWithMessage("Channel Down should reach the last channel").that(lastRow).contains(DemoContent.channels.last().name)
        press(Key.ChannelDown); Thread.sleep(200); compose.waitForIdle()
        assertWithMessage("Channel Down on the last page should stop on the last channel").that(cursor()).isEqualTo(lastRow)
        repeat(4) { press(Key.ChannelUp); Thread.sleep(200); compose.waitForIdle() }
        assertWithMessage("Channel Up should come back to the first channel").that(cursor()).isEqualTo(firstRow)
        press(Key.Menu)
        compose.waitUntil(5_000) { shown("Hide channel") }
        assertThat(shown("Assign guide data")).isTrue()
        assertThat(shown("Add to Favourites") || shown("Remove from Favourites")).isTrue()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { !shown("Hide channel") }

        // Movies opens on its browse page: Right reaches the hero's buttons, Down the first shelf, whose
        // posters move one per press; a shelf left and come back to remembers its poster.
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(1500); compose.waitForIdle()
        val heroButton = step(Key.DirectionRight)
        assertThat(heroButton.label()).containsMatch("Play|Resume|Episodes")
        val card = step(Key.DirectionDown)
        assertFirstOfLine(card, "first shelf")
        val second = step(Key.DirectionRight)
        assertThat(second.label()).isNotEqualTo(card.label())
        val below = step(Key.DirectionDown)
        if (below.boundsInRoot.top > second.boundsInRoot.top) {
            assertThat(step(Key.DirectionUp).label()).isEqualTo(second.label())
        }
        assertThat(step(Key.DirectionUp).label()).containsMatch("Play|Resume|Episodes") // back up to the hero
        // A collection's wall: the poster wall keeps its column going down and stops at the end of a line.
        compose.onAllNodes(androidx.compose.ui.test.hasText("Demo Films") and androidx.compose.ui.test.hasText("Add-on", substring = true)).onFirst().requestFocus()
        press(Key.DirectionCenter)
        waitFor("Featured films", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        val poster = step(Key.DirectionRight)
        assertFirstOfLine(poster, "poster wall")
        val perLine = line(poster).size
        assertThat(perLine).isAtLeast(3)
        val posters = mutableListOf(poster.label())
        repeat(perLine - 1) { posters += step(Key.DirectionRight).label() }
        assertThat(posters.toSet()).hasSize(perLine)
        assertThat(step(Key.DirectionRight).label()).isEqualTo(posters.last())

        // Settings: Down from a playlist goes to its own first button, then on to the next line's first button.
        open("Sources & settings")
        Thread.sleep(800); compose.waitForIdle()
        // Two panes: the cursor arrives on the settings rail, showing "Playlists & sources"; Right enters it.
        assertThat(focusedNode().label()).isEqualTo("Playlists & sources")
        shot("12-settings")
        step(Key.DirectionRight)
        var guard = 0
        while (!focusedNode().label().startsWith("Demo IPTV,") && guard++ < 14) assertFirstOfLine(step(Key.DirectionDown), "settings line")
        assertThat(focusedNode().label()).startsWith("Demo IPTV,")
        assertThat(step(Key.DirectionDown).label()).isEqualTo("Refresh")
        assertThat(step(Key.DirectionRight).label()).startsWith("Auto-refresh: ") // the playlist's own refresh interval
        assertThat(step(Key.DirectionRight).label()).isEqualTo("Backup servers")
        assertThat(step(Key.DirectionRight).label()).isEqualTo("Delete")
        assertThat(step(Key.DirectionRight).label()).isEqualTo("Delete")
        assertThat(step(Key.DirectionDown).label()).isEqualTo("Add M3U playlist")
        assertThat(step(Key.DirectionUp).label()).isEqualTo("Delete") // the row remembers where it was left
        assertThat(step(Key.DirectionUp).label()).startsWith("Demo IPTV,")
        // Left from the pane goes back to the rail on the area being shown; Down shows the next area at once.
        assertThat(step(Key.DirectionLeft).label()).isEqualTo("Playlists & sources")
        assertThat(step(Key.DirectionDown).label()).isEqualTo("Add-ons") // its own area, right under the playlists
        assertThat(step(Key.DirectionDown).label()).isEqualTo("EPG & guide")
        scrollToText("Guide time correction")
        assertThat(step(Key.DirectionDown).label()).isEqualTo("Player & buffering")
        scrollToText("Tunnelled playback")
        Thread.sleep(400); compose.waitForIdle()
        shot("12b-settings-player")

        // UI & on-screen display → Artwork & catalog enhancements → SpatialPosters: the tile opens its own screen.
        guard = 0
        while (focusedNode().label() != "UI & on-screen display" && guard++ < 6) step(Key.DirectionDown)
        assertThat(focusedNode().label()).isEqualTo("UI & on-screen display")
        step(Key.DirectionRight)
        guard = 0
        while (!focusedNode().label().startsWith("SpatialPosters artwork") && guard++ < 20) step(Key.DirectionDown)
        assertThat(focusedNode().label()).startsWith("SpatialPosters artwork")
        assertThat(focusedNode().label()).contains("Not set up")
        press(Key.DirectionCenter)
        waitFor("Enable dynamic SpatialPosters artwork", 5_000)
        Thread.sleep(400); compose.waitForIdle()
        compose.onNodeWithTag("spatial-status").assertExists()
        shot("12c-spatial-posters")
    }

    @Test fun `movies - Discover by mood - moving along the moods changes the titles below, the quick menu gives the cursor back, a title and back keeps the mood, in every theme`() {
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        val moods = listOf("Mind-bending", "Short on time")
        seed()
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(1200); compose.waitForIdle()
        step(Key.DirectionRight) // the hero's buttons
        // Down, shelf by shelf, to the moods (the demo films make two: Mind-bending from their genres, Short on time from their runtimes).
        var guard = 0
        while (moods.none { focusedNode().label() == it } && guard++ < 12) step(Key.DirectionDown)
        assertThat(focusedNode().label()).isEqualTo("Mind-bending")
        waitFor("Discover by mood")
        assertThat(shown("From your sources' genres")).isTrue()
        // Mind-bending: Sintel (fantasy), Tears of Steel and Metropolis (science fiction), Charade (mystery); never Nosferatu.
        fun row() = compose.onAllNodes(androidx.compose.ui.test.hasText("Charade", substring = true)).fetchSemanticsNodes().size
        assertThat(row()).isAtLeast(1)
        // Right moves to the next mood and shows its titles at once, no OK needed.
        assertThat(step(Key.DirectionRight).label()).isEqualTo("Short on time")
        waitFor("95 minutes or less, from your sources", 5_000)
        shot("70a-mood")
        for (id in listOf("midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            shot("70a-mood-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(300); compose.waitForIdle()
        // Down into the mood's titles: films of 95 minutes or less (Nosferatu, 94, is one; Metropolis, 153, is not).
        val poster = step(Key.DirectionDown).label()
        assertThat(listOf("Sintel", "Tears of Steel", "Big Buck Bunny", "Nosferatu").any { poster.contains(it) }).isTrue()
        // Focus audit of the quick menu opened here: it keeps the cursor in all four directions, Back gives it back to the card.
        press(Key.Menu)
        waitFor("Add to My list", 10_000)
        compose.waitUntil(5_000) { focused().startsWith("Add to My list") }
        press(Key.DirectionLeft); press(Key.DirectionRight); press(Key.DirectionUp)
        assertThat(focused()).startsWith("Add to My list")
        press(Key.DirectionDown, 5)
        assertThat(focused()).startsWith("Details")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { !shown("Add to My list") && runCatching { focusedNode().label() == poster }.getOrDefault(false) }
        assertThat(shown("95 minutes or less, from your sources")).isTrue()
        // Up goes back to the mood picked, not the first one; Down returns to the poster.
        assertThat(step(Key.DirectionUp).label()).isEqualTo("Short on time")
        assertThat(step(Key.DirectionDown).label()).isEqualTo(poster)
        // A title and back: the same mood, the cursor on the poster opened.
        press(Key.DirectionCenter)
        waitFor("Play", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        runCatching { compose.waitUntil(15_000) { runCatching { focusedNode().label() == poster }.getOrDefault(false) } }.onFailure {
            System.err.println("MOOD BACK focused=${focused()} poster=$poster"); shot("zz-mood-back"); throw it
        }
        assertThat(shown("95 minutes or less, from your sources")).isTrue()
    }

    @Test fun `phone - Phone and web setup offers Keep my phone connected, off by first, in every theme, and it is saved`() {
        seed()
        waitFor("Live now", 20_000)
        open("Sources & settings")
        Thread.sleep(600); compose.waitForIdle()
        step(Key.DirectionRight)
        scrollToText("Phone & web setup")
        activate("Phone & web setup")
        waitFor("Keep my phone connected", 10_000)
        waitFor("Phones disconnect when you leave this screen", 5_000)
        assertThat(runBlocking { settings.settings.first() }.phoneRemote).isFalse()
        Thread.sleep(600); compose.waitForIdle()
        shot("71a-phone-setup")
        for (id in listOf("midnight_blue", "classic_teal", "oled_black", "amber_warmth", "matrix_green")) {
            setThemeWhileRunning(id)
            Thread.sleep(500); compose.waitForIdle()
            shot("71a-phone-setup-$id")
        }
        setThemeWhileRunning("lumen")
        Thread.sleep(300); compose.waitForIdle()
        activate("Keep my phone connected")
        compose.waitUntil(10_000) { runBlocking { settings.settings.first() }.phoneRemote }
        waitFor("a connected phone can still choose what the TV shows", 5_000)
        shot("71b-phone-setup-on")
    }

    @Test fun `phone - a title or channel chosen on the phone opens on the TV with a note, a player on screen gives way`() {
        seed()
        waitFor("Live now", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        val sintel = runBlocking { libraryRepo.vodPool(com.magstrem.core.model.VodContentType.MOVIE) }.all.first { it.title == "Sintel" }
        val channel = runBlocking { channelRepo.search("BBC One", 5) }.first()
        // A channel: the live player opens over Home.
        assertThat(phonePicks.send(com.magstrem.core.data.PhonePick.Channel(channel.id, channel.name))).isTrue()
        waitFor("From your phone: ${channel.name}", 10_000)
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Live now").fetchSemanticsNodes().isEmpty() }
        shot("72a-phone-channel")
        // A title while the player is on screen: the player closes and the title page opens.
        assertThat(phonePicks.send(com.magstrem.core.data.PhonePick.Title(sintel.key, "Sintel", play = false))).isTrue()
        waitFor("From your phone: Sintel", 10_000)
        waitFor("A wandering warrior", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        shot("72b-phone-title")
        // Back from the title page lands where the viewer was before the player: Home.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Live now", 15_000)
    }

    @Test fun `API key entry - text a phone app types on the TV, the Paste key and the clipboard all reach the key, wherever the cursor is`() {
        fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = ctx.getSystemService(android.content.ClipboardManager::class.java)
        seed()
        waitFor("Live now", 20_000)
        open("Movies")
        waitFor("Sintel", 20_000)
        Thread.sleep(800); compose.waitForIdle()
        var n = 0
        press(Key.DirectionRight); Thread.sleep(300); compose.waitForIdle()
        while (!focused().contains("Add TMDB key") && n++ < 15) { press(Key.DirectionDown); Thread.sleep(150); compose.waitForIdle() }
        press(Key.DirectionCenter)
        waitFor("Add TMDB API key", 5_000)
        Thread.sleep(600); compose.waitForIdle()
        // The Phone tab is open, the cursor on its chip. A phone app types the key the way ADB does: one key press per
        // character, all in one go, faster than the screen redraws.
        val key = "0123456789abcdef0123456789ABCDEF"
        val events = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(key.toCharArray())
        assertThat(events).isNotNull()
        compose.activityRule.scenario.onActivity { a -> events.forEach { a.dispatchKeyEvent(it) } }
        compose.waitForIdle()
        // It lands in Type it (the screen switches there), every character of it.
        waitFor("32 characters", 5_000)
        // Down to the buttons, Right to Show for 10 s, OK: the key in full.
        compose.onAllNodesWithText("Save").onFirst().requestFocus()
        compose.waitForIdle()
        var g = 0
        while (!focused().startsWith("Show for 10 s") && g++ < 4) press(Key.DirectionRight)
        press(Key.DirectionCenter)
        waitFor(key, 5_000)
        shot("73a-key-typed-from-phone")
        // Delete from a keyboard takes one off; the Paste key adds the TV's clipboard (one line, trimmed).
        compose.activityRule.scenario.onActivity { a ->
            a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL))
            a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DEL))
        }
        compose.waitForIdle()
        waitFor("31 characters", 5_000)
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("key", "  F\n"))
        compose.activityRule.scenario.onActivity { a ->
            a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_PASTE))
            a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_PASTE))
        }
        compose.waitForIdle()
        waitFor("32 characters", 5_000)
        assertThat(shown(key)).isTrue()
        // The on-screen keyboard offers Paste while the clipboard holds text.
        // The on-screen keyboard: OK on the field opens it; Clear empties the field; Paste is offered.
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("TMDB API key")).onFirst().requestFocus()
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Clear")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Clear")).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitUntil(5_000) { !shown("characters") }
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Paste")).fetchSemanticsNodes()).isNotEmpty()
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Paste")).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("1 character", 5_000) // the clipboard still holds the F pasted above
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("key", key))
        compose.waitForIdle()
        shot("73b-keyboard-paste-key")
        press(Key.Back) // closes the keyboard, the screen stays
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Clear")).fetchSemanticsNodes().isEmpty() }
        waitFor("Add TMDB API key", 2_000)
        // The Paste tab: empty at first, it notices text copied to the clipboard while it is open.
        clipboard.clearPrimaryClip()
        compose.onAllNodesWithText("Paste").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("The TV's clipboard is empty", 5_000)
        shot("73c-paste-tab-empty")
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("key", key))
        compose.waitForIdle()
        waitFor("32 characters on the clipboard", 5_000)
        shot("73d-paste-tab-ready")
    }
}
