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
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.ui.graphics.toArgb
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
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(modifier.width(width)) {
        MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, onLongClick = onLongClick, interactionSource = source, modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Box(Modifier.fillMaxSize().background(MagColors.SurfaceRaised)) {
                if (imageUrl != null) {
                    AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().artworkFocusDim())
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
        // The title brightens with its card: quiet until focus arrives.
        Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, color = if (focused) MagColors.Text else MagColors.Mute, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(modifier.width(width)) {
        MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, interactionSource = source, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            Box(Modifier.fillMaxSize().background(MagColors.SurfaceRaised)) {
                if (imageUrl != null) AsyncImage(model = imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().artworkFocusDim())
                if (progress != null && progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(10.dp))
            }
        }
        Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, color = if (focused) MagColors.Text else MagColors.Mute, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1)
    }
}

/**
 * Samples an accent colour from poster artwork (AndroidX Palette), adjusted so it stays legible on the dark UI.
 * Decoding happens on a 128px thumbnail and the analysis on Dispatchers.Default; results are cached by URL.
 * Nothing is sampled until [url] has stayed the same for [debounceMs] (focus resting on the item), and artwork
 * that is too grey or too close to the surface gives null: the caller keeps the theme's accent. Meant for the
 * info banner and the now-playing surface only, never the app's chrome.
 */
@Composable
fun rememberArtworkAccent(url: String?, debounceMs: Long = 0, surface: Color = MagColors.S1): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf(url?.let { accentCache.get(it) }?.takeIf { it != NO_ACCENT }?.let(::Color)) }
    val surfaceArgb = surface.toArgb()
    LaunchedEffect(url) {
        if (url == null || color != null || accentCache.get(url) == NO_ACCENT) return@LaunchedEffect
        // Restarted on every change of url: only a url that stays put this long is analysed.
        if (debounceMs > 0) kotlinx.coroutines.delay(debounceMs)
        val request = ImageRequest.Builder(context).data(url).size(128, 128).allowHardware(false).build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        val rgb = withContext(Dispatchers.Default) {
            val p = Palette.from(bitmap).generate()
            (p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.mutedSwatch ?: p.dominantSwatch)?.rgb
        } ?: return@LaunchedEffect
        val accent = AccentColor.gated(rgb, surfaceArgb)
        accentCache.put(url, accent ?: NO_ACCENT)
        color = accent?.let(::Color)
    }
    return color
}

/** Cached "this artwork gives no usable accent", so it is not analysed again. */
private const val NO_ACCENT = 0

/** Accents already worked out, by artwork URL: reopening a title does not decode and analyse its art again. */
private val accentCache = android.util.LruCache<String, Int>(64)

/** Pure colour maths (no Android types) so accent legibility is unit-tested. */
object AccentColor {
    /**
     * The quality gate for artwork accents: null when the sampled colour is too grey (saturation under 0.15) or its
     * luminance too close to [surfaceArgb] (contrast under 1.5:1), so the theme's accent stays; otherwise [readable].
     */
    fun gated(argb: Int, surfaceArgb: Int): Int? {
        val (_, s, _) = toHsl(argb)
        if (s < 0.15f) return null
        if (contrast(argb or (0xFF shl 24), surfaceArgb or (0xFF shl 24)) < 1.5) return null
        return readable(argb)
    }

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
    Row(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).background(MagColors.SurfaceRaised).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
        Text("  $value", style = MaterialTheme.typography.labelLarge)
    }
}
