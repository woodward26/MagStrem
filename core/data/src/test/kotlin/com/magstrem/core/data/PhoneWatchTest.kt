package com.magstrem.core.data

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.ProgrammeHit
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.model.StreamQuality
import com.magstrem.core.model.WatchProgress
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Test

class PhoneWatchTest {
    private fun channel(id: Long, name: String, number: Int) = Channel(
        id = id, playlistId = 1, remoteId = "r$id", number = number, name = name, categoryId = null, categoryName = null,
        logoUrl = "http://provider.example/logo.png?token=secret", tvgId = null, epgChannelId = null, variantKey = name,
        quality = StreamQuality.HD, isFavorite = true, catchupDays = null,
    )

    private val news = channel(5, "Metro News", 12)
    private val film = MediaItem(MediaKey(7, "smb-share/films/heist.mkv"), MediaType.MOVIE, "The Heist", year = 2021, posterUrl = "http://server.example/p.jpg?api_key=servertoken")
    private val series = MediaItem(MediaKey(8, "series-42"), MediaType.SERIES, "Harbour Lights", year = 2019)
    private val resume = ResumeEntry(
        MediaKey(8, "ep-3"), MediaType.EPISODE, "The Storm", "Harbour Lights", 1, 3, "http://server.example/e.jpg?X-Plex-Token=servertoken", null,
        WatchProgress(MediaKey(8, "ep-3"), positionMs = 20 * 60_000, durationMs = 50 * 60_000, updatedAt = 0, completed = false),
    )

    private val source = object : WatchSource {
        override suspend fun continueWatching() = listOf(resume)
        override suspend fun myList() = listOf(film, series)
        override suspend fun favorites() = listOf(news)
        override suspend fun recent() = listOf(news, channel(6, "Kids Zone", 30))
        override suspend fun onNow(channels: List<Channel>) = mapOf(5L to "Evening Bulletin")
        override suspend fun searchChannels(query: String) = listOf(news)
        override suspend fun searchProgrammes(query: String): List<ProgrammeHit> {
            val now = System.currentTimeMillis()
            return listOf(
                ProgrammeHit(5, "Metro News", 12, null, EpgProgramme("r5", now - 60_000, now + 60_000, "Evening Bulletin")),
                ProgrammeHit(5, "Metro News", 12, null, EpgProgramme("r5", now + 3_600_000, now + 7_200_000, "Late Bulletin")),
            )
        }
        override suspend fun searchTitles(query: String) = listOf(film, series, MediaItem(MediaKey(8, "ep-3"), MediaType.EPISODE, "The Storm"))
    }

    private val picks = PhonePicks()
    private val watch = PhoneWatch(source, picks)
    private fun call(method: String, params: JsonObject = JsonObject(emptyMap())) = runBlocking { watch.call(method, params) }
    private fun JsonObject.rows(name: String) = this[name]!!.jsonArray.map { it.jsonObject }
    private fun JsonArray.titles() = map { it.jsonObject["title"]!!.jsonPrimitive.content }

    @Test fun `lists carry titles and handles only - no keys, paths, stream or artwork addresses`() {
        val lists = call("watch.lists").jsonObject
        assertThat(lists["continue"]!!.jsonArray.titles()).containsExactly("Harbour Lights")
        assertThat(lists.rows("continue").single()["sub"]!!.jsonPrimitive.content).isEqualTo("S1 E3  The Storm   30 min left")
        assertThat(lists["myList"]!!.jsonArray.titles()).containsExactly("The Heist", "Harbour Lights").inOrder()
        assertThat(lists["favorites"]!!.jsonArray.titles()).containsExactly("12  Metro News")
        assertThat(lists.rows("favorites").single()["sub"]!!.jsonPrimitive.content).isEqualTo("Evening Bulletin")
        // A favourite is not repeated under recent channels.
        assertThat(lists["recent"]!!.jsonArray.titles()).containsExactly("30  Kids Zone")
        val text = lists.toString()
        for (secret in listOf("http", "token", "smb-share", "heist.mkv", "series-42", "ep-3", "r5", "7:", "8:")) assertThat(text).doesNotContain(secret)
        // A series opens (its title page); it cannot be played as such.
        val harbour = lists.rows("myList")[1]
        assertThat(harbour["play"]!!.jsonPrimitive.boolean).isFalse()
        assertThat(harbour["open"]!!.jsonPrimitive.boolean).isTrue()
    }

    @Test fun `search finds what is on now, channels, and films and series`() {
        assertThat(runCatching { call("watch.search", buildJsonObject { put("query", "m") }) }.exceptionOrNull()).hasMessageThat().contains("2 letters")
        val r = call("watch.search", buildJsonObject { put("query", "bulletin") }).jsonObject
        assertThat(r["onNow"]!!.jsonArray.titles()).containsExactly("Evening Bulletin") // the later one is not on now
        assertThat(r.rows("onNow").single()["sub"]!!.jsonPrimitive.content).isEqualTo("On Metro News now")
        assertThat(r["channels"]!!.jsonArray.titles()).containsExactly("12  Metro News")
        assertThat(r["titles"]!!.jsonArray.titles()).containsExactly("The Heist", "Harbour Lights").inOrder() // episodes left out
    }

    @Test fun `a pick reaches the TV as a channel or a title, and only as the row allows`() = runBlocking<Unit> {
        val lists = call("watch.lists").jsonObject
        val channelHandle = lists.rows("favorites").single()["h"]!!.jsonPrimitive.content
        // Nothing on the TV listening (app shell not on screen): the phone is told.
        assertThat(runCatching { call("watch.pick", buildJsonObject { put("h", channelHandle); put("action", "play") }) }.exceptionOrNull())
            .hasMessageThat().contains("Open MagStrem on the TV")

        suspend fun pick(h: String, action: String): PhonePick = kotlinx.coroutines.coroutineScope {
            // Listening first, as the app shell does, then the phone's pick.
            val got = async(start = CoroutineStart.UNDISPATCHED) { picks.picks.first() }
            watch.call("watch.pick", buildJsonObject { put("h", h); put("action", action) })
            withTimeout(5_000) { got.await() }
        }
        assertThat(pick(channelHandle, "play")).isEqualTo(PhonePick.Channel(5, "Metro News"))
        val heist = lists.rows("myList")[0]["h"]!!.jsonPrimitive.content
        assertThat(pick(heist, "play")).isEqualTo(PhonePick.Title(MediaKey(7, "smb-share/films/heist.mkv"), "The Heist", play = true))
        assertThat(pick(heist, "open")).isEqualTo(PhonePick.Title(MediaKey(7, "smb-share/films/heist.mkv"), "The Heist", play = false))
        val harbour = lists.rows("myList")[1]["h"]!!.jsonPrimitive.content
        assertThat(runCatching { call("watch.pick", buildJsonObject { put("h", harbour); put("action", "play") }) }.exceptionOrNull()).hasMessageThat().contains("opens on the TV")
        assertThat(runCatching { call("watch.pick", buildJsonObject { put("h", "0123456789abcdef"); put("action", "play") }) }.exceptionOrNull()).hasMessageThat().contains("out of date")
    }
}
