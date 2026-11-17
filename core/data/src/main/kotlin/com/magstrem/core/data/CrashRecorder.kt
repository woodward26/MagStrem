package com.magstrem.core.data

import android.content.Context
import com.magstrem.core.common.Breadcrumbs
import com.magstrem.core.common.CrashLog
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Records uncaught crashes to files/crash/crash-<time>.log (cleaned: no addresses, logins or secrets), then hands
 * the crash on to Android as before; it never tries to recover. The newest crash during playback is offered once
 * on the next start ("Resume last playback?"); nothing tunes by itself.
 */
@Singleton
class CrashRecorder @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val dir: File get() = File(context.filesDir, "crash").apply { mkdirs() }

    @com.magstrem.core.common.StartupCritical("must be in place before anything else can crash; one handler swap, no I/O")
    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { record(e, System.currentTimeMillis()) }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Writes one crash file (also used by tests); keeps the newest [KEEP]. */
    fun record(e: Throwable, now: Long): File {
        val f = File(dir, "crash-$now.log")
        f.writeText(CrashLog.format(e, Breadcrumbs.snapshot(), now, Breadcrumbs.playing))
        // A playback crash leaves a one-time offer; any other crash clears an older offer.
        val pending = File(dir, PENDING)
        val playing = Breadcrumbs.playing
        if (playing != null) pending.writeText("${playing.first}\n${playing.second}") else pending.delete()
        dir.listFiles { x -> x.name.startsWith("crash-") }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        return f
    }

    /** The channel (id, name) that was playing when the app last crashed; read once, then forgotten. */
    fun takeResumeOffer(): Pair<Long, String>? {
        val pending = File(dir, PENDING)
        if (!pending.exists()) return null
        val lines = runCatching { pending.readLines() }.getOrDefault(emptyList())
        pending.delete()
        val id = lines.getOrNull(0)?.toLongOrNull() ?: return null
        return id to lines.getOrNull(1).orEmpty()
    }

    /** The newest crash logs, for the diagnostics export (already cleaned when written). */
    fun recentLogs(max: Int = 3): List<String> =
        dir.listFiles { x -> x.name.startsWith("crash-") }?.sortedByDescending { it.name }?.take(max)?.map { it.readText() }.orEmpty()

    private companion object {
        const val PENDING = "resume-offer"
        const val KEEP = 5
    }
}
