package com.magstrem.core.data

import com.magstrem.core.datastore.SecretStore
import com.magstrem.data.xtream.XtreamCredentials

internal object SecretKeys {
    fun m3uUrl(id: Long) = "playlist:$id:url"
    fun xtreamServer(id: Long) = "playlist:$id:xtream:server"
    fun xtreamUser(id: Long) = "playlist:$id:xtream:user"
    fun xtreamPass(id: Long) = "playlist:$id:xtream:pass"
    fun backups(id: Long) = "playlist:$id:backups"
    fun all(id: Long) = listOf(m3uUrl(id), xtreamServer(id), xtreamUser(id), xtreamPass(id), backups(id))
}

internal suspend fun SecretStore.xtreamCredentials(playlistId: Long): XtreamCredentials? {
    val server = get(SecretKeys.xtreamServer(playlistId)) ?: return null
    val user = get(SecretKeys.xtreamUser(playlistId)) ?: return null
    val pass = get(SecretKeys.xtreamPass(playlistId)) ?: return null
    return XtreamCredentials(server, user, pass)
}
