package com.magstrem.core.data

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * How channel names are shown everywhere: set from Settings when the app starts and whenever the choice changes. The
 * playlist's own names stay in the database; only what the repositories hand out changes.
 */
object ChannelNameStyle {
    /** Names written in capitals in normal case ([com.magstrem.core.model.ChannelNames.normalCase]). */
    val normalCase = MutableStateFlow(false)
}
