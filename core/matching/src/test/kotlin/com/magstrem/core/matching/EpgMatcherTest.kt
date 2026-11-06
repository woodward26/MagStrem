package com.magstrem.core.matching

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgMappingStatus
import org.junit.Test

class EpgMatcherTest {
    private val guide = listOf(
        EpgChannel("BBCOne.uk", listOf("BBC One"), null),
        EpgChannel("BBCOnePlus1.uk", listOf("BBC One +1"), null),
        EpgChannel("SkySportsMainEvent.uk", listOf("Sky Sports Main Event"), null),
        EpgChannel("SkySportsPremierLeague.uk", listOf("Sky Sports Premier League"), null),
        EpgChannel("CNN.us", listOf("CNN"), null),
        EpgChannel("ESPN2.us", listOf("ESPN 2"), null),
        EpgChannel("Canal+.fr", listOf("Canal+"), null),
    )
    private val matcher = EpgMatcher(guide)

    private fun m(name: String, tvgId: String? = null) = matcher.match(ChannelDescriptor("k", name, tvgId = tvgId))

    @Test fun `exact tvg-id wins case-insensitively`() {
        val r = m("Whatever", tvgId = "bbcone.UK")!!
        assertThat(r.epgChannelId).isEqualTo("BBCOne.uk")
        assertThat(r.status).isEqualTo(EpgMappingStatus.EXACT)
    }

    @Test fun `quality and country decorations still auto-match`() {
        val r = m("UK: BBC One FHD")!!
        assertThat(r.epgChannelId).isEqualTo("BBCOne.uk")
        assertThat(r.status).isEqualTo(EpgMappingStatus.AUTO)
        assertThat(m("ESPN2 HD")!!.epgChannelId).isEqualTo("ESPN2.us")
    }

    @Test fun `plus-one channels map to plus-one guide entries only`() {
        val r = m("BBC One +1 HD")!!
        assertThat(r.epgChannelId).isEqualTo("BBCOnePlus1.uk")
    }

    @Test fun `conflicting country is not auto-applied`() {
        val r = m("US: BBC One")
        assertThat(r?.status).isNotEqualTo(EpgMappingStatus.AUTO)
    }

    @Test fun `partial name becomes a suggestion not an assignment`() {
        val r = m("Sky Sports Main")
        assertThat(r).isNotNull()
        assertThat(r!!.epgChannelId).isEqualTo("SkySportsMainEvent.uk")
        assertThat(r.status).isEqualTo(EpgMappingStatus.SUGGESTED)
    }

    @Test fun `unrelated names do not match`() {
        assertThat(m("Discovery Science")).isNull()
    }

    @Test fun `scales to large guides`() {
        val big = (0 until 20_000).map { EpgChannel("ch$it.uk", listOf("Channel Number $it"), null) }
        val bigMatcher = EpgMatcher(big)
        val start = System.nanoTime()
        val matched = (0 until 20_000 step 7).count { bigMatcher.match(ChannelDescriptor("$it", "UK: Channel Number $it HD")) != null }
        val ms = (System.nanoTime() - start) / 1_000_000
        println("EpgMatcher: ${20_000 / 7} lookups against 20k guide in ${ms}ms")
        assertThat(matched).isAtLeast(2_800)
    }
}
