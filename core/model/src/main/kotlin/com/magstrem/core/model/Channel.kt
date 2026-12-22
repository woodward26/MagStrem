package com.magstrem.core.model

/** Video quality tier inferred from a channel name or stream metadata. Ordered low → high. */
enum class StreamQuality(val label: String, val rank: Int) {
    UNKNOWN("", 0),
    SD("SD", 1),
    HD("HD", 2),
    FHD("FHD", 3),
    UHD("4K", 4),
    ;

    companion object {
        private val height = Regex("""^(\d{3,4})p""")

        /** The tier a picture height really is: 2160 → 4K, 1080 → FHD, 720 → HD, 576 → SD; null for no height. */
        fun ofHeight(h: Int): StreamQuality? = when {
            h >= 1800 -> UHD
            h >= 1000 -> FHD
            h >= 700 -> HD
            h > 0 -> SD
            else -> null
        }

        /** From a played-format label ("1080p50", as [ChannelHealth.lastVideo] stores it); null when it holds no height. */
        fun ofVideoLabel(label: String?): StreamQuality? =
            label?.trim()?.let { height.find(it) }?.groupValues?.get(1)?.toIntOrNull()?.let(::ofHeight)
    }
}

/** Name-derived traits of one stream variant (e.g. "Sports Network FHD HEVC Backup"). */
data class VariantTraits(
    val quality: StreamQuality,
    val isHevc: Boolean,
    val isBackup: Boolean,
    val frameRate: Int?,
    /** Timeshift offset in hours, e.g. "+1" channels. These are NOT variants of the base channel. */
    val timeshiftHours: Int?,
)

data class Channel(
    val id: Long,
    val playlistId: Long,
    val remoteId: String,
    val number: Int,
    val name: String,
    val categoryId: Long?,
    val categoryName: String?,
    val logoUrl: String?,
    val tvgId: String?,
    val epgChannelId: String?,
    val variantKey: String,
    val quality: StreamQuality,
    val isFavorite: Boolean,
    val catchupDays: Int?,
    val isHidden: Boolean = false,
    val favoriteOrder: Long = 0,
    val epgStatus: EpgMappingStatus? = null,
    val health: ChannelHealth? = null,
) {
    /** The picture this stream really played at on this TV ("1080p" seen), or null when it never played. */
    val measuredQuality: StreamQuality? get() = StreamQuality.ofVideoLabel(health?.lastVideo)

    /** Best known quality: what it played at when known, else what its name claims ("FHD", "4K"). */
    val knownQuality: StreamQuality get() = measuredQuality ?: quality
}

/**
 * What is known about a stream's health. [latencyMs]/[reachable] come from an explicit probe;
 * [lastVideo] ("1080p50") is recorded from real playback, never guessed.
 */
data class ChannelHealth(
    val reachable: Boolean?,
    val latencyMs: Int?,
    val checkedAt: Long?,
    val lastVideo: String?,
) {
    /** The last check found nothing (confirmed twice, see the background check), and it has not played since. */
    val offline: Boolean get() = reachable == false

    /** "[1080p50 • 140ms]" style label; null when nothing is known. */
    val label: String?
        get() = listOfNotNull(lastVideo, latencyMs?.let { "${it}ms" }, if (reachable == false) "offline" else null)
            .takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

/** One logical channel with all its alternative streams; [primary] is the preferred variant. */
data class LogicalChannel(val primary: Channel, val variants: List<Channel>) {
    val hasAlternatives: Boolean get() = variants.size > 1

    /** The other versions' logos, for when this channel's own is missing or does not load (HD, FHD and SD entries often differ only there). */
    val logoAlternates: List<String> get() = variants.mapNotNull { it.logoUrl?.takeIf { u -> u.isNotBlank() && u != primary.logoUrl } }.distinct()
}

data class ChannelCategory(
    val id: Long,
    val playlistId: Long,
    val name: String,
    val channelCount: Int,
)

/** Everything the player needs to open a stream. Never log [url] or [headers]. */
data class PlaybackRequest(
    val channelId: Long,
    val url: String,
    val headers: Map<String, String>,
    val userAgent: String?,
    val isLive: Boolean = true,
    /** Where on-demand playback starts (resume position). Ignored for live streams. */
    val startPositionMs: Long = 0,
    /** Subtitle files offered next to the video (server sidecars, SMB siblings). */
    val subtitles: List<ExternalSubtitle> = emptyList(),
    /** Content protection the playlist declared for this stream; null for clear streams. */
    val drm: StreamDrm? = null,
    /**
     * A catch-up archive: played as on-demand from [startPositionMs], but never kept in the on-demand disk cache
     * (the archive of a programme still airing grows, so a cached copy would go stale).
     */
    val archive: Boolean = false,
    /** The viewer marked this channel "low latency": stay closer to the live edge than the buffer profile would. */
    val lowLatency: Boolean = false,
    /** A live channel that should show a picture (not radio): one that starts with only sound is opened again once. */
    val expectsPicture: Boolean = false,
    /** What the film's file was made from ("WEB-DL", "BluRay"), when whoever offered it says so. */
    val release: String? = null,
) {
    override fun toString(): String = "PlaybackRequest(channelId=$channelId, url=<redacted>, headers=${headers.keys}, drm=${drm?.scheme})"
}

enum class DrmScheme { WIDEVINE, PLAYREADY, CLEARKEY }

/**
 * DRM a playlist declares for a stream (Kodi's `#KODIPROP:inputstream.adaptive.license_type/license_key` or
 * `drm_legacy`). Either a licence server ([licenseUrl], with [licenseHeaders]) or, for ClearKey, the keys
 * themselves ([clearKeys]: key id → key, both lowercase hex). Licence URLs and keys are secrets: never log
 * them ([toString] does not show them).
 */
data class StreamDrm(
    val scheme: DrmScheme,
    val licenseUrl: String? = null,
    val licenseHeaders: Map<String, String> = emptyMap(),
    val clearKeys: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "StreamDrm(scheme=$scheme, licenseUrl=${if (licenseUrl != null) "<redacted>" else null}, keys=${clearKeys.size})"

    /** Flat form for storage. */
    fun toMap(): Map<String, String> = buildMap {
        put("scheme", scheme.name)
        licenseUrl?.let { put("url", it) }
        licenseHeaders.forEach { (k, v) -> put("h:$k", v) }
        clearKeys.forEach { (k, v) -> put("k:$k", v) }
    }

    companion object {
        fun fromMap(m: Map<String, String>): StreamDrm? {
            val scheme = m["scheme"]?.let { s -> DrmScheme.entries.firstOrNull { it.name == s } } ?: return null
            return StreamDrm(
                scheme, m["url"],
                m.filterKeys { it.startsWith("h:") }.mapKeys { it.key.removePrefix("h:") },
                m.filterKeys { it.startsWith("k:") }.mapKeys { it.key.removePrefix("k:") },
            )
        }
    }
}

/**
 * A subtitle file the player can load next to the video. [embeddedCopy] marks a text export of a track
 * that is inside the video file (Jellyfin can serve those): it is not shown as an extra track, but it is
 * in sync by definition, so AutoSync uses it as the reference timeline. Never log [url]: it can hold a token.
 */
data class ExternalSubtitle(
    val url: String,
    val mimeType: String,
    val language: String?,
    val label: String,
    val embeddedCopy: Boolean = false,
) {
    override fun toString() = "ExternalSubtitle(label=$label, language=$language, embeddedCopy=$embeddedCopy)"

    companion object {
        const val MIME_SRT = "application/x-subrip"
        const val MIME_VTT = "text/vtt"
        const val MIME_SSA = "text/x-ssa"

        fun mimeForExtension(ext: String): String? = when (ext.lowercase()) {
            "srt" -> MIME_SRT
            "vtt", "webvtt" -> MIME_VTT
            "ass", "ssa" -> MIME_SSA
            else -> null
        }
    }
}
