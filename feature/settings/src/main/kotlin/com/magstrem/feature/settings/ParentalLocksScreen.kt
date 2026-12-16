package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.ParentalLocks
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SwitchRow
import com.magstrem.core.designsystem.tvRowGroup
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One playlist's groups for the lock list. */
data class LockGroups(val playlistId: Long, val playlistName: String, val groups: List<String>)

data class ParentalUi(
    /** The main profile has a PIN: without one, locks cannot be set. */
    val canLock: Boolean = false,
    val mainName: String = "",
    val playlists: List<LockGroups> = emptyList(),
    val lockedGroups: Set<String> = emptySet(),
    /** Locked single channels as `playlistId:remoteId`, with their names where the channel is still in its playlist. */
    val lockedChannels: List<Pair<String, String>> = emptyList(),
    val open: Boolean = false,
)

@HiltViewModel
class ParentalLocksViewModel @Inject constructor(
    private val locks: ParentalLocks,
    playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    profiles: ProfileRepository,
) : ViewModel() {
    private val groups = playlists.observe().flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptyList())
        else combine(list.map { p -> channels.observeCategories(p.id).map { cats -> LockGroups(p.id, p.name, cats.map { it.name }) } }) { it.toList() }
    }

    val ui: StateFlow<ParentalUi> = combine(groups, locks.lockedGroups, locks.lockedChannels, locks.unlocked, profiles.profiles) { g, lg, lc, open, all ->
        val main = all.firstOrNull()
        val named = lc.map { key ->
            val (pid, rid) = key.substringBefore(':').toLongOrNull() to key.substringAfter(':')
            key to (pid?.let { runCatching { channels.channelByRemoteId(it, rid)?.name }.getOrNull() } ?: "Channel no longer in its playlist")
        }.sortedBy { it.second.lowercase() }
        ParentalUi(canLock = main?.locked == true, mainName = main?.name.orEmpty(), playlists = g, lockedGroups = lg, lockedChannels = named, open = open)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ParentalUi())

    fun toggleGroup(playlistId: Long, group: String) = viewModelScope.launch {
        locks.setGroupLocked(playlistId, group, ParentalLocks.groupKey(playlistId, group) !in ui.value.lockedGroups)
    }

    fun unlockChannel(key: String) = viewModelScope.launch {
        val pid = key.substringBefore(':').toLongOrNull() ?: return@launch
        channels.channelByRemoteId(pid, key.substringAfter(':'))?.let { locks.setChannelLocked(it, false) }
            ?: locks.forgetChannel(key)
    }

    fun lockNow() = locks.relock()
}

/**
 * Settings → Parental locks: lock whole channel groups here, single channels from the guide's channel options.
 * Locks hold for every profile and open with the main profile's PIN for the rest of the session.
 */
@Composable
fun ParentalLocksScreen(viewModel: ParentalLocksViewModel = hiltViewModel()) {
    val s by viewModel.ui.collectAsStateWithLifecycle()
    AmbientBackground {
        LazyColumn(Modifier.focusRestorer(), contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Parental locks", style = MaterialTheme.typography.displaySmall)
                Text(
                    "A locked group or channel does not play, preview or replay until the main profile's PIN is given; then all locks stay " +
                        "open until MagStrem is restarted or you lock them again here. Lock single channels from the guide (channel options).",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (!s.canLock) {
                item {
                    Text(
                        "Locks need a PIN on the main profile${if (s.mainName.isNotEmpty()) " (${s.mainName})" else ""}. Set one in Profiles first.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.Warning,
                    )
                }
                return@LazyColumn
            }
            item {
                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MagButton(if (s.open) "Lock again now" else "Locks are on", viewModel::lockNow, enabled = s.open)
                }
            }
            s.playlists.forEach { pl ->
                item(key = "pl-${pl.playlistId}") { SectionTitle(pl.playlistName, Modifier.padding(top = 10.dp)) }
                items(pl.groups, key = { "g-${pl.playlistId}-$it" }) { g ->
                    SwitchRow(g, ParentalLocks.groupKey(pl.playlistId, g) in s.lockedGroups, { viewModel.toggleGroup(pl.playlistId, g) })
                }
            }
            if (s.lockedChannels.isNotEmpty()) {
                item { SectionTitle("Locked channels", Modifier.padding(top = 10.dp)) }
                items(s.lockedChannels, key = { "c-${it.first}" }) { (key, name) -> SwitchRow(name, true, { viewModel.unlockChannel(key) }, subtitle = "Switch off to unlock") }
            }
        }
    }
}
