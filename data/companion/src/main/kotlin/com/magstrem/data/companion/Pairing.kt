package com.magstrem.data.companion

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** What the TV shows: the 6-digit code and the QR link (short-lived, single use; no account or password in it). */
data class PairingOffer(val code: String, val qrSecret: String, val expiresAt: Long)

class PairingException(message: String, val status: Int) : Exception(message)

/**
 * Pairing and sessions for the companion page.
 *
 * - A 6-digit code (and a 128-bit QR secret) lives [codeTtlMs] and pairs **one** device; it is replaced after a
 *   successful pairing or [maxAttempts] wrong proofs.
 * - Attempts are rate-limited per client address and globally.
 * - Sessions expire after [idleMs] without use and [maxSessionMs] in total; each message counter must grow.
 *
 * Manual code entry protects against passive Wi-Fi sniffing and remote guessing. An attacker able to
 * actively intercept traffic on the LAN during the pairing minute could still guess a 6-digit code offline;
 * scanning the QR code adds a 128-bit secret that closes that gap. Documented in STATUS.md.
 */
class PairingManager(
    private val clock: () -> Long = System::currentTimeMillis,
    private val codeTtlMs: Long = 5 * 60_000,
    private val maxAttempts: Int = 5,
    private val idleMs: Long = 30 * 60_000,
    private val maxSessionMs: Long = 8 * 3_600_000,
    private val perClientPerMinute: Int = 10,
    private val globalPerMinute: Int = 30,
) {
    private val random = SecureRandom()
    @Volatile var offer: PairingOffer = newOffer()
        private set
    private var attempts = 0
    var onOfferChanged: ((PairingOffer) -> Unit)? = null

    private class Handshake(val pair: CompanionCrypto.KeyPair, val clientPublic: BigInteger, val createdAt: Long)
    private val handshakes = ConcurrentHashMap<String, Handshake>()

    class Session(val id: String, val keys: CompanionCrypto.SessionKeys, val createdAt: Long, @Volatile var lastUsed: Long, val client: String) {
        @Volatile var lastClientCounter = 0L
        @Volatile var serverCounter = 0L
    }
    private val sessions = ConcurrentHashMap<String, Session>()
    private val proofLog = ArrayDeque<Pair<String, Long>>()
    private val startLog = ArrayDeque<Pair<String, Long>>()

    val activeSessions: List<Session> get() { prune(); return sessions.values.sortedBy { it.createdAt } }

    /**
     * Whether a new phone may pair now. False while the TV is not showing its pairing code (the phone remote keeps
     * already-paired phones connected after the setup screen closes, but nobody new can join then).
     */
    @Volatile var pairingOpen: Boolean = true

    private fun requireOpen() {
        if (!pairingOpen) throw PairingException("Open Phone & web setup on the TV to connect this device", 403)
    }

    @Synchronized fun currentOffer(): PairingOffer {
        if (clock() >= offer.expiresAt) rotate()
        return offer
    }

    @Synchronized fun rotate() {
        offer = newOffer()
        attempts = 0
        onOfferChanged?.invoke(offer)
    }

    private fun newOffer(): PairingOffer {
        val code = "%06d".format(random.nextInt(1_000_000))
        val secret = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also { random.nextBytes(it) })
        return PairingOffer(code, secret, clock() + codeTtlMs)
    }

    /** Step 1: the page sends its DH public value; the TV answers with its own and a handshake id. */
    fun start(clientPublicHex: String, client: String): Pair<String, String> {
        // Key exchanges cost CPU (2048-bit modPow): limited separately and more loosely than code guesses.
        requireOpen()
        rateLimit(startLog, client, perClientPerMinute * 2, globalPerMinute * 2)
        val a = runCatching { BigInteger(clientPublicHex, 16) }.getOrNull() ?: throw PairingException("Bad request", 400)
        if (!CompanionCrypto.validPublic(a)) throw PairingException("Bad request", 400)
        val pair = CompanionCrypto.dhKeyPair()
        val id = CompanionCrypto.randomHex(16)
        handshakes.entries.removeIf { clock() - it.value.createdAt > 120_000 }
        if (handshakes.size > 20) throw PairingException("Too many pairing attempts", 429)
        handshakes[id] = Handshake(pair, a, clock())
        return id to pair.public.toString(16)
    }

    /**
     * Step 2: the page proves it knows the code (HMAC with the derived key). On success a session is created
     * and the code is replaced so it cannot pair a second device.
     */
    @Synchronized fun finish(handshakeId: String, proofHex: String, usedQr: Boolean, client: String): Pair<Session, String> {
        requireOpen()
        rateLimit(proofLog, client, perClientPerMinute, globalPerMinute)
        val h = handshakes.remove(handshakeId) ?: throw PairingException("Pairing expired; reload the page", 410)
        val o = currentOffer()
        val keys = CompanionCrypto.deriveKeys(CompanionCrypto.sharedSecret(h.pair, h.clientPublic), o.code, if (usedQr) o.qrSecret else null, h.clientPublic, h.pair.public)
        val expected = CompanionCrypto.hmac(keys.mac, "client|$handshakeId".toByteArray())
        val given = runCatching { CompanionCrypto.unhex(proofHex) }.getOrNull()
        if (given == null || !MessageDigest.isEqual(expected, given)) {
            attempts++
            if (attempts >= maxAttempts) rotate()
            throw PairingException("Wrong code", 403)
        }
        val now = clock()
        val session = Session(CompanionCrypto.randomHex(16), keys, now, now, client)
        sessions[session.id] = session
        rotate() // one code, one device
        return session to CompanionCrypto.hex(CompanionCrypto.hmac(keys.mac, "server|$handshakeId".toByteArray()))
    }

    /** Validates an encrypted request and returns its plaintext; replays, stale sessions and forgeries fail. */
    fun openRequest(sid: String, e: CompanionCrypto.Envelope): Pair<Session, ByteArray> {
        prune()
        val s = sessions[sid] ?: throw PairingException("Session expired; pair again", 401)
        if (e.n <= s.lastClientCounter) throw PairingException("Replayed request", 409)
        val plain = CompanionCrypto.open(s.keys, sid, e) ?: throw PairingException("Bad signature", 401)
        s.lastClientCounter = e.n
        s.lastUsed = clock()
        return s to plain
    }

    fun sealResponse(s: Session, plaintext: ByteArray): CompanionCrypto.Envelope =
        CompanionCrypto.seal(s.keys, s.id, ++s.serverCounter, plaintext)

    fun revokeAll() = sessions.clear()

    private fun prune() {
        val now = clock()
        sessions.entries.removeIf { now - it.value.lastUsed > idleMs || now - it.value.createdAt > maxSessionMs }
    }

    @Synchronized private fun rateLimit(log: ArrayDeque<Pair<String, Long>>, client: String, perClient: Int, global: Int) {
        val now = clock()
        while (log.isNotEmpty() && now - log.first().second > 60_000) log.removeFirst()
        if (log.size >= global || log.count { it.first == client } >= perClient) {
            throw PairingException("Too many attempts; wait a minute", 429)
        }
        log.addLast(client to now)
    }
}
