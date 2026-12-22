package com.magstrem.tv

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.magstrem.core.data.work.RefreshScheduler
import dagger.hilt.android.HiltAndroidApp
import okhttp3.OkHttpClient
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltAndroidApp
class MagStremApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var memory: com.magstrem.core.common.MemoryManager
    @Inject lateinit var okHttp: OkHttpClient
    @Inject lateinit var scheduler: RefreshScheduler
    @Inject lateinit var epg: com.magstrem.core.data.EpgRepository
    @Inject lateinit var captionProviders: com.magstrem.core.data.CaptionProviders
    @Inject lateinit var progress: com.magstrem.core.data.media.ProgressRepository
    @Inject @com.magstrem.core.common.ApplicationScope lateinit var appScope: kotlinx.coroutines.CoroutineScope
    @Inject lateinit var settings: com.magstrem.core.datastore.SettingsRepository
    @Inject lateinit var audioPolicy: com.magstrem.core.player.AudioOutputPolicy
    @Inject lateinit var spatialPosters: com.magstrem.core.data.artwork.SpatialPosters
    @Inject lateinit var updates: com.magstrem.core.data.UpdateChecker
    @Inject lateinit var dnsSwitch: com.magstrem.core.data.net.DnsSwitch

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    @Inject lateinit var crashRecorder: com.magstrem.core.data.CrashRecorder

    @com.magstrem.core.common.StartupCritical("crash handler and a memory check only; scheduling, guide checks and syncs run in the background")
    /**
     * Android asks for memory back: rebuildable caches are dropped by level (see MemoryManager). Players and the
     * database are never touched here; Coil trims its own image cache through its own callbacks.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.magstrem.core.common.MemoryManager.levelOf(level)?.let { memory.trim(it) }
    }

    @Deprecated("Android still delivers it on some TVs")
    override fun onLowMemory() {
        @Suppress("DEPRECATION") super.onLowMemory()
        memory.trim(com.magstrem.core.common.TrimLevel.CRITICAL)
    }

    override fun onCreate() {
        super.onCreate()
        // First, so a crash anywhere after this is recorded (one file write; no work until something crashes).
        crashRecorder.install()
        // Parallax stays off on low-memory TVs (one system call; see Parallax.lowMemoryDevice).
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).let { am ->
            val mem = android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo)
            com.magstrem.core.designsystem.Parallax.lowMemoryDevice = com.magstrem.core.designsystem.Parallax.isLowMemory(am.isLowRamDevice, mem.totalMem)
        }
        // Titles no rule could place go under Movies; logged (source kind only, no titles) so misclassifications show.
        com.magstrem.core.model.VodContentClassifier.onDefaulted = { raw -> android.util.Log.i("MagVod", "classified as movie by default (${raw.source})") }
        // The release feed, well after launch and in the background (one unauthenticated GET; nothing installed).
        // (Not in the JVM test harness, which must not reach the internet.)
        if (android.os.Build.FINGERPRINT != "robolectric") appScope.launch {
            kotlinx.coroutines.delay(20_000)
            runCatching { updates.check(packageManager.getPackageInfo(packageName, 0).versionName ?: "") }
        }
        // Off the launch path: WorkManager starts on first use.
        appScope.launch {
            scheduler.schedulePeriodic()
            // Live games are matched to channels through the guide: make sure it is current from the start.
            scheduler.refreshEpgIfStale(epg)
        }
        // On-device captions need Android's recogniser, which lives in the player layer.
        captionProviders.onDevice = {
            if (com.magstrem.core.player.OnDeviceSpeechTranscriber.isAvailable(this)) com.magstrem.core.player.OnDeviceSpeechTranscriber(this) else null
        }
        // Every player follows the viewer's choice of sound formats to decode on the TV.
        appScope.launch {
            settings.settings.collect {
                audioPolicy.passthroughOff = it.passthroughOff
                audioPolicy.downmixToStereo = it.stereoDownmix
            }
        }
        // The resolver and user agent chosen in Settings, applied as soon as they are read and whenever they change
        // (no restart): the next lookup and the next request use them.
        appScope.launch {
            settings.settings.collect {
                dnsSwitch.apply(it.dnsProvider)
                com.magstrem.core.common.HttpIdentity.chosen = it.userAgent.value
                com.magstrem.core.data.ChannelNameStyle.normalCase.value = it.normalCaseNames
            }
        }
        // One line for field diagnostics; the voice buttons are hidden on such a TV.
        appScope.launch { if (!com.magstrem.core.designsystem.VoiceInput.isAvailable(this@MagStremApplication)) android.util.Log.i("MagVoice", "Voice search unavailable on this device") }
        // Positions saved while a media server was unreachable are pushed on the next launch.
        appScope.launch { runCatching { progress.syncPending() } }
    }

    /**
     * Coil shares the app's OkHttp connection pool; crossfade off keeps D-pad scrolling smooth on low-end TVs.
     * Hardware bitmaps stay on (Coil's default from Android 8): decoded artwork lives in graphics memory, not on
     * the Java heap. Images are decoded at the size they are drawn (AsyncImage measures its slot). On TVs Android
     * marks as low-RAM the in-memory image cache is held to a fixed 24 MB instead of 25% of the heap. The disk cache
     * is Coil's own bounded one (2% of the disk, 10–250 MB).
     *
     * Title posters can come from the viewer's SpatialPosters server ([SpatialPostersInterceptor]); the image client
     * is the shared one plus a per-hop step that may add their TMDB key for that server only.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val lowRam = (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice
        val imageHttp = okHttp.newBuilder().addNetworkInterceptor(com.magstrem.core.data.artwork.SpatialKeyInterceptor(spatialPosters)).build()
        return ImageLoader.Builder(context)
            .components {
                add(com.magstrem.tv.images.SpatialPostersInterceptor(spatialPosters))
                // After the poster server's step, so a refusal there is remembered per address too.
                add(com.magstrem.tv.images.FailedImageInterceptor())
                add(OkHttpNetworkFetcherFactory(callFactory = { imageHttp }))
            }
            .memoryCache {
                val builder = coil3.memory.MemoryCache.Builder()
                if (lowRam) builder.maxSizeBytes(LOW_RAM_IMAGE_CACHE_BYTES) else builder.maxSizePercent(context, 0.25)
                builder.build()
            }
            .crossfade(false)
            .build()
    }
}

/** In-memory image cache on TVs Android marks as low-RAM (about 60 posters and a few backdrops). */
private const val LOW_RAM_IMAGE_CACHE_BYTES = 24L * 1024 * 1024
