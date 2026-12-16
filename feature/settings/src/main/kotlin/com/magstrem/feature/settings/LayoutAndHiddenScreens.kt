package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.model.Channel
import com.magstrem.core.model.HomeLayoutDefaults
import com.magstrem.core.model.HomeRowSetting
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeLayoutViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {
    val rows: StateFlow<List<HomeRowSetting>> = profiles.activeProfileId.flatMapLatest { settings.homeLayout(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeLayoutDefaults.rows)

    private fun save(new: List<HomeRowSetting>) = viewModelScope.launch { settings.setHomeLayout(profiles.activeId(), new) }

    fun toggle(index: Int) = save(rows.value.mapIndexed { i, r -> if (i == index) r.copy(enabled = !r.enabled) else r })

    fun move(index: Int, delta: Int) {
        val target = index + delta
        if (target !in rows.value.indices) return
        save(rows.value.toMutableList().apply { add(target, removeAt(index)) })
    }

    fun reset() = save(HomeLayoutDefaults.rows)
}

/** Per-profile Home row order and visibility. */
@Composable
fun HomeLayoutScreen(viewModel: HomeLayoutViewModel = hiltViewModel()) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    AmbientBackground {
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Text("Home screen", style = MaterialTheme.typography.displaySmall)
                    Text("Choose which rows appear on Home for this profile, and their order.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                }
            }
            itemsIndexed(rows, key = { _, r -> r.row.name }) { i, r ->
                GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(r.row.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = if (r.enabled) MagColors.TextPrimary else MagColors.TextSecondary)
                        MagButton(if (r.enabled) "Shown" else "Hidden", { viewModel.toggle(i) })
                        MagButton("Up", { viewModel.move(i, -1) }, enabled = i > 0)
                        MagButton("Down", { viewModel.move(i, +1) }, enabled = i < rows.lastIndex)
                    }
                }
            }
            item { MagButton("Reset to default", viewModel::reset, Modifier.padding(top = 12.dp)) }
        }
    }
}

@HiltViewModel
class HiddenChannelsViewModel @Inject constructor(private val channels: ChannelRepository) : ViewModel() {
    val hidden: StateFlow<List<Channel>?> = channels.observeHidden().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun unhide(c: Channel) = viewModelScope.launch { channels.setHidden(c, false) }
}

@Composable
fun HiddenChannelsScreen(viewModel: HiddenChannelsViewModel = hiltViewModel()) {
    val hidden by viewModel.hidden.collectAsStateWithLifecycle()
    AmbientBackground {
        val list = hidden ?: return@AmbientBackground
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Text("Hidden channels", style = MaterialTheme.typography.displaySmall)
                    Text(
                        if (list.isEmpty()) "No hidden channels. Long-press a channel in Live TV to hide it." else "Hidden for this profile only.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                    )
                }
            }
            items(list, key = { it.id }) { c ->
                GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ChannelLogo(c.logoUrl, c.name, size = 44.dp)
                        Text("${c.number}  ${c.name}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        MagButton("Unhide", { viewModel.unhide(c) })
                    }
                }
            }
        }
    }
}
