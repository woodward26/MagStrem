package com.magstrem.feature.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.model.Profile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfilesUiState(
    val profiles: List<Profile> = emptyList(),
    val activeId: Long? = null,
    val editing: Profile? = null,
    val draftName: String = "",
    val draftColor: Int = 0,
    val pendingDelete: Long? = null,
    val message: String? = null,
    /** A PIN is being asked for. */
    val pin: PinAsk? = null,
)

/** Why the PIN pad is open, and what happens when the right PIN is entered. */
sealed interface PinAsk {
    val profile: Profile
    val error: String?

    /** Switching to a locked profile. */
    data class Unlock(override val profile: Profile, override val error: String? = null) : PinAsk
    /** Opening a locked profile's settings in Manage profiles. */
    data class Edit(override val profile: Profile, override val error: String? = null) : PinAsk
    /** Choosing a new PIN: first entry, then the same again. */
    data class Choose(override val profile: Profile, val first: String? = null, override val error: String? = null) : PinAsk
}

@HiltViewModel
class ProfilesViewModel @Inject constructor(private val repo: ProfileRepository) : ViewModel() {
    private val editor = MutableStateFlow(ProfilesUiState())

    val state: StateFlow<ProfilesUiState> = combine(repo.profiles, repo.activeProfileId, editor) { list, active, e ->
        e.copy(profiles = list, activeId = active)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfilesUiState())

    private var afterUnlock: (() -> Unit)? = null

    fun pick(profile: Profile, then: () -> Unit) = viewModelScope.launch {
        if (profile.locked && profile.id !in repo.unlockedThisSession.value) {
            afterUnlock = then
            editor.value = editor.value.copy(pin = PinAsk.Unlock(profile))
            return@launch
        }
        repo.switchTo(profile.id)
        then()
    }

    fun cancelPin() { editor.value = editor.value.copy(pin = null) }

    /** The active profile is locked and was not opened with its PIN yet: the picker must not be left with Back. */
    fun mustPick(): Boolean = state.value.profiles.firstOrNull { it.id == state.value.activeId }?.let { it.locked && it.id !in repo.unlockedThisSession.value } == true

    fun submitPin(pin: String) = viewModelScope.launch {
        val ask = editor.value.pin ?: return@launch
        when (ask) {
            is PinAsk.Choose -> when {
                ask.first == null -> editor.value = editor.value.copy(pin = ask.copy(first = pin, error = null))
                ask.first != pin -> editor.value = editor.value.copy(pin = PinAsk.Choose(ask.profile, error = "The two didn't match. Start again."))
                else -> {
                    repo.setPin(ask.profile.id, pin)
                    editor.value = editor.value.copy(pin = null, message = "${ask.profile.name} is locked with a PIN.")
                }
            }
            else -> when (val r = repo.checkPin(ask.profile.id, pin)) {
                is com.magstrem.core.data.ProfileRepository.PinResult.Ok -> {
                    editor.value = editor.value.copy(pin = null)
                    if (ask is PinAsk.Unlock) { repo.switchTo(ask.profile.id); afterUnlock?.invoke(); afterUnlock = null }
                    else unlockedForEdit += ask.profile.id
                    if (ask is PinAsk.Edit) startEdit(ask.profile)
                }
                is com.magstrem.core.data.ProfileRepository.PinResult.Wrong -> editor.value = editor.value.copy(pin = retry(ask, "Wrong PIN."))
                is com.magstrem.core.data.ProfileRepository.PinResult.Wait ->
                    editor.value = editor.value.copy(pin = retry(ask, "Too many tries. Wait ${(r.ms + 999) / 1000} s."))
            }
        }
    }

    private fun retry(ask: PinAsk, error: String): PinAsk = when (ask) {
        is PinAsk.Unlock -> ask.copy(error = error)
        is PinAsk.Edit -> ask.copy(error = error)
        is PinAsk.Choose -> ask.copy(error = error)
    }

    /** Locked profiles opened with their PIN in this visit to Manage profiles. */
    private val unlockedForEdit = HashSet<Long>()

    /** Editing a locked profile needs its PIN first (so a child cannot simply remove the lock). */
    fun requestEdit(p: Profile) {
        if (p.locked && p.id !in unlockedForEdit && p.id !in repo.unlockedThisSession.value) editor.value = editor.value.copy(pin = PinAsk.Edit(p))
        else startEdit(p)
    }

    fun choosePin() { editor.value.editing?.takeIf { it.id != 0L }?.let { editor.value = editor.value.copy(pin = PinAsk.Choose(it)) } }

    fun removePin() = viewModelScope.launch {
        val p = editor.value.editing ?: return@launch
        repo.setPin(p.id, null)
        editor.value = editor.value.copy(editing = p.copy(locked = false), message = "${p.name} no longer needs a PIN.")
    }

    fun toggleLiveTv() = viewModelScope.launch {
        val p = editor.value.editing ?: return@launch
        repo.setLiveTvOff(p.id, !p.liveTvOff)
        editor.value = editor.value.copy(editing = p.copy(liveTvOff = !p.liveTvOff))
    }

    fun startCreate() = editor.value.let { editor.value = it.copy(editing = Profile(0, "", it.profiles.size), draftName = "", draftColor = state.value.profiles.size, message = null) }
    fun startEdit(p: Profile) {
        val fresh = state.value.profiles.firstOrNull { it.id == p.id } ?: p
        editor.value = editor.value.copy(editing = fresh, draftName = fresh.name, draftColor = fresh.colorIndex, message = null)
    }
    fun setName(v: String) { editor.value = editor.value.copy(draftName = v.take(24)) }
    fun nextColor() { editor.value = editor.value.copy(draftColor = editor.value.draftColor + 1) }
    fun cancelEdit() { editor.value = editor.value.copy(editing = null) }

    fun save() = viewModelScope.launch {
        val e = editor.value
        val p = e.editing ?: return@launch
        if (e.draftName.isBlank()) { editor.value = e.copy(message = "Enter a name"); return@launch }
        if (p.id == 0L) repo.create(e.draftName, e.draftColor) else repo.rename(p.id, e.draftName, e.draftColor)
        editor.value = e.copy(editing = null, message = null)
    }

    /** Irreversible (removes the profile's favourites, history and reminders): requires a second press. */
    fun delete(p: Profile) = viewModelScope.launch {
        val e = editor.value
        if (e.pendingDelete != p.id) { editor.value = e.copy(pendingDelete = p.id); return@launch }
        val ok = repo.delete(p.id)
        editor.value = e.copy(pendingDelete = null, message = if (ok) null else "At least one profile is required")
    }
}
