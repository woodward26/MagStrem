package com.magstrem.core.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.recording.RecordingEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Where installing a newer version from the TV stands. */
sealed interface UpdateInstall {
    data object Idle : UpdateInstall
    data class Downloading(val version: String, val percent: Int) : UpdateInstall
    data class Verifying(val version: String) : UpdateInstall
    /** Downloaded and checked; installing closes the app, so it waits for the viewer (or for the app to be in the background). */
    data class Ready(val version: String) : UpdateInstall
    /** Android asks once that MagStrem be allowed to install apps (Settings → Install unknown apps). */
    data class NeedsPermission(val version: String) : UpdateInstall
    data class Installing(val version: String) : UpdateInstall
    data class Failed(val reason: String) : UpdateInstall
}

/**
 * Installs a newer release on the TV itself. The app file comes only from this project's release downloads
 * ([UpdateChecker.DOWNLOAD_PREFIX]) over HTTPS and is installed only after three checks: its SHA-256 matches the
 * release's SHA256SUMS, it is this app with a higher version code, and it is signed with the same key as the app
 * installed now (Android refuses a differently signed update anyway; checking first gives a plain reason).
 *
 * Installing goes through Android's package installer: the first time, Android asks to allow installs from MagStrem
 * and to confirm the update. From Android 12, once MagStrem has installed itself, Android may let later updates
 * through without asking. Installing closes the app, so it is never started while a recording is running.
 */
@Singleton
class AppUpdater @Inject constructor(
    @param:ApplicationContext private val context: Context,
    baseHttp: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val recordings: RecordingEngine,
) {
    private val http = baseHttp.forStreaming() // a release is tens of megabytes
    private val dir get() = File(context.cacheDir, "update")
    /** The checked file and its version, kept until it is installed or replaced. */
    @Volatile private var ready: Pair<String, File>? = null

    val state: StateFlow<UpdateInstall> = Companion.state.asStateFlow()
    /** Android's confirmation screen, to be shown by the activity in front (it cannot be started from the background). */
    val confirmation: StateFlow<Intent?> = Companion.confirmation.asStateFlow()

    fun confirmationShown() { Companion.confirmation.value = null }

    private var job: Job? = null
    @Volatile private var installWhenReady = false
    @Volatile private var refused: String? = null

    /**
     * Downloads and checks [release] app-wide (leaving the screen does not stop it); with [thenInstall], hands it to
     * Android's installer once it is ready. A download already running is joined, not started twice.
     */
    fun start(release: UpdateStatus.Available, thenInstall: Boolean) {
        // A file that failed its checks is not fetched again by itself (a test build, say): only when asked.
        if (!thenInstall && refused == release.version) return
        if (thenInstall) installWhenReady = true
        if (job?.isActive == true) return
        job = scope.launch {
            val ok = download(release)
            if (ok && installWhenReady) { installWhenReady = false; install() } else if (!ok) installWhenReady = false
        }
    }

    /** Whether a recording is running (installing closes the app and would stop it). */
    fun recordingNow(): Boolean = recordings.active.value.isNotEmpty()

    /** Whether Android lets MagStrem install apps (asked once, in Android's own settings). */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Android's page where the viewer allows MagStrem to install apps. */
    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Whether Android will install an update without asking: Android 12 or later, and MagStrem installed the version
     * running now itself. Then an update can go in while the app is in the background.
     */
    fun installsWithoutAsking(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val installer = runCatching { context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName }.getOrNull()
        return installer == context.packageName && canInstall()
    }

    /**
     * Downloads [release]'s app file and checks it; true when it is [UpdateInstall.Ready]. The checksum list is read
     * first; a file already downloaded (before the app was closed) is used again when it still matches.
     */
    suspend fun download(release: UpdateStatus.Available): Boolean = withContext(io) {
        val url = release.apkUrl; val name = release.apkName; val sumsUrl = release.sumsUrl
        if (url == null || name == null || sumsUrl == null) {
            fail("This release has no app file to install from the TV: use the QR code to get it on your phone.")
            return@withContext false
        }
        if (hasReady(release.version)) { Companion.state.value = UpdateInstall.Ready(release.version); return@withContext true }
        if (state.value.let { it is UpdateInstall.Downloading || it is UpdateInstall.Verifying || it is UpdateInstall.Installing }) return@withContext false
        ready = null
        dir.mkdirs()
        val file = File(dir, FILE_NAME)
        dir.listFiles()?.filter { it.name != FILE_NAME }?.forEach { it.delete() }
        try {
            Companion.state.value = UpdateInstall.Downloading(release.version, 0)
            val sums = http.newCall(Request.Builder().url(sumsUrl).build()).execute().use { r ->
                if (!r.isSuccessful || !trusted(r.request.url)) throw java.io.IOException("HTTP ${r.code}")
                r.body.string()
            }
            val expected = UpdateVerification.checksumFor(sums, name)
            var actual = if (file.exists() && expected != null) sha256(file) else null
            if (actual == null || !actual.equals(expected, ignoreCase = true)) {
                file.delete()
                val free = runCatching { android.os.StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                if (release.apkBytes > 0 && free < release.apkBytes + MIN_FREE_BYTES) {
                    fail("Not enough free space on the TV to download the update (it needs about ${release.apkBytes / 1_048_576 + 50} MB).")
                    return@withContext false
                }
                actual = fetch(url, file, release)
            }
            Companion.state.value = UpdateInstall.Verifying(release.version)
            val pm = context.packageManager
            val archive = archiveInfo(pm, file.absolutePath)
            val ours = ourInfo(pm)
            val problem = UpdateVerification.problem(
                expectedSha = expected,
                actualSha = actual,
                archivePackage = archive?.packageName,
                ourPackage = context.packageName,
                archiveVersionCode = archive?.let(::versionCode) ?: -1,
                ourVersionCode = ours?.let(::versionCode) ?: 0,
                archiveSigners = archive?.let(::signers).orEmpty(),
                ourSigners = ours?.let(::signers).orEmpty(),
            )
            if (problem != null) {
                file.delete()
                refused = release.version
                fail(problem)
                return@withContext false
            }
            ready = release.version to file
            Companion.state.value = UpdateInstall.Ready(release.version)
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) { file.delete(); Companion.state.value = UpdateInstall.Idle; throw e }
            file.delete()
            Log.w(TAG, "update download failed: ${e.javaClass.simpleName}")
            fail("The download did not finish (${DownloadFailureWords.short(e)}). Try again.")
            false
        }
    }

    /** Streams the app file into [file], reporting progress; returns its SHA-256. */
    private fun fetch(url: String, file: File, release: UpdateStatus.Available): String {
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful || !trusted(r.request.url)) throw java.io.IOException("HTTP ${r.code}")
            val total = r.body.contentLength().takeIf { it > 0 } ?: release.apkBytes
            r.body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        val percent = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
                        if (percent != lastPercent) { lastPercent = percent; Companion.state.value = UpdateInstall.Downloading(release.version, percent) }
                    }
                }
            }
        }
        return digest.digest().toHex()
    }

    private fun sha256(file: File): String = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        digest.digest().toHex()
    }.getOrDefault("")

    /**
     * Hands the checked file to Android's installer. The app closes when the update goes in. [quietly]: the app is in
     * the background and Android said it installs without asking; should it ask after all, the update waits for the
     * viewer instead of putting Android's question on screen later.
     */
    suspend fun install(quietly: Boolean = false): Boolean = withContext(io) {
        val (version, file) = ready?.takeIf { it.second.exists() } ?: run {
            if (state.value !is UpdateInstall.Idle) fail("The downloaded update is gone; download it again.")
            return@withContext false
        }
        if (state.value is UpdateInstall.Installing) return@withContext false
        if (recordingNow()) {
            fail("A recording is running. Installing closes the app and would stop it: install the update when the recording has finished.")
            return@withContext false
        }
        if (!canInstall()) {
            Companion.state.value = UpdateInstall.NeedsPermission(version)
            return@withContext false
        }
        Companion.state.value = UpdateInstall.Installing(version)
        Companion.version = version
        Companion.quiet = quietly
        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(file.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("magstrem.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out, 256 * 1024) }
                    session.fsync(out)
                }
                session.commit(statusSender().intentSender)
            }
            true
        }.getOrElse { e ->
            Log.w(TAG, "update install failed to start: ${e.javaClass.simpleName}")
            fail("Android's installer could not be started. Try again, or use the QR code.")
            false
        }
    }

    /** Whether [version] is downloaded and checked, ready to install. */
    fun hasReady(version: String): Boolean = ready?.let { it.first == version && it.second.exists() } == true

    /** Back to the checked file (after the viewer allowed installs, or to dismiss a failure). */
    fun reset() {
        val r = ready?.takeIf { it.second.exists() }
        Companion.state.value = if (r != null) UpdateInstall.Ready(r.first) else UpdateInstall.Idle
    }

    private fun fail(reason: String) { Companion.state.value = UpdateInstall.Failed(reason) }

    /** For screen tests: a step of the install to show (nothing is downloaded or installed). */
    @androidx.annotation.VisibleForTesting
    fun showForTest(step: UpdateInstall) { Companion.state.value = step }

    /**
     * Where Android reports how the install went. The intent names our own receiver, so it reaches nothing else;
     * it has to be mutable because the installer adds the result to it.
     */
    private fun statusSender(): PendingIntent {
        val intent = Intent(context, UpdateStatusReceiver::class.java).setAction(ACTION_STATUS).setPackage(context.packageName)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, REQUEST_STATUS, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }

    /** Where the release's download may end up after redirects: GitHub's own hosts, over HTTPS only. */
    private fun trusted(url: okhttp3.HttpUrl) = url.isHttps && (url.host == "github.com" || url.host.endsWith(".githubusercontent.com"))

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        else pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun ourInfo(pm: PackageManager): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        else pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

    /** SHA-256 of each signing certificate (empty when Android did not read them from the file). */
    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else info.signatures
        return sigs.orEmpty().filterNotNull().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }.toSet()
    }

    companion object {
        private const val TAG = "MagUpdate"
        const val ACTION_STATUS = "com.magstrem.UPDATE_STATUS"
        private const val REQUEST_STATUS = 0x0D7E
        private const val MIN_FREE_BYTES = 50L * 1024 * 1024
        private const val FILE_NAME = "magstrem-update.apk"
        internal val state = MutableStateFlow<UpdateInstall>(UpdateInstall.Idle)
        internal val confirmation = MutableStateFlow<Intent?>(null)
        @Volatile internal var version: String? = null
        @Volatile internal var quiet = false

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

        /** The installer's answer (from [UpdateStatusReceiver]). A successful self-update ends this process instead. */
        internal fun onStatus(context: Context, intent: Intent) {
            val v = version ?: ""
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> if (quiet) {
                    // Asked to install quietly, but Android wants the viewer to confirm: wait for them (the Home prompt).
                    runCatching { context.packageManager.packageInstaller.abandonSession(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)) }
                    state.value = UpdateInstall.Ready(v)
                } else {
                    @Suppress("DEPRECATION")
                    val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    confirmation.value = confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    state.value = if (confirm != null) UpdateInstall.Installing(v) else UpdateInstall.Failed(UpdateVerification.installerProblem(status))
                }
                PackageInstaller.STATUS_SUCCESS -> state.value = UpdateInstall.Idle
                // The quiet attempt given up above: the update stays ready for the viewer.
                PackageInstaller.STATUS_FAILURE_ABORTED -> if (quiet) state.value = UpdateInstall.Ready(v) else {
                    state.value = UpdateInstall.Failed(UpdateVerification.installerProblem(status))
                    confirmation.value = null
                }
                else -> {
                    state.value = UpdateInstall.Failed(UpdateVerification.installerProblem(status))
                    confirmation.value = null
                }
            }
        }
    }
}

/** Receives the package installer's answer for [AppUpdater]; not exported, so only Android's installer reaches it. */
class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AppUpdater.ACTION_STATUS) AppUpdater.onStatus(context, intent)
    }
}

/** The checks an update file must pass, and the installer's answers, in words for the viewer. Pure, for tests. */
object UpdateVerification {
    /** The SHA-256 listed for [fileName] in a `sha256sum` output ("hash  name" or "hash *name"), lower case. */
    fun checksumFor(sums: String, fileName: String): String? = sums.lineSequence().map { it.trim() }.mapNotNull { line ->
        val hash = line.substringBefore(' ').lowercase()
        val name = line.substringAfter(' ').trim().removePrefix("*")
        hash.takeIf { name == fileName && it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }.firstOrNull()

    /** Why the downloaded file must not be installed, or null when it passes every check. */
    fun problem(
        expectedSha: String?,
        actualSha: String,
        archivePackage: String?,
        ourPackage: String,
        archiveVersionCode: Long,
        ourVersionCode: Long,
        archiveSigners: Set<String>,
        ourSigners: Set<String>,
    ): String? = when {
        expectedSha == null -> "The release does not list a checksum for its app file, so it was not installed."
        !expectedSha.equals(actualSha, ignoreCase = true) -> "The downloaded file does not match the release's checksum (it may have been damaged on the way). Try again."
        archivePackage == null -> "The downloaded file is not an app Android can read."
        archivePackage != ourPackage -> "The downloaded file is a different app, so it was not installed."
        archiveVersionCode <= ourVersionCode -> "The download is not newer than the version installed now."
        archiveSigners.isNotEmpty() && ourSigners.isNotEmpty() && archiveSigners != ourSigners ->
            "The update is signed with a different key from the app installed now (for example a test build is installed). " +
                "Android would refuse it: install it by hand from the release page instead."
        else -> null
    }

    /** The installer's failure codes in plain words. */
    fun installerProblem(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "The update was cancelled. It stays ready: install it whenever you like."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the install (a device policy or Play Protect may not allow it)."
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Android refused the update: the app installed now was signed with a different key."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Android says this update does not work on this TV."
        PackageInstaller.STATUS_FAILURE_INVALID -> "Android could not read the downloaded update. Download it again."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage on the TV to install the update."
        else -> "The update did not install. Try again, or use the QR code to install it from your phone."
    }
}

/** A short, address-free cause for a failed download. */
private object DownloadFailureWords {
    fun short(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "no internet connection"
        is java.net.SocketTimeoutException -> "the server stopped answering"
        is java.io.IOException -> e.message?.takeIf { it.startsWith("HTTP ") } ?: "the connection dropped"
        else -> "unexpected error"
    }
}
