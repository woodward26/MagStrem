package com.magstrem.core.model

/** What the app opens on (Settings → Player & playback → When the app opens). */
enum class StartUp(val label: String) {
    HOME("Home"),
    LAST_CHANNEL("The last channel"),
    AS_LEFT("Where you left off"),
    GUIDE("The live guide"),
}

/** Where the viewer was when the app went to the background: kept so the app can open there again. */
sealed interface LeftPlace {
    /** A live channel full screen; [paused] when it was paused (playing from the timeshift buffer). */
    data class Live(val channelId: Long, val paused: Boolean = false) : LeftPlace
    /** A film or episode in the player, not finished (a finished one closes the player first). */
    data class Title(val key: String) : LeftPlace
    /** A section of the side menu, by its name. */
    data class Section(val name: String) : LeftPlace

    fun encode(): String = when (this) {
        is Live -> "live:$channelId:${if (paused) 1 else 0}"
        is Title -> "title:$key"
        is Section -> "section:$name"
    }

    companion object {
        fun decode(s: String?): LeftPlace? {
            if (s == null) return null
            val kind = s.substringBefore(':')
            val rest = s.substringAfter(':', "")
            return when (kind) {
                "live" -> rest.substringBefore(':').toLongOrNull()?.let { Live(it, rest.substringAfter(':', "0") == "1") }
                "title" -> rest.takeIf { it.isNotEmpty() }?.let(::Title)
                "section" -> rest.takeIf { it.isNotEmpty() }?.let(::Section)
                else -> null
            }
        }
    }
}

/** What to do as the app opens, or comes back after a while away. */
sealed interface StartAction {
    /** Leave the screen as it is. */
    data object Stay : StartAction
    data object Home : StartAction
    data class Live(val channelId: Long) : StartAction
    data class Title(val key: String) : StartAction
    data class Section(val name: String) : StartAction
}

/**
 * The start-up rules. They apply when the app is started and when it comes back after [AWAY_MS] or more in the
 * background; a shorter break leaves everything as it was. A film or episode left unfinished, and a paused channel,
 * carry on whatever the start-up choice ([continueUnfinished]).
 */
object StartUpPlan {
    const val AWAY_MS = 5 * 60_000L

    /** The side menu's name for the live guide (what [StartUp.GUIDE] opens). */
    const val GUIDE_SECTION = "Live guide"

    /**
     * [cold]: the app was started (nothing on screen yet but Home); otherwise it came back after [awayMs] in the
     * background with [left] still on screen.
     */
    fun decide(
        startUp: StartUp,
        continueUnfinished: Boolean,
        left: LeftPlace?,
        lastChannelId: Long?,
        cold: Boolean,
        awayMs: Long = 0,
        awayThresholdMs: Long = AWAY_MS,
    ): StartAction {
        if (!cold && awayMs < awayThresholdMs) return StartAction.Stay
        if (continueUnfinished) {
            when (left) {
                // The player still holds it when coming back; after a restart it reopens where it stopped.
                is LeftPlace.Title -> return if (cold) StartAction.Title(left.key) else StartAction.Stay
                // A paused channel's buffer only survives in the running app.
                is LeftPlace.Live -> if (left.paused && !cold) return StartAction.Stay
                else -> Unit
            }
        }
        return when (startUp) {
            StartUp.HOME -> if (cold) StartAction.Stay else StartAction.Home
            StartUp.LAST_CHANNEL -> when {
                lastChannelId == null -> if (cold) StartAction.Stay else StartAction.Home
                !cold && left is LeftPlace.Live && left.channelId == lastChannelId -> StartAction.Stay
                else -> StartAction.Live(lastChannelId)
            }
            StartUp.GUIDE -> if (!cold && left is LeftPlace.Section && left.name == GUIDE_SECTION) StartAction.Stay else StartAction.Section(GUIDE_SECTION)
            StartUp.AS_LEFT -> if (!cold) StartAction.Stay else when (left) {
                is LeftPlace.Live -> StartAction.Live(left.channelId)
                is LeftPlace.Title -> StartAction.Title(left.key)
                is LeftPlace.Section -> StartAction.Section(left.name)
                null -> StartAction.Stay
            }
        }
    }
}
