package com.magstrem.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.RemoteCommands
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.model.RemoteAction
import com.magstrem.core.model.RemoteButtons
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RemoteButtonsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val commands: RemoteCommands,
) : ViewModel() {
    val buttons: StateFlow<Map<Int, RemoteAction>> = settings.settings.map { it.remoteButtons }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun set(keyCode: Int, action: RemoteAction?) = viewModelScope.launch { settings.setRemoteButton(keyCode, action) }

    /** While waiting for a press, remapped buttons reach this screen as themselves. */
    fun capturing(on: Boolean) { commands.capturing.value = on }

    override fun onCleared() { commands.capturing.value = false }
}

/**
 * Remote buttons: give a button a job of your choosing. "Press a button" learns any button the remote sends
 * (colour keys, CH±, Info, Menu, CC, numbered extra keys...); the common ones are listed ready to set.
 * Arrows, OK, Back, Home, volume, power and the digits are never changed, so the app always stays usable.
 */
@Composable
fun RemoteButtonsScreen(viewModel: RemoteButtonsViewModel = hiltViewModel()) {
    val map by viewModel.buttons.collectAsStateWithLifecycle()
    var learning by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<Int?>(null) }
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstRow.requestWhenReady() }
    val listed = (map.keys + RemoteButtons.COMMON).distinct()

    AmbientBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 1000.dp),
            contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Text("Remote buttons", style = MaterialTheme.typography.displaySmall) }
            item {
                Text(
                    "Choose what a button does. A changed button does its new job everywhere in the app. " +
                        "Arrows, OK, Back, Home, volume and the number keys always keep their normal use.",
                    style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                )
            }
            item {
                SettingRow("Press a button to set it", null, { refused = null; learning = true }, Modifier.focusRequester(firstRow).padding(top = 12.dp),
                    subtitle = "For any button on your remote, including ones not listed below.")
            }
            item { SectionTitle("Buttons", Modifier.padding(top = 16.dp)) }
            items(listed, key = { it }) { code ->
                SettingRow(RemoteButtons.name(code), map[code]?.label ?: "Normal use", { editing = code })
            }
            if (map.isNotEmpty()) item {
                SettingRow("Give every button its normal use back", null, { map.keys.forEach { viewModel.set(it, null) } }, Modifier.padding(top = 16.dp))
            }
        }

        if (learning) LearnButton(
            refused = refused,
            onPressed = { code -> if (RemoteButtons.canRemap(code)) { learning = false; editing = code } else refused = code },
            onCancel = { learning = false },
            capturing = viewModel::capturing,
        )

        editing?.let { code ->
            ActionPicker(
                button = RemoteButtons.name(code), current = map[code],
                onPick = { a -> viewModel.set(code, a); editing = null },
                onCancel = { editing = null },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/** Waits for one button press and reports its key code. Back cancels (Back itself cannot be changed). */
@Composable
private fun LearnButton(refused: Int?, onPressed: (Int) -> Unit, onCancel: () -> Unit, capturing: (Boolean) -> Unit) {
    val focus = remember { FocusRequester() }
    DisposableEffect(Unit) { capturing(true); onDispose { capturing(false) } }
    LaunchedEffect(Unit) { focus.requestWhenReady() }
    BackHandler(onBack = onCancel)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        GlassPanel(
            Modifier.width(620.dp).semantics { contentDescription = "Waiting for a button" }.focusRequester(focus)
                .onPreviewKeyEvent { e ->
                    val code = e.key.nativeKeyCode
                    if (code == android.view.KeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown) onPressed(code)
                    true
                }
                .focusable(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Press the button you want to set", style = MaterialTheme.typography.headlineSmall)
                Text(
                    refused?.let { "${RemoteButtons.name(it).takeIf { n -> !n.startsWith("Remote button") } ?: "That button"} keeps its normal use, so the app always stays usable. Try another one." }
                        ?: "Back cancels.",
                    color = if (refused != null) MagColors.Warning else MagColors.TextSecondary,
                )
            }
        }
    }
}

/** The jobs a button can have; "Normal use" removes the change. */
@Composable
private fun ActionPicker(button: String, current: RemoteAction?, onPick: (RemoteAction?) -> Unit, onCancel: () -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestWhenReady() }
    BackHandler(onBack = onCancel)
    GlassPanel(modifier.fillMaxHeight().width(520.dp).padding(vertical = 24.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text(button, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 6.dp)) }
            item { SettingRow("Normal use", if (current == null) "✓" else null, { onPick(null) }, Modifier.focusRequester(focus)) }
            item { SectionTitle("Anywhere", Modifier.padding(top = 8.dp)) }
            items(RemoteAction.entries.filter { !it.inPlayer }, key = { it.name }) { a -> SettingRow(a.label, if (a == current) "✓" else null, { onPick(a) }) }
            item { SectionTitle("While watching", Modifier.padding(top = 8.dp)) }
            items(RemoteAction.entries.filter { it.inPlayer }, key = { it.name }) { a -> SettingRow(a.label, if (a == current) "✓" else null, { onPick(a) }) }
        }
    }
}
