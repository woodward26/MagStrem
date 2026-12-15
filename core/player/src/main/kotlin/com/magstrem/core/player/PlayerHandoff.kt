package com.magstrem.core.player

import android.os.Handler
import android.os.Looper
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Passes a playing preview from a browsing screen (guide, Live TV, Home) to the full-screen player, so OK on
 * the channel already in the preview goes full screen with the picture still running: no re-tune, no
 * second connection to the provider, no black frame while the stream starts again.
 *
 * The browsing screen [park]s its preview just before it navigates; the player [take]s it for the channel it
 * opens. A preview nobody takes (navigation failed, a different channel was opened) is released after
 * [TIMEOUT_MS], and at once when the player asks for another channel, so it never holds a connection on its
 * own. Main thread only.
 */
@Singleton
class PlayerHandoff @Inject constructor() {
    private val main = Handler(Looper.getMainLooper())
    private var parked: LivePlayerController? = null
    private val expire = Runnable { drop() }

    /** Hands over [controller], which must be a preview made by [LivePlayerFactory.createPreview]. */
    fun park(controller: LivePlayerController) {
        if (parked !== controller) drop()
        parked = controller
        main.removeCallbacks(expire)
        main.postDelayed(expire, TIMEOUT_MS)
    }

    /**
     * The parked preview when it is playing [channelId], now owned by the caller (who releases it). Any other
     * parked preview is released: the full-screen player is about to open its own connection.
     */
    fun take(channelId: Long): LivePlayerController? {
        main.removeCallbacks(expire)
        val c = parked ?: return null
        parked = null
        val usable = c.request?.channelId == channelId && c.state.value.phase.let { it != PlaybackPhase.ERROR && it != PlaybackPhase.IDLE }
        if (!usable) { c.release(); return null }
        return c
    }

    /** The parked player whatever it plays (the full-screen player handed back to the guide), or null. */
    fun takeAny(): LivePlayerController? {
        main.removeCallbacks(expire)
        val c = parked ?: return null
        parked = null
        if (c.state.value.phase.let { it == PlaybackPhase.ERROR || it == PlaybackPhase.IDLE }) { c.release(); return null }
        return c
    }

    /**
     * The channel the full-screen player showed last, for the guide underneath to put its cursor on when the viewer
     * comes back, also when the player itself could not be handed back (timeshift, an error). Read once.
     */
    private var lastChannel: Long? = null
    fun noteFullScreenChannel(channelId: Long) { lastChannel = channelId }
    fun takeLastChannel(): Long? = lastChannel.also { lastChannel = null }

    private fun drop() {
        main.removeCallbacks(expire)
        parked?.release()
        parked = null
    }

    companion object { const val TIMEOUT_MS = 10_000L }
}
