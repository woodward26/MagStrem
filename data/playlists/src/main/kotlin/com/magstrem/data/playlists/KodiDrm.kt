package com.magstrem.data.playlists

import com.magstrem.core.model.DrmScheme
import com.magstrem.core.model.StreamDrm
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

/**
 * Content protection declared the way Kodi's inputstream.adaptive reads it, which is what IPTV playlists use:
 *
 *  - `#KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha` (or `clearkey`, `org.w3.clearkey`,
 *    `com.microsoft.playready`) together with
 *    `#KODIPROP:inputstream.adaptive.license_key=…` – a licence server `URL|Header=Value&…|…`, or for ClearKey
 *    the keys as `kid:key[,kid:key]` (hex), as JSON `{"kid":"key"}`, or as a JWK set `{"keys":[{"kid","k"}]}`;
 *  - `#KODIPROP:inputstream.adaptive.drm_legacy=<type>|<license_key>|<headers>`;
 *  - `#KODIPROP:inputstream.adaptive.drm={"<type>":{"license":{"server_url":…,"req_headers":…,"keyids":{…}}}}`.
 *
 * Anything else, or a declaration that does not hold a usable server or key, gives null: the stream is then
 * tried as a clear stream, as before.
 */
internal object KodiDrm {
    fun parse(type: String?, key: String?, legacy: String?, json: String?): StreamDrm? =
        json?.let(::fromJson) ?: legacy?.let(::fromLegacy) ?: type?.let { t -> scheme(t)?.let { from(it, key) } }

    private fun fromLegacy(value: String): StreamDrm? {
        val parts = value.split('|')
        val scheme = scheme(parts[0]) ?: return null
        return from(scheme, parts.getOrNull(1), parts.getOrNull(2))
    }

    private fun from(scheme: DrmScheme, key: String?, headers: String? = null): StreamDrm? {
        val k = key?.trim().orEmpty()
        if (isUrl(k)) {
            val parts = k.split('|')
            return StreamDrm(scheme, licenseUrl = parts[0], licenseHeaders = headerPairs(headers ?: parts.getOrNull(1)))
        }
        if (scheme != DrmScheme.CLEARKEY || k.isEmpty()) return null
        val keys = if (k.startsWith("{")) jsonKeys(runCatching { Json.parseToJsonElement(k).jsonObject }.getOrNull()) else hexPairs(k)
        return keys.takeIf { it.isNotEmpty() }?.let { StreamDrm(DrmScheme.CLEARKEY, clearKeys = it) }
    }

    private fun fromJson(value: String): StreamDrm? {
        val root = runCatching { Json.parseToJsonElement(value).jsonObject }.getOrNull() ?: return null
        for ((name, body) in root) {
            val scheme = scheme(name) ?: continue
            val license = (body as? JsonObject)?.get("license") as? JsonObject ?: continue
            val server = license["server_url"]?.jsonPrimitive?.contentOrNull?.trim()
            if (server != null && isUrl(server)) {
                return StreamDrm(scheme, licenseUrl = server, licenseHeaders = headerPairs(license["req_headers"]?.jsonPrimitive?.contentOrNull))
            }
            val keys = (license["keyids"] as? JsonObject)?.let(::jsonKeys).orEmpty()
            if (scheme == DrmScheme.CLEARKEY && keys.isNotEmpty()) return StreamDrm(DrmScheme.CLEARKEY, clearKeys = keys)
        }
        return null
    }

    private fun scheme(name: String): DrmScheme? = when (name.trim().lowercase()) {
        "com.widevine.alpha", "widevine" -> DrmScheme.WIDEVINE
        "com.microsoft.playready", "playready", "com.microsoft.playready.recommendation" -> DrmScheme.PLAYREADY
        "org.w3.clearkey", "clearkey" -> DrmScheme.CLEARKEY
        else -> null
    }

    private fun isUrl(s: String) = s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)

    /** `Header=Value&Other=Value` with URL-encoded values. */
    private fun headerPairs(s: String?): Map<String, String> = s?.split('&').orEmpty().mapNotNull { kv ->
        val k = kv.substringBefore('=').trim()
        if (k.isEmpty() || !kv.contains('=')) null else k to java.net.URLDecoder.decode(kv.substringAfter('='), Charsets.UTF_8)
    }.toMap()

    /** `kid:key,kid:key` in hex. */
    private fun hexPairs(s: String): Map<String, String> = s.split(',', ';', ' ').mapNotNull { pair ->
        val kid = hex(pair.substringBefore(':'))
        val key = hex(pair.substringAfter(':', ""))
        if (kid != null && key != null) kid to key else null
    }.toMap()

    /** `{"kid":"key"}` (hex or base64) or a JWK set `{"keys":[{"kid":…,"k":…}]}`. */
    private fun jsonKeys(o: JsonObject?): Map<String, String> {
        if (o == null) return emptyMap()
        (o["keys"] as? JsonArray)?.let { arr ->
            return arr.mapNotNull { e ->
                val jwk = e as? JsonObject ?: return@mapNotNull null
                val kid = jwk["kid"]?.jsonPrimitive?.contentOrNull?.let(::anyHex)
                val k = jwk["k"]?.jsonPrimitive?.contentOrNull?.let(::anyHex)
                if (kid != null && k != null) kid to k else null
            }.toMap()
        }
        return o.mapNotNull { (kid, v) ->
            val key = (v as? JsonPrimitive)?.contentOrNull?.let(::anyHex)
            val id = anyHex(kid)
            if (id != null && key != null) id to key else null
        }.toMap()
    }

    /** A 128-bit value written as hex (dashes allowed) or base64/base64url, as lowercase hex. */
    private fun anyHex(s: String): String? = hex(s) ?: runCatching {
        val bytes = Base64.getUrlDecoder().decode(s.trim().replace('+', '-').replace('/', '_').trimEnd('='))
        bytes.takeIf { it.size == 16 }?.joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun hex(s: String): String? = s.trim().replace("-", "").lowercase().takeIf { it.length == 32 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
}
