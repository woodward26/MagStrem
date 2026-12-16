package com.magstrem.feature.settings

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.Panel
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.TvButtonRow
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.playback.DeviceFacts
import com.magstrem.core.playback.DeviceSetup
import com.magstrem.core.playback.SetupAdvice
import com.magstrem.core.player.CodecDiagnostics
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class DeviceSetupUi(
    /** Null while the TV is being read. */
    val advice: SetupAdvice? = null,
    /** The setup was applied earlier and can still be undone. */
    val canUndo: Boolean = false,
    val notice: String? = null,
)

@HiltViewModel
class DeviceSetupViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val diagnostics: CodecDiagnostics,
    private val settings: SettingsRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) : ViewModel() {
    private val facts = MutableStateFlow<DeviceFacts?>(null)
    private val notice = MutableStateFlow<String?>(null)

    val state: StateFlow<DeviceSetupUi> = combine(facts, settings.settings, settings.deviceSetupUndo, notice) { f, s, undo, n ->
        DeviceSetupUi(advice = f?.let { DeviceSetup.advise(it, s) }, canUndo = undo != null, notice = n)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeviceSetupUi())

    init { viewModelScope.launch { facts.value = withContext(io) { read() } } }

    /** Everything comes from what Android reports; a value the TV does not report stays empty rather than guessed. */
    private fun read(): DeviceFacts {
        val caps = runCatching { diagnostics.read() }.getOrNull()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { runCatching { am.getMemoryInfo(it) } }
        val free = runCatching { StatFs(context.cacheDir.path).availableBytes / (1024 * 1024) }.getOrNull()
        return DeviceFacts(
            ramMb = (mem.totalMem / (1024 * 1024)).toInt(),
            lowRam = am.isLowRamDevice,
            apiLevel = Build.VERSION.SDK_INT,
            hdrTypes = caps?.hdrTypes.orEmpty(),
            refreshRates = caps?.refreshRates.orEmpty(),
            hardwareVideo = caps?.video.orEmpty().filter { it.hasHardware }.map { it.label },
            passthrough = caps?.passthrough.orEmpty(),
            freeStorageMb = free,
            pictureInPicture = context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE),
        )
    }

    fun apply() = viewModelScope.launch {
        val advice = state.value.advice ?: return@launch
        if (advice.changes.isEmpty()) return@launch
        val current = settings.current()
        settings.writeDeviceSetup(advice.recommended, undo = DeviceSetup.snapshot(current))
        notice.value = "Applied ${advice.changes.size} ${if (advice.changes.size == 1) "change" else "changes"}. Undo brings the old values back."
    }

    fun undo() = viewModelScope.launch {
        val saved = settings.deviceSetupUndo.first() ?: return@launch
        settings.writeDeviceSetup(DeviceSetup.restore(settings.current(), saved), undo = null)
        notice.value = "Your earlier settings are back."
    }
}

/**
 * What this TV reports about itself and the settings that follow from it. Nothing changes until the viewer
 * presses Apply, and Undo restores what was there before.
 */
@Composable
fun DeviceSetupScreen(viewModel: DeviceSetupViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    AmbientBackground {
        val advice = s.advice
        if (advice == null) { LoadingSpinner(Modifier.align(Alignment.Center)); return@AmbientBackground }
        LaunchedEffect(Unit) { first.requestWhenReady() }
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 1100.dp),
            contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Text("Set up for this TV", style = MaterialTheme.typography.displaySmall) }
            item {
                Text(
                    "Suggestions from what this TV reports about itself. Nothing here was measured, and nothing changes until you press Apply.",
                    style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                )
            }
            item {
                TvButtonRow(Modifier.padding(top = 4.dp)) {
                    MagButton(
                        if (advice.changes.isEmpty()) "Nothing to change" else "Apply ${advice.changes.size} ${if (advice.changes.size == 1) "change" else "changes"}",
                        viewModel::apply, Modifier.focusRequester(first), enabled = advice.changes.isNotEmpty(),
                    )
                    MagButton("Undo", viewModel::undo, enabled = s.canUndo)
                }
            }
            s.notice?.let { n -> item { Text(n, style = MaterialTheme.typography.bodyLarge, color = MagColors.Ok) } }

            item { SectionTitle(if (advice.changes.isEmpty()) "Your settings already suit this TV" else "Suggested changes", Modifier.padding(top = 14.dp)) }
            items(advice.changes, key = { "c" + it.setting }) { c ->
                Panel(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.setting, style = MaterialTheme.typography.titleSmall, color = MagColors.Text, modifier = Modifier.width(260.dp))
                        Text("${c.from}  →  ${c.to}", style = MaterialTheme.typography.bodyLarge, color = MagColors.Sky)
                    }
                    Text(c.why, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 3.dp))
                }
            }

            item { SectionTitle("What this TV reports", Modifier.padding(top = 14.dp)) }
            items(advice.findings, key = { "f" + it.title }) { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(f.title, style = MaterialTheme.typography.titleSmall, color = MagColors.TextSecondary, modifier = Modifier.width(260.dp))
                    Column { Text(f.detail, style = MaterialTheme.typography.bodyLarge, color = MagColors.Text) }
                }
            }
        }
    }
}
