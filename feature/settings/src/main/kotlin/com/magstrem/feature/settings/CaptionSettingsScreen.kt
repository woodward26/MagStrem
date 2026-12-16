package com.magstrem.feature.settings

import com.magstrem.core.designsystem.tvRowGroup
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.CaptionProviders
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.model.CaptionProviderKind
import com.magstrem.core.model.CaptionSettings
import com.magstrem.core.player.OnDeviceSpeechTranscriber
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CaptionSettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val providers: CaptionProviders,
    @ApplicationContext context: Context,
) : ViewModel() {
    val onDeviceAvailable = OnDeviceSpeechTranscriber.isAvailable(context)
    val state: StateFlow<CaptionSettings> = settings.settings.map { it.captions }.stateIn(viewModelScope, SharingStarted.Eagerly, CaptionSettings())
    val hasKey = MutableStateFlow(false)

    init { viewModelScope.launch { hasKey.value = providers.hasApiKey() } }

    fun save(c: CaptionSettings) = viewModelScope.launch { settings.setCaptions(c) }
    fun saveKey(k: String) = viewModelScope.launch { providers.setApiKey(k); hasKey.value = providers.hasApiKey() }

    fun cycleProvider() {
        val all = CaptionProviderKind.entries.filter { it != CaptionProviderKind.ON_DEVICE || onDeviceAvailable }
        val c = state.value
        save(c.copy(provider = all[(all.indexOf(c.provider) + 1) % all.size]))
    }

    /** The host audio would go to, if the configured address is valid. */
    fun host(c: CaptionSettings): String? = CaptionProviders.hostOf(c.cloudBaseUrl)

    fun grantConsent(host: String) = viewModelScope.launch { settings.grantCaptionConsent(host) }
    fun revokeConsent() = viewModelScope.launch { settings.grantCaptionConsent(null) }
}

@Composable
fun CaptionSettingsScreen(viewModel: CaptionSettingsViewModel = hiltViewModel()) {
    val c by viewModel.state.collectAsStateWithLifecycle()
    val hasKey by viewModel.hasKey.collectAsStateWithLifecycle()
    var url by remember(c.cloudBaseUrl) { mutableStateOf(c.cloudBaseUrl) }
    var model by remember(c.cloudModel) { mutableStateOf(c.cloudModel) }
    var key by remember { mutableStateOf("") }
    var language by remember(c.language) { mutableStateOf(c.language) }
    val host = viewModel.host(c)
    AmbientBackground {
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Text("AI live captions", style = MaterialTheme.typography.displaySmall)
                    Text(
                        "Captions generated from what is playing, for channels and videos without subtitles. Turn them on from the player (\"AI captions\"). " +
                            "They appear a second or more after the words are spoken; use the delay below to hold them. Not available while audio goes to a receiver as Dolby/DTS passthrough.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                    )
                }
            }
            item {
                SettingRow(
                    "Caption source", c.provider.label, viewModel::cycleProvider,
                    subtitle = if (viewModel.onDeviceAvailable) "\"On this TV\" keeps all audio on the TV." else "This TV has no on-device speech recogniser (needs Android 13+ and a manufacturer-provided one), so only a transcription service is offered.",
                )
            }
            if (c.provider == CaptionProviderKind.CLOUD) {
                item {
                    Text(
                        "Any OpenAI-compatible transcription API works, including a Whisper server on your own computer (e.g. http://192.168.1.20:8000/v1). " +
                            "Speech segments are sent while captions are on; silence is not sent.",
                        style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                    )
                }
                item { TvTextField(url, { url = it }, "Service address", Modifier.width(720.dp), placeholder = "https://api.openai.com/v1", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, onImeAction = { viewModel.save(c.copy(cloudBaseUrl = url)) }) }
                item { TvTextField(model, { model = it }, "Model", Modifier.width(720.dp), placeholder = "whisper-1", imeAction = ImeAction.Done, onImeAction = { viewModel.save(c.copy(cloudModel = model)) }) }
                item { TvTextField(key, { key = it }, if (hasKey) "API key (saved; type to replace)" else "API key (optional for local servers)", Modifier.width(720.dp), isPassword = true, imeAction = ImeAction.Done, onImeAction = { viewModel.saveKey(key); key = "" }) }
                item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { MagButton("Save service", { viewModel.save(c.copy(cloudBaseUrl = url, cloudModel = model)); if (key.isNotBlank()) { viewModel.saveKey(key); key = "" } }) } }
                if (host != null) item {
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (c.consentHost == host) {
                                Text("You allowed sending audio to $host while captions are on.", style = MaterialTheme.typography.titleMedium)
                                MagButton("Withdraw permission", viewModel::revokeConsent)
                            } else {
                                Text("Send audio to $host?", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    "While AI captions are on, short recordings of the speech in what you are watching are sent to $host to be turned into text. " +
                                        "Nothing is sent when captions are off. This permission applies only to this address.",
                                    color = MagColors.TextSecondary,
                                )
                                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    MagButton("Allow", { viewModel.grantConsent(host) })
                                    MagButton("Don't allow", viewModel::revokeConsent)
                                }
                            }
                        }
                    }
                }
            }
            if (c.provider != CaptionProviderKind.OFF) {
                item { TvTextField(language, { language = it }, "Spoken language (blank = detect)", Modifier.width(420.dp), placeholder = "en", imeAction = ImeAction.Done, onImeAction = { viewModel.save(c.copy(language = language)) }) }
                item { SettingRow("Translate into English", if (c.translateToEnglish) "On" else "Off", { viewModel.save(c.copy(translateToEnglish = !c.translateToEnglish)) }, subtitle = if (c.provider == CaptionProviderKind.CLOUD) "Uses the service's translation endpoint." else "Only supported with a transcription service.") }
                item { SettingRow("Caption delay", "${c.delaySeconds} s", { viewModel.save(c.copy(delaySeconds = (c.delaySeconds + 1) % 6)) }, subtitle = "Holds captions so slower recognition still lines up.") }
            }
        }
    }
}
