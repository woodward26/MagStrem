package com.magstrem.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Poster tile (2:3) with focus scale/glow, optional progress bar and corner badge. */
@Composable
fun PosterCard(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    progress: Float? = null,
    badge: String? = null,
    width: Dp = 170.dp,
    onLongClick: (() -> Unit)? = null,
    art: com.magstrem.core.model.PosterRef? = null,
) {
    val model = rememberPosterModel(imageUrl, art)
    Column(modifier.width(width)) {
        MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, onLongClick = onLongClick, modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Box(Modifier.fillMaxSize().background(MagColors.SurfaceRaised)) {
                if (imageUrl != null) {
                    AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Text(title, Modifier.align(Alignment.Center).padding(12.dp), style = MaterialTheme.typography.titleMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                if (badge != null) Badge(badge, Modifier.align(Alignment.TopEnd).padding(8.dp))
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

/** Landscape card (16:9) used for episodes and Continue Watching. */
@Composable
fun LandscapeCard(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    progress: Float? = null,
    width: Dp = 300.dp,
) {
    Column(modifier.width(width)) {
        MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            Box(Modifier.fillMaxSize().background(MagColors.SurfaceRaised)) {
                if (imageUrl != null) AsyncImage(model = imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (progress != null && progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(10.dp))
            }
        }
        Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1)
    }
}

/**
 * Samples an accent colour from artwork (AndroidX Palette) for focus rings and ambient glow, adjusted so
 * it stays legible on the dark UI. Decoding happens on a 128px thumbnail off the main thread.
 */
@Composable
fun rememberArtworkAccent(url: String?): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf(url?.let { accentCache.get(it) }?.let(::Color)) }
    LaunchedEffect(url) {
        if (url == null || color != null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(128, 128).allowHardware(false).build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        val rgb = withContext(Dispatchers.Default) {
            val p = Palette.from(bitmap).generate()
            (p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.mutedSwatch ?: p.dominantSwatch)?.rgb
        } ?: return@LaunchedEffect
        val accent = AccentColor.readable(rgb)
        accentCache.put(url, accent)
        color = Color(accent)
    }
    return color
}

/** Accents already worked out, by artwork URL: reopening a title does not decode and analyse its art again. */
private val accentCache = android.util.LruCache<String, Int>(64)

/** Pure colour maths (no Android types) so accent legibility is unit-tested. */
object AccentColor {
    /** Clamps lightness to [0.55, 0.80] and saturation to ≥ 0.35 so the accent reads on #07090F. */
    fun readable(argb: Int): Int {
        val (h, s, l) = toHsl(argb)
        return fromHsl(h, max(s, 0.35f), l.coerceIn(0.55f, 0.80f))
    }

    fun toHsl(argb: Int): Triple<Float, Float, Float> {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        if (mx == mn) return Triple(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2f - mx - mn) else d / (mx + mn)
        val h = when (mx) {
            r -> ((g - b) / d + (if (g < b) 6f else 0f))
            g -> ((b - r) / d + 2f)
            else -> ((r - g) / d + 4f)
        } * 60f
        return Triple(h, s, l)
    }

    fun fromHsl(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when {
            h < 60 -> Triple(c, x, 0f); h < 120 -> Triple(x, c, 0f); h < 180 -> Triple(0f, c, x)
            h < 240 -> Triple(0f, x, c); h < 300 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        fun ch(v: Float) = ((v + m) * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** WCAG relative-luminance contrast ratio between two opaque colours. */
    fun contrast(a: Int, b: Int): Double {
        fun lum(c: Int): Double {
            fun f(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            return 0.2126 * f((c shr 16) and 0xFF) + 0.7152 * f((c shr 8) and 0xFF) + 0.0722 * f(c and 0xFF)
        }
        val l1 = lum(a); val l2 = lum(b)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }
}

@Composable
fun RatingPill(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(MagColors.SurfaceRaised).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
        Text("  $value", style = MaterialTheme.typography.labelLarge)
    }
}
