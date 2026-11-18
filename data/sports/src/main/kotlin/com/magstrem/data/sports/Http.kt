package com.magstrem.data.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
internal fun JsonObject.int(k: String): Int? = str(k)?.toDoubleOrNull()?.toInt()
internal fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
/**
 * A colour as published ("552583", "#552583", "fff") as "#rrggbb", or null when it is not a colour. Sources disagree
 * on the "#" and on case; anything else (names, empty strings, 8-digit values) is rejected rather than guessed at.
 */
fun hexColor(raw: String?): String? {
    val h = raw?.trim()?.removePrefix("#")?.lowercase() ?: return null
    if (h.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
    return when (h.length) {
        6 -> "#$h"
        3 -> "#" + h.map { "$it$it" }.joinToString("")
        else -> null
    }
}

internal fun JsonObject.arr(k: String): List<JsonObject> = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

internal fun OkHttpClient.getJson(request: Request, limiter: RateLimiter): JsonElement {
    limiter.acquire()
    val r = try {
        newCall(request).execute()
    } catch (e: IOException) {
        throw SportsException("Sports provider unreachable", SportsException.Kind.HTTP, e)
    }
    r.use {
        when (it.code) {
            401 -> throw SportsException("The sports API key was rejected", SportsException.Kind.INVALID_KEY)
            403 -> throw SportsException("Not included in your sports data plan", SportsException.Kind.NOT_AVAILABLE_ON_PLAN)
            404 -> throw SportsException("Not found", SportsException.Kind.NOT_FOUND)
            429 -> throw SportsException("Sports API rate limit reached; try again in a minute", SportsException.Kind.RATE_LIMITED)
        }
        if (!it.isSuccessful) throw SportsException("Sports API HTTP ${it.code}", SportsException.Kind.HTTP)
        val body = it.body.string()
        if (body.isBlank()) return JsonObject(emptyMap())
        return runCatching { json.parseToJsonElement(body) }.getOrElse { e -> throw SportsException("Unexpected sports API response", SportsException.Kind.MALFORMED, e) }
    }
}
