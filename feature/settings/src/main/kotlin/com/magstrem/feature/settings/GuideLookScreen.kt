package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import com.magstrem.core.designsystem.TvTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.model.GuideCategoryMode
import com.magstrem.core.model.GuideHeaderMode
import com.magstrem.core.model.GuideLook
import com.magstrem.core.model.GuideRowSize
import com.magstrem.core.model.GuideTextSize
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GuideLookViewModel @Inject constructor(private val settings: SettingsRepository) : ViewModel() {
    val look: StateFlow<GuideLook> = settings.settings.map { it.guideLook }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GuideLook())

    fun change(update: (GuideLook) -> GuideLook) = viewModelScope.launch { settings.setGuideLook(GuideLook.decode(update(look.value).encode())) }
}

/** The next value in [list] after [current], wrapping round. */
internal fun <T> List<T>.after(current: T): T = this[(indexOf(current) + 1) % size]

/**
 * Guide appearance: every choice applies at once and is kept for next time. OK changes a row to its next
 * value. At least one of number, logo and name always stays on, so channels can be told apart.
 */
@Composable
fun GuideLookScreen(viewModel: GuideLookViewModel = hiltViewModel()) {
    val l by viewModel.look.collectAsStateWithLifecycle()
    fun onOff(v: Boolean) = if (v) "On" else "Off"
    fun hours(h: Float) = if (h % 1f == 0f) "${h.toInt()} h" else "$h h"
    AmbientBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 1000.dp),
            contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Text("Guide appearance", style = MaterialTheme.typography.displaySmall) }
            item { Text("Changes show in the guide straight away. OK switches a row to its next choice.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary) }

            item { SectionTitle("Channels", Modifier.padding(top = 16.dp)) }
            item { SettingRow("Channel numbers", onOff(l.channelNumbers), { viewModel.change { it.copy(channelNumbers = !it.channelNumbers) } }) }
            item { SettingRow("Channel logos", onOff(l.channelLogos), { viewModel.change { it.copy(channelLogos = !it.channelLogos) } }) }
            item {
                SettingRow("Channel names", onOff(l.channelNames), { viewModel.change { it.copy(channelNames = !it.channelNames) } },
                    subtitle = if (!l.channelLogos && !l.channelNumbers) "Stays on while numbers and logos are off." else null)
            }
            item {
                SettingRow("Channel order", l.channelSort.label, { viewModel.change { it.copy(channelSort = com.magstrem.core.model.ChannelSort.entries.after(it.channelSort)) } },
                    subtitle = "For every group without an order of its own. Hold OK on a group in the guide to give it one, rename it or hide it.")
            }
            item {
                SettingRow("Open on Favourites", onOff(l.openOnFavourites), { viewModel.change { it.copy(openOnFavourites = !it.openOnFavourites) } },
                    subtitle = "With favourite channels, the guide opens on them; All channels is one press up.")
            }
            item {
                SettingRow("Remove country tags from names", onOff(l.removeNameTags), { viewModel.change { it.copy(removeNameTags = !it.removeNameTags) } },
                    subtitle = "\"UK | Sky Sports 1\" shows as \"Sky Sports 1\", \"[FR] TF1\" as \"TF1\". Only the guide's display changes.")
            }
            // Drafts while typing; each change is saved as the cleaned list.
            item {
                var draft by remember { mutableStateOf<String?>(null) }
                TvTextField(
                    draft ?: l.namePrefixes.joinToString(", "),
                    { v -> draft = v; viewModel.change { it.copy(namePrefixes = com.magstrem.core.model.ChannelNames.parseList(v)) } },
                    "Also remove from the start of names", Modifier.fillMaxWidth(), placeholder = "e.g. NCAAF:, VIP | (commas between)",
                )
            }
            item {
                var draft by remember { mutableStateOf<String?>(null) }
                TvTextField(
                    draft ?: l.nameSuffixes.joinToString(", "),
                    { v -> draft = v; viewModel.change { it.copy(nameSuffixes = com.magstrem.core.model.ChannelNames.parseList(v)) } },
                    "Also remove from the end of names", Modifier.fillMaxWidth(), placeholder = "e.g. HD, FHD, (backup)",
                )
            }

            item { SectionTitle("Remote", Modifier.padding(top = 16.dp)) }
            item {
                SettingRow("OK on a channel", if (l.okPreviewFirst) "Play in the guide window first" else "Full screen", { viewModel.change { it.copy(okPreviewFirst = !it.okPreviewFirst) } },
                    subtitle = "Guide window first: OK plays the channel in the picture at the top and you stay in the guide; OK again goes full screen without reconnecting. Hold OK for the channel's options.")
            }

            item { SectionTitle("Layout", Modifier.padding(top = 16.dp)) }
            item { SettingRow("Row height", l.rowSize.label, { viewModel.change { it.copy(rowSize = GuideRowSize.entries.after(it.rowSize)) } }, subtitle = "Smaller rows fit more channels on screen.") }
            item { SettingRow("Hours on screen", hours(l.hoursOnScreen), { viewModel.change { it.copy(hoursOnScreen = GuideLook.HOURS.after(it.hoursOnScreen)) } }) }
            item { SettingRow("Text size", l.textSize.label, { viewModel.change { it.copy(textSize = GuideTextSize.entries.after(it.textSize)) } }) }
            item { SettingRow("Information at the top", l.header.label, { viewModel.change { it.copy(header = GuideHeaderMode.entries.after(it.header)) } }) }
            item {
                SettingRow("Groups column", l.categories.label, { viewModel.change { it.copy(categories = GuideCategoryMode.entries.after(it.categories)) } },
                    subtitle = "Folding away: Right into the guide hides the groups for a wider grid; Left brings them back.")
            }

            item { SectionTitle("Programmes", Modifier.padding(top = 16.dp)) }
            item { SettingRow("Start time in each programme", onOff(l.startTimes), { viewModel.change { it.copy(startTimes = !it.startTimes) } }) }
            item { SettingRow("Grey out programmes that have ended", onOff(l.dimEnded), { viewModel.change { it.copy(dimEnded = !it.dimEnded) } }) }
            item {
                SettingRow("Colour programmes by type", onOff(l.typeColours), { viewModel.change { it.copy(typeColours = !it.typeColours) } },
                    subtitle = "Soft colours, light enough that titles and live scores stay easy to read. The kind comes from the guide's own " +
                        "categories, or the channel's group when the guide gives none; anything else stays uncoloured.")
            }
            if (l.typeColours) item { ProgrammeTypeLegend() }
            item { SettingRow("Red dot on live sport", onOff(l.sportDots), { viewModel.change { it.copy(sportDots = !it.sportDots) } }) }
            item { SettingRow("Line at the current time", onOff(l.nowLine), { viewModel.change { it.copy(nowLine = !it.nowLine) } }) }
            item { SettingRow("Clock in the corner", onOff(l.clock), { viewModel.change { it.copy(clock = !it.clock) } }) }

            item { SettingRow("Back to the standard look", null, { viewModel.change { GuideLook() } }, Modifier.padding(top = 16.dp)) }
        }
    }
}

/** What each programme colour means, drawn as the guide draws it: the faint tint with its stronger edge. */
@Composable
private fun ProgrammeTypeLegend() {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(start = 8.dp, top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.magstrem.core.model.ProgrammeType.entries.forEach { type ->
            val hue = com.magstrem.core.designsystem.ProgrammeTypePalette.of(type)
            val shape = androidx.compose.foundation.shape.RoundedCornerShape(5.dp)
            androidx.compose.foundation.layout.Row(
                Modifier.clip(shape).background(MagColors.overlay(0.06f)).background(hue.copy(alpha = com.magstrem.core.designsystem.ProgrammeTypePalette.TINT))
                    .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.foundation.layout.Box(
                    Modifier.width(3.dp).height(18.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                        .background(hue.copy(alpha = com.magstrem.core.designsystem.ProgrammeTypePalette.EDGE)),
                )
                Text(type.label, style = MaterialTheme.typography.titleSmall, color = MagColors.Text)
            }
        }
    }
}
