package com.magstrem.core.playback

/**
 * IPTV account streams in MultiView. A live window holds one of its playlist's simultaneous streams, and so does a film
 * or episode played from the provider's own copy; add-on links, servers and shares hold none. [accounts] lists, per
 * window, the account (playlist id) it holds a stream of, or null.
 */
object MultiViewAccounts {
    /** Streams of [account] held by the windows other than [except]. */
    fun inUse(accounts: List<Long?>, account: Long, except: Int): Int =
        accounts.withIndex().count { (i, a) -> i != except && a == account }

    /** Whether window [index] may open a stream of [account], which allows [limit] at once (null: not known, so yes). */
    fun roomFor(accounts: List<Long?>, account: Long, index: Int, limit: Int?): Boolean =
        limit == null || inUse(accounts, account, index) < limit

    fun full(limit: Int): String =
        "All $limit of your IPTV account's streams are in use. Close a channel window, or play a film or series from an add-on here."

    /** Said when MultiView opens with more windows than the account allows streams. */
    fun fewerStreams(limit: Int): String =
        "Your IPTV account allows $limit stream${if (limit == 1) "" else "s"} at once: the other windows can play films and series from add-ons or your servers."
}
