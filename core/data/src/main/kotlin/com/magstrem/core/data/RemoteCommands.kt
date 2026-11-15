package com.magstrem.core.data

import com.magstrem.core.model.RemoteAction
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Remapped remote buttons pressed while a player is open: the app shell turns the key into a [RemoteAction]
 * and the player on screen carries it out.
 */
@Singleton
class RemoteCommands @Inject constructor() {
    private val _actions = MutableSharedFlow<RemoteAction>(extraBufferCapacity = 8)
    val actions: SharedFlow<RemoteAction> = _actions.asSharedFlow()

    fun send(action: RemoteAction) { _actions.tryEmit(action) }

    /** True while Settings waits for a button press to remap: keys then reach it unchanged. */
    val capturing = MutableStateFlow(false)
}
