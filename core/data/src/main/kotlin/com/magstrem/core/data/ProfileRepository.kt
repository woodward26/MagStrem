package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.DEFAULT_PROFILE_ID
import com.magstrem.core.database.ProfileDao
import com.magstrem.core.database.ProfileEntity
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Profile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProfileRepository @Inject constructor(
    private val dao: ProfileDao,
    private val settings: SettingsRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    val profiles: Flow<List<Profile>> = dao.observeAll().map { list -> list.mapIndexed { i, e -> e.toModel(main = i == 0) } }

    /**
     * The active profile id, always pointing at an existing profile: a stale or missing selection falls
     * back to the first profile (the default profile always exists unless the user deleted it).
     */
    val activeProfileId: Flow<Long> = combine(settings.activeProfileId, dao.observeAll()) { selected, all ->
        all.firstOrNull { it.id == selected }?.id ?: all.firstOrNull()?.id ?: DEFAULT_PROFILE_ID
    }.distinctUntilChanged()

    val activeProfile: Flow<Profile?> = combine(activeProfileId, profiles) { id, all -> all.firstOrNull { it.id == id } }

    suspend fun activeId(): Long = activeProfileId.first()

    /** True when the profile picker should be shown at launch. */
    suspend fun needsPicker(): Boolean = withContext(io) { dao.getAll().size > 1 }

    suspend fun create(name: String, colorIndex: Int): Long = withContext(io) {
        dao.insert(ProfileEntity(name = name.trim().ifEmpty { "Profile" }, colorIndex = colorIndex, createdAt = System.currentTimeMillis()))
    }

    suspend fun rename(id: Long, name: String, colorIndex: Int) = withContext(io) { dao.update(id, name.trim().ifEmpty { "Profile" }, colorIndex) }

    /** Deletes a profile and its favourites/history/reminders (FK cascade). The last profile cannot be deleted. */
    suspend fun delete(id: Long): Boolean = withContext(io) {
        val all = dao.getAll()
        if (all.size <= 1) return@withContext false
        dao.delete(id)
        if (activeId() == id) settings.setActiveProfile(all.first { it.id != id }.id)
        true
    }

    /** Switching profile locks the others again: leaving a locked profile means its PIN is needed to come back. */
    suspend fun switchTo(id: Long) {
        _unlocked.value = if (id in _unlocked.value) setOf(id) else emptySet()
        settings.setActiveProfile(id)
    }

    private val attempts = com.magstrem.core.common.PinAttempts()

    private val _unlocked = kotlinx.coroutines.flow.MutableStateFlow<Set<Long>>(emptySet())
    /** Locked profiles opened with their PIN since the app started (in memory only: a restart asks again). */
    val unlockedThisSession: kotlinx.coroutines.flow.StateFlow<Set<Long>> = _unlocked

    /** Result of a PIN check: right, wrong, or tried too often (with how long to wait). */
    sealed interface PinResult {
        data object Ok : PinResult
        data object Wrong : PinResult
        data class Wait(val ms: Long) : PinResult

        /** What the PIN pad says after a failed try; null when the PIN was right. */
        val error: String?
            get() = when (this) {
                Ok -> null
                Wrong -> "Wrong PIN."
                is Wait -> "Too many tries. Wait ${(ms + 999) / 1000} s."
            }
    }

    /** Checks [pin] against the profile's lock. An unlocked profile always passes. */
    suspend fun checkPin(id: Long, pin: String): PinResult = withContext(io) {
        val e = dao.get(id) ?: return@withContext PinResult.Wrong
        val hash = e.pinHash
        val salt = e.pinSalt
        if (hash == null || salt == null) return@withContext PinResult.Ok
        attempts.waitMs(id).takeIf { it > 0 }?.let { return@withContext PinResult.Wait(it) }
        if (com.magstrem.core.common.ProfilePin.matches(pin, com.magstrem.core.common.ProfilePin.Stored(hash, salt))) {
            attempts.succeeded(id); _unlocked.value = _unlocked.value + id; PinResult.Ok
        } else {
            attempts.failed(id)
            attempts.waitMs(id).takeIf { it > 0 }?.let { PinResult.Wait(it) } ?: PinResult.Wrong
        }
    }

    /** Sets (or with null, removes) the profile's PIN. Only the hash and salt are stored. */
    suspend fun setPin(id: Long, pin: String?) = withContext(io) {
        if (pin == null) dao.setPin(id, null, null)
        else com.magstrem.core.common.ProfilePin.hash(pin).let { dao.setPin(id, it.hash, it.salt) }
        // Whoever just set it knows it: the profile stays open for this session.
        _unlocked.value = _unlocked.value + id
    }

    suspend fun setLiveTvOff(id: Long, off: Boolean) = withContext(io) { dao.setLiveTvOff(id, off) }

    /** The first profile; when it is locked, other profiles need its PIN to open Settings. */
    suspend fun mainProfile(): Profile? = withContext(io) { dao.getAll().firstOrNull()?.toModel(true) }

    private fun ProfileEntity.toModel(main: Boolean = false) = Profile(id, name, colorIndex, locked = pinHash != null, liveTvOff = liveTvOff, isMain = main)

    /** Private viewing: no watch history, progress or recent channels are written while it is on. */
    suspend fun isPrivateViewing(): Boolean = settings.current().privateViewing
}
