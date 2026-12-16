package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AccentGrid
import com.magstrem.core.designsystem.ActiveTheme
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.SwitchRow
import com.magstrem.core.designsystem.ThemeManager
import com.magstrem.core.designsystem.ThemePresets
import com.magstrem.core.designsystem.ThemePreviewCard
import com.magstrem.core.designsystem.ThemePreviewSession
import com.magstrem.core.model.AccentSource
import com.magstrem.core.model.AppearanceSettings
import com.magstrem.core.model.ChannelRowDensity
import com.magstrem.core.model.HomeRowDensity
import com.magstrem.core.model.NightMode
import com.magstrem.core.model.OsdBackdrop
import com.magstrem.core.model.OsdInfo
import com.magstrem.core.model.OsdPosition

private fun <E : Enum<E>> E.next(values: List<E>): E = values[(values.indexOf(this) + 1) % values.size]

/** Banner timeouts offered, in seconds; 0 = stays until Back or Info. */
internal val OSD_TIMEOUTS = listOf(2, 4, 6, 8, 10, 0)

internal fun osdTimeoutLabel(s: Int) = if (s == 0) "Stays until Back" else "$s s"

/**
 * Settings → Appearance & themes. Everything here is one [AppearanceSettings] value: each row writes the whole
 * value at once, and Reset writes [AppearanceSettings.Default]. Moving the cursor over a theme previews it in
 * the card beside the list only (the rest of the app keeps its theme); OK applies it.
 */
internal fun LazyListScope.appearancePane(state: SettingsUiState, viewModel: SettingsViewModel, preview: ThemePreviewSession) {
    val a = state.settings.appearance
    fun set(change: (AppearanceSettings) -> AppearanceSettings) = viewModel.updateAppearance(change)

    item { SectionTitle("Theme") }
    ThemePresets.all.forEach { t ->
        item(key = "theme-${t.id}") {
            SettingRow(
                t.name, if (a.themeId == t.id) "In use" else null,
                onClick = { set { it.copy(themeId = t.id) }; preview.cancel() },
                subtitle = if (t.focusStyle == com.magstrem.core.designsystem.FocusStyle.RING) "Focus: thick ring" else "Focus: light card",
                modifier = Modifier.onFocusChanged { if (it.isFocused) preview.hover(ThemeManager.resolve(a.copy(themeId = t.id))) },
            )
        }
    }
    item {
        val label = when (val s = a.accent) { AccentSource.Preset -> "Theme colour"; AccentSource.FromArtwork -> "From artwork (info banner only)"; is AccentSource.Custom -> "Your colour" }
        SettingRow(
            "Accent colour", label,
            onClick = {
                set {
                    it.copy(accent = when (it.accent) {
                        AccentSource.Preset -> AccentSource.Custom(0x38BDF8)
                        is AccentSource.Custom -> AccentSource.FromArtwork
                        AccentSource.FromArtwork -> AccentSource.Preset
                    })
                }
            },
            subtitle = "Theme colour, a colour you pick, or the playing title's own colour on its page and banner (never the menus).",
            modifier = Modifier.onFocusChanged { if (it.isFocused) preview.cancel() },
        )
    }
    (a.accent as? AccentSource.Custom)?.let { custom ->
        item {
            val base = ThemePresets.byId(a.themeId)
            val result = ThemeManager.withAccent(base, Color(0xFF000000L or custom.hex))
            AccentGrid(
                selected = custom.hex, onPick = { hex -> set { it.copy(accent = AccentSource.Custom(hex)) } },
                modifier = Modifier.padding(vertical = 6.dp),
                note = if (result.adjusted) "made lighter so text in it stays readable" else null,
            )
        }
    }
    item {
        SettingRow(
            "Extra contrast", a.nightMode.label, onClick = { set { it.copy(nightMode = it.nightMode.next(NightMode.entries)) } },
            subtitle = "Brighter secondary text and a thicker focus ring. \"Follow the TV\" uses Android's high-contrast text setting.",
            modifier = Modifier.onFocusChanged { if (it.isFocused) preview.cancel() },
        )
    }

    item { SectionTitle("Layout") }
    item { SettingRow("Cards per row on Home", a.homeRows.label, onClick = { set { it.copy(homeRows = it.homeRows.next(HomeRowDensity.entries)) } }, subtitle = "Large cards (4 per row) show more artwork; 6 per row shows more titles at once.") }
    item { SettingRow("Channel list rows", a.channelRows.label, onClick = { set { it.copy(channelRows = it.channelRows.next(ChannelRowDensity.entries)) } }, subtitle = "Compact fits the most channels; Poster adds room for two lines of programme.") }
    item { SwitchRow("Depth on layered artwork", a.parallax, { set { it.copy(parallax = !it.parallax) } }, subtitle = "Posters with a logo over the picture move slightly when focused. Plain pictures never move.") }

    item { SectionTitle("Info banner") }
    item {
        val t = state.settings.osdTimeoutSeconds
        SettingRow("On screen after changing channel", osdTimeoutLabel(t), onClick = { viewModel.setOsdTimeout(OSD_TIMEOUTS[(OSD_TIMEOUTS.indexOf(t).coerceAtLeast(0) + 1) % OSD_TIMEOUTS.size]) })
    }
    item { SettingRow("Channel details", a.osdPosition.label, onClick = { set { it.copy(osdPosition = it.osdPosition.next(OsdPosition.entries)) } }, subtitle = "In the glass panel with the controls at the bottom, or on their own card at the top of the picture.") }
    item {
        SettingRow(
            "Shade behind the banner", a.osdBackdrop.label, onClick = { set { it.copy(osdBackdrop = it.osdBackdrop.next(OsdBackdrop.entries)) } },
            subtitle = "How much the picture is darkened behind the text. (The live picture cannot be blurred.)",
        )
    }
    fun info(title: String, on: Boolean, change: (OsdInfo) -> OsdInfo) = item { SwitchRow(title, on, { set { it.copy(osdInfo = change(it.osdInfo)) } }) }
    info("Picture: resolution and HDR", a.osdInfo.resolution) { it.copy(resolution = !it.resolution) }
    info("Sound format", a.osdInfo.audioCodec) { it.copy(audioCodec = !it.audioCodec) }
    info("Bitrate", a.osdInfo.bitrate) { it.copy(bitrate = !it.bitrate) }
    info("Catch-up available", a.osdInfo.catchupTag) { it.copy(catchupTag = !it.catchupTag) }
    info("Clock", a.osdInfo.clock) { it.copy(clock = !it.clock) }

    item { SectionTitle("Screen") }
    item {
        val all = com.magstrem.core.model.ScreenDensity.entries
        SettingRow(
            "Screen density", a.screenDensity.label,
            onClick = { set { it.copy(screenDensity = all[(it.screenDensity.ordinal + 1) % all.size]) } },
            subtitle = "How much fits on the TV: Dense shows the most channels and titles at once, Large draws everything bigger. Applies to every screen.",
        )
    }
    item {
        SwitchRow(
            "Use the whole screen width", a.fullWidth, { set { it.copy(fullWidth = !it.fullWidth) } },
            subtitle = "Screens run to the left and right edges of the TV. Turn off if your TV cuts off the edges of the picture.",
        )
    }
    item { SectionTitle("Text") }
    item {
        val scales = AppearanceSettings.FONT_SCALES
        SettingRow(
            "Text size", "${(a.fontScale * 100).toInt()} %",
            onClick = { set { it.copy(fontScale = scales[(scales.indexOf(it.fontScale).coerceAtLeast(0) + 1) % scales.size]) } },
            subtitle = "Resizes text only; nothing goes below the smallest readable size.",
        )
    }
    item { SectionTitle("Reset") }
    item { SettingRow("Back to the original look", null, onClick = { viewModel.resetAppearance(); preview.cancel() }, subtitle = "Lumen theme, theme colour, standard sizes and banner.") }
}

/** The preview beside the list: the theme under the cursor, or the theme in use. */
@Composable
internal fun AppearancePreview(preview: ThemePreviewSession, modifier: Modifier = Modifier) {
    val shown = preview.previewing ?: ActiveTheme.tokens
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (preview.previewing != null) "Preview · OK to use it" else "In use", style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
        ThemePreviewCard(shown, Modifier.fillMaxWidth())
    }
}
