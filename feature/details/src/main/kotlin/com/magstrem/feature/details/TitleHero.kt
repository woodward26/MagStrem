package com.magstrem.feature.details

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.data.media.SourceKind
import com.magstrem.core.data.media.VodSource
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.LocalMagFocused
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.PillShape
import com.magstrem.core.designsystem.readsAs
import com.magstrem.core.model.HdrFormat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.Rating
import com.magstrem.core.model.RatingSource
import com.magstrem.core.model.WatchOn

/**
 * The title's name: its logo artwork (TMDB's, in the viewer's language or English) when there is one, set on the
 * meta line below it; the name in large type otherwise, and when the logo does not load. Reads as the name.
 */
@Composable
internal fun TitleArt(title: String, logoUrl: String?, modifier: Modifier = Modifier) {
    var failed by remember(logoUrl) { mutableStateOf(false) }
    if (logoUrl != null && !failed) {
        AsyncImage(
            model = logoUrl, contentDescription = null, contentScale = ContentScale.Fit, alignment = Alignment.BottomStart,
            onError = { failed = true },
            modifier = modifier.fillMaxWidth(0.82f).height(LOGO_HEIGHT).readsAs(title),
        )
    } else {
        val long = title.length > 22
        Text(
            title, style = MagType.Hero.copy(fontSize = if (long) 30.sp else 40.sp, lineHeight = if (long) 36.sp else 46.sp),
            color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier,
        )
    }
}

private val LOGO_HEIGHT = 104.dp

/**
 * Where the title airs or streams. A network's wordmark is drawn in the text colour (TMDB's wordmarks come in their
 * own colours, some of them black, which would vanish on the dark page); a streaming service's square icon is shown
 * as it is, with its name beside it. The name alone when there is no logo, or it does not load.
 */
@Composable
internal fun WatchOnMark(w: WatchOn, modifier: Modifier = Modifier) {
    var failed by remember(w.logoUrl) { mutableStateOf(false) }
    val name: @Composable () -> Unit = {
        Text(w.name, style = MagType.Badge.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = MagColors.Text, maxLines = 1)
    }
    when {
        w.logoUrl == null || failed -> Box(modifier.readsAs("On ${w.name}")) { name() }
        w.wordmark -> AsyncImage(
            model = w.logoUrl, contentDescription = null, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
            colorFilter = ColorFilter.tint(MagColors.Text), onError = { failed = true },
            modifier = modifier.height(20.dp).widthIn(max = 104.dp).readsAs("On ${w.name}"),
        )
        else -> Row(modifier.readsAs("On ${w.name}"), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = w.logoUrl, contentDescription = null, contentScale = ContentScale.Crop, onError = { failed = true },
                modifier = Modifier.size(24.dp).clip(RoundedCornerShape(5.dp)),
            )
            name()
        }
    }
}

/**
 * The ratings the sources published, in a fixed order, as value then source ("8.7/10 IMDb"), wrapping when they do
 * not fit. Rotten Tomatoes is the critics' Tomatometer (OMDb publishes no audience score). With no ratings provider
 * set up, the library's own score. A rating no source gave is never shown.
 */
@Composable
internal fun RatingsLine(ratings: List<Rating>, serverRating: Double?, modifier: Modifier = Modifier) {
    val order = listOf(RatingSource.IMDB, RatingSource.ROTTEN_TOMATOES, RatingSource.METACRITIC, RatingSource.TMDB)
    val shown = order.mapNotNull { src -> ratings.firstOrNull { it.source == src } }
        .map { (if (it.source == RatingSource.ROTTEN_TOMATOES) "Tomatometer" else it.source.label) to it.display }
        .ifEmpty { listOfNotNull(serverRating?.takeIf { it > 0 }?.let { "Library" to "%.1f".format(it) }) }
    if (shown.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        shown.forEach { (label, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(value, style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), color = MagColors.Text, maxLines = 1)
                Text(label, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1)
            }
        }
    }
}

/**
 * Play / Resume as the page's main button: the label in the buttons' capitals, what is left beside it ("16 min
 * left"), and under both a bar of how far in the viewer is. Without progress it is a plain slab like the others.
 */
@Composable
internal fun ResumeButton(label: String, detail: String?, fraction: Float, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = LocalMagAccent.current.color
    MagFocusSurface(
        onClick = onClick, shape = PillShape, border = null, container = MagColors.overlay(0.16f),
        modifier = modifier.heightIn(min = if (fraction > 0f) 46.dp else 36.dp),
    ) {
        Column(Modifier.align(Alignment.Center).width(IntrinsicSize.Max).padding(horizontal = 20.dp, vertical = 6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MagIcons.Play, contentDescription = null, modifier = Modifier.size(17.dp))
                Text(
                    label.uppercase(), maxLines = 1,
                    style = MagType.Section.copy(fontSize = 17.sp, lineHeight = 18.sp, letterSpacing = 0.03.em, fontWeight = FontWeight.Bold),
                    color = MagColors.TextPrimary, modifier = Modifier.readsAs(label),
                )
                detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp), color = MagColors.TextSecondary, maxLines = 1) }
            }
            if (fraction > 0f) {
                val focusedFill = LocalMagFocused.current
                Box(
                    Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                        .background(MagColors.TextPrimary.copy(alpha = 0.22f)),
                ) {
                    Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).fillMaxHeight().background(if (focusedFill) MagColors.TextPrimary else accent))
                }
            }
        }
    }
}

/**
 * What Play gives, as badges: the picture (4K, else HD), its HDR format, Dolby Atmos, the sound's channels. From the
 * link Play picks when it picks an add-on link (as the add-on names the file), else the library's analysis of its
 * copy. [addon] names the add-on when the badges come from its words rather than a server's check of the file.
 */
internal data class HeroQuality(
    val uhd: Boolean = false,
    val hd: Boolean = false,
    val hdr: HdrFormat? = null,
    val atmos: Boolean = false,
    val channels: String? = null,
    val addon: String? = null,
) {
    val isEmpty: Boolean get() = !uhd && !hd && hdr == null && !atmos && channels == null

    companion object {
        /** Surround layouts ("5.1", "7.1", "7.1.4"), also inside release names ("DDP5.1"), never a size ("7.1 GB"). */
        private val CHANNELS = Regex("""(?<!\d)(?<!\d\.)([5-9]\.[12](?:\.[24])?)(?!\d|\s*[GMT]i?B)""")

        internal fun channels(text: String?): String? = text?.let { CHANNELS.find(it)?.groupValues?.get(1) }

        /** Badges for what Play plays: [pick], the add-on link it takes, else the library's [item]. */
        fun of(item: MediaItem, pick: VodSource?): HeroQuality? {
            val q = if (pick != null && pick.kind == SourceKind.ADDON) {
                val t = pick.tags
                HeroQuality(
                    uhd = (t.height ?: 0) >= 2160, hd = (t.height ?: 0) in 720 until 2160, hdr = t.hdr, atmos = t.atmos,
                    channels = channels(listOfNotNull(pick.title, pick.detail).joinToString(" ")), addon = pick.provider,
                )
            } else {
                val m = item.quality ?: return null
                val res = m.resolution
                HeroQuality(
                    uhd = m.uhd || res == "2160p", hd = res == "1080p" || res == "1440p" || res == "720p", hdr = m.hdr, atmos = m.atmos,
                    channels = channels(m.audio),
                )
            }
            return q.takeUnless { it.isEmpty }
        }
    }
}

/** The quality badges, our own design: the format's name set in two weights, framed; 4K solid. */
@Composable
internal fun QualityBadges(q: HeroQuality, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            q.uhd -> QualityBadge("4K", solid = true)
            q.hd -> QualityBadge("HD")
        }
        when (q.hdr) {
            HdrFormat.DOLBY_VISION -> QualityBadge("Dolby", "Vision")
            null -> Unit
            else -> QualityBadge(q.hdr.label)
        }
        if (q.atmos) QualityBadge("Dolby", "Atmos")
        q.channels?.let { QualityBadge(it) }
    }
}

@Composable
private fun QualityBadge(strong: String, light: String? = null, solid: Boolean = false) {
    val shape = RoundedCornerShape(3.dp)
    val ink = if (solid) MagColors.Night else MagColors.Text
    Row(
        Modifier.height(24.dp).clip(shape)
            .then(if (solid) Modifier.background(MagColors.Text) else Modifier.border(1.dp, MagColors.overlay(0.5f), shape))
            .padding(horizontal = 8.dp).readsAs(listOfNotNull(strong, light).joinToString(" ")),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(strong, style = MagType.Badge.copy(fontSize = 13.sp, fontWeight = FontWeight.ExtraBold), color = ink, maxLines = 1)
        light?.let { Text(it, style = MagType.Badge.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = ink, maxLines = 1) }
    }
}
