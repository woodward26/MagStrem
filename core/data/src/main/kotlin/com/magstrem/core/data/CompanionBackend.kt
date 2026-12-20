package com.magstrem.core.data

import com.magstrem.core.common.Redaction
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.PlaylistSourceType
import com.magstrem.core.model.SubtitleSize
import com.magstrem.data.companion.CompanionApi
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the paired phone may do: choose what the TV shows (lists and search, see [PhoneWatch]); add/remove playlists and guide sources, manage profiles and favourites (and
 * their order), hide and show channels and whole groups, link channels to guide channels, change a short list
 * of settings. Deliberately no way to read back stored passwords, playlist URLs or
 * tokens: the dashboard can write credentials, never retrieve them.
 */
@Singleton
class CompanionBackend @Inject constructor(
    private val playlists: PlaylistRepository,
    private val epg: EpgRepository,
    private val channels: ChannelRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsRepository,
    private val scheduler: RefreshScheduler,
    private val keys: CompanionKeyActions,
    private val watch: PhoneWatch,
) : CompanionApi {

    override suspend fun call(method: String, params: JsonObject): JsonElement = when {
        // Choose on the phone: lists, search, and what to open on the TV (see PhoneWatch).
        method.startsWith("watch.") -> watch.call(method, params)
        else -> manage(method, params)
    }

    private suspend fun manage(method: String, params: JsonObject): JsonElement = when (method) {
        "status" -> status()
        "playlist.addM3u" -> {
            val url = httpUrl(params.s("url"), "Playlist URL")
            val id = playlists.addM3u(params.s("name").ifBlank { "Playlist" }, url, params.s("epgUrl").takeIf { it.isNotBlank() }?.let { httpUrl(it, "Guide URL") }, null)
            scheduler.refreshNow(id)
            JsonPrimitive(id)
        }
        "playlist.addXtream" -> {
            val server = httpUrl(params.s("server"), "Server address")
            require(params.s("username").isNotBlank()) { "Enter the user name" }
            val id = playlists.addXtream(params.s("name").ifBlank { "IPTV" }, server, params.s("username"), params.s("password"))
            scheduler.refreshNow(id)
            JsonPrimitive(id)
        }
        "playlist.delete" -> { playlists.delete(params.id()); JsonPrimitive(true) }
        "playlist.refresh" -> { scheduler.refreshNow(params.id()); JsonPrimitive(true) }
        "epg.add" -> {
            val id = epg.addSource(params.s("name").ifBlank { "Guide" }, httpUrl(params.s("url"), "Guide URL"))
            scheduler.refreshEpgNow()
            JsonPrimitive(id)
        }
        "epg.delete" -> { epg.deleteSource(params.id()); JsonPrimitive(true) }
        "channels.search" -> {
            val q = params.s("query")
            require(q.length >= 2) { "Type at least 2 letters" }
            buildJsonArray {
                channels.search(q, 40).forEach { c -> add(buildJsonObject { put("id", c.id); put("name", c.name); put("number", c.number); put("favorite", c.isFavorite) }) }
            }
        }
        "channels.favorite" -> {
            val ch = channels.channel(params.id()) ?: throw IllegalArgumentException("Channel not found")
            JsonPrimitive(channels.toggleFavorite(ch))
        }
        // Bulk channel management from the phone: groups, hiding, favourites order, guide links.
        "groups.list" -> buildJsonArray {
            channels.groupCounts(params.id()).forEach { g -> add(buildJsonObject { put("id", g.id); put("name", g.name); put("total", g.total); put("hidden", g.hidden) }) }
        }
        "groups.hide" -> JsonPrimitive(channels.setGroupHidden(params.id(), params.long("groupId"), params.bool("hidden")))
        "channels.list" -> buildJsonArray {
            channels.allInGroup(params.id(), params.long("groupId")).forEach { c -> add(channelJson(c)) }
        }
        "channels.hide" -> JsonPrimitive(channels.setHiddenMany(params.ids(), params.bool("hidden")))
        "favorites.list" -> buildJsonArray { channels.favorites().forEach { c -> add(channelJson(c)) } }
        "favorites.reorder" -> { channels.reorderFavorites(params.ids()); JsonPrimitive(true) }
        "epg.channels" -> {
            val q = params.s("query")
            require(q.length >= 2) { "Type at least 2 letters" }
            buildJsonArray {
                epg.searchGuideChannels(q, 30).forEach { o -> add(buildJsonObject { put("sourceId", o.sourceId); put("xmltvId", o.xmltvId); put("name", o.name) }) }
            }
        }
        "epg.assign" -> {
            val ch = channels.channel(params.id()) ?: throw IllegalArgumentException("Channel not found")
            val xmltvId = params.s("xmltvId").also { require(it.isNotBlank()) { "Choose a guide channel" } }
            epg.assignManual(ch.playlistId, ch.remoteId, com.magstrem.core.model.EpgChannelOption(params.long("sourceId"), xmltvId, xmltvId, null))
            JsonPrimitive(true)
        }
        "profile.add" -> { require(params.s("name").isNotBlank()) { "Enter a name" }; JsonPrimitive(profiles.create(params.s("name"), (0..5).random())) }
        "profile.rename" -> {
            val p = profiles.profiles.first().firstOrNull { it.id == params.id() } ?: throw IllegalArgumentException("Profile not found")
            profiles.rename(p.id, params.s("name"), p.colorIndex); JsonPrimitive(true)
        }
        "profile.switch" -> { profiles.switchTo(params.id()); JsonPrimitive(true) }
        "settings.set" -> { setSetting(params.s("key"), params.s("value")); JsonPrimitive(true) }
        // Keys go in, are checked with the service, and only the answer comes back (never a stored key).
        "keys.status" -> keyStatus()
        "keys.setTmdb" -> keyResult(keys.setTmdb(params.s("apiKey").ifBlank { null }, params.s("readToken").ifBlank { null }))
        "keys.setOmdb" -> keyResult(keys.setOmdb(params.s("key")))
        "keys.setWeTrakr" -> keyResult(keys.setWeTrakrAppKey(params.s("appKey").also { require(it.isNotBlank()) { "Enter the WeTrakr app key" } }))
        else -> throw IllegalArgumentException("Unknown action")
    }

    private suspend fun status(): JsonObject {
        val s = settings.current()
        val active = profiles.activeId()
        return buildJsonObject {
            put("playlists", buildJsonArray {
                playlists.observe().first().forEach { p ->
                    add(buildJsonObject {
                        put("id", p.id); put("name", p.name)
                        put("type", if (p.type == PlaylistSourceType.XTREAM) "Xtream Codes" else "M3U")
                        p.lastError?.let { put("lastError", Redaction.text(it)) }
                    })
                }
            })
            put("epgSources", buildJsonArray { epg.observeSources().first().filter { it.playlistId == null }.forEach { add(buildJsonObject { put("id", it.id); put("name", it.name) }) } })
            put("profiles", buildJsonArray { profiles.profiles.first().forEach { add(buildJsonObject { put("id", it.id); put("name", it.name); put("active", it.id == active) }) } })
            put("settings", buildJsonArray {
                add(option("timeshiftMinutes", "Pause & rewind live TV", s.timeshiftMinutes.toString(), listOf(0, 15, 30, 60, 120).map { "$it" to if (it == 0) "Off" else "$it min" }))
                add(option("frameRateMode", "Match refresh rate", s.frameRateMode.name, FrameRateMode.entries.map { it.name to it.label }))
                add(option("subtitleSize", "Subtitle size", s.subtitleStyle.size.name, SubtitleSize.entries.map { it.name to it.label }))
                add(option("startUp", "When the app opens", s.startUp.name, com.magstrem.core.model.StartUp.entries.map { it.name to it.label }))
                add(option("autoFailover", "Automatic failover", onOff(s.autoFailover), ON_OFF))
                add(option("groupVariants", "Group stream versions", onOff(s.groupVariants), ON_OFF))
                add(option("privateViewing", "Private viewing", onOff(s.privateViewing), ON_OFF))
            })
        }
    }

    private fun keyStatus(): JsonObject {
        val k = keys.state()
        return buildJsonObject {
            put("tmdb", k.tmdbStatus.label); k.tmdbApiKeyMask?.let { put("tmdbKey", it) }; k.tmdbTokenMask?.let { put("tmdbToken", it) }
            k.omdbMask?.let { put("omdb", it) }
            put("wetrakr", k.weTrakrStatus.label); k.weTrakrAppKeyMask?.let { put("wetrakrKey", it) }; put("wetrakrSignedIn", k.weTrakrSignedIn)
        }
    }

    private fun keyResult(r: com.magstrem.core.data.media.KeyTestResult): JsonObject {
        if (!r.ok) throw IllegalArgumentException(r.message)
        return buildJsonObject { put("message", r.message) }
    }

    private suspend fun setSetting(key: String, value: String) {
        fun bool() = when (value) { "on" -> true; "off" -> false; else -> throw IllegalArgumentException("Invalid value") }
        when (key) {
            "timeshiftMinutes" -> settings.setTimeshiftMinutes(value.toIntOrNull()?.takeIf { it in setOf(0, 15, 30, 60, 120) } ?: throw IllegalArgumentException("Invalid value"))
            "frameRateMode" -> settings.setFrameRateMode(FrameRateMode.entries.firstOrNull { it.name == value } ?: throw IllegalArgumentException("Invalid value"))
            "subtitleSize" -> {
                val size = SubtitleSize.entries.firstOrNull { it.name == value } ?: throw IllegalArgumentException("Invalid value")
                settings.setSubtitleStyle(settings.current().subtitleStyle.copy(size = size))
            }
            "startUp" -> settings.setStartUp(com.magstrem.core.model.StartUp.entries.firstOrNull { it.name == value } ?: throw IllegalArgumentException("Invalid value"))
            "autoFailover" -> settings.setAutoFailover(bool())
            "groupVariants" -> settings.setGroupVariants(bool())
            "privateViewing" -> settings.setPrivateViewing(bool())
            else -> throw IllegalArgumentException("Unknown setting")
        }
    }

    private fun option(key: String, label: String, value: String, options: List<Pair<String, String>>) = buildJsonObject {
        put("key", key); put("label", label); put("value", value)
        put("options", JsonArray(options.map { (v, l) -> buildJsonObject { put("value", v); put("label", l) } }))
    }

    private fun onOff(b: Boolean) = if (b) "on" else "off"

    private fun httpUrl(raw: String, what: String): String {
        val u = raw.trim()
        require(u.startsWith("http://", true) || u.startsWith("https://", true)) { "$what must start with http:// or https://" }
        return u
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun JsonObject.long(k: String): Long = (this[k] as? JsonPrimitive)?.longOrNull ?: throw IllegalArgumentException("Missing $k")
    private fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: throw IllegalArgumentException("Missing $k")

    /** A list of channel ids; capped so one request cannot keep the TV busy for long. */
    private fun JsonObject.ids(): List<Long> {
        val list = (this["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.longOrNull } ?: throw IllegalArgumentException("Missing ids")
        require(list.size <= MAX_IDS) { "At most $MAX_IDS channels at a time" }
        return list
    }

    /** What the phone sees of a channel: no stream address, ever. */
    private fun channelJson(c: com.magstrem.core.model.Channel) = buildJsonObject {
        put("id", c.id); put("name", c.name); put("number", c.number); put("group", c.categoryName)
        put("favorite", c.isFavorite); put("hidden", c.isHidden); put("guide", c.epgChannelId)
        put("offline", c.health?.offline == true)
    }

    private fun JsonObject.id(): Long = (this["id"] as? JsonPrimitive)?.longOrNull ?: throw IllegalArgumentException("Missing id")

    private companion object {
        val ON_OFF = listOf("on" to "On", "off" to "Off")
        const val MAX_IDS = 2_000
    }
}
