package com.magstrem.data.mediaservers

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.io.IOException

internal val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
internal fun JsonObject.long(k: String): Long? = str(k)?.toDoubleOrNull()?.toLong()
internal fun JsonObject.int(k: String): Int? = long(k)?.toInt()
internal fun JsonObject.dbl(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull ?: str(k)?.toDoubleOrNull()
internal fun JsonObject.bool(k: String): Boolean? = str(k)?.toBooleanStrictOrNull()
internal fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
internal fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray) ?: emptyList()
internal fun JsonElement.objOrNull(): JsonObject? = this as? JsonObject

/** Minimal JSON-over-HTTP with typed failures. Error messages never include the URL (it may carry tokens). */
internal fun OkHttpClient.call(request: Request): JsonElement {
    val response = try {
        newCall(request).execute()
    } catch (e: IOException) {
        throw MediaServerException("Server unreachable: ${e.javaClass.simpleName}", MediaServerException.Kind.UNREACHABLE, e)
    }
    response.use { r ->
        when {
            r.code == 401 || r.code == 403 -> throw MediaServerException("Not authorised (HTTP ${r.code})", MediaServerException.Kind.AUTH)
            r.code == 404 -> throw MediaServerException("Not found", MediaServerException.Kind.NOT_FOUND)
            !r.isSuccessful -> throw MediaServerException("Server returned HTTP ${r.code}", MediaServerException.Kind.HTTP)
        }
        val body = r.body.string()
        if (body.isBlank()) return JsonObject(emptyMap())
        return runCatching { lenientJson.parseToJsonElement(body) }
            .getOrElse { throw MediaServerException("Unexpected response", MediaServerException.Kind.MALFORMED, it) }
    }
}

internal fun jsonBody(json: String) = json.toRequestBody("application/json".toMediaType())
