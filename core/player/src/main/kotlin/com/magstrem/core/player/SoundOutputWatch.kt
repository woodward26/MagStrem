package com.magstrem.core.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Tells a player whether headphones are connected, so it pauses when they go away and only then.
 *
 * Android tells players to pause ("audio becoming noisy") when headphones disconnect, and sends the very same message
 * when the HDMI sound output goes away for a moment. A TV box drops it whenever the screen changes its refresh rate or
 * picture mode, which is exactly what going full screen can do: the channel then stood still, without sound, until
 * someone pressed Play. The HDMI output comes back by itself, so without headphones the message is not acted on.
 */
internal class SoundOutputWatch(context: Context, private val onChange: (Boolean) -> Unit) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val look = Runnable { onChange(connected()) }

    /** When an output last came or went; the outputs reported on starting to listen are not a change. */
    private var changedAt = 0L
    val changedRecently: Boolean get() = changedAt != 0L && SystemClock.elapsedRealtime() - changedAt < RECENT_MS

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { changedAt = SystemClock.elapsedRealtime(); main.removeCallbacks(look); look.run() }
        // The message to pause arrives around the same time as this: headphones count a little longer, so it is obeyed.
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { changedAt = SystemClock.elapsedRealtime(); main.removeCallbacks(look); main.postDelayed(look, SETTLE_MS) }
    }

    fun start() {
        look.run()
        runCatching { audio?.registerAudioDeviceCallback(callback, main) }
        main.post { changedAt = 0L } // after the first report, which lists what is there already
    }

    fun stop() {
        main.removeCallbacks(look)
        runCatching { audio?.unregisterAudioDeviceCallback(callback) }
    }

    private fun connected(): Boolean = runCatching {
        AudioOutputPolicy.headphones(audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().map { it.type })
    }.getOrDefault(false)

    private companion object { const val SETTLE_MS = 3_000L; const val RECENT_MS = 15_000L }
}
