package com.magstrem.data.companion

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Crypto for the companion channel (phone browser ↔ TV over plain LAN HTTP).
 *
 * Browsers only expose WebCrypto on HTTPS pages, and a TV cannot present a certificate a phone trusts, so
 * the page brings its own primitives (aes-js, js-sha256; MIT) and BigInt Diffie-Hellman:
 *  - key agreement: finite-field DH, RFC 3526 group 14 (2048-bit MODP), 256-bit private exponents;
 *  - key derivation: HKDF-SHA256, salted with the pairing code (and the QR one-time secret when scanned),
 *    bound to both public values;
 *  - messages: AES-256-CTR then HMAC-SHA256 over (session, counter, iv, ciphertext); counters reject replays.
 */
object CompanionCrypto {
    /** RFC 3526, 2048-bit MODP group (id 14), generator 2. */
    val P: BigInteger = BigInteger(
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
            "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
            "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
            "15728E5A8AACAA68FFFFFFFFFFFFFFFF",
        16,
    )
    val G: BigInteger = BigInteger.TWO
    private val random = SecureRandom()

    class KeyPair(val private: BigInteger, val public: BigInteger)

    fun dhKeyPair(): KeyPair {
        val x = BigInteger(256, random).setBit(255)
        return KeyPair(x, G.modPow(x, P))
    }

    /** Rejects degenerate public values (1, p−1, out of range) that would force a known shared secret. */
    fun validPublic(y: BigInteger): Boolean = y > BigInteger.ONE && y < P.subtract(BigInteger.ONE)

    fun sharedSecret(mine: KeyPair, theirs: BigInteger): ByteArray = fixed(theirs.modPow(mine.private, P), 256)

    class SessionKeys(val enc: ByteArray, val mac: ByteArray)

    /** Keys from DH + pairing code (+ QR secret). Both public values are bound in, so keys are per exchange. */
    fun deriveKeys(shared: ByteArray, code: String, qrSecret: String?, a: BigInteger, b: BigInteger): SessionKeys {
        val salt = sha256("magstrem-v1|$code|${qrSecret.orEmpty()}".toByteArray())
        val okm = hkdf(shared, salt, "magstrem-companion keys|${a.toString(16)}|${b.toString(16)}".toByteArray(), 64)
        return SessionKeys(okm.copyOfRange(0, 32), okm.copyOfRange(32, 64))
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(salt, ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            t = hmac(prk, t + info + byteArrayOf(i.toByte()))
            out.write(t)
            i++
        }
        return out.toByteArray().copyOf(length)
    }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun aesCtr(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(data)

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
    fun randomHex(n: Int) = hex(randomBytes(n))

    /** Encrypt-then-MAC envelope. */
    class Envelope(val n: Long, val iv: String, val ct: String, val mac: String)

    fun seal(keys: SessionKeys, sid: String, n: Long, plaintext: ByteArray): Envelope {
        val iv = randomBytes(16)
        val ct = aesCtr(keys.enc, iv, plaintext)
        val mac = hmac(keys.mac, "$sid|$n|${hex(iv)}|${hex(ct)}".toByteArray())
        return Envelope(n, hex(iv), hex(ct), hex(mac))
    }

    /** Returns the plaintext, or null if the MAC does not verify (checked in constant time). */
    fun open(keys: SessionKeys, sid: String, e: Envelope): ByteArray? {
        val expected = hmac(keys.mac, "$sid|${e.n}|${e.iv}|${e.ct}".toByteArray())
        val given = runCatching { unhex(e.mac) }.getOrNull() ?: return null
        if (!MessageDigest.isEqual(expected, given)) return null
        return runCatching { aesCtr(keys.enc, unhex(e.iv), unhex(e.ct)) }.getOrNull()
    }

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String): ByteArray {
        require(s.length % 2 == 0 && s.length <= 4_000_000)
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** Big-endian, left-padded to [size] bytes (both sides hash exactly the same bytes). */
    fun fixed(v: BigInteger, size: Int): ByteArray {
        val raw = v.toByteArray().let { if (it.size > size && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return ByteArray(size - raw.size) + raw
    }
}
