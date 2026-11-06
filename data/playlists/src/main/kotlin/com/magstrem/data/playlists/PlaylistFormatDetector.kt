package com.magstrem.data.playlists

import com.magstrem.core.model.PlaylistFormat

object PlaylistFormatDetector {
    /**
     * Content sniffing wins over the file extension: providers routinely serve M3U from
     * `get.php` or `.txt` URLs. The extension is only a tie-breaker for ambiguous content.
     */
    fun detect(head: String, nameHint: String? = null): PlaylistFormat {
        val text = head.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val lower = text.take(4096).lowercase()
        return when {
            lower.startsWith("#extm3u") || lower.contains("#extinf") -> PlaylistFormat.M3U
            lower.startsWith("[playlist]") -> PlaylistFormat.PLS
            lower.startsWith("<?xml") || lower.startsWith("<playlist") ->
                if (lower.contains("<playlist") || lower.contains("<tracklist")) PlaylistFormat.XSPF else PlaylistFormat.TXT
            else -> when (nameHint?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase()) {
                "m3u", "m3u8" -> PlaylistFormat.M3U
                "pls" -> PlaylistFormat.PLS
                "xspf" -> PlaylistFormat.XSPF
                else -> PlaylistFormat.TXT
            }
        }
    }
}
