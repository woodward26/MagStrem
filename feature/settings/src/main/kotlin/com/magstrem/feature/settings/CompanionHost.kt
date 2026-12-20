package com.magstrem.feature.settings

import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.data.CompanionBackend
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.data.companion.CompanionServer
import com.magstrem.data.companion.PairingManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone/web companion server, for the whole app. LAN only; nothing goes through the internet and no account is
 * involved. Pairing needs the short-lived code shown on the TV; the QR holds that code and a one-time secret, never
 * a lasting credential.
 *
 * When it listens:
 * - while Phone & web setup is on screen (the only time a phone can pair);
 * - with the phone remote on ([com.magstrem.core.model.AppSettings.phoneRemote], off by default): also after that
 *   screen closes, while the app is in front and a paired phone's session is still alive, so the phone can choose
 *   what to watch. Sessions still end after 30 minutes unused and 8 hours in all.
 *
 * It stops whenever the app goes to the background. With the phone remote off, closing the setup screen ends every
 * phone session, as before.
 */
@Singleton
class CompanionHost @Inject constructor(
    private val backend: CompanionBackend,
    private val settings: SettingsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val pairing = PairingManager().also { it.pairingOpen = false }
    private var server: CompanionServer? = null
    private var address: String? = null
    private val lock = Mutex()
    private val _state = MutableStateFlow(CompanionUiState())
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    @Volatile private var setupOpen = false
    private val setupScreens = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var foreground = true
    @Volatile private var remoteOn = false
    private var ticker: Job? = null

    init {
        scope.launch {
            settings.settings.map { it.phoneRemote }.distinctUntilChanged().collect { on ->
                remoteOn = on
                _state.update { it.copy(phoneRemote = on) }
                reconcile()
            }
        }
        // Sessions run out on their own: once none is left (and the setup screen is closed) it stops listening.
        scope.launch { while (true) { delay(60_000); reconcile() } }
    }

    /** Phone & web setup (or the API keys screen) opened: a phone may pair now. Each call is matched by [closeSetup]. */
    fun openSetup() {
        setupScreens.incrementAndGet()
        setupOpen = true
        pairing.pairingOpen = true
        pairing.rotate()
        ticker?.cancel()
        ticker = scope.launch {
            reconcile()
            while (true) {
                publish()
                delay(1_000)
            }
        }
    }

    /** The setup screen closed: nobody new can pair, and the code it showed is void. */
    fun closeSetup() {
        if (setupScreens.updateAndGet { (it - 1).coerceAtLeast(0) } > 0) return
        setupOpen = false
        pairing.pairingOpen = false
        pairing.rotate()
        ticker?.cancel()
        scope.launch { reconcile() }
    }

    /** The app came to the front or went to the background. */
    fun onForeground(inFront: Boolean) {
        foreground = inFront
        scope.launch { reconcile() }
    }

    fun newCode() = pairing.rotate()
    fun disconnectAll() { pairing.revokeAll(); scope.launch { reconcile() } }
    fun setPhoneRemote(on: Boolean) { scope.launch { settings.setPhoneRemote(on) } }

    /** Phones still connected (sessions not yet run out). */
    val connectedPhones: Int get() = pairing.activeSessions.size

    private suspend fun reconcile() = lock.withLock {
        if (!remoteOn && !setupOpen) pairing.revokeAll()
        val wanted = foreground && (setupOpen || (remoteOn && pairing.activeSessions.isNotEmpty()))
        val running = server?.isRunning == true
        when {
            wanted && !running -> start()
            !wanted && running -> { server?.close(keepSessions = true); server = null; address = null }
        }
    }

    private suspend fun start() {
        val ips = withContext(Dispatchers.IO) { lanAddresses() }
        if (ips.isEmpty()) { _state.update { it.copy(address = null, error = "This TV is not connected to a local network") }; return }
        // The TV's own LAN address only, never every interface.
        val s = CompanionServer(pairing, backend, port = PORT, bind = InetAddress.getByName(ips.first()))
        val ok = withContext(Dispatchers.IO) { runCatching { s.start() }.isSuccess }
        if (!ok) { _state.update { it.copy(address = null, error = "Port $PORT is in use; close other apps and try again") }; return }
        s.allowHosts(listOf(ips.first(), "${ips.first()}:${s.boundPort}"))
        server = s
        address = "http://${ips.first()}:${s.boundPort}"
        _state.update { it.copy(error = null) }
    }

    private fun publish() {
        val addr = address
        val offer = pairing.currentOffer()
        _state.update {
            it.copy(
                address = addr, code = offer.code, qrUrl = addr?.let { a -> "$a/#c=${offer.code}&k=${offer.qrSecret}" },
                secondsLeft = ((offer.expiresAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0), devices = pairing.activeSessions.size,
            )
        }
    }

    private fun lanAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { it.hostAddress!! }
    }.getOrDefault(emptyList())

    private companion object { const val PORT = 8765 }
}
