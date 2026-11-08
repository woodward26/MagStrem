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
    val profiles: Flow<List<Profile>> = dao.observeAll().map { list -> list.map { it.toModel() } }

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

    suspend fun switchTo(id: Long) = settings.setActiveProfile(id)

    private fun ProfileEntity.toModel() = Profile(id, name, colorIndex)

    /** Private viewing: no watch history, progress or recent channels are written while it is on. */
    suspend fun isPrivateViewing(): Boolean = settings.current().privateViewing
}
