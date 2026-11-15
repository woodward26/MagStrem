package com.magstrem.core.model

/** Which player plays on-demand titles (films, episodes, recordings). Live TV always uses the standard one. */
enum class VodEngine(val label: String) {
    STANDARD("Standard (ExoPlayer)"),
    MPV("mpv"),
}

/** How mpv puts the picture on screen. */
enum class MpvPicture(val label: String) {
    /** GPU rendering: mpv draws subtitles (ASS styling included), can deband and scale with better filters. HDR is tone-mapped to SDR. */
    ENHANCED("Enhanced: GPU, all subtitles"),
    /** The TV's decoder draws straight to the screen: HDR reaches the TV, lowest load; mpv cannot draw subtitles this way. */
    DIRECT("Direct: HDR to the TV, no subtitles"),
}

/** Scaling filters for the enhanced mode. */
enum class MpvScaling(val label: String) { FAST("Fast"), HIGH("High quality") }

/** mpv's own choices, kept with the app settings. */
data class MpvSettings(
    val picture: MpvPicture = MpvPicture.ENHANCED,
    val deband: Boolean = false,
    val scaling: MpvScaling = MpvScaling.FAST,
)
