package com.magstrem.core.model

import com.google.common.truth.Truth.assertWithMessage
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VoiceIntentResolverTest {
    private val channels = listOf(
        VoiceChannel(1, "UK: BBC One HD"), VoiceChannel(2, "BBC Two"), VoiceChannel(3, "Sky Sports Main Event FHD"),
        VoiceChannel(4, "Sky Sports Premier League"), VoiceChannel(5, "CNN International"), VoiceChannel(6, "ESPN"),
        VoiceChannel(7, "ESPN 2"), VoiceChannel(8, "Discovery Channel"),
    )

    private fun pa(a: PlayerActionType) = VoiceIntent.PlayerAction(a)
    private fun nav(d: VoiceDestination) = VoiceIntent.Navigate(d)

    /** English fixtures: transcript → expected intent (tune results are checked by channel id below). */
    private val fixtures: List<Pair<String, VoiceIntent>> = listOf(
        "Pause" to pa(PlayerActionType.PAUSE),
        "pause it please" to pa(PlayerActionType.PAUSE),
        "Resume." to pa(PlayerActionType.PLAY),
        "play" to pa(PlayerActionType.PLAY),
        "stop" to pa(PlayerActionType.STOP),
        "next channel" to pa(PlayerActionType.NEXT_CHANNEL),
        "Channel down" to pa(PlayerActionType.PREVIOUS_CHANNEL),
        "previous channel" to pa(PlayerActionType.PREVIOUS_CHANNEL),
        "skip forward" to pa(PlayerActionType.FORWARD_30),
        "rewind" to pa(PlayerActionType.BACK_30),
        "go back 30 seconds" to pa(PlayerActionType.BACK_30),
        "go to live" to pa(PlayerActionType.GO_LIVE),
        "Hey, go live now" to pa(PlayerActionType.GO_LIVE),
        "go to guide" to nav(VoiceDestination.GUIDE),
        "open the TV guide" to nav(VoiceDestination.GUIDE),
        "open settings" to nav(VoiceDestination.SETTINGS),
        "open movies" to nav(VoiceDestination.MOVIES),
        "open TV shows" to nav(VoiceDestination.TV_SHOWS),
        "movies" to nav(VoiceDestination.MOVIES),
        "open search" to nav(VoiceDestination.SEARCH),
        "go home" to VoiceIntent.Search("go home"), // "go home" is not "go to home": a search, not a guess
        "go to home" to nav(VoiceDestination.HOME),
        "search for the bear" to VoiceIntent.Search("the bear"),
        "find premier league highlights" to VoiceIntent.Search("premier league highlights"),
        "look up blade runner" to VoiceIntent.Search("blade runner"),
        "the office" to VoiceIntent.Search("the office"), // nothing matched: search for what was said
        "play Zzyzx Network" to VoiceIntent.Search("zzyzx network"), // no channel close enough: search instead
        "" to VoiceIntent.Unknown,
        "please" to VoiceIntent.Unknown,
    )

    @Test fun `fixture transcripts resolve to the right intent`() {
        assertThat(fixtures.size).isAtLeast(20)
        fixtures.forEach { (said, expected) ->
            assertWithMessage("\"$said\"").that(VoiceIntentResolver.resolve(said, channels)).isEqualTo(expected)
        }
    }

    @Test fun `play and tune to match channel names fuzzily`() {
        fun tune(said: String) = (VoiceIntentResolver.resolve(said, channels) as VoiceIntent.TuneChannel).matches.map { it.id }
        assertThat(tune("play BBC One")).containsExactly(1L)           // country and quality tags ignored
        assertThat(tune("tune to bbc 1")).containsExactly(1L)          // digits as words
        assertThat(tune("watch CNN")).containsExactly(5L)              // every spoken word in the name
        assertThat(tune("put on discovery chanel")).containsExactly(8L) // a misheard letter still matches
        assertThat(tune("play sky sports").size).isAtLeast(2)          // several fit: the viewer is asked which
        assertThat(tune("switch to ESPN").first()).isEqualTo(6L)       // exact name first
    }

    @Test fun `a weak channel match falls back to search`() {
        assertThat(VoiceIntentResolver.resolve("play the morning show", channels)).isEqualTo(VoiceIntent.Search("the morning show"))
        assertThat(VoiceIntentResolver.resolve("play BBC One", emptyList())).isEqualTo(VoiceIntent.Search("bbc one"))
        assertThat(VoiceIntentResolver.matchChannels("x", channels)).isEmpty()
    }

    @Test fun `channel keys drop tags`() {
        assertThat(VoiceIntentResolver.channelKey("UK: BBC One HD")).isEqualTo("bbc one")
        assertThat(VoiceIntentResolver.channelKey("US | ESPN 2 FHD")).isEqualTo("espn two")
    }
}
