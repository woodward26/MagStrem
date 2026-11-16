package com.magstrem.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import coil3.Extras
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.magstrem.core.model.PosterRef

/**
 * Marks an image request as "the poster of this title": the app's image loader may then fetch it from the
 * viewer's poster server and fall back to the request's own address. Without such a loader it is simply ignored.
 */
val PosterRefKey = Extras.Key<PosterRef?>(default = null)

/** Set on the request that was actually answered by the poster server (its image already carries badges and logo). */
val PosterFromServerKey = Extras.Key(default = false)

/** Changes when the poster-server choices change, so posters on screen are asked again. */
val LocalPosterArtRevision = staticCompositionLocalOf { 0 }

/**
 * The image model for a title's poster: [url] itself, or, when the title is known by [art], a request for [url]
 * that the image loader may serve from the poster server instead. The image is still decoded at the size it is
 * drawn at and kept as a hardware bitmap, exactly like any other artwork.
 */
@Composable
fun rememberPosterModel(url: String?, art: PosterRef?): Any? {
    if (url == null || art == null) return url
    val context = LocalContext.current
    val revision = LocalPosterArtRevision.current
    return remember(url, art, revision) {
        ImageRequest.Builder(context).data(url).apply { extras[PosterRefKey] = art }.build()
    }
}

/** True when this image came from the poster server, so no badges should be drawn over it again. */
val SuccessResult.isFromPosterServer: Boolean get() = request.extras[PosterFromServerKey] == true
