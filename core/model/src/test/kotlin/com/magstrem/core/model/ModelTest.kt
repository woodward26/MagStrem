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
        assertThat(rows.map { it.row }.take(5)).containsExactly(HomeRow.ON_NOW, HomeRow.RESUME_MEDIA, HomeRow.MY_LIST, HomeRow.NEW_MOVIES, HomeRow.NEW_SERIES).inOrder()
        assertThat(rows.first { it.row == HomeRow.NEW_MOVIES }.enabled).isTrue()
        assertThat(rows.first { it.row == HomeRow.MY_LIST }.enabled).isTrue()
        assertThat(rows.first { it.row == HomeRow.FOR_YOU_NOW }.enabled).isFalse()
    }

    @Test fun `health label shows only measured facts`() {
        assertThat(ChannelHealth(null, null, null, null).label).isNull()
        assertThat(ChannelHealth(true, 14, 1, "1080p60").label).isEqualTo("1080p60 • 14ms")
        assertThat(ChannelHealth(false, null, 1, null).label).isEqualTo("offline")
    }

    @Test fun `guide look round trips, tolerates bad values and keeps one way to tell channels apart`() {
        val custom = GuideLook(channelNumbers = false, rowSize = GuideRowSize.COMPACT, hoursOnScreen = 3f, textSize = GuideTextSize.LARGE,
            header = GuideHeaderMode.OFF, categories = GuideCategoryMode.ALWAYS, startTimes = true, dimEnded = false, clock = false, typeColours = true)
        assertThat(GuideLook.decode(custom.encode())).isEqualTo(custom)
        assertThat(GuideLook.decode(null)).isEqualTo(GuideLook())
        assertThat(GuideLook.decode("hours=7;row=HUGE;num=0;junk")).isEqualTo(GuideLook(channelNumbers = false))
        // Numbers, logos and names all off would leave rows nobody can identify: names come back.
        assertThat(GuideLook.decode("num=0;logo=0;name=0").channelNames).isTrue()
        assertThat(custom.spanMillis).isEqualTo(3 * 3_600_000L)
    }

    @Test fun `remote buttons keep the keys that move around the app and round trip the rest`() {
        assertThat(RemoteButtons.canRemap(RemoteButtons.RED)).isTrue()
        assertThat(RemoteButtons.canRemap(RemoteButtons.CHANNEL_UP)).isTrue()
        listOf(19, 20, 21, 22, 23, 66, 4, 3, 24, 25, 164, 26, 7, 16).forEach { assertThat(RemoteButtons.canRemap(it)).isFalse() }
        val map = mapOf(RemoteButtons.RED to RemoteAction.GUIDE, RemoteButtons.LAST_CHANNEL to RemoteAction.LAST_CHANNEL, 200 to RemoteAction.RECORD)
        assertThat(RemoteButtons.decode(RemoteButtons.encode(map))).isEqualTo(map)
        // A protected key or an unknown action in stored data is ignored.
        assertThat(RemoteButtons.decode("23=GUIDE;183=SPORTS;184=BOGUS")).isEqualTo(mapOf(183 to RemoteAction.SPORTS))
        assertThat(RemoteButtons.name(183)).isEqualTo("Red button")
        assertThat(RemoteButtons.name(200)).isEqualTo("Button 13")
    }
}
