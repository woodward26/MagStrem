package com.magstrem.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.data.artwork.SpatialHealth
import com.magstrem.core.data.artwork.SpatialPosters
import com.magstrem.core.data.artwork.SpatialPostersConfig
import com.magstrem.core.data.artwork.SpatialPostersUrlBuilder
import com.magstrem.core.data.artwork.SpatialStatus
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.SwitchRow
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.SpatialBadgeStyle
import com.magstrem.core.model.SpatialPostersPrefs
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What is being typed and the answer of the last test; [url] is null until the viewer edits the saved address. */
data class SpatialPostersForm(val url: String? = null, val busy: Boolean = false, val result: String? = null)

@HiltViewModel
class SpatialPostersViewModel @Inject constructor(
    private val posters: SpatialPosters,
    vault: ByokCredentialStore,
) : ViewModel() {
    val config: StateFlow<SpatialPostersConfig> = posters.config
    val status: StateFlow<SpatialStatus> = posters.status
    /** Whether there is a TMDB v3 key that could be sent to the server. */
    val hasTmdbKey: StateFlow<Boolean> = vault.state.map { it.tmdbApiKeyMask != null }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _form = MutableStateFlow(SpatialPostersForm())
    val form: StateFlow<SpatialPostersForm> = _form.asStateFlow()

    fun samplePosterUrl(): String? = posters.samplePosterUrl()

    fun typeUrl(value: String) = _form.update { it.copy(url = value) }

    private fun change(block: (SpatialPostersPrefs) -> SpatialPostersPrefs) = viewModelScope.launch { posters.save(block(config.value.prefs)) }
    fun toggleEnabled() = change { it.copy(enabled = !it.enabled) }
    fun cycleStyle() = change { it.copy(badgeStyle = SpatialBadgeStyle.entries[(it.badgeStyle.ordinal + 1) % SpatialBadgeStyle.entries.size]) }
    fun toggleBadges() = change { it.copy(badges = !it.badges) }
    fun toggleRankings() = change { it.copy(rankings = !it.rankings) }
    fun toggleShareKey() = change { it.copy(shareTmdbKey = !it.shareTmdbKey) }

    /** Saves the typed address (once it reads as one) and checks the server for real; the answer says what happened. */
    fun testAndSave() {
        if (_form.value.busy) return
        viewModelScope.launch {
            _form.update { it.copy(busy = true, result = "Checking the server…") }
            val typed = _form.value.url ?: config.value.prefs.baseUrl
            val prefs = config.value.prefs.copy(baseUrl = typed.trim())
            if (SpatialPostersUrlBuilder.normalizeBase(prefs.baseUrl) != null && prefs != config.value.prefs) {
                posters.save(prefs)
                posters.config.first { it.prefs.baseUrl == prefs.baseUrl }
            }
            val result = posters.test(prefs)
            _form.update { it.copy(busy = false, url = null, result = result.message) }
        }
    }

    fun clear() = viewModelScope.launch {
        posters.save(SpatialPostersPrefs())
        _form.value = SpatialPostersForm(result = "SpatialPosters switched off and the address removed")
    }
}

/**
 * Settings → Artwork & catalog enhancements → SpatialPosters. Left: the switch, the server address with Test,
 * a status light (green when the server rendered a poster, red when it did not answer) and the badge choices.
 * Right: what it is, and a sample poster from the server once it works.
 */
@Composable
fun SpatialPostersSettingsScreen(onEnterSecret: (com.magstrem.core.data.integrations.SecretKind) -> Unit = {}, viewModel: SpatialPostersViewModel = hiltViewModel()) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val hasKey by viewModel.hasTmdbKey.collectAsStateWithLifecycle()
    val prefs = config.prefs
    AmbientBackground {
        Row(Modifier.fillMaxSize().padding(start = 44.dp, end = 36.dp, top = 30.dp, bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            LazyColumn(Modifier.weight(0.6f).fillMaxHeight().focusRestorer(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("SpatialPosters artwork", style = MaterialTheme.typography.displaySmall)
                        StatusLight(config, status)
                    }
                    Text(
                        "Film and show posters drawn by your own SpatialPosters server, with title logo, ratings and quality badges. " +
                            "If the server does not answer within 2.5 seconds, or has nothing for a title, the usual artwork is shown instead.",
                        style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                    )
                }
                item {
                    SwitchRow("Enable dynamic SpatialPosters artwork", prefs.enabled, { viewModel.toggleEnabled() }, Modifier.testTag("spatial-enabled"),
                        subtitle = if (config.base == null) "Needs a server address below." else null)
                }
                item {
                    com.magstrem.core.designsystem.SettingRow(
                        "Set the server from your phone", null, { onEnterSecret(com.magstrem.core.data.integrations.SecretKind.SPATIALPOSTERS_KEY) },
                        subtitle = "Scan a code and type the address on your phone, or paste it. The server is checked before it is saved.",
                    )
                }
                item {
                    TvTextField(
                        form.url ?: prefs.baseUrl, viewModel::typeUrl, "Server address", Modifier.fillMaxWidth(),
                        placeholder = "https://your-posters.vercel.app", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, onImeAction = viewModel::testAndSave,
                    )
                }
                item {
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton(if (form.url == null) "Test connection" else "Test and save", viewModel::testAndSave, enabled = !form.busy && (form.url ?: prefs.baseUrl).isNotBlank())
                        if (prefs.baseUrl.isNotBlank() || prefs.enabled) MagButton("Remove", { viewModel.clear() }, enabled = !form.busy)
                    }
                }
                (form.result ?: status.message)?.let { msg ->
                    item { Text(msg, style = MaterialTheme.typography.bodyMedium, color = if (status.health == SpatialHealth.UNREACHABLE && form.result == null) MagColors.Warning else MagColors.Sky) }
                }
                item { SettingRow("Badge style", prefs.badgeStyle.label, { viewModel.cycleStyle() }, subtitle = "How the server draws rating and quality badges.") }
                item { SwitchRow("Rating and quality badges", prefs.badges, { viewModel.toggleBadges() }) }
                item { SwitchRow("Top-10 ribbons", prefs.rankings, { viewModel.toggleRankings() }) }
                item {
                    SwitchRow(
                        "Send my TMDB key to this server", prefs.shareTmdbKey && hasKey, { if (hasKey) viewModel.toggleShareKey() },
                        value = if (hasKey) null else "No TMDB API key saved",
                        subtitle = "Only for a server set up without its own TMDB key. Whoever runs the server can see your key.",
                    )
                }
            }
            Column(Modifier.weight(0.4f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val base = config.base
                if (base != null && status.health == SpatialHealth.REACHABLE) {
                    val sample = remember(config) { viewModel.samplePosterUrl() }
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            AsyncImage(
                                model = sample, contentDescription = "Sample poster from your server", contentScale = ContentScale.Crop,
                                modifier = Modifier.width(150.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(3.dp)).background(MagColors.SurfaceRaised),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Sample from your server", style = MaterialTheme.typography.titleMedium)
                                Text("Rendered with the choices on the left (${prefs.badgeStyle.label}).", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                            }
                        }
                    }
                }
                GlassPanel(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Getting a server", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "SpatialPosters is a free, open-source project (github.com/TheAceOfficials/SpatialPosters) that you run yourself: " +
                                "one-click on Vercel, or Docker at home. Give it a TMDB key, then type its address here. MagStrem has no poster server of its own and sends nothing anywhere until you set one.",
                            style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                        )
                        Text(
                            "\"Send my TMDB key\" sends the key from the API keys screen to this address only, never to an image host it redirects to, " +
                                "and over plain http only inside your home network.",
                            style = MaterialTheme.typography.bodySmall, color = MagColors.Mute,
                        )
                        Text(
                            "Used for films and shows MagStrem knows the TMDB or IMDb id of, in Movies, TV Shows, Home, Search and the title page. Channels, episodes and backdrops keep their own artwork.",
                            style = MaterialTheme.typography.bodySmall, color = MagColors.Mute,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLight(config: SpatialPostersConfig, status: SpatialStatus) {
    val (color, label) = when {
        config.base == null -> MagColors.Mute to "Not set up"
        status.health == SpatialHealth.REACHABLE -> MagColors.Ok to if (config.prefs.enabled) "Connected" else "Connected, switched off"
        status.health == SpatialHealth.UNREACHABLE -> MagColors.Live to "Not answering"
        !config.prefs.enabled -> MagColors.Mute to "Off"
        else -> MagColors.Warning to "Not checked yet"
    }
    Row(
        Modifier.clip(RoundedCornerShape(2.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp).testTag("spatial-status"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelLarge, color = color)
    }
}
