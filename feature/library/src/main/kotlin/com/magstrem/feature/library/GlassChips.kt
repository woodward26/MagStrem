package com.magstrem.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.model.MediaItem

/**
 * What a title is, as small glass chips under its name: the rating (in the accent), age rating, year, length, two
 * genres and the picture's class. Only what the source says; a missing value is left out, never guessed.
 */
@Composable
internal fun MetaChips(m: MediaItem, modifier: Modifier = Modifier, withRuntime: Boolean = true) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        m.serverRating?.takeIf { it > 0 }?.let { GlassChip("★ %.1f".format(it), tonal = true) }
        m.contentRating?.let { GlassChip(it) }
        m.year?.let { GlassChip(it.toString()) }
        if (withRuntime) m.runtimeMs?.takeIf { it > 0 }?.let { ms -> (ms / 60_000).let { min -> GlassChip(if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min") } }
        m.genres.take(2).forEach { GlassChip(it) }
        m.quality?.badges.orEmpty().take(2).forEach { GlassChip(it, tonal = true) }
    }
}

@Composable
private fun GlassChip(text: String, tonal: Boolean = false) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text, maxLines = 1,
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
        color = if (tonal) MagColors.Sky else MagColors.Text,
        modifier = Modifier.clip(shape)
            .background(if (tonal) MagColors.Sky.copy(alpha = 0.18f) else MagColors.Glass.copy(alpha = 0.7f))
            .border(1.dp, if (tonal) Color.Transparent else MagColors.Line, shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
