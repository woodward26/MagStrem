package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ModelTest {
    @Test fun `home layout round trips and tolerates unknown or missing rows`() {
        val custom = listOf(HomeRowSetting(HomeRow.FAVORITES, true), HomeRowSetting(HomeRow.ON_NOW, false))
        val decoded = HomeLayoutDefaults.decode(HomeLayoutDefaults.encode(custom) + ",BOGUS:1")
        assertThat(decoded.take(2)).isEqualTo(custom)
        assertThat(decoded.map { it.row }.toSet()).isEqualTo(HomeRow.entries.toSet())
        assertThat(HomeLayoutDefaults.decode(null)).isEqualTo(HomeLayoutDefaults.rows)
    }

    @Test fun `health label shows only measured facts`() {
        assertThat(ChannelHealth(null, null, null, null).label).isNull()
        assertThat(ChannelHealth(true, 14, 1, "1080p60").label).isEqualTo("1080p60 • 14ms")
        assertThat(ChannelHealth(false, null, 1, null).label).isEqualTo("offline")
    }
}
