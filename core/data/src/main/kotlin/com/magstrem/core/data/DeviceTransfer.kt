package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.data.companion.TransferServer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Moves playlists (with their logins), guide addresses, profiles, favourites and settings from one TV to another
 * on the same network, with no cloud: the sending TV encrypts them under a one-time code (8 characters, AES-GCM with
 * a PBKDF2 key, as backups are) and serves the result on the local network for 5 minutes; the receiving TV is given
 * the address and the code by the viewer. API keys from the vault are never included. The code is shown on screen
 * only, never logged and never sent.
 */
@Singleton
class DeviceTransfer @Inject constructor(
    private val backup: BackupRepository,
    private val http: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    data class Offer(val code: String, val port: Int, val expiresAt: Long)

    private var server: TransferServer? = null

    /** Starts offering this TV's set-up; any earlier offer stops. */
    suspend fun startSending(): Offer = withContext(io) {
        stopSending()
        val code = newCode()
        val blob = BackupCrypto.seal(backup.transferPayload(), code.toCharArray())
        val s = TransferServer(blob, TTL_MS).start(PORT_PREFERRED).also { server = it }
        Offer(code, s.port, System.currentTimeMillis() + TTL_MS)
    }

    fun stopSending() { server?.close(); server = null }

    /** Fetches the set-up from [address] ("192.168.1.20:8766" or just the IP) and applies it with [code]. */
    suspend fun receive(address: String, code: String): RestoreSummary = withContext(io) {
        val host = normalizeAddress(address) ?: throw IllegalArgumentException("Enter the other TV's address, for example 192.168.1.20:$PORT_PREFERRED")
        val client = http.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
        val notOffering = "The other TV is not offering a transfer (check the address; an offer ends after 5 minutes)"
        val blob = try {
            client.newCall(Request.Builder().url("http://$host/magstrem-transfer").build()).execute().use { r ->
                if (r.code == 404) throw IllegalStateException(notOffering)
                check(r.isSuccessful) { "The other TV answered HTTP ${r.code}" }
                r.body.bytes()
            }
        } catch (e: java.io.IOException) {
            throw IllegalStateException(notOffering, e) // nobody listening there (offer over, wrong address)
        }
        val plain = try { BackupCrypto.open(blob, normalizeCode(code).toCharArray()) } catch (e: BackupPassphraseException) { throw IllegalArgumentException("Wrong code") }
        backup.applyTransfer(plain)
    }

    companion object {
        const val PORT_PREFERRED = 8766
        const val TTL_MS = 5 * 60_000L
        /** No 0/O, 1/I/L: easy to read off a TV and type with a remote. */
        private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()

        fun newCode(): String = String(CharArray(8) { ALPHABET[random.nextInt(ALPHABET.length)] })

        /** What the viewer typed: case and separators do not matter. */
        fun normalizeCode(typed: String): String = typed.uppercase().filter { it.isLetterOrDigit() }

        /** A LAN address with the default port when none is given; null for anything else. */
        fun normalizeAddress(typed: String): String? {
            val t = typed.trim().removePrefix("http://").trimEnd('/')
            val host = t.substringBefore(':')
            val port = t.substringAfter(':', PORT_PREFERRED.toString()).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host) ?: return null
            if (ipv4.groupValues.drop(1).any { it.toInt() > 255 }) return null
            return "$host:$port"
        }
    }
}
