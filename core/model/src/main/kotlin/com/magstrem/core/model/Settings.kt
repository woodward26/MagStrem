package com.magstrem.core.model

/**
 * Buffer profiles trade start-up / zap latency against rebuffer resilience.
 * Values are milliseconds of media.
 */
enum class BufferProfile(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val liveTargetOffsetMs: Long,
) {
    LOW_LATENCY(2_000, 12_000, 500, 1_500, 3_000),
    BALANCED(6_000, 30_000, 1_000, 2_500, 6_000),
    STABLE(15_000, 60_000, 2_500, 5_000, 12_000),
}

data class AppSettings(
    val numericEntryTimeoutMs: Long = 1_500,
    val bufferProfile: BufferProfile = BufferProfile.BALANCED,
    val epgDaysAhead: Int = 3,
    val epgTimeShiftMinutes: Int = 0,
    val showStreamInfo: Boolean = true,
    val lastChannelId: Long? = null,
    /** What the app opens on; also when it comes back after five minutes or more in the background. */
    val startUp: StartUp = StartUp.HOME,
    /** A film or episode left unfinished, or a paused channel, carries on instead of the start-up choice. */
    val continueUnfinished: Boolean = true,
    /**
     * Download a new release by itself and offer it on Home; where Android allows the app to update itself without
     * asking (Android 12+, after MagStrem installed itself), install it while the app is in the background and idle.
     */
    val autoUpdate: Boolean = true,
    /** Show "Sports HD / FHD / 4K" as one channel with selectable versions. */
    val groupVariants: Boolean = true,
    /** On a playback error, automatically try the channel's next version. */
    val autoFailover: Boolean = true,
    /** Timeshift ring buffer length in minutes; 0 disables pause/rewind of live TV. */
    val timeshiftMinutes: Int = 0,
    /** DVR padding: start this many minutes early / stop this many minutes late (guides are often off). */
    val recordingPrePaddingMinutes: Int = 1,
    val recordingPostPaddingMinutes: Int = 5,
    /** Switch the TV's refresh rate to match the video (avoids judder on 24p/25p content). */
    /** Refresh-rate matching for live channels (and catch-up). */
    val frameRateMode: FrameRateMode = FrameRateMode.SEAMLESS,
    /** Refresh-rate matching for films and episodes. */
    val frameRateModeVod: FrameRateMode = FrameRateMode.SEAMLESS,
    /** With "Always": only move between 50 and 60 Hz (25/50 fps → 50 Hz, the rest stays on 60), never to 24/25/30 Hz modes. */
    val frameRate5060Only: Boolean = false,
    /** With "Always": how long the video must have played before the TV is asked to switch (0–5000 ms), so quick zapping does not blank the screen each time. */
    val frameRateSwitchDelayMs: Int = 0,
    /** What OK does on a channel in the player's channel list. */
    val channelListOk: ChannelListOk = ChannelListOk.ZAP_AND_CLOSE,
    /** What OK does while just watching (nothing open over the picture). */
    val watchingOk: WatchingOk = WatchingOk.CHANNEL_LIST,
    /** What Up and Down do while just watching (nothing open over the picture). */
    val watchingUpDown: WatchingUpDown = WatchingUpDown.SWITCH,
    /** What Left does on the player's group list. */
    val groupsLeft: GroupsLeft = GroupsLeft.GUIDE,
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    /** Keep recently streamed parts of movies on disk so seeking back is instant (progressive files only). */
    val vodDiskCache: Boolean = true,
    /** Nothing is added to watch history, progress or recent channels while on. */
    val privateViewing: Boolean = false,
    /**
     * A phone paired in Phone & web setup stays connected while the app is open (to choose what to watch), instead
     * of being disconnected when that screen closes. Off by default; never turned on by a restored backup.
     */
    val phoneRemote: Boolean = false,
    /** 3D-style depth effect on poster rows (off by default: performance first on TV hardware). */
    val posterDepth: Boolean = false,
    /** The viewer's remote buttons: key code → what it does (see [RemoteButtons]). */
    val remoteButtons: Map<Int, RemoteAction> = emptyMap(),
    /** Player for films and episodes: the standard one, or mpv. */
    val vodEngine: VodEngine = VodEngine.STANDARD,
    val mpv: MpvSettings = MpvSettings(),
    /** How the TV guide looks (numbers, logos, row height, hours on screen, ...). */
    val guideLook: GuideLook = GuideLook(),
    /** The viewer's guide corrections: time offsets per playlist or channel, group names, sort and hiding. */
    val guideFixes: GuideFixes = GuideFixes(),
    /** Play the focused or featured channel behind Home, Live TV and in the guide's preview window. */
    val livePreviews: Boolean = true,
    /** Home during playback shrinks the picture into a corner window instead of stopping (where the TV supports it). */
    val pictureInPicture: Boolean = false,
    /** How the picture fills the screen (Fit keeps the whole picture, Stretch fills it, Zoom crops the edges). */
    val pictureMode: PictureMode = PictureMode.FIT,
    /** Moves the sound against the picture, −5000..5000 ms (positive = sound later). Decoded audio only. */
    val audioDelayMs: Int = 0,
    /** ISO 639 code of the audio language to pick when a stream has several; null keeps the stream's default. */
    val preferredAudioLanguage: String? = null,
    /** ISO 639 code: show subtitles in this language whenever a stream has them; null shows none until asked. */
    val preferredSubtitleLanguage: String? = null,
    /** Spoiler-free: no scores anywhere (ticker, sports pages, the player, alerts). */
    val hideScores: Boolean = false,
    /** Sound formats never sent to the receiver untouched: the TV decodes them instead. */
    val passthroughOff: Set<PassthroughFormat> = emptySet(),
    /**
     * Surround sound (5.1, 7.1) mixed down to two channels on the box, with the centre (dialogue) channel kept at
     * full level. Dolby and DTS are then decoded here instead of passed on. Takes effect from the next stream.
     */
    val stereoDownmix: Boolean = false,
    val captions: CaptionSettings = CaptionSettings(),
    /**
     * Tunnelled playback: video and audio go straight from the decoders to the TV, which keeps them in sync itself
     * (fewer dropped frames on some 4K HDR TVs). Only used when the TV's decoders support it; off by default.
     */
    val tunneledPlayback: Boolean = false,
    /** FFmpeg's audio decoders (AC-3, E-AC-3, DTS, …) as the fallback when the TV has no decoder for a format. */
    val softwareAudioDecoder: Boolean = true,
    /** Which resolver looks up host names for every request (playlists, guide, streams). */
    val dnsProvider: DnsProvider = DnsProvider.SYSTEM,
    /** How the app introduces itself to IPTV servers; a playlist's own user agent wins over it. */
    val userAgent: UserAgentChoice = UserAgentChoice.APP,
    /** Skip intro / recap / credits buttons from TheIntroDB (one lookup per title played). */
    val skipSegments: Boolean = true,
    /** Ad breaks found in finished recordings: a Skip ad button (default), skipped by themselves, or not looked for. */
    val adBreaks: AdBreakMode = AdBreakMode.BUTTON,
    /** Seconds the channel banner stays up after a zap (2–10), or 0: it stays until Back or Info. */
    val osdTimeoutSeconds: Int = 4,
    /** Theme, densities, banner and text size (Settings → Appearance & themes). */
    val appearance: AppearanceSettings = AppearanceSettings.Default,
    val spatialPosters: SpatialPostersPrefs = SpatialPostersPrefs(),
    /** A small readout of missed interface frames, for checking smoothness on this TV. */
    val showFrameCounter: Boolean = false,
    /** Stop playback after this many minutes without a button press while something plays (0 = never). */
    val autoStopMinutes: Int = 0,
    /** Opt-in: a few channels a time are checked in the background (Wi-Fi or Ethernet, nothing playing). */
    val deadChannelCheck: Boolean = false,
    /** Leaves streams the check found dead out of the guide and channel lists. */
    val hideDeadChannels: Boolean = false,
    /** How far Left / Right and Rewind / Fast forward skip in the players. */
    val skip: SkipSteps = SkipSteps(),
    /** A programme reminder opens its channel by itself when the programme starts. */
    val reminderSwitches: Boolean = false,
    /** "SKY SPORTS NEWS HD" shows as "Sky Sports News HD" (see [ChannelNames.normalCase]). */
    val normalCaseNames: Boolean = false,
)

/** How far the players skip, in seconds: [shortSeconds] for Left / Right, [longSeconds] for Rewind / Fast forward. */
data class SkipSteps(val shortSeconds: Int = 10, val longSeconds: Int = 30) {
    val shortMs: Long get() = shortSeconds * 1_000L
    val longMs: Long get() = longSeconds * 1_000L

    companion object {
        val SHORT = listOf(5, 10, 15, 30, 60)
        val LONG = listOf(10, 30, 60, 120, 300)

        fun label(seconds: Int): String = if (seconds < 60) "$seconds s" else "${seconds / 60} min"

        /** For screen readers. */
        fun spoken(seconds: Int): String {
            val (n, unit) = if (seconds < 60) seconds to "second" else seconds / 60 to "minute"
            return if (n == 1) "1 $unit" else "$n ${unit}s"
        }
    }
}

/** A reminder that opens its channel: announced for [NOTICE_MS] first, so the viewer can stop it. */
object ReminderSwitch {
    const val NOTICE_MS = 15_000L

    /** How long to wait before the notice shows, so the switch falls on the programme's start. */
    fun waitMs(now: Long, startMillis: Long): Long = (startMillis - NOTICE_MS - now).coerceAtLeast(0)
}

/**
 * SpatialPosters: posters rendered by the viewer's own SpatialPosters server (self-hosted or their Vercel deploy)
 * instead of plain TMDB/provider artwork. Off until switched on and given an address.
 */
data class SpatialPostersPrefs(
    val enabled: Boolean = false,
    /** Server address as typed; cleaned up when it is used. */
    val baseUrl: String = "",
    val badgeStyle: SpatialBadgeStyle = SpatialBadgeStyle.SHADOW,
    /** Rating, quality and genre badges drawn on the poster by the server. */
    val badges: Boolean = true,
    /** Top-10 / ranking ribbons drawn by the server. */
    val rankings: Boolean = true,
    /** Send the viewer's own TMDB key to their server with each poster request (for servers set up without one). */
    val shareTmdbKey: Boolean = false,
)

/** Badge looks the SpatialPosters server can draw; [param] is the value of its `bs` query parameter. */
enum class SpatialBadgeStyle(val param: String, val label: String) {
    SHADOW("shadow", "Shadow"),
    PILL("pill", "Pill"),
    BAR("bar", "Bar"),
    COLORED("colored", "Coloured"),
    BORDERED("bordo", "Bordered"),
    GLASS("vetro", "Liquid glass"),
}

/**
 * Encoded sound formats a receiver or soundbar can take untouched. Some devices claim one and then play
 * silence; switching it off here makes the TV decode that format.
 */
enum class PassthroughFormat(val label: String) {
    AC3("Dolby Digital"),
    EAC3("Dolby Digital Plus and Atmos"),
    DTS("DTS"),
    DTS_HD("DTS-HD and DTS:X"),
    TRUEHD("Dolby TrueHD"),
}

/** Picture fill, mapped to the video view's resize modes. */
enum class PictureMode(val label: String) {
    FIT("Fit"),
    STRETCH("Stretch"),
    ZOOM("Zoom"),
    ;

    fun next(): PictureMode = entries[(ordinal + 1) % entries.size]
}

/** Audio delay limits and step, in milliseconds. */
object AudioSync {
    const val MAX_MS = 5_000
    const val STEP_MS = 50

    fun clamp(ms: Int) = ms.coerceIn(-MAX_MS, MAX_MS)

    /** "Sound 150 ms later", "Sound 0.5 s earlier", "In sync". */
    fun label(ms: Int): String = when {
        ms == 0 -> "In sync"
        else -> {
            val a = kotlin.math.abs(ms)
            val amount = if (a >= 1_000) "%.2f s".format(java.util.Locale.ROOT, a / 1000.0).replace(Regex("\\.?0+ s$"), " s") else "$a ms"
            "Sound $amount " + if (ms > 0) "later" else "earlier"
        }
    }
}

/** Languages offered for audio and subtitle preferences (ISO 639-1 code to English name). */
object PreferredLanguages {
    val all: List<Pair<String, String>> = listOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
        "nl" to "Dutch", "pl" to "Polish", "tr" to "Turkish", "ar" to "Arabic", "hi" to "Hindi", "ur" to "Urdu",
        "bn" to "Bengali", "pa" to "Punjabi", "fa" to "Persian", "ru" to "Russian", "uk" to "Ukrainian", "el" to "Greek",
        "ro" to "Romanian", "sv" to "Swedish", "no" to "Norwegian", "da" to "Danish", "fi" to "Finnish", "he" to "Hebrew",
        "zh" to "Chinese", "ja" to "Japanese", "ko" to "Korean", "vi" to "Vietnamese", "th" to "Thai", "id" to "Indonesian",
    )

    fun name(code: String?): String? = code?.let { c -> all.firstOrNull { it.first == c }?.second ?: c }
}

enum class CaptionProviderKind(val label: String) { OFF("Off"), ON_DEVICE("On this TV"), CLOUD("Transcription service") }

/**
 * AI live captions. CLOUD sends audio to [cloudBaseUrl] (any OpenAI-compatible transcription API, including
 * a Whisper server on your own network); it only runs when [consentHost] equals that URL's host, i.e. the
 * user explicitly agreed to send audio to exactly that host. The API key lives in the SecretStore.
 */
data class CaptionSettings(
    val provider: CaptionProviderKind = CaptionProviderKind.OFF,
    val cloudBaseUrl: String = "",
    val cloudModel: String = "whisper-1",
    /** ISO 639-1 code, or empty for automatic detection. */
    val language: String = "",
    val translateToEnglish: Boolean = false,
    /** Extra delay before showing a caption (lets slow recognition catch up), seconds. */
    val delaySeconds: Int = 0,
    val consentHost: String? = null,
)

/**
 * Who answers the app's name lookups. The public resolvers are free, need no account, and are asked over HTTPS
 * (DNS-over-HTTPS), so an internet provider or router that blocks or breaks plain DNS cannot interfere; when they
 * cannot be reached the system's resolver answers instead. [SYSTEM] (off) is the default. [detail] is the one-line
 * note shown in the choice list.
 */
enum class DnsProvider(val label: String, val detail: String) {
    SYSTEM("Off", "This TV's own DNS, usually your internet provider's. Nothing is sent elsewhere."),
    CLOUDFLARE("Cloudflare (1.1.1.1)", "Free, no filtering."),
    GOOGLE("Google (8.8.8.8)", "Free, no filtering."),
    QUAD9("Quad9 (9.9.9.10)", "Free, no filtering (Quad9's service without threat blocking)."),
    ADGUARD("AdGuard (94.140.14.140)", "Free, no filtering (AdGuard's unfiltered service: no ad blocking)."),
}

/**
 * How the app introduces itself to IPTV servers (the HTTP User-Agent). Some providers only answer certain players;
 * picking one they accept can let a playlist, guide or stream load. A user agent set by the playlist itself (or
 * typed when the playlist was added) always wins over this choice. [value] null means the app's own.
 */
enum class UserAgentChoice(val label: String, val value: String?) {
    APP("MagStrem (default)", null),
    VLC("VLC media player", "VLC/3.0.21 LibVLC/3.0.21"),
    KODI("Kodi", "Kodi/21.2 (Linux; Android 12) Android/12.0.0 Sys_CPU/aarch64 App_Bitness/64 Version/21.2"),
    ANDROID("Android system player", "Dalvik/2.1.0 (Linux; U; Android 12; Android TV Build/SP1A.210812.016)"),
    CHROME("Chrome browser (Windows)", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"),
    APPLE_TV("Apple TV", "AppleCoreMedia/1.0.0.22K557 (Apple TV; U; CPU OS 18_3 like Mac OS X; en_us)"),
    SMART_TV("Samsung smart TV", "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.5 TV Safari/537.36"),
}

/** What the player does with the ad breaks found in a recording. */
enum class AdBreakMode(val label: String) {
    BUTTON("Skip ad button"),
    AUTO("Skip by itself"),
    OFF("Off"),
}

/** OK while just watching a live channel, with nothing open over the picture. */
enum class WatchingOk(val label: String) {
    /** Open the channel list (the default). */
    CHANNEL_LIST("Channel list"),
    /** Pause or play at once, without waking the controls. */
    PLAY_PAUSE("Pause / play"),
}

/** Up and Down while just watching a live channel, with nothing open over the picture. CH+/CH− always switch. */
enum class WatchingUpDown(val label: String) {
    /** Up: next channel number, Down: the one before (the default). */
    SWITCH("Switch channel"),
    /** Up: the channel before, as in a list read from the top; Down: the next one. */
    SWITCH_REVERSED("Switch channel, reversed"),
    /** Either key opens the channel list. */
    CHANNEL_LIST("Open channel list"),
}

/** OK on a channel in the player's channel list. */
enum class ChannelListOk(val label: String) {
    /** Switch to the channel and close the list. */
    ZAP_AND_CLOSE("Switch and close"),
    /** Switch to it and keep the list open to keep browsing; OK again on the channel playing closes the list. */
    PREVIEW("Switch, list stays open"),
}

/** Left on the player's group list. */
enum class GroupsLeft(val label: String) {
    GUIDE("Opens the guide"),
    CLOSE("Closes the list"),
}

/** How one kind of content (live or on demand) matches the TV's refresh rate. */
data class FrameRatePrefs(val mode: FrameRateMode = FrameRateMode.SEAMLESS, val only5060: Boolean = false, val switchDelayMs: Int = 0)

fun AppSettings.frameRate(live: Boolean) = FrameRatePrefs(if (live) frameRateMode else frameRateModeVod, frameRate5060Only, frameRateSwitchDelayMs)

enum class FrameRateMode(val label: String) {
    OFF("Off"),
    /** Only when the TV can switch without blanking (Android 11+ seamless switching). */
    SEAMLESS("Seamless only"),
    /** Always switch at playback start; most TVs blank for a second or two. */
    ALWAYS("Always"),
}

data class SubtitleStyle(
    val size: SubtitleSize = SubtitleSize.MEDIUM,
    val background: SubtitleBackground = SubtitleBackground.SHADOW,
    val color: SubtitleColor = SubtitleColor.WHITE,
    /** Raise subtitles above the bottom edge (percent of the screen height). */
    val bottomPaddingPercent: Int = 8,
)

enum class SubtitleSize(val label: String, val fraction: Float) { SMALL("Small", 0.045f), MEDIUM("Medium", 0.055f), LARGE("Large", 0.068f), XLARGE("Extra large", 0.082f) }
enum class SubtitleBackground(val label: String) { NONE("None"), OUTLINE("Outline"), SHADOW("Drop shadow"), BOX("Dark box"), SEMI_BOX("See-through box") }
enum class SubtitleColor(val label: String, val argb: Long) { WHITE("White", 0xFFFFFFFF), YELLOW("Yellow", 0xFFFFEB3B), CYAN("Cyan", 0xFF80DEEA), GREEN("Green", 0xFFB9F6CA) }

/** Where the timeshift buffer and recordings are written. */
data class StorageLocation(val id: String, val label: String, val path: String, val freeBytes: Long, val totalBytes: Long, val removable: Boolean)

data class Profile(
    val id: Long,
    val name: String,
    val colorIndex: Int,
    /** A remote-key PIN is needed to switch to this profile (and, for the main profile, to open Settings from others). */
    val locked: Boolean = false,
    /** Live TV (guide, channels, live sport) is hidden for this profile. */
    val liveTvOff: Boolean = false,
    /** The first profile: owns Settings when it is locked. */
    val isMain: Boolean = false,
)

enum class HomeRow(val title: String) {
    RESUME_MEDIA("Continue watching"),
    MY_LIST("My list"),
    NEW_MOVIES("Recently added movies"),
    NEW_SERIES("Recently added series"),
    FOR_YOU_NOW("Your usual at this time"),
    FOR_YOU_MEDIA("Recommended for you"),
    CONTINUE_WATCHING("Recent channels"),
    ON_NOW("On now"),
    FAVORITES("Favorite channels"),
    REMINDERS("Your reminders"),
    CATEGORIES("Browse categories"),
}

data class HomeRowSetting(val row: HomeRow, val enabled: Boolean)

object HomeLayoutDefaults {
    val rows: List<HomeRowSetting> = HomeRow.entries.map { HomeRowSetting(it, true) }

    /**
     * Encodes as "ROW:1,ROW:0"; unknown rows are dropped and rows added in a later version are put back where
     * they belong by default (after the row that precedes them), switched on (forward compatible).
     */
    fun encode(rows: List<HomeRowSetting>): String = rows.joinToString(",") { "${it.row.name}:${if (it.enabled) 1 else 0}" }

    fun decode(raw: String?): List<HomeRowSetting> {
        if (raw.isNullOrBlank()) return rows
        val parsed = raw.split(',').mapNotNull { part ->
            val row = HomeRow.entries.firstOrNull { it.name == part.substringBefore(':') } ?: return@mapNotNull null
            HomeRowSetting(row, part.substringAfter(':', "1") != "0")
        }.distinctBy { it.row }
        val result = parsed.toMutableList()
        for (r in HomeRow.entries) {
            if (result.any { it.row == r }) continue
            val before = HomeRow.entries.take(r.ordinal).lastOrNull { p -> result.any { it.row == p } }
            val at = if (before == null) 0 else result.indexOfFirst { it.row == before } + 1
            result.add(at, HomeRowSetting(r, true))
        }
        return result
    }
}

data class Reminder(
    val id: Long,
    val playlistId: Long,
    val remoteId: String,
    val channelName: String,
    val title: String,
    val startMillis: Long,
    val stopMillis: Long,
)
