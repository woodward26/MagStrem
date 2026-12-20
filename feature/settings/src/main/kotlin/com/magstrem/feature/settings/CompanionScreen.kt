package com.magstrem.feature.settings

import com.magstrem.core.designsystem.QrCode
import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

data class CompanionUiState(
    val address: String? = null,
    val code: String = "",
    val qrUrl: String? = null,
    val secondsLeft: Long = 0,
    val devices: Int = 0,
    val error: String? = null,
    /** Paired phones stay connected after this screen closes, to choose what to watch. */
    val phoneRemote: Boolean = false,
)

@HiltViewModel
class CompanionViewModel @Inject constructor(private val host: CompanionHost) : ViewModel() {
    val state: StateFlow<CompanionUiState> = host.state

    init { host.openSetup() }

    fun newCode() = host.newCode()
    fun disconnectAll() = host.disconnectAll()
    fun setPhoneRemote(on: Boolean) = host.setPhoneRemote(on)
    override fun onCleared() = host.closeSetup()
}

@Composable
fun CompanionScreen(viewModel: CompanionViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        Row(Modifier.fillMaxSize().padding(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Phone & web setup", style = MaterialTheme.typography.displaySmall)
                Text(
                    "Choose what to watch, and add playlists, guides, favourites and profiles, from your phone or computer on the same network. " +
                        "The connection is encrypted and stays on your network.",
                    style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                )
                s.error?.let { Text(it, color = MagColors.Live, style = MaterialTheme.typography.titleMedium) }
                s.address?.let { addr ->
                    GlassPanel {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("1. Scan the code, or open", style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
                            Text(addr, style = MaterialTheme.typography.headlineMedium)
                            Text("2. Enter this code (valid ${s.secondsLeft / 60}:${"%02d".format(s.secondsLeft % 60)}, for one device)", style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
                            Text(s.code.chunked(3).joinToString(" "), style = MaterialTheme.typography.displayMedium)
                        }
                    }
                    Text(if (s.devices == 0) "No device connected" else "${s.devices} device(s) connected", style = MaterialTheme.typography.titleMedium)
                }
                // Shown without a network too: it can be set before the TV joins one.
                com.magstrem.core.designsystem.SwitchRow(
                    "Keep my phone connected",
                    checked = s.phoneRemote,
                    onToggle = viewModel::setPhoneRemote,
                    subtitle = if (s.phoneRemote) "After you leave this screen, a connected phone can still choose what the TV shows while MagStrem is open"
                    else "Phones disconnect when you leave this screen",
                )
                if (s.address != null) {
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MagButton("New code", viewModel::newCode)
                        if (s.devices > 0) MagButton("Disconnect devices", viewModel::disconnectAll)
                    }
                }
            }
            s.qrUrl?.let { url ->
                Box(Modifier.align(Alignment.CenterVertically).clip(RoundedCornerShape(5.dp)).background(Color.White).padding(16.dp)) {
                    QrCode(url, Modifier.size(300.dp))
                }
            }
        }
    }
}


