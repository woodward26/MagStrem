package com.magstrem.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LogoCandidatesTest {
    @Test fun `the channel's own logo comes first, then the other versions', without blanks or repeats`() {
        assertThat(logoCandidates("http://l/hd.png", listOf("http://l/fhd.png", "http://l/hd.png", " ", "http://l/sd.png")))
            .containsExactly("http://l/hd.png", "http://l/fhd.png", "http://l/sd.png").inOrder()
        assertThat(logoCandidates(null, listOf("http://l/sd.png"))).containsExactly("http://l/sd.png")
        assertThat(logoCandidates("  ", emptyList())).isEmpty() // nothing to try: the lettered tile
        assertThat(logoCandidates(" http://l/a.png ", listOf("http://l/a.png"))).containsExactly("http://l/a.png")
    }
}
