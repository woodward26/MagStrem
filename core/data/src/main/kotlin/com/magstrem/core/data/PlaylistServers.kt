package com.magstrem.core.data

import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.playback.ServerFailover
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A playlist's backup server addresses, and which server it uses now. The backups are kept with the playlist's
 * other addresses in the encrypted store (an address can carry a login). The server in use is chosen while the app
 * runs only: the main one after every start, a backup when the main one failed to load or to play.
 */
@Singleton
class PlaylistServers @Inject constructor(private val secrets: SecretStore) {
    private val active = ConcurrentHashMap<Long, Int>()

    suspend fun backups(playlistId: Long): List<String> =
        secrets.get(SecretKeys.backups(playlistId))?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    /** Saves [backups] (blank and repeated left out); an empty list removes them. Back on the main server. */
    suspend fun setBackups(playlistId: Long, backups: List<String>) {
        val main = main(playlistId)
        val clean = (if (main != null) ServerFailover.servers(main, backups).drop(1) else backups.map { it.trim() }.filter { it.isNotEmpty() }.distinct())
            .take(ServerFailover.MAX_BACKUPS)
        if (clean.isEmpty()) secrets.remove(SecretKeys.backups(playlistId)) else secrets.put(SecretKeys.backups(playlistId), clean.joinToString("\n"))
        active.remove(playlistId)
    }

    /** The playlist's main address: the Xtream server, or the M3U address. */
    suspend fun main(playlistId: Long): String? =
        secrets.get(SecretKeys.xtreamServer(playlistId)) ?: secrets.get(SecretKeys.m3uUrl(playlistId))

    /** The main address, then the backups. */
    suspend fun servers(playlistId: Long): List<String> = main(playlistId)?.let { ServerFailover.servers(it, backups(playlistId)) }.orEmpty()

    /** Index into [servers] of the server in use (0: the main one). */
    fun activeIndex(playlistId: Long): Int = active[playlistId] ?: 0

    fun use(playlistId: Long, index: Int) { if (index <= 0) active.remove(playlistId) else active[playlistId] = index }

    /** Moves the playlist to its next server (wrapping to the main one); its index, or null without backups. */
    suspend fun next(playlistId: Long): Int? {
        val n = ServerFailover.next(servers(playlistId).size, activeIndex(playlistId)) ?: return null
        use(playlistId, n)
        return n
    }

    /** [url] on the server in use: unchanged on the main server or when it points at a host the playlist does not own. */
    suspend fun onActive(playlistId: Long, url: String): String {
        val i = activeIndex(playlistId)
        if (i == 0) return url
        val s = servers(playlistId)
        return if (i in s.indices) ServerFailover.moveTo(url, s, s[i]) else url
    }
}
