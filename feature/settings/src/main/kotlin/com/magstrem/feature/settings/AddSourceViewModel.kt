package com.magstrem.feature.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.work.RefreshScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URI
import javax.inject.Inject

data class AddSourceState(
    val kind: SourceKind,
    val name: String = "",
    val url: String = "",
    val epgUrl: String = "",
    val userAgent: String = "",
    val username: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val done: Boolean = false,
)

@HiltViewModel
class AddSourceViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val playlists: PlaylistRepository,
    private val epg: EpgRepository,
    private val scheduler: RefreshScheduler,
) : ViewModel() {
    private val kind = runCatching { SourceKind.valueOf(savedState.get<String>("kind").orEmpty()) }.getOrDefault(SourceKind.M3U)
    private val _state = MutableStateFlow(AddSourceState(kind))
    val state: StateFlow<AddSourceState> = _state.asStateFlow()

    fun update(transform: AddSourceState.() -> AddSourceState) = _state.update { it.transform().copy(error = null) }

    fun submit() {
        val s = _state.value
        if (s.busy) return
        validate(s)?.let { msg -> _state.update { it.copy(error = msg) }; return }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching {
                when (s.kind) {
                    SourceKind.M3U -> scheduler.refreshNow(playlists.addM3u(s.name.ifBlank { "Playlist" }, s.url, s.epgUrl.ifBlank { null }, s.userAgent.ifBlank { null }))
                    SourceKind.XTREAM -> scheduler.refreshNow(playlists.addXtream(s.name.ifBlank { "Xtream" }, s.url, s.username, s.password))
                    SourceKind.EPG -> { epg.addSource(s.name, s.url); scheduler.refreshEpgNow() }
                }
            }.onSuccess {
                _state.update { it.copy(busy = false, done = true) }
            }.onFailure { e ->
                _state.update { it.copy(busy = false, error = Redaction.text(e.message ?: "Could not add this source.")) }
            }
        }
    }

    private fun validate(s: AddSourceState): String? {
        if (!isHttpUrl(s.url, allowBareHost = s.kind == SourceKind.XTREAM)) {
            return if (s.kind == SourceKind.XTREAM) "Enter the server address, e.g. http://provider.example:8080" else "Enter a full http:// or https:// URL"
        }
        if (s.kind == SourceKind.M3U && s.epgUrl.isNotBlank() && !isHttpUrl(s.epgUrl, false)) return "The guide URL must start with http:// or https://"
        if (s.kind == SourceKind.XTREAM && (s.username.isBlank() || s.password.isEmpty())) return "Username and password are required"
        return null
    }

    private fun isHttpUrl(raw: String, allowBareHost: Boolean): Boolean {
        val v = raw.trim().let { if (allowBareHost && "://" !in it) "http://$it" else it }
        return runCatching { URI(v) }.getOrNull()?.let { (it.scheme == "http" || it.scheme == "https") && !it.host.isNullOrBlank() } == true
    }
}
