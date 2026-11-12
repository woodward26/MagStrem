@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import com.magstrem.core.model.DrmScheme
import com.magstrem.core.model.StreamDrm
import java.util.Base64
import java.util.UUID

/**
 * Turns the DRM a playlist declared into Media3 configuration. Licence servers are called through the same
 * HTTP stack (user agent, headers) as the stream; ClearKey keys given in the playlist are answered locally,
 * so no licence request leaves the device. Widevine and PlayReady are only as available as the TV's own DRM
 * (most Android TV devices have Widevine; PlayReady is rare).
 */
internal object PlaylistDrm {
    fun uuid(scheme: DrmScheme): UUID = when (scheme) {
        DrmScheme.WIDEVINE -> C.WIDEVINE_UUID
        DrmScheme.PLAYREADY -> C.PLAYREADY_UUID
        DrmScheme.CLEARKEY -> C.CLEARKEY_UUID
    }

    fun configuration(drm: StreamDrm): MediaItem.DrmConfiguration =
        MediaItem.DrmConfiguration.Builder(uuid(drm.scheme))
            .apply { drm.licenseUrl?.let { setLicenseUri(it) } }
            .setLicenseRequestHeaders(drm.licenseHeaders)
            .build()

    /** Session managers for [drm]; null for a clear stream (Media3's defaults then apply). */
    fun sessions(drm: StreamDrm?, http: HttpDataSource.Factory): DrmSessionManagerProvider? {
        drm ?: return null
        if (drm.scheme == DrmScheme.CLEARKEY && drm.licenseUrl == null && drm.clearKeys.isNotEmpty()) {
            val manager = DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .build(LocalMediaDrmCallback(clearKeyResponse(drm.clearKeys)))
            return DrmSessionManagerProvider { manager }
        }
        return DefaultDrmSessionManagerProvider().apply { setDrmHttpDataSourceFactory(http) }
    }

    /** The W3C ClearKey licence response (a JWK set, base64url without padding) for hex key id → key pairs. */
    fun clearKeyResponse(keys: Map<String, String>): ByteArray {
        fun b64(hex: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val jwks = keys.entries.joinToString(",") { (kid, k) -> """{"kty":"oct","kid":"${b64(kid)}","k":"${b64(k)}"}""" }
        return """{"keys":[$jwks],"type":"temporary"}""".toByteArray(Charsets.UTF_8)
    }
}
