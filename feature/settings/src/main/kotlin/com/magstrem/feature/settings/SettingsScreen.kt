package com.magstrem.feature.settings

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.model.BufferProfile
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(
    onAddSource: (SourceKind) -> Unit,
    onOpenEpgReview: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenHomeLayout: () -> Unit,
    onOpenHidden: () -> Unit,
    onOpenMediaSources: () -> Unit,
    onOpenMetadata: () -> Unit,
    onOpenSports: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenCaptions: () -> Unit,
    onOpenCompanion: () -> Unit,
    onOpenDeviceSetup: () -> Unit = {},
    onOpenGuideLook: () -> Unit = {},
    onOpenRemoteButtons: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    // Language lists slide in from the left; null when closed, else "audio" or "subtitles".
    var languagePicker by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val audioLangRow = remember { androidx.compose.ui.focus.FocusRequester() }
    val subtitleLangRow = remember { androidx.compose.ui.focus.FocusRequester() }
    AmbientBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 1100.dp),
            contentPadding = PaddingValues(horizontal = 56.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Settings", style = MaterialTheme.typography.displaySmall)
                    if (state.refreshing) { LoadingSpinner(size = 24.dp); Text("Refreshing…", color = MagColors.TextSecondary) }
                }
            }

            item { SettingRow("Phone & web setup", null, onOpenCompanion, subtitle = "Add playlists, guides, favourites and profiles from your phone, on your own network (pair with a code or QR).") }
            item { SettingRow("Remote buttons", null, onOpenRemoteButtons, subtitle = "Give your remote's buttons the jobs you want: colour keys, CH±, Info, Menu, CC, Record and more.") }
            item { SectionTitle("Profile", Modifier.padding(top = 16.dp)) }
            item { SettingRow("Profiles", null, onOpenProfiles, subtitle = "Add, rename or remove profiles. Each has its own favourites, history and home layout.") }
            item { SettingRow("Home screen layout", null, onOpenHomeLayout, subtitle = "Choose and order the rows on Home for this profile.") }
            item { SettingRow("Hidden channels", null, onOpenHidden, subtitle = "Restore channels you hid from lists.") }

            item { SectionTitle("Movies & series", Modifier.padding(top = 24.dp)) }
            item { SettingRow("Media servers", null, onOpenMediaSources, subtitle = "Jellyfin, Emby, Plex and network shares. Xtream accounts add their movies and series automatically.") }
            item { SettingRow("API keys & scrobbling", null, onOpenMetadata, subtitle = "Your own TMDB, OMDb and WeTrakr keys: posters, cast, ratings and scrobbling. Paste them from your phone.") }

            item { SectionTitle("Sports", Modifier.padding(top = 24.dp)) }
            item { SettingRow("Sports data", null, onOpenSports, subtitle = "football-data.org / TheSportsDB keys, preferred feeds, live score overlay.") }

            item { SectionTitle("Playlists", Modifier.padding(top = 24.dp)) }
            items(state.playlists, key = { "p${it.id}" }) { p ->
                val armed = state.pendingDelete == "p:${p.id}"
                // Down from the playlist goes to its own buttons. Left to itself the search prefers the wider
                // button row further down, whose middle lines up better with this full-width row.
                val actions = remember { androidx.compose.ui.focus.FocusRequester() }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingRow(
                        modifier = Modifier.focusProperties { down = actions },
                        title = p.name,
                        value = "${p.channelCount} ch",
                        subtitle = p.lastError?.let { "Last refresh failed: $it" }
                            ?: p.lastRefreshedAt?.let { "${p.type.label()} · updated ${fmt.format(Date(it))}" }
                            ?: "${p.type.label()} · not loaded yet",
                        onClick = { viewModel.refreshPlaylist(p.id) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.focusRequester(actions).tvRowGroup().padding(start = 12.dp)) {
                        MagButton("Refresh", { viewModel.refreshPlaylist(p.id) })
                        MagButton(if (armed) "Press again to delete" else "Delete", { viewModel.deletePlaylist(p.id) })
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.tvRowGroup().padding(top = 6.dp)) {
                    MagButton("Add M3U playlist", { onAddSource(SourceKind.M3U) })
                    MagButton("Add Xtream Codes", { onAddSource(SourceKind.XTREAM) })
                    if (state.playlists.isNotEmpty()) MagButton("Refresh all", viewModel::refreshAll)
                }
            }

            item { SectionTitle("TV guide (EPG)", Modifier.padding(top = 24.dp)) }
            item { SettingRow("Guide appearance", null, onOpenGuideLook, subtitle = "Channel numbers, logos and names, row height, hours on screen, text size, the groups column and more.") }
            items(state.epgSources, key = { "e${it.id}" }) { s ->
                val armed = state.pendingDelete == "e:${s.id}"
                SettingRow(
                    title = s.name,
                    value = if (armed) "Press again to remove" else null,
                    subtitle = guideSourceLine(s, fmt),
                    onClick = { viewModel.deleteEpgSource(s.id) },
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.epgSources.isNotEmpty()) Text("Select a guide source twice to remove it.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MagButton("Add XMLTV source", { onAddSource(SourceKind.EPG) })
                        MagButton("Update guide now", viewModel::refreshEpg)
                    }
                    // Right under the button, so pressing it visibly does something.
                    state.epgStatus?.let { status ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LoadingSpinner(size = 18.dp)
                            Text(status, style = MaterialTheme.typography.bodyLarge, color = MagColors.Sky)
                        }
                    }
                }
            }
            item {
                SettingRow(
                    title = "Review uncertain guide matches",
                    value = state.suggestionCount.toString(),
                    subtitle = "Channels whose guide was matched by name with low confidence are not used until you confirm them.",
                    onClick = onOpenEpgReview,
                )
            }
            item { SettingRow("Guide days to download", "${state.settings.epgDaysAhead}", viewModel::cycleEpgDays) }
            item {
                SettingRow(
                    "Guide time correction",
                    "%+d min".format(state.settings.epgTimeShiftMinutes),
                    viewModel::cycleEpgShift,
                    subtitle = "Applied on the next guide update. Use when programmes appear at the wrong time.",
                )
            }

            item { SectionTitle("Playback", Modifier.padding(top = 24.dp)) }
            item {
                SettingRow(
                    "Buffer profile", state.settings.bufferProfile.label(), viewModel::cycleBufferProfile,
                    subtitle = "Low latency starts and zaps fastest; Stable survives weak connections better. Applies to the next channel opened.",
                )
            }
            item {
                SettingRow(
                    "Group stream versions", if (state.settings.groupVariants) "On" else "Off", viewModel::toggleGroupVariants,
                    subtitle = "Show HD / FHD / 4K / backup copies of a channel as one entry with selectable versions.",
                )
            }
            item {
                SettingRow(
                    "Automatic failover", if (state.settings.autoFailover) "On" else "Off", viewModel::toggleAutoFailover,
                    subtitle = "If a stream fails, switch to the channel's next version automatically.",
                )
            }
            item {
                SettingRow(
                    "Pause & rewind live TV (timeshift)", state.settings.timeshiftMinutes.let { if (it == 0) "Off" else "$it min" }, viewModel::cycleTimeshift,
                    subtitle = "Keeps the last minutes of the channel on this device so you can pause and rewind. Works with direct MPEG-TS streams; uses the cache folder and leaves 1 GB free.",
                )
            }
            item {
                SettingRow(
                    "OK in the player's channel list", state.settings.channelListOk.label, viewModel::cycleChannelListOk,
                    subtitle = "\"Switch and close\" goes straight back to the picture. \"List stays open\" lets you keep browsing while the new channel plays; OK again on it closes the list.",
                )
            }
            item {
                SettingRow(
                    "Left on the player's group list", state.settings.groupsLeft.label, viewModel::cycleGroupsLeft,
                    subtitle = "While watching, OK or Left opens the channel list; Left again reaches the groups, and once more does this.",
                )
            }
            item {
                SettingRow(
                    "Match refresh rate to video", state.settings.frameRateMode.label, viewModel::cycleFrameRateMode,
                    subtitle = "Plays 24p films and 25/50 fps broadcasts at their own rate to avoid judder. \"Always\" may blank the screen for a moment when playback starts.",
                )
            }
            item {
                SettingRow(
                    "Keep movies on disk while watching", if (state.settings.vodDiskCache) "On" else "Off", viewModel::toggleVodDiskCache,
                    subtitle = "Seeking back and resuming are instant. Up to 2 GB of cache, always leaving 1 GB free.",
                )
            }
            item {
                SettingRow(
                    "Private viewing", if (state.settings.privateViewing) "On" else "Off", viewModel::togglePrivateViewing,
                    subtitle = "While on, nothing is added to Continue watching, recent channels or your media servers' watch history.",
                )
            }
            item {
                val cleared by viewModel.historyCleared.collectAsStateWithLifecycle()
                SettingRow(
                    "Clear viewing history", if (cleared) "Cleared" else null, viewModel::clearHistory,
                    subtitle = "Recommendations are computed on this TV from what this profile watched (kept 180 days, never uploaded). Clearing resets them.",
                )
            }
            item {
                SettingRow(
                    "Live previews", if (state.settings.livePreviews) "On" else "Off", viewModel::toggleLivePreviews,
                    subtitle = "Plays the featured channel, muted, behind the Home billboard. The guide never plays what you browse: its window shows what you were watching full screen, still playing, when you come back to it",
                )
            }
            item {
                val supported = androidx.compose.ui.platform.LocalContext.current.packageManager
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
                SettingRow(
                    "Picture-in-picture", if (!supported) "Not on this TV" else if (state.settings.pictureInPicture) "On" else "Off",
                    { if (supported) viewModel.togglePictureInPicture() },
                    subtitle = "Pressing Home while a channel or film plays keeps it in a small window over other apps. Closing the window stops it and frees the provider connection." +
                        if (supported) "" else " This TV does not offer picture-in-picture to apps.",
                )
            }
            item {
                SettingRow(
                    "Poster depth effect", if (state.settings.posterDepth) "On" else "Off", viewModel::togglePosterDepth,
                    subtitle = "Tilts posters beside the focused one in recommendation rows. Off keeps scrolling smoothest on slower TVs.",
                )
            }
            item { SectionTitle("Player for films and series", Modifier.padding(top = 24.dp)) }
            item {
                SettingRow("Player", state.settings.vodEngine.label, viewModel::cycleVodEngine,
                    subtitle = "mpv plays more formats in software (old codecs, unusual audio, styled ASS subtitles) and has its own picture filters. " +
                        "Live TV always uses the standard player. A title the standard player cannot decode offers \"Try with mpv\".")
            }
            if (state.settings.vodEngine == com.magstrem.core.model.VodEngine.MPV) {
                item {
                    SettingRow("mpv picture", state.settings.mpv.picture.label, viewModel::cycleMpvPicture,
                        subtitle = "Enhanced draws on the GPU: all subtitles, debanding, better scaling; HDR is converted to SDR. " +
                            "Direct hands the picture to the TV: HDR stays HDR and it is lightest, but mpv cannot show subtitles.")
                }
                if (state.settings.mpv.picture == com.magstrem.core.model.MpvPicture.ENHANCED) {
                    item { SettingRow("Debanding", if (state.settings.mpv.deband) "On" else "Off", viewModel::toggleMpvDeband, subtitle = "Smooths colour steps in skies and dark scenes. Costs GPU time; turn off if playback stutters.") }
                    item { SettingRow("Scaling", state.settings.mpv.scaling.label, viewModel::cycleMpvScaling, subtitle = "High quality sharpens lower-resolution video; Fast suits weaker TVs.") }
                }
            }
            item { SectionTitle("Picture and sound", Modifier.padding(top = 24.dp)) }
            item {
                SettingRow(
                    "Picture", state.settings.pictureMode.label, viewModel::cyclePictureMode,
                    subtitle = "Fit shows the whole picture; Stretch fills the screen (bars gone, shapes stretched); Zoom fills it by cutting the edges. Also in the player's controls.",
                )
            }
            item {
                SettingRow(
                    "Audio sync", com.magstrem.core.model.AudioSync.label(state.settings.audioDelayMs), viewModel::resetAudioDelay,
                    subtitle = "Set it while watching (player controls → Audio sync); it then stays for every channel. OK here puts it back in sync.",
                )
            }
            item {
                SettingRow(
                    "Audio language", com.magstrem.core.model.PreferredLanguages.name(state.settings.preferredAudioLanguage) ?: "Stream default",
                    { languagePicker = "audio" }, modifier = Modifier.focusRequester(audioLangRow),
                    subtitle = "Picked automatically when a channel or film has several sound tracks.",
                )
            }

            item { SectionTitle("Sound to your receiver", Modifier.padding(top = 24.dp)) }
            item {
                Text(
                    "Dolby and DTS sound is normally passed untouched to a receiver or soundbar that says it can play it. " +
                        "If a format gives silence or crackle, set it to be decoded on this TV instead. Applies from the next channel or film. " +
                        "With Bluetooth headphones connected everything is decoded automatically.",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                )
            }
            items(com.magstrem.core.model.PassthroughFormat.entries.toList(), key = { "pt-" + it.name }) { f ->
                SettingRow(f.label, if (f in state.settings.passthroughOff) "Decode on this TV" else "Send to receiver", { viewModel.togglePassthrough(f) })
            }

            item { SectionTitle("Subtitles", Modifier.padding(top = 24.dp)) }
            item {
                SettingRow(
                    "Subtitle language", com.magstrem.core.model.PreferredLanguages.name(state.settings.preferredSubtitleLanguage) ?: "Off",
                    { languagePicker = "subtitles" }, modifier = Modifier.focusRequester(subtitleLangRow),
                    subtitle = "Shows subtitles in this language whenever a stream has them. Off: subtitles only when you turn them on.",
                )
            }
            item { SettingRow("AI live captions", state.settings.captions.provider.label, onOpenCaptions, subtitle = "Generated captions for programmes without subtitles.") }
            item { SettingRow("Text size", state.settings.subtitleStyle.size.label, viewModel::cycleSubtitleSize) }
            item { SettingRow("Background", state.settings.subtitleStyle.background.label, viewModel::cycleSubtitleBackground) }
            item { SettingRow("Colour", state.settings.subtitleStyle.color.label, viewModel::cycleSubtitleColor) }
            item { SettingRow("Height above the bottom", "${state.settings.subtitleStyle.bottomPaddingPercent} %", viewModel::cycleSubtitlePosition) }
            item { SettingRow("Channel number entry timeout", "${state.settings.numericEntryTimeoutMs} ms", viewModel::cycleNumericTimeout) }
            item { SettingRow("Show stream details in info bar", if (state.settings.showStreamInfo) "On" else "Off", viewModel::toggleStreamInfo) }
            item {
                SettingRow(
                    "Resume last channel on launch", if (state.settings.autoPlayLastChannel) "On" else "Off", viewModel::toggleAutoPlay,
                )
            }

            item { SectionTitle("About this device", Modifier.padding(top = 24.dp)) }
            item {
                SettingRow("Set up for this TV", null, onOpenDeviceSetup, subtitle = "Reads this TV's memory, display, decoders and storage and suggests buffer, frame-rate and preview settings. One press applies them; Undo brings yours back.")
            }
            item {
                SettingRow("Decoder & audio diagnostics", null, onOpenDiagnostics, subtitle = "Hardware decoders, HDR, refresh rates and audio passthrough reported by this TV.")
            }
            item { SettingRow("Open-source licences", "GPL-3.0", onOpenLicenses, subtitle = "MagStrem AI is free software under the GNU GPL v3; it includes FFmpeg (LGPL) and dav1d (BSD).") }
        }
        val picking = languagePicker
        val current = if (picking == "audio") state.settings.preferredAudioLanguage else state.settings.preferredSubtitleLanguage
        com.magstrem.core.designsystem.GroupsPanel(
            open = picking != null,
            entries = listOf(com.magstrem.core.designsystem.GroupEntry("", if (picking == "audio") "Stream default" else "Off", selected = current == null)) +
                com.magstrem.core.model.PreferredLanguages.all.map { (code, name) -> com.magstrem.core.designsystem.GroupEntry(code, name, selected = code == current) },
            onPick = { e ->
                val code = e.key.ifEmpty { null }
                if (picking == "audio") viewModel.setAudioLanguage(code) else viewModel.setSubtitleLanguage(code)
                languagePicker = null
                runCatching { (if (picking == "audio") audioLangRow else subtitleLangRow).requestFocus() }
            },
            onClose = {
                languagePicker = null
                runCatching { (if (picking == "audio") audioLangRow else subtitleLangRow).requestFocus() }
            },
            title = if (picking == "audio") "Audio language" else "Subtitle language",
        )
    }
}

private fun com.magstrem.core.model.PlaylistSourceType.label() = when (this) {
    com.magstrem.core.model.PlaylistSourceType.XTREAM -> "Xtream Codes"
    else -> "M3U"
}

private fun BufferProfile.label() = when (this) {
    BufferProfile.LOW_LATENCY -> "Low latency"
    BufferProfile.BALANCED -> "Balanced"
    BufferProfile.STABLE -> "Stable"
}

/**
 * One guide source's status: when it last worked (or why it failed), how many programmes it holds, and for a
 * playlist's own guide how many of its channels are linked to guide data, so an empty guide explains itself.
 */
internal fun guideSourceLine(s: com.magstrem.core.model.EpgSource, fmt: java.text.DateFormat): String {
    val parts = mutableListOf<String>()
    if (s.lastError != null) parts += "Last update failed: ${s.lastError}"
    s.lastRefreshedAt?.let { parts += "updated ${fmt.format(Date(it))}" } ?: if (s.lastError == null) parts += "not downloaded yet" else Unit
    s.programmes?.let { parts += "%,d programmes".format(it) }
    if (s.matchedChannels != null && s.playlistChannels != null && s.playlistChannels!! > 0) parts += "%,d of %,d channels matched".format(s.matchedChannels, s.playlistChannels)
    return (listOf(s.url) + parts).joinToString(" · ")
}
