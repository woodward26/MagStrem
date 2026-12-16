package com.magstrem.core.model

/** Where the accent colour comes from. */
sealed interface AccentSource {
    /** The theme's own accent. */
    data object Preset : AccentSource

    /** A colour the viewer picked (0xRRGGBB); the app keeps it readable. */
    data class Custom(val hex: Long) : AccentSource

    /** The theme's accent everywhere, plus the playing title's artwork colour on the info banner only. */
    data object FromArtwork : AccentSource
}

/** Height of rows in the channel lists (Live TV, the player's list). */
enum class ChannelRowDensity(val label: String, val heightDp: Int) {
    COMPACT("Compact", 44), STANDARD("Standard", 56), POSTER("Poster", 120),
}

/** Cards per row on Home, Movies and TV Shows shelves (Netflix-style density). */
enum class HomeRowDensity(val label: String, val perRow: Int) {
    FOUR_UP("Large: 4 per row", 4), SIX_UP("Dense: 6 per row", 6), POSTER("Posters", 7),
}

/**
 * How much fits on the screen: everything (spacing, tiles, artwork and text) is drawn at this share of its designed
 * size, so a TV shows more channels, programmes and titles at once, as remote-control TV apps do. Large is the size
 * the screens were designed at.
 */
enum class ScreenDensity(val label: String, val scale: Float) { DENSE("Dense", 0.72f), STANDARD("Standard", 0.82f), LARGE("Large", 1f) }

enum class NightMode(val label: String) { FOLLOW_SYSTEM("Follow the TV"), FORCE_ON("Extra contrast"), FORCE_OFF("Normal") }

enum class OsdPosition(val label: String) { BOTTOM("Bottom"), TOP("Top") }

/** How the info banner separates itself from the picture. */
enum class OsdBackdrop(val label: String) { NONE("Plain"), LIGHT("Soft shade"), STRONG("Strong shade") }

/** What the info banner's quick-info line shows. */
data class OsdInfo(
    val audioCodec: Boolean = true,
    val resolution: Boolean = true,
    val bitrate: Boolean = false,
    val clock: Boolean = true,
    val catchupTag: Boolean = true,
)

/**
 * Everything about how the app looks, in one value: the root collects it once and hands it down. Stored as one
 * line (see [encode]); unknown or missing fields fall back to [Default], so versions read each other's settings.
 * The banner's timeout lives with the other playback settings (osdTimeoutSeconds, 0 = stays until dismissed).
 */
data class AppearanceSettings(
    val themeId: String = "lumen",
    val accent: AccentSource = AccentSource.Preset,
    val nightMode: NightMode = NightMode.FORCE_OFF,
    val channelRows: ChannelRowDensity = ChannelRowDensity.STANDARD,
    val homeRows: HomeRowDensity = HomeRowDensity.FOUR_UP,
    /** The channel details: in the glass sheet with the controls (Bottom, the default) or on a card at the top. */
    val osdPosition: OsdPosition = OsdPosition.BOTTOM,
    val osdBackdrop: OsdBackdrop = OsdBackdrop.LIGHT,
    val osdInfo: OsdInfo = OsdInfo(),
    /** Text size, 0.85–1.25 × (only text is resized, not layouts). */
    val fontScale: Float = 1f,
    /** Layered artwork moves slightly with focus (cards with layered art only). */
    val parallax: Boolean = true,
    /** How much fits on screen (see [ScreenDensity]). */
    val screenDensity: ScreenDensity = ScreenDensity.STANDARD,
    /** Screens use the whole width of the TV (the default); off keeps margins at the sides for TVs that crop the edges. */
    val fullWidth: Boolean = true,
) {
    fun encode(): String = listOf(
        "theme=$themeId", "accent=${accentCode(accent)}", "night=${nightMode.name}", "rows=${channelRows.name}", "home=${homeRows.name}",
        "osdpos=${osdPosition.name}", "osdbg=${osdBackdrop.name}",
        "osdinfo=" + listOf(osdInfo.audioCodec, osdInfo.resolution, osdInfo.bitrate, osdInfo.clock, osdInfo.catchupTag).joinToString("") { if (it) "1" else "0" },
        "font=$fontScale", "parallax=${if (parallax) 1 else 0}", "density=${screenDensity.name}",
        "wide=${if (fullWidth) 1 else 0}",
    ).joinToString(";")

    companion object {
        /** The canonical defaults: Reset goes back to exactly this. */
        val Default = AppearanceSettings()

        val FONT_SCALES = listOf(0.85f, 0.9f, 1f, 1.1f, 1.25f)

        private fun accentCode(a: AccentSource) = when (a) {
            AccentSource.Preset -> "preset"
            AccentSource.FromArtwork -> "artwork"
            is AccentSource.Custom -> "custom:%06X".format(a.hex and 0xFFFFFF)
        }

        fun decode(raw: String?): AppearanceSettings {
            if (raw.isNullOrBlank()) return Default
            val m = raw.split(';').mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val d = Default
            fun <E : Enum<E>> enum(k: String, values: Array<E>, def: E) = values.firstOrNull { it.name == m[k] } ?: def
            val accent = m["accent"].let { a ->
                when {
                    a == "artwork" -> AccentSource.FromArtwork
                    a != null && a.startsWith("custom:") -> a.removePrefix("custom:").toLongOrNull(16)?.let { AccentSource.Custom(it and 0xFFFFFF) } ?: d.accent
                    else -> AccentSource.Preset
                }
            }
            val info = m["osdinfo"]?.takeIf { it.length == 5 && it.all { c -> c == '0' || c == '1' } }?.map { it == '1' }
            return AppearanceSettings(
                themeId = m["theme"]?.takeIf { it.isNotBlank() } ?: d.themeId,
                accent = accent,
                nightMode = enum("night", NightMode.entries.toTypedArray(), d.nightMode),
                channelRows = enum("rows", ChannelRowDensity.entries.toTypedArray(), d.channelRows),
                homeRows = enum("home", HomeRowDensity.entries.toTypedArray(), d.homeRows),
                osdPosition = enum("osdpos", OsdPosition.entries.toTypedArray(), d.osdPosition),
                osdBackdrop = enum("osdbg", OsdBackdrop.entries.toTypedArray(), d.osdBackdrop),
                osdInfo = info?.let { OsdInfo(it[0], it[1], it[2], it[3], it[4]) } ?: d.osdInfo,
                fontScale = m["font"]?.toFloatOrNull()?.coerceIn(0.85f, 1.25f) ?: d.fontScale,
                parallax = m["parallax"]?.let { it == "1" } ?: d.parallax,
                screenDensity = m["density"]?.let { n -> ScreenDensity.entries.firstOrNull { it.name == n } } ?: d.screenDensity,
                fullWidth = m["wide"]?.let { it == "1" } ?: d.fullWidth,
            )
        }
    }
}
