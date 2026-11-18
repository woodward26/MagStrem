package com.magstrem.core.data.media

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.VodContentType
import com.magstrem.data.mediaservers.MediaPage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * A catalog page as stored in `catalog_page`: what a row card and the title page's first look need (title, artwork,
 * year, genres, ratings the add-on gave, ids), and where the next page starts. Watch progress is not stored (it is
 * attached when read back); nothing playable is (catalogs carry no streams). Unknown or broken text decodes to null.
 */
object CatalogPageCodec {
    private const val VERSION = 1
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(page: MediaPage): String = buildJsonObject {
        put("v", VERSION)
        put("total", page.total)
        page.nextOffset?.let { put("next", it) }
        put("items", buildJsonArray { page.items.forEach { add(item(it)) } })
    }.toString()

    fun decode(text: String): MediaPage? = runCatching {
        val o = json.parseToJsonElement(text).jsonObject
        if (o["v"]?.jsonPrimitive?.intOrNull != VERSION) return null
        MediaPage(
            o["items"]!!.jsonArray.mapNotNull { runCatching { item(it.jsonObject) }.getOrNull() },
            o["total"]?.jsonPrimitive?.intOrNull ?: 0,
            o["next"]?.jsonPrimitive?.intOrNull,
        )
    }.getOrNull()

    private fun item(i: MediaItem): JsonObject = buildJsonObject {
        put("s", i.key.sourceId); put("id", i.key.itemId); put("t", i.type.name); put("n", i.title)
        i.year?.let { put("y", it) }
        i.overview?.let { put("o", it) }
        i.posterUrl?.let { put("p", it) }
        i.backdropUrl?.let { put("b", it) }
        i.runtimeMs?.let { put("r", it) }
        if (i.genres.isNotEmpty()) put("g", JsonArray(i.genres.map(::JsonPrimitive)))
        i.serverRating?.let { put("sr", it) }
        i.contentRating?.let { put("cr", it) }
        i.tmdbId?.let { put("tm", it) }
        i.imdbId?.let { put("im", it) }
        i.premiereAt?.let { put("pa", it) }
        put("ct", i.contentType.name)
    }

    private fun item(o: JsonObject): MediaItem {
        fun str(k: String) = o[k]?.jsonPrimitive?.contentOrNull
        val type = MediaType.valueOf(str("t")!!)
        return MediaItem(
            key = MediaKey(o["s"]!!.jsonPrimitive.longOrNull!!, str("id")!!), type = type, title = str("n")!!,
            year = o["y"]?.jsonPrimitive?.intOrNull, overview = str("o"), posterUrl = str("p"), backdropUrl = str("b"),
            runtimeMs = o["r"]?.jsonPrimitive?.longOrNull,
            genres = (o["g"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
            serverRating = o["sr"]?.jsonPrimitive?.doubleOrNull, contentRating = str("cr"),
            tmdbId = o["tm"]?.jsonPrimitive?.longOrNull, imdbId = str("im"), premiereAt = o["pa"]?.jsonPrimitive?.longOrNull,
            contentType = str("ct")?.let { c -> VodContentType.entries.firstOrNull { it.name == c } } ?: VodContentType.of(type),
        )
    }
}
