package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaSourceInfo
import com.magstrem.core.model.MediaSourceType
import com.magstrem.core.model.VodContentType
import org.junit.Test

class TabSourcesTest {
    private val provider = MediaSourceInfo(1, MediaSourceType.XTREAM, "Provider", null, null)
    private val films = MediaSourceInfo(2, MediaSourceType.ADDON, "Films add-on", null, null)
    private val shows = MediaSourceInfo(3, MediaSourceType.ADDON, "Shows add-on", null, null)
    private val server = MediaSourceInfo(4, MediaSourceType.JELLYFIN, "Server", null, null)
    private val all = listOf(provider, films, shows, server)
    private val types = mapOf(2L to setOf(VodContentType.MOVIE), 3L to setOf(VodContentType.SERIES))

    @Test fun `the viewer's order, providers and add-ons alike, the rest after as added`() {
        val tab = TabSources.arrange(all, order = listOf(2, 4), excluded = emptySet(), type = VodContentType.MOVIE, addonTypes = types)
        assertThat(tab.map { it.id }).containsExactly(2L, 4L, 1L).inOrder()
    }

    @Test fun `each tab lists only add-ons with a catalog of its type, and leaves out switched-off sources`() {
        val series = TabSources.arrange(all, emptyList(), excluded = setOf("4:SERIES"), type = VodContentType.SERIES, addonTypes = types)
        assertThat(series.map { it.id }).containsExactly(1L, 3L).inOrder()
        // Switched off for TV Shows only: still on Movies.
        assertThat(TabSources.arrange(all, emptyList(), setOf("4:SERIES"), VodContentType.MOVIE, types).map { it.id }).contains(4L)
    }

    @Test fun `an add-on that could not be read stays listed`() {
        val tab = TabSources.arrange(all, emptyList(), emptySet(), VodContentType.SERIES, mapOf(2L to null, 3L to setOf(VodContentType.SERIES)))
        assertThat(tab.map { it.id }).containsExactly(1L, 2L, 3L, 4L).inOrder()
    }
}
