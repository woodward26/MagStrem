package com.magstrem.data.playlists

import com.magstrem.core.model.PlaylistEntry
import com.magstrem.core.model.PlaylistHeader
import com.magstrem.core.nativecore.NativeBridge
import java.io.InputStream

/**
 * M3U through the native parser (rust_core): Rust reads the lines, the `#EXTM3U` / `#EXTINF` attributes and checks the
 * URLs; the entries are built here with [M3uRules], the same code the Kotlin parser uses, so both give the same
 * entries. [input] must be UTF-8 with any byte-order mark already skipped (the caller checks).
 */
internal object NativeM3uParser {
    private const val HEADER = 1
    private const val ENTRY = 2
    private const val SKIP = 3
    private const val VLCOPT = 1
    private const val KODIPROP = 2
    private const val EXTHTTP = 3

    fun parse(input: InputStream, problems: ProblemCollector, sink: (PlaylistEntry) -> Unit): KotlinM3uParser.Result {
        var header = PlaylistHeader()
        var count = 0
        val p = M3uPending()
        NativeBridge.stream(input, NativeBridge::m3uOpen) { w ->
            while (w.hasMore) {
                when (w.u8()) {
                    HEADER -> header = M3uRules.header(w.map())
                    ENTRY -> {
                        val url = w.str()
                        p.reset()
                        p.title = w.strOrNull()
                        val hasDuration = w.bool()
                        val duration = w.i64()
                        p.duration = if (hasDuration) duration else null
                        p.attributes = w.map()
                        p.group = w.strOrNull()
                        repeat(w.i32()) {
                            val kind = w.u8()
                            val raw = w.str()
                            when (kind) {
                                VLCOPT -> M3uRules.option(raw, p)
                                KODIPROP -> M3uRules.kodiProp(raw, p)
                                EXTHTTP -> M3uRules.jsonHeaders(raw, p.headers)
                            }
                        }
                        sink(M3uRules.buildEntry(url, p, header))
                        count++
                    }
                    SKIP -> problems.skip(w.i32(), w.str())
                    else -> error("unknown record in native M3U batch")
                }
            }
        }
        return KotlinM3uParser.Result(header, count)
    }
}
