package com.magstrem.feature.epg

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EpgSource
import org.junit.Test

class GuideProblemTest {
    private fun src(id: Long, refreshed: Long? = null, error: String? = null, programmes: Int = 0) =
        EpgSource(id, "Guide $id", "https://example.invalid/g.xml", true, refreshed, error, 1L, programmes = programmes)

    @Test fun `no sources means no address`() {
        assertThat(guideProblem(emptyList())).isEqualTo("No guide address")
    }

    @Test fun `a downloaded guide clears the warning even when another source never downloaded`() {
        assertThat(guideProblem(listOf(src(1), src(2, refreshed = 1_000L, programmes = 500)))).isNull()
    }

    @Test fun `stored programmes count as downloaded`() {
        assertThat(guideProblem(listOf(src(1, programmes = 10)))).isNull()
    }

    @Test fun `a guide that worked before and fails now keeps showing, without the warning`() {
        assertThat(guideProblem(listOf(src(1, refreshed = 1_000L, error = "HTTP 500", programmes = 20)))).isNull()
    }

    @Test fun `a first download still running says so`() {
        assertThat(guideProblem(listOf(src(1)), downloading = true)).isEqualTo(DOWNLOADING)
    }

    @Test fun `every source failing with nothing stored says the address failed`() {
        assertThat(guideProblem(listOf(src(1, error = "HTTP 404")))).isEqualTo("Guide address failed")
    }

    @Test fun `nothing downloaded and nothing running`() {
        assertThat(guideProblem(listOf(src(1)))).isEqualTo(NOT_DOWNLOADED)
    }
}
