package com.magstrem.core.model

/** Whether a stream an add-on lists can be played here. */
enum class StreamPlayability(val chip: String?) {
    /** An http(s) address the player opens as it is. */
    DIRECT("Direct"),
    /** A torrent (infoHash): needs a debrid service configured on the add-on's own page to become a direct link. */
    DEBRID_REQUIRED("Debrid required"),
    /** A web page to open in a browser. */
    EXTERNAL_ONLY("Opens externally"),
    /** YouTube ids and unknown kinds: not offered at all. */
    UNPLAYABLE(null);

    companion object {
        /** From what the stream object carries; the first that applies wins (url, then torrent, then page, then YouTube). */
        fun of(url: String?, infoHash: String?, externalUrl: String?, ytId: String?): StreamPlayability = when {
            url != null && (url.startsWith("http://") || url.startsWith("https://")) -> DIRECT
            !infoHash.isNullOrBlank() -> DEBRID_REQUIRED
            externalUrl != null && (externalUrl.startsWith("http://") || externalUrl.startsWith("https://")) -> EXTERNAL_ONLY
            else -> UNPLAYABLE
        }

        private val size = Regex("""(\d+(?:\.\d+)?)\s*(GB|MB|GiB|MiB)\b""", RegexOption.IGNORE_CASE)

        /** The size an add-on wrote in its text ("3.2 GB"), best effort; null when it gives none. */
        fun sizeBytes(text: String?): Long? = text?.let { size.find(it) }?.let { m ->
            val n = m.groupValues[1].toDoubleOrNull() ?: return null
            val unit = m.groupValues[2].uppercase()
            (n * if (unit.startsWith("G")) 1024.0 * 1024 * 1024 else 1024.0 * 1024).toLong()
        }
    }
}
