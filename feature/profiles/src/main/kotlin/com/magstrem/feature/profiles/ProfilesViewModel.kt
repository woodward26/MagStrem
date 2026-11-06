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
)

@HiltViewModel
class ProfilesViewModel @Inject constructor(private val repo: ProfileRepository) : ViewModel() {
    private val editor = MutableStateFlow(ProfilesUiState())

    val state: StateFlow<ProfilesUiState> = combine(repo.profiles, repo.activeProfileId, editor) { list, active, e ->
        e.copy(profiles = list, activeId = active)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfilesUiState())

    fun pick(profile: Profile, then: () -> Unit) = viewModelScope.launch {
        repo.switchTo(profile.id)
        then()
    }

    fun startCreate() = editor.value.let { editor.value = it.copy(editing = Profile(0, "", it.profiles.size), draftName = "", draftColor = state.value.profiles.size, message = null) }
    fun startEdit(p: Profile) { editor.value = editor.value.copy(editing = p, draftName = p.name, draftColor = p.colorIndex, message = null) }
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
