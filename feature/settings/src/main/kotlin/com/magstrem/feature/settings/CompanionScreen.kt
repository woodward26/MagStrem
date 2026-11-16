package com.magstrem.feature.settings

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
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.magstrem.core.data.CompanionBackend
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.data.companion.CompanionServer
import com.magstrem.data.companion.PairingManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.inject.Inject

data class CompanionUiState(
    val address: String? = null,
    val code: String = "",
    val qrUrl: String? = null,
    val secondsLeft: Long = 0,
    val devices: Int = 0,
    val error: String? = null,
)

/**
 * The phone/web companion server for one screen: started with the screen, closed with it (closing ends every
 * phone session). LAN only; nothing goes through the internet and no account is involved. Pairing needs the
 * short-lived code shown on the TV; the QR holds that code and a one-time secret, never a lasting credential.
 */
class CompanionHost(backend: CompanionBackend, private val scope: kotlinx.coroutines.CoroutineScope) {
    private val pairing = PairingManager()
    private val server = CompanionServer(pairing, backend, port = PORT)
    private val _state = MutableStateFlow(CompanionUiState())
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    init {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { server.start() }.isSuccess }
            if (!ok) { _state.value = CompanionUiState(error = "Port $PORT is in use; close other apps and try again"); return@launch }
            val ips = lanAddresses()
            if (ips.isEmpty()) { _state.value = CompanionUiState(error = "This TV is not connected to a local network"); return@launch }
            server.allowHosts(ips + ips.map { "$it:${server.boundPort}" })
            val address = "http://${ips.first()}:${server.boundPort}"
            while (true) {
                val offer = pairing.currentOffer()
                _state.value = CompanionUiState(
                    address = address, code = offer.code, qrUrl = "$address/#c=${offer.code}&k=${offer.qrSecret}",
                    secondsLeft = ((offer.expiresAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0), devices = pairing.activeSessions.size,
                )
                delay(1_000)
            }
        }
    }

    fun newCode() = pairing.rotate()
    fun disconnectAll() = pairing.revokeAll()
    fun close() = server.close()

    private fun lanAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { it.hostAddress!! }
    }.getOrDefault(emptyList())

    private companion object { const val PORT = 8765 }
}

@HiltViewModel
class CompanionViewModel @Inject constructor(backend: CompanionBackend) : ViewModel() {
    private val host = CompanionHost(backend, viewModelScope)
    val state: StateFlow<CompanionUiState> = host.state

    fun newCode() = host.newCode()
    fun disconnectAll() = host.disconnectAll()
    override fun onCleared() = host.close()
}

@Composable
fun CompanionScreen(viewModel: CompanionViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Phone & web setup", style = MaterialTheme.typography.displaySmall)
                Text(
                    "Add playlists, guides, favourites and profiles from your phone or computer on the same network. " +
                        "The connection is encrypted and stays on your network; it closes when you leave this screen.",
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
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MagButton("New code", viewModel::newCode)
                        if (s.devices > 0) MagButton("Disconnect devices", viewModel::disconnectAll)
                    }
                }
            }
            s.qrUrl?.let { url ->
                Box(Modifier.align(Alignment.CenterVertically).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(16.dp)) {
                    QrCode(url, Modifier.size(300.dp))
                }
            }
        }
    }
}

/** QR (ZXing, Apache-2.0). Callers put only addresses and short-lived codes in it, never a lasting credential. */
@Composable
internal fun QrCode(text: String, modifier: Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    }
    Canvas(modifier) {
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

