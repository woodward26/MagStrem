package com.magstrem.core.common

/**
 * How the app introduces itself (the HTTP User-Agent) when it fetches playlists and guides and opens streams.
 *
 * [APP_DEFAULT] unless the viewer picked another in Settings (some IPTV providers only answer certain players). A user
 * agent the playlist itself sets, or that was typed when the playlist was added, always wins: the provider asked for it.
 * Set once at start-up and whenever the setting changes; read on every request.
 */
object HttpIdentity {
    const val APP_DEFAULT = "MagStremAI/0.1 (Android TV)"

    /** The viewer's choice, or null for the app's own. */
    @Volatile var chosen: String? = null

    /** The user agent to send when nothing more specific was asked for. */
    val current: String get() = chosen?.takeIf { it.isNotBlank() } ?: APP_DEFAULT

    /** The playlist's or channel's own user agent when it has one, else [current]. */
    fun forRequest(own: String?): String = own?.takeIf { it.isNotBlank() } ?: current
}
