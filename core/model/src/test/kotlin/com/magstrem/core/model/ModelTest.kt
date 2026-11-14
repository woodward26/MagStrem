package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ModelTest {
    @Test fun `home layout round trips and tolerates unknown or missing rows`() {
        val custom = listOf(HomeRowSetting(HomeRow.FAVORITES, true), HomeRowSetting(HomeRow.ON_NOW, false))
        val decoded = HomeLayoutDefaults.decode(HomeLayoutDefaults.encode(custom) + ",BOGUS:1")
        assertThat(decoded.filter { it.row in custom.map { c -> c.row } }).isEqualTo(custom) // the viewer's order and choices
        assertThat(decoded.map { it.row }.toSet()).isEqualTo(HomeRow.entries.toSet())
        assertThat(HomeLayoutDefaults.decode(null)).isEqualTo(HomeLayoutDefaults.rows)
    }

    @Test fun `rows added in a later version appear where they belong in a saved layout`() {
        // A layout saved before the "recently added" rows existed, reordered and with one row off.
        val saved = "ON_NOW:1,RESUME_MEDIA:1,FOR_YOU_NOW:0,FOR_YOU_MEDIA:1,CONTINUE_WATCHING:1,FAVORITES:1,REMINDERS:1,CATEGORIES:1"
        val rows = HomeLayoutDefaults.decode(saved)
        assertThat(rows.map { it.row }.take(4)).containsExactly(HomeRow.ON_NOW, HomeRow.RESUME_MEDIA, HomeRow.NEW_MOVIES, HomeRow.NEW_SERIES).inOrder()
        assertThat(rows.first { it.row == HomeRow.NEW_MOVIES }.enabled).isTrue()
        assertThat(rows.first { it.row == HomeRow.FOR_YOU_NOW }.enabled).isFalse()
    }

    @Test fun `health label shows only measured facts`() {
        assertThat(ChannelHealth(null, null, null, null).label).isNull()
        assertThat(ChannelHealth(true, 14, 1, "1080p60").label).isEqualTo("1080p60 • 14ms")
        assertThat(ChannelHealth(false, null, 1, null).label).isEqualTo("offline")
    }
}
