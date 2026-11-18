package com.magstrem.data.xmltv

import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.nativecore.NativeBridge
import java.io.InputStream

/**
 * XMLTV through the native parser (rust_core): Rust applies every rule (times and offsets, the shift, the window,
 * open-ended programmes, the preferred language, episode numbers) and sends finished channels and programmes; they
 * are only turned into model objects here. [input] must be UTF-8 (the caller checks) and already gunzipped.
 */
internal object NativeXmltvParser {
    private const val CHANNEL = 10
    private const val PROGRAMME = 11
    private const val REPORT = 12

    fun parse(
        input: InputStream,
        window: XmltvParser.Window?,
        timeShiftMinutes: Int,
        preferredLanguage: String?,
        onChannel: (EpgChannel) -> Unit,
        onProgramme: (EpgProgramme) -> Unit,
    ): XmltvParser.Report {
        var report: XmltvParser.Report? = null
        val open = { s: InputStream, b: ByteArray ->
            NativeBridge.xmltvOpen(s, b, window != null, window?.fromMillis ?: 0, window?.toMillis ?: 0, timeShiftMinutes * 60_000L, preferredLanguage)
        }
        NativeBridge.stream(input, open) { w ->
            while (w.hasMore) {
                when (w.u8()) {
                    CHANNEL -> onChannel(EpgChannel(w.str(), w.strings(), w.strOrNull()))
                    PROGRAMME -> onProgramme(
                        EpgProgramme(
                            channelId = w.str(), startMillis = w.i64(), stopMillis = w.i64(), title = w.str(),
                            subTitle = w.strOrNull(), description = w.strOrNull(), categories = w.strings(),
                            episodeNumber = w.strOrNull(), iconUrl = w.strOrNull(), isLive = w.bool(), isNew = w.bool(),
                        ),
                    )
                    REPORT -> report = XmltvParser.Report(w.i32(), w.i32(), w.i32(), w.i32(), engine = "native")
                    else -> error("unknown record in native XMLTV batch")
                }
            }
        }
        return report ?: error("native XMLTV parser ended without a report")
    }
}
