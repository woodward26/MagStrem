package com.magstrem.core.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.playback.ThroughputRanking
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Which version of a logical channel to tune:
 *  1. a version the viewer pinned for this channel (per profile), else, leaving out versions that just failed
 *     ([FailedVersions]),
 *  2. the best version the current connection can carry, from measured throughput per network kind (quality as
 *     each version really played here, else its name's tag), else
 *  3. the grouping's own best-first order.
 *
 * Throughput comes from the player's bandwidth estimates on segmented (HLS/DASH) and on-demand downloads,
 * which burst at link speed. Continuous live MPEG-TS arrives at the stream's own bitrate, so those
 * samples would understate the link and are not recorded.
 */
@Singleton
class StreamChoice @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val profiles: ProfileRepository,
    private val failed: FailedVersions = FailedVersions(),
) {
    fun networkKind(): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "other"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "other"
        }
    }

    suspend fun estimateKbps(): Long? = settings.keyed("throughput_${networkKind()}")?.toLongOrNull()

    suspend fun recordThroughput(kbps: Long) {
        if (kbps < MIN_SAMPLE_KBPS) return
        val kind = networkKind()
        val next = ThroughputRanking.ewma(settings.keyed("throughput_$kind")?.toLongOrNull(), kbps)
        settings.setKeyed("throughput_$kind", next.toString())
    }

    private suspend fun pinKey(c: Channel) = "pin_${profiles.activeId()}_${c.playlistId}_${c.variantKey}"

    suspend fun pinnedRemoteId(channel: Channel): String? = settings.keyed(pinKey(channel))

    suspend fun setPinned(channel: Channel, pinned: Boolean) = settings.setKeyed(pinKey(channel), if (pinned) channel.remoteId else null)

    suspend fun choose(lc: LogicalChannel): Channel {
        if (lc.variants.size <= 1) return lc.primary
        pinnedRemoteId(lc.primary)?.let { rid -> lc.variants.firstOrNull { it.remoteId == rid }?.let { return it } }
        val skip = failed.recent()
        val usable = lc.variants.filterNot { it.id in skip }.ifEmpty { lc.variants }
        val best = usable.first().let { if (it.id == lc.primary.id) lc.primary else it }
        val estimate = estimateKbps() ?: return best
        return usable[ThroughputRanking.order(usable.map { it.knownQuality }, estimate).first()]
    }

    private companion object { const val MIN_SAMPLE_KBPS = 300L }
}
