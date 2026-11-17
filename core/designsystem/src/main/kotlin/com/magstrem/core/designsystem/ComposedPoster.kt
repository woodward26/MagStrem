package com.magstrem.core.designsystem

import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.magstrem.core.common.artwork.Corner
import com.magstrem.core.common.artwork.PosterAnalyzer
import com.magstrem.core.common.artwork.PosterLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Analysed layouts per artwork URL (cheap to recompute; the artwork itself is in Coil's disk cache). */
private val layoutCache = LruCache<String, PosterLayout>(300)

/**
 * Subject-aware layout for a poster, from a 54×81 software copy analysed off the main thread.
 * [ready]: the poster itself has loaded. Analysis waits for it, so the small copy is decoded from Coil's disk
 * cache instead of downloading the artwork a second time while a fresh wall scrolls in.
 */
@Composable
fun rememberPosterLayout(url: String?, ready: Boolean = true): PosterLayout? {
    val context = LocalContext.current
    var layout by remember(url) { mutableStateOf(url?.let { layoutCache.get(it) }) }
    LaunchedEffect(url, ready) {
        if (url == null || layout != null || !ready) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(54, 81).allowHardware(false).build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        layout = withContext(Dispatchers.Default) {
            val w = bitmap.width; val h = bitmap.height
            if (w < 8 || h < 8) return@withContext null
            val px = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
            PosterAnalyzer.analyze(px, w, h)
        }?.also { layoutCache.put(url, it) }
    }
    return layout
}

/**
 * Poster with overlays placed by [PosterAnalyzer]: verified quality badges and the rating go to the calmest
 * corner, the studio logo to the calmer band, each over the minimum scrim needed for legibility. Without an
 * analysis yet, overlays wait (no layout jump onto the subject).
 *
 * [depth]: optional 3D-style carousel effect (rotation/scale by distance from the focused tile); off by
 * default because performance comes first on TV hardware.
 */
@Composable
fun ComposedPoster(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badges: List<String> = emptyList(),
    rating: String? = null,
    studioLogoUrl: String? = null,
    subtitle: String? = null,
    progress: Float? = null,
    width: Dp = 120.dp,
    depth: Float = 0f,
    onLongClick: (() -> Unit)? = null,
    art: com.magstrem.core.model.PosterRef? = null,
) {
    var loaded by remember(imageUrl) { mutableStateOf(false) }
    // A poster from the viewer's poster server already carries rating, quality and logo: nothing is drawn over it.
    var fromServer by remember(imageUrl) { mutableStateOf(false) }
    val model = rememberPosterModel(imageUrl, art)
    val layout = rememberPosterLayout(imageUrl.takeUnless { fromServer }, loaded && !fromServer)
    // Parallax only when there really are two layers (the poster and the studio logo drawn over it).
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val layered = Parallax.applies(LocalAppearance.current.parallax, Parallax.layersOf(imageUrl, studioLogoUrl.takeIf { layout != null }))
    val depthProgress = androidx.compose.animation.core.animateFloatAsState(
        if (focused && layered) 1f else 0f, androidx.compose.animation.core.tween(FocusSpec.ANIM_MS * 2, easing = androidx.compose.animation.core.EaseOut), label = "parallax",
    )
    Column(
        modifier.width(width).graphicsLayer {
            // depth in [-1, 1]: tiles left/right of the focused one turn slightly away, like a deck.
            rotationY = -depth * 18f
            val s = 1f - 0.08f * kotlin.math.abs(depth)
            scaleX = s; scaleY = s
            cameraDistance = 12f * density
        },
    ) {
        MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, onLongClick = onLongClick, interactionSource = source, modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Box(Modifier.fillMaxSize().background(MagColors.SurfaceRaised)) {
                if (imageUrl != null) AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().parallaxLayer(depthProgress, Parallax.Back, cover = true), onSuccess = { fromServer = it.result.isFromPosterServer; loaded = true })
                else Text(title, Modifier.align(Alignment.Center).padding(12.dp), style = MaterialTheme.typography.titleMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (layout != null) {
                    val chips = buildList { rating?.let { add("★ $it") }; addAll(badges) }
                    if (chips.isNotEmpty()) Column(
                        Modifier.align(layout.badgeCorner.alignment()).padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = if (layout.badgeCorner == Corner.TOP_START || layout.badgeCorner == Corner.BOTTOM_START) Alignment.Start else Alignment.End,
                    ) {
                        chips.take(3).forEach { chip -> Chip(chip, layout.badgeScrimAlpha) }
                    }
                    studioLogoUrl?.let { logo ->
                        Box(
                            Modifier.align(if (layout.logoAtTop) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth()
                                .background(scrim(layout.logoScrimAlpha, layout.logoAtTop)).padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.width(width * 0.55f).height(22.dp).parallaxLayer(depthProgress, Parallax.Front))
                        }
                    }
                }
                if (progress != null && progress > 0f) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.scrim(0.8f)))).padding(8.dp)) {
                        ProgressLine(progress)
                    }
                }
            }
        }
        Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1)
    }
}

@Composable
private fun Chip(text: String, scrimAlpha: Float) {
    // Chips always get a backing; its strength follows the analysed contrast need (min 0.45 for small text).
    val alpha = maxOf(0.45f, scrimAlpha)
    Row(Modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = alpha)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
    }
}

private fun scrim(alpha: Float, top: Boolean): Brush {
    val strong = Color.Black.copy(alpha = alpha.coerceAtLeast(0.15f))
    return Brush.verticalGradient(if (top) listOf(strong, Color.Transparent) else listOf(Color.Transparent, strong))
}

private fun Corner.alignment(): Alignment = when (this) {
    Corner.TOP_START -> Alignment.TopStart
    Corner.TOP_END -> Alignment.TopEnd
    Corner.BOTTOM_START -> Alignment.BottomStart
    Corner.BOTTOM_END -> Alignment.BottomEnd
}

