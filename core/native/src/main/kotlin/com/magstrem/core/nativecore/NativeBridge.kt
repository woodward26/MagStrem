package com.magstrem.core.nativecore

import java.io.InputStream

/**
 * The native (Rust) playlist and guide parsers, `libmagstrem_core`.
 *
 * What crosses the boundary: an `InputStream` reference and a reused 64 KB `ByteArray` going in (Rust pulls the input
 * through them, chunk by chunk), primitives and a language string as options, and flat `ByteArray` batches coming back
 * (read with [WireReader]). No object graphs: records are decoded on the Kotlin side.
 *
 * [available] is false when the library cannot be loaded (missing ABI, a load error, an ABI version mismatch) or has
 * been switched off; callers then use the Kotlin parsers. A native failure in the middle of a parse turns native off for
 * the rest of the session ([disable]), so the next refresh uses the Kotlin parsers.
 *
 * All calls block on the stream: call them off the main thread (the repositories use their IO dispatcher).
 */
object NativeBridge {
    const val ABI_VERSION = 1

    @Volatile private var disabledReason: String? = null

    /** Why the native parsers are not in use (null when they are). */
    val unavailableReason: String? get() = disabledReason ?: loadResult.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }

    val available: Boolean get() = disabledReason == null && loadResult.isSuccess

    private val loadResult: Result<Unit> by lazy {
        runCatching {
            if (System.getProperty("magstrem.native") == "off") error("switched off (magstrem.native=off)")
            // JVM tests point at the library built for the host; on Android the APK carries it per ABI.
            val path = System.getProperty("magstrem.native.lib")
            if (path != null) System.load(path) else System.loadLibrary("magstrem_core")
            val v = abiVersion()
            check(v == ABI_VERSION) { "library version $v, expected $ABI_VERSION" }
        }.onFailure { e -> listener?.invoke("Native parsers unavailable, using the Kotlin parsers: ${e.message ?: e.javaClass.simpleName}") }
    }

    /** Told once when native parsing is unavailable or switched off (the app logs it; nothing is sent anywhere). */
    @Volatile var listener: ((String) -> Unit)? = null

    /** Stops using the native parsers for the rest of the session. */
    fun disable(reason: String) {
        if (disabledReason == null) {
            disabledReason = reason
            listener?.invoke("Native parsers switched off for this session: $reason")
        }
    }

    /**
     * Opens a native parser over [input] with [open], hands each batch to [onBatch], and always closes it. A
     * non-I/O failure inside the library switches native off for the session before it is rethrown.
     */
    inline fun stream(input: InputStream, open: (InputStream, ByteArray) -> Long, maxRecords: Int = 512, onBatch: (WireReader) -> Unit) {
        check(available) { "native parsers unavailable: $unavailableReason" }
        val handle = open(input, ByteArray(64 * 1024))
        try {
            while (true) {
                val batch = next(handle, maxRecords) ?: break
                onBatch(WireReader(batch))
            }
        } catch (e: RuntimeException) {
            if (e.message == "native parser failed") disable("a parse failed inside the library")
            throw e
        } finally {
            close(handle)
        }
    }

    @JvmStatic external fun abiVersion(): Int
    @JvmStatic external fun m3uOpen(stream: InputStream, buffer: ByteArray): Long
    @JvmStatic external fun xmltvOpen(stream: InputStream, buffer: ByteArray, hasWindow: Boolean, fromMillis: Long, toMillis: Long, shiftMillis: Long, language: String?): Long
    @JvmStatic external fun next(handle: Long, maxRecords: Int): ByteArray?
    @JvmStatic external fun close(handle: Long)
}

/** Reads one batch in the native wire format (rust_core/src/wire.rs): little-endian, length-prefixed UTF-8 strings. */
class WireReader(private val b: ByteArray) {
    private var at = 0

    val hasMore: Boolean get() = at < b.size

    fun u8(): Int = b[at++].toInt() and 0xFF

    fun bool(): Boolean = u8() != 0

    fun i32(): Int {
        val v = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or ((b[at + 2].toInt() and 0xFF) shl 16) or (b[at + 3].toInt() shl 24)
        at += 4
        return v
    }

    fun i64(): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
        at += 8
        return v
    }

    fun strOrNull(): String? {
        val n = i32()
        if (n == -1) return null
        val s = String(b, at, n, Charsets.UTF_8)
        at += n
        return s
    }

    fun str(): String = strOrNull() ?: error("unexpected null string in native batch")

    fun strings(): List<String> {
        val n = i32()
        return if (n == 0) emptyList() else List(n) { str() }
    }

    /** A string map in insertion order. */
    fun map(): Map<String, String> {
        val n = i32()
        if (n == 0) return emptyMap()
        val m = LinkedHashMap<String, String>(n * 2)
        repeat(n) { m[str()] = str() }
        return m
    }
}
