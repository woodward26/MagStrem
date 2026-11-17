package com.magstrem.core.data

import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** A live channel that is locked and has not been opened with the PIN in this session. */
class ChannelLockedException(val channel: Channel) : IllegalStateException("${channel.name} is locked")

/**
 * Parental locks on channel groups and single channels. They hold for every profile; the main profile's PIN opens
 * them for the rest of the session (until the app restarts), the same PIN that guards Settings. Locks can only be
 * set while the main profile has a PIN: without one there would be nothing to open them with.
 *
 * What a lock does: the channel does not play, preview or appear in catch-up until the PIN is given (enforced
 * where every live stream is opened, [ChannelRepository.playbackRequest]), and lists show it with a lock.
 * What it does not do: hide that the channel exists, or stop recordings already scheduled.
 */
@Singleton
class ParentalLocks @Inject constructor(
    private val settings: SettingsRepository,
    private val profiles: ProfileRepository,
) {
    private val _unlocked = MutableStateFlow(false)
    /** True once the PIN was given in this session. */
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    /** Locked channels (`playlistId:remoteId`) and groups (`playlistId:group name`). */
    val lockedChannels: Flow<Set<String>> = settings.parentalChannels
    val lockedGroups: Flow<Set<String>> = settings.parentalGroups

    /** Whether locks are in force right now (anything locked, and not opened this session). */
    val active: Flow<Boolean> = combine(lockedChannels, lockedGroups, _unlocked) { c, g, open -> !open && (c.isNotEmpty() || g.isNotEmpty()) }

    suspend fun isLocked(channel: Channel): Boolean {
        if (_unlocked.value) return false
        return isMarked(channel, settings.parentalChannels.first(), settings.parentalGroups.first())
    }

    /** Throws [ChannelLockedException] for a locked channel not opened this session. */
    suspend fun check(channel: Channel) { if (isLocked(channel)) throw ChannelLockedException(channel) }

    /** True when the main profile has a PIN, which locks need. */
    suspend fun canLock(): Boolean = profiles.mainProfile()?.locked == true

    suspend fun setChannelLocked(channel: Channel, locked: Boolean) = settings.setParentalChannel(channelKey(channel.playlistId, channel.remoteId), locked)
    suspend fun setGroupLocked(playlistId: Long, group: String, locked: Boolean) = settings.setParentalGroup(groupKey(playlistId, group), locked)

    /** Removes a lock whose channel has left its playlist. */
    suspend fun forgetChannel(key: String) = settings.setParentalChannel(key, false)

    /** Opens every lock for this session with the main profile's PIN (wrong tries back off, as for profiles). */
    suspend fun unlock(pin: String): ProfileRepository.PinResult {
        val main = profiles.mainProfile() ?: return ProfileRepository.PinResult.Ok.also { _unlocked.value = true }
        return profiles.checkPin(main.id, pin).also { if (it == ProfileRepository.PinResult.Ok) _unlocked.value = true }
    }

    /** Closes the locks again (Settings → Lock now). */
    fun relock() { _unlocked.value = false }

    companion object {
        fun channelKey(playlistId: Long, remoteId: String) = "$playlistId:$remoteId"
        fun groupKey(playlistId: Long, group: String) = "$playlistId:${group.trim().lowercase()}"

        /** Whether [channel] is locked by itself or through its group, ignoring this session's unlock. */
        fun isMarked(channel: Channel, channels: Set<String>, groups: Set<String>): Boolean =
            channelKey(channel.playlistId, channel.remoteId) in channels ||
                channel.categoryName?.let { groupKey(channel.playlistId, it) in groups } == true
    }
}
