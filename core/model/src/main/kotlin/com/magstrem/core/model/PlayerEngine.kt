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

/**
 * GPU upscalers for the enhanced mode, run by mpv as user shaders. Their enlarging passes only run when the picture
 * is smaller than the screen; FSR's sharpening and Anime4K's clean-up passes run at any size. [sharpened]: the
 * sharpness setting applies.
 */
enum class MpvUpscaler(val label: String, val sharpened: Boolean) {
    OFF("Off", false),
    FSR("FSR 1 (AMD)", true),
    NIS("NIS (NVIDIA)", true),
    SGSR("SGSR (Snapdragon)", true),
    ANIME4K("Anime4K (animation)", false),
}

/** mpv's own choices, kept with the app settings. [sharpness] is 0..100 for the upscalers that sharpen. */
data class MpvSettings(
    val picture: MpvPicture = MpvPicture.ENHANCED,
    val deband: Boolean = false,
    val scaling: MpvScaling = MpvScaling.FAST,
    val upscaler: MpvUpscaler = MpvUpscaler.OFF,
    val sharpness: Int = 50,
)
