package com.magstrem.core.data.debrid

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ByokCredentialStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Plays add-on torrent streams through the viewer's own debrid account (Real-Debrid, TorBox or Premiumize; the key
 * is theirs, kept in the vault). The app never downloads or shares torrents itself: the service fetches the file and
 * gives a normal https link, which the player opens. Resolving adds the torrent to the viewer's account, so the
 * screens ask first. Keys, hashes and links are never logged.
 *
 * With several keys set, the first in [ORDER] is used.
 */
@Singleton
class DebridRepository @Inject constructor(
    private val vault: ByokCredentialStore,
    private val http: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Test hook: other base URLs per provider. */
    internal var bases: Map<DebridProvider, HttpUrl> = emptyMap()

    /** The service streams resolve through, or null when the viewer set no debrid key. */
    fun active(): DebridProvider? = ORDER.firstOrNull { vault.debridKey(it) != null }

    private fun client(): DebridClient? {
        val p = active() ?: return null
        val key = vault.debridKey(p) ?: return null
        return when (p) {
            DebridProvider.REAL_DEBRID -> bases[p]?.let { RealDebridClient(http, key, it) } ?: RealDebridClient(http, key)
            DebridProvider.TORBOX -> bases[p]?.let { TorBoxClient(http, key, it) } ?: TorBoxClient(http, key)
            DebridProvider.PREMIUMIZE -> bases[p]?.let { PremiumizeClient(http, key, it) } ?: PremiumizeClient(http, key)
        }
    }

    /** Which [hashes] the service has ready; null when no service is set or it cannot tell (Real-Debrid). Never throws. */
    suspend fun cached(hashes: List<String>): Map<String, Boolean>? = withContext(io) {
        val c = client() ?: return@withContext null
        runCatching { c.cached(hashes.mapNotNull(Debrid::normalizeHash).distinct()) }.getOrNull()
    }

    /** A playable https link for the torrent [hash] (its [fileIdx]-th file or [fileName]); throws [DebridException]. */
    suspend fun resolve(hash: String, fileIdx: Int?, fileName: String?): String = withContext(io) {
        val c = client() ?: throw DebridException("Add a Real-Debrid, TorBox or Premiumize key in Settings → API keys")
        val h = Debrid.normalizeHash(hash) ?: throw DebridException("This stream has no valid torrent hash")
        try {
            c.resolve(h, fileIdx, fileName)
        } catch (e: DebridException) {
            throw e
        } catch (e: java.io.IOException) {
            throw DebridException("${c.provider.label} could not be reached (${e.javaClass.simpleName})")
        }
    }

    companion object {
        val ORDER = listOf(DebridProvider.REAL_DEBRID, DebridProvider.TORBOX, DebridProvider.PREMIUMIZE)
    }
}
