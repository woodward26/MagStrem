package com.magstrem.core.model

/** Player commands a spoken phrase can give. */
enum class PlayerActionType { PAUSE, PLAY, STOP, NEXT_CHANNEL, PREVIOUS_CHANNEL, FORWARD_30, BACK_30, GO_LIVE }

/** Screens a spoken phrase can open. */
enum class VoiceDestination { GUIDE, SETTINGS, MOVIES, TV_SHOWS, SEARCH, HOME }

/** A channel the resolver can tune to by name. */
data class VoiceChannel(val id: Long, val name: String)

/** What a transcript asks for. */
sealed interface VoiceIntent {
    data class PlayerAction(val action: PlayerActionType) : VoiceIntent
    data class Navigate(val destination: VoiceDestination) : VoiceIntent
    data class Search(val query: String) : VoiceIntent
    /** [matches]: the channels that fit the name, best first; one means tune now, several means ask which. */
    data class TuneChannel(val query: String, val matches: List<VoiceChannel>) : VoiceIntent
    data object Unknown : VoiceIntent
}

/**
 * The phrases each command answers to (English only for now). Kept together so another language is one more table,
 * not code changes. Phrases are matched whole, after [VoiceIntentResolver.normalize].
 */
object VoicePhrases {
    val playerActions: Map<PlayerActionType, List<String>> = mapOf(
        PlayerActionType.PAUSE to listOf("pause", "pause it", "pause this", "hold on", "freeze"),
        PlayerActionType.PLAY to listOf("play", "resume", "continue", "unpause", "keep playing", "carry on"),
        PlayerActionType.STOP to listOf("stop", "stop playing", "stop watching", "close the player", "exit"),
        PlayerActionType.NEXT_CHANNEL to listOf("next channel", "channel up", "next", "next one"),
        PlayerActionType.PREVIOUS_CHANNEL to listOf("previous channel", "last channel", "channel down", "previous", "go back a channel"),
        PlayerActionType.FORWARD_30 to listOf("skip forward", "skip ahead", "jump forward", "forward 30 seconds", "fast forward", "go forward"),
        PlayerActionType.BACK_30 to listOf("go back 30 seconds", "back 30 seconds", "rewind", "jump back", "skip back"),
        PlayerActionType.GO_LIVE to listOf("go live", "go to live", "back to live", "jump to live", "live"),
    )

    /** Screen names; "open", "go to", "show" and "show me" in front are allowed. */
    val destinations: Map<VoiceDestination, List<String>> = mapOf(
        VoiceDestination.GUIDE to listOf("guide", "the guide", "tv guide", "programme guide", "program guide", "epg"),
        VoiceDestination.SETTINGS to listOf("settings", "the settings"),
        VoiceDestination.MOVIES to listOf("movies", "films", "the movies"),
        VoiceDestination.TV_SHOWS to listOf("tv shows", "shows", "series", "tv series"),
        VoiceDestination.SEARCH to listOf("search"),
        VoiceDestination.HOME to listOf("home", "the home screen", "home screen"),
    )
    val navigatePrefixes = listOf("open ", "go to ", "show me ", "show ", "take me to ", "switch to the ")

    val searchPrefixes = listOf("search for ", "search ", "find me ", "find ", "look for ", "look up ")
    val tunePrefixes = listOf("tune to ", "tune into ", "switch to ", "change to ", "put on ", "play ", "watch ")
    /** Words that carry no meaning in a command. */
    val filler = listOf("please", "can you", "could you", "hey", "ok", "okay", "now")
}

/**
 * Turns a transcript into a [VoiceIntent]: player commands first, then screens, then "search for …", then
 * "play …" (fuzzy against [channels]; a weak match becomes a search instead), and anything else becomes a
 * search for what was said. Pure, so every phrase is unit-tested.
 */
object VoiceIntentResolver {
    /** Below this a channel name is not considered a match. */
    const val TUNE_THRESHOLD = 0.75

    fun resolve(transcript: String?, channels: List<VoiceChannel> = emptyList()): VoiceIntent {
        val t = normalize(transcript.orEmpty())
        if (t.isEmpty()) return VoiceIntent.Unknown
        VoicePhrases.playerActions.entries.firstOrNull { (_, phrases) -> t in phrases }?.let { return VoiceIntent.PlayerAction(it.key) }
        destination(t)?.let { return VoiceIntent.Navigate(it) }
        VoicePhrases.searchPrefixes.firstOrNull { t.startsWith(it) }?.let { p -> t.removePrefix(p).trim().takeIf { it.isNotEmpty() }?.let { return VoiceIntent.Search(it) } }
        VoicePhrases.tunePrefixes.firstOrNull { t.startsWith(it) }?.let { p ->
            val name = t.removePrefix(p).removePrefix("channel ").trim()
            if (name.isNotEmpty()) {
                val matches = matchChannels(name, channels)
                return if (matches.isEmpty()) VoiceIntent.Search(name) else VoiceIntent.TuneChannel(name, matches)
            }
        }
        return VoiceIntent.Search(t)
    }

    private fun destination(t: String): VoiceDestination? {
        val bare = VoicePhrases.navigatePrefixes.firstOrNull { t.startsWith(it) }?.let { t.removePrefix(it).trim().removePrefix("the ").removePrefix("my ") }
        // A bare word like "movies" opens it too, but "search" alone only with a prefix ("search" + words is a search).
        val candidates = listOfNotNull(bare, t.takeIf { bare == null })
        for (c in candidates) VoicePhrases.destinations.entries.firstOrNull { (_, names) -> c in names }?.let { return it.key }
        return null
    }

    /** Channels whose name fits [query] well enough, best first; ties within 0.05 of the best are all offered. */
    fun matchChannels(query: String, channels: List<VoiceChannel>): List<VoiceChannel> {
        val q = channelKey(query)
        if (q.isEmpty()) return emptyList()
        val scored = channels.map { it to score(q, channelKey(it.name)) }.filter { it.second >= TUNE_THRESHOLD }
        val best = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second >= best - 0.05 }.sortedByDescending { it.second }.map { it.first }.distinctBy { channelKey(it.name) }.take(5)
    }

    fun normalize(raw: String): String {
        var t = raw.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
        var changed = true
        while (changed) {
            changed = false
            for (f in VoicePhrases.filler) {
                if (t == f) { t = ""; changed = true }
                else if (t.startsWith("$f ")) { t = t.removePrefix("$f ").trim(); changed = true }
                else if (t.endsWith(" $f")) { t = t.removeSuffix(" $f").trim(); changed = true }
            }
        }
        return t
    }

    /** A channel name without country tags, quality tags and punctuation: "UK: BBC One HD" → "bbc one". */
    fun channelKey(name: String): String {
        val words = name.lowercase().replace(Regex("^[a-z]{2,3}\\s*[:|\\-]\\s*"), "").replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(' ').filter { it.isNotBlank() }
            .filterNot { it in QUALITY }
        return words.joinToString(" ") { NUMBERS[it] ?: it }
    }

    private val QUALITY = setOf("hd", "fhd", "uhd", "sd", "4k", "8k", "hevc", "h265", "raw", "backup", "50fps", "60fps")
    private val NUMBERS = mapOf("1" to "one", "2" to "two", "3" to "three", "4" to "four", "5" to "five")

    private fun score(q: String, name: String): Double {
        if (name.isEmpty()) return 0.0
        if (q == name) return 1.0
        val qt = q.split(' ')
        val nt = name.split(' ')
        // Every spoken word is in the name ("sky sports" for "sky sports main event"): strong, a bit less for longer names.
        if (qt.all { it in nt }) return 0.9 - 0.02 * (nt.size - qt.size).coerceAtMost(5)
        val dist = levenshtein(q, name)
        return 1.0 - dist.toDouble() / maxOf(q.length, name.length)
    }

    private fun levenshtein(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }
}
