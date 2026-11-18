package com.magstrem.core.data.integrations

import android.content.Context
import android.net.ConnectivityManager
import java.net.InetAddress

/** The TV's own address on its current network (the default route's interface), for the pairing server. */
object LanAddress {
    /** Null when the TV is not on a network with a LAN address; never a wildcard. */
    fun resolve(context: Context): InetAddress? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val props = cm.getLinkProperties(cm.activeNetwork) ?: return null
        PairingServer.pickLanAddress(props.linkAddresses.map { it.address })
    }.getOrNull()
}
