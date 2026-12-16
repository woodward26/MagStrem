package com.magstrem.core.model

/** What a remote button can be set to do. [inPlayer]: only means something while watching. */
enum class RemoteAction(val label: String, val inPlayer: Boolean = false) {
    NOTHING("Do nothing"),
    GUIDE("Open the guide"),
    HOME("Go to Home"),
    SPORTS("Open Sports"),
    ON_DEMAND("Open Movies / TV Shows"),
    RECORDINGS("Open Recordings"),
    SEARCH("Search"),
    SETTINGS("Open Settings"),
    SLEEP_TIMER("Sleep timer: 15, 30, 45, 60, 90, 120 minutes, off"),
    LAST_CHANNEL("Play the last channel (or go back to it while watching)"),
    CHANNEL_UP("Channel up", inPlayer = true),
    CHANNEL_DOWN("Channel down", inPlayer = true),
    PLAY_PAUSE("Play / pause", inPlayer = true),
    INFO("Show or hide the info bar", inPlayer = true),
    AUDIO_TRACK("Choose the audio track", inPlayer = true),
    SUBTITLES("Choose subtitles", inPlayer = true),
    LIVE_GAMES("Live games and recent channels", inPlayer = true),
    PICTURE_MODE("Picture size: Fit, Stretch, Zoom", inPlayer = true),
    RECORD("Record what is on", inPlayer = true),
    FAVOURITE("Add to or remove from Favourites", inPlayer = true),
    MULTIVIEW("MultiView", inPlayer = true),
    FAN_VIEW("Fan View: live game stats beside the picture", inPlayer = true),
    TIMESHIFT("Timeshift on / off (pause and rewind live TV)", inPlayer = true),
}

/**
 * The viewer's own remote buttons: key code → action. Buttons not listed keep their normal use. Buttons that
 * move around the app (arrows, OK, Back, Home), volume, power and the digits (channel numbers) are never
 * remapped, so the app can always be operated. Stored as "183=GUIDE;184=SPORTS".
 */
object RemoteButtons {
    // Android key codes, as plain numbers so this stays free of Android classes (unit-testable).
    const val RED = 183
    const val GREEN = 184
    const val YELLOW = 185
    const val BLUE = 186
    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val INFO = 165
    const val MENU = 82
    const val GUIDE = 172
    const val CAPTIONS = 175
    const val RECORD = 130
    const val LAST_CHANNEL = 229
    const val BOOKMARK = 174
    const val AUDIO_TRACK = 222

    /** Buttons many TV remotes have, offered in Settings before any is pressed. */
    val COMMON = listOf(RED, GREEN, YELLOW, BLUE, CHANNEL_UP, CHANNEL_DOWN, INFO, MENU, GUIDE, CAPTIONS, AUDIO_TRACK, RECORD, LAST_CHANNEL, BOOKMARK)

    private val NAMES = mapOf(
        RED to "Red button", GREEN to "Green button", YELLOW to "Yellow button", BLUE to "Blue button",
        CHANNEL_UP to "Channel up", CHANNEL_DOWN to "Channel down", INFO to "Info", MENU to "Menu", GUIDE to "Guide",
        CAPTIONS to "Subtitles (CC)", RECORD to "Record", LAST_CHANNEL to "Last / Previous channel", BOOKMARK to "Bookmark",
        AUDIO_TRACK to "Audio", 84 to "Search", 85 to "Play / pause", 86 to "Stop", 87 to "Next", 88 to "Previous",
        89 to "Rewind", 90 to "Fast forward", 126 to "Play", 127 to "Pause", 170 to "TV", 171 to "Window", 173 to "DVR",
        176 to "Settings", 178 to "Input", 226 to "Top menu", 255 to "Zoom / aspect",
    ) + (188..203).associateWith { "Button ${it - 187}" } + (131..142).associateWith { "F${it - 130}" }

    /** Arrows, OK/Enter, Back, Home, Escape, power, volume, mute, sleep/wake, digits. */
    private val PROTECTED = setOf(3, 4, 19, 20, 21, 22, 23, 66, 160, 111, 26, 24, 25, 164, 91, 223, 224) +
        (7..16) + (144..153)

    fun canRemap(keyCode: Int): Boolean = keyCode > 0 && keyCode !in PROTECTED

    fun name(keyCode: Int): String = NAMES[keyCode] ?: "Remote button $keyCode"

    fun encode(map: Map<Int, RemoteAction>): String = map.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value.name}" }

    fun decode(raw: String?): Map<Int, RemoteAction> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(';').mapNotNull { part ->
            val code = part.substringBefore('=').toIntOrNull() ?: return@mapNotNull null
            val action = RemoteAction.entries.firstOrNull { it.name == part.substringAfter('=') } ?: return@mapNotNull null
            if (canRemap(code)) code to action else null
        }.toMap()
    }
}
