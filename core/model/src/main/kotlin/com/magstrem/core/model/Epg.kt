package com.magstrem.core.model

data class EpgChannel(
    val id: String,
    val displayNames: List<String>,
    val iconUrl: String?,
)

data class EpgProgramme(
    val channelId: String,
    val startMillis: Long,
    val stopMillis: Long,
    val title: String,
    val subTitle: String? = null,
    val description: String? = null,
    val categories: List<String> = emptyList(),
    val episodeNumber: String? = null,
    val iconUrl: String? = null,
    val isLive: Boolean = false,
    val isNew: Boolean = false,
    /**
     * A placeholder block made by the app for a channel the guide has nothing for (see SyntheticEpgGenerator):
     * it names the channel, never a programme. Shown only in the guide grid, never stored, searched, reminded
     * or recorded.
     */
    val synthetic: Boolean = false,
) {
    fun isAiringAt(nowMillis: Long): Boolean = nowMillis in startMillis until stopMillis

    fun progressAt(nowMillis: Long): Float {
        val total = (stopMillis - startMillis).coerceAtLeast(1)
        return ((nowMillis - startMillis).toFloat() / total).coerceIn(0f, 1f)
    }
}

data class NowNext(val now: EpgProgramme?, val next: EpgProgramme?)

data class EpgSource(
    val id: Long,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val lastRefreshedAt: Long?,
    val lastError: String?,
    val playlistId: Long?,
    /** Programmes in the active guide of this source; null until counted. */
    val programmes: Int? = null,
    /** For a playlist's own guide: its channels linked to guide data, and its channel count. */
    val matchedChannels: Int? = null,
    val playlistChannels: Int? = null,
)

/** How a playlist channel got its EPG channel id. */
enum class EpgMappingStatus {
    /** Provider supplied tvg-id that exists in the guide. */
    EXACT,
    /** Fuzzy match above the auto-accept threshold. */
    AUTO,
    /** Fuzzy match the user must confirm before it is used. */
    SUGGESTED,
    CONFIRMED,
    REJECTED,
    MANUAL,
    ;

    val isActive: Boolean get() = this == EXACT || this == AUTO || this == CONFIRMED || this == MANUAL
}

data class EpgMatch(
    val channelKey: String,
    val epgChannelId: String,
    val confidence: Double,
    val status: EpgMappingStatus,
    val reason: String,
)

/** A low-confidence channel → guide link waiting for the user's decision. */
data class EpgSuggestion(
    val playlistId: Long,
    val remoteId: String,
    val channelName: String,
    val epgChannelId: String,
    val epgDisplayName: String?,
    val confidence: Double,
    val reason: String,
)

/** A guide channel the user can pick when assigning EPG manually. */
data class EpgChannelOption(val sourceId: Long, val xmltvId: String, val name: String, val iconUrl: String?)

/** A programme search hit with enough channel info to tune. */
data class ProgrammeHit(
    val channelId: Long,
    val channelName: String,
    val channelNumber: Int,
    val logoUrl: String?,
    val programme: EpgProgramme,
    /** Encoded catch-up media key for a programme already shown that the channel's archive still holds. */
    val catchupKey: String? = null,
)
