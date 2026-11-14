package com.magstrem.core.common

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * A profile PIN entered with the remote: a sequence of arrow presses (and digit keys, for remotes that have
 * them), 4 to 8 presses long.
 *
 * This is a household lock (keeping children out of a profile or out of Settings), not strong security: four
 * arrow presses are only 256 combinations. It is made as hard to guess as that allows: the PIN is never
 * stored, only a salted PBKDF2 hash, and repeated wrong attempts lock the profile for longer each time
 * ([PinAttempts]).
 */
object ProfilePin {
    const val MIN = 4
    const val MAX = 8
    private const val ITERATIONS = 60_000
    private const val BITS = 256

    /** One press: U, D, L, R or a digit. */
    fun isKey(c: Char) = c in "UDLR" || c.isDigit()

    fun valid(pin: String) = pin.length in MIN..MAX && pin.all(::isKey)

    data class Stored(val hash: String, val salt: String)

    fun hash(pin: String, salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }): Stored {
        require(valid(pin)) { "PIN must be $MIN to $MAX remote presses" }
        return Stored(b64(derive(pin, salt)), b64(salt))
    }

    fun matches(pin: String, stored: Stored): Boolean {
        if (!valid(pin)) return false
        val salt = runCatching { Base64.getDecoder().decode(stored.salt) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(stored.hash) }.getOrNull() ?: return false
        return MessageDigest.isEqual(derive(pin, salt), expected) // constant time
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, BITS)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
}

/**
 * Wrong-PIN back-off, per profile: the first [FREE] wrong attempts cost nothing, then each further one locks
 * the profile for 30 s, 60 s, 120 s ... up to 15 minutes. A correct PIN resets it. Kept in memory: restarting
 * the app clears it, which is acceptable for a household lock and keeps a wrong guess from locking anyone out
 * for good.
 */
class PinAttempts(private val clock: () -> Long = System::currentTimeMillis) {
    private val failures = HashMap<Long, Int>()
    private val lockedUntil = HashMap<Long, Long>()

    /** Milliseconds until [profileId] may be tried again; 0 when it may be tried now. */
    @Synchronized
    fun waitMs(profileId: Long): Long = ((lockedUntil[profileId] ?: 0L) - clock()).coerceAtLeast(0L)

    @Synchronized
    fun failed(profileId: Long) {
        val n = (failures[profileId] ?: 0) + 1
        failures[profileId] = n
        if (n > FREE) lockedUntil[profileId] = clock() + minOf(BASE_MS shl (n - FREE - 1).coerceAtMost(10), MAX_MS)
    }

    @Synchronized
    fun succeeded(profileId: Long) {
        failures.remove(profileId)
        lockedUntil.remove(profileId)
    }

    companion object {
        const val FREE = 4
        const val BASE_MS = 30_000L
        const val MAX_MS = 15 * 60_000L
    }
}
