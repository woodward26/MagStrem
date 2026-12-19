package com.magstrem.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.model.metaLine

/** What the hero shows: a title, a line under it, a backdrop, and a portrait or a logo. Missing parts are left out. */
data class ProfileHero(
    val title: String,
    val subtitle: String? = null,
    val backdropUrl: String? = null,
    /** A person's headshot (shown round-cornered, 120 dp). */
    val portraitUrl: String? = null,
    /** A studio's logo (shown on a light plate). */
    val logoUrl: String? = null,
)

/**
 * The shared frame of the cinematic profiles (people, studios, genres): one scrolling grid whose first rows are the
 * hero (portrait or logo, name, line, the screen's own actions) and a pill tab bar, followed by the selected tab's
 * content. The backdrop stays behind and dims once the hero scrolls away. Focus runs actions → tabs → content and
 * back up the same way; the grid state belongs to the caller so the position survives a trip to a title and back.
 * Content adds full-width rows with [profileRow] and poster cells with plain `item`s.
 */
@Composable
fun CinematicProfileLayout(
    hero: ProfileHero,
    tabs: List<String>,
    selectedTab: Int,
    onTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    cellWidth: Dp = 124.dp,
    tabFocus: FocusRequester? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyGridScope.() -> Unit,
) {
    val scrolled by remember(gridState) { derivedStateOf { gridState.firstVisibleItemIndex > 0 } }
    val backdropAlpha by animateFloatAsState(if (scrolled) 0.28f else 1f, label = "backdrop")
    Box(modifier.fillMaxSize().background(MagColors.Background)) {
        hero.backdropUrl?.let { url ->
            AsyncImage(
                model = url, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth(0.78f).height(440.dp).align(Alignment.TopEnd).graphicsLayer { alpha = backdropAlpha },
            )
        }
        // The scrim keeps every line of text readable over any backdrop.
        Box(
            Modifier.fillMaxWidth().height(442.dp).drawWithCache {
                val down = Brush.verticalGradient(0f to Color.Transparent, 0.5f to MagColors.Background.copy(alpha = 0.45f), 1f to MagColors.Background)
                val left = Brush.horizontalGradient(0f to MagColors.Background, 0.3f to MagColors.Background.copy(alpha = 0.85f), 0.7f to MagColors.Background.copy(alpha = 0.2f), 1f to Color.Transparent)
                onDrawBehind { drawRect(left); drawRect(down) }
            },
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(cellWidth),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            profileRow("profile-hero", "hero") { Hero(hero, actions) }
            if (tabs.size > 1) profileRow("profile-tabs", "tabs") { Box(Modifier.padding(top = 20.dp)) { ProfileTabBar(tabs, selectedTab, onTab, tabFocus) } }
            content()
        }
    }
}

/** A row across the whole profile grid (cards, headings, the filter bar…). */
fun LazyGridScope.profileRow(key: Any, contentType: Any = "row", content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = contentType) { content() }
}

/** A heading row in a profile grid. */
fun LazyGridScope.profileHeading(key: Any, title: String, note: String? = null) {
    profileRow(key, "heading") { ProfileSectionTitle(title, Modifier.padding(top = 10.dp), note) }
}

/** The profiles' section heading (also used by the on-demand shelves): a semibold title and a quiet note. */
@Composable
fun ProfileSectionTitle(title: String, modifier: Modifier = Modifier, note: String? = null) {
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold), color = MagColors.Text)
        note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 3.dp)) }
    }
}

/** "★ 7.4" on a dark chip, for artwork (posters, heroes). */
@Composable
fun RatingBadge(rating: Double, modifier: Modifier = Modifier) {
    Text(
        "★ %.1f".format(rating), style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Color.White,
        modifier = modifier.clip(RoundedCornerShape(3.dp)).background(MagColors.scrim(0.62f)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun Hero(hero: ProfileHero, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.padding(top = 60.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        when {
            hero.portraitUrl != null -> AsyncImage(
                model = hero.portraitUrl, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 128.dp, height = 168.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, MagColors.GlassBorder, RoundedCornerShape(6.dp)),
            )
            hero.logoUrl != null -> Box(Modifier.size(width = 200.dp, height = 120.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.92f)).padding(18.dp)) {
                AsyncImage(model = hero.logoUrl, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(hero.title, style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.SemiBold), color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            hero.subtitle?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Row(Modifier.tvRowGroup().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/** Pill tabs: the selected one white with dark text; OK (or resting on it) selects. */
@Composable
fun ProfileTabBar(tabs: List<String>, selected: Int, onTab: (Int) -> Unit, focus: FocusRequester? = null) {
    Row(
        Modifier.tvRowGroup().clip(RoundedCornerShape(2.dp)).background(MagColors.Glass).border(1.dp, MagColors.GlassBorder, RoundedCornerShape(2.dp)).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tabs.forEachIndexed { i, label ->
            val on = i == selected
            MagFocusSurface(
                onClick = { onTab(i) }, shape = RoundedCornerShape(2.dp), border = null, focusedScale = 1.04f,
                container = if (on) Color.White else Color.Transparent,
                modifier = (if (on && focus != null) Modifier.focusRequester(focus) else Modifier),
            ) {
                Text(
                    label, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (on) MagColors.Night else MagColors.TextPrimary,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 22.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/** A glass card of label/value lines (born, birthplace…); lines without a value are left out. */
@Composable
fun ProfileInfoCard(lines: List<Pair<String, String?>>, modifier: Modifier = Modifier) {
    GlassPanel(modifier.fillMaxWidth(), padding = PaddingValues(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            lines.filter { it.second != null }.forEach { (label, value) ->
                Row {
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = Modifier.width(130.dp))
                    Text(value!!, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = MagColors.Text)
                }
            }
        }
    }
}

/** A text card with a heading, shown short with "Read more", or in full. */
@Composable
fun ProfileTextCard(title: String, text: String, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, collapsedLines: Int = 6) {
    GlassPanel(modifier.fillMaxWidth(), padding = PaddingValues(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
            // "Read more" only when the short form actually cuts the text.
            var cut by remember(text) { mutableStateOf(false) }
            Text(
                text, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp), color = MagColors.TextPrimary,
                maxLines = if (expanded) Int.MAX_VALUE else collapsedLines, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) cut = it.hasVisualOverflow },
            )
            if (expanded || cut) MagButton(if (expanded) "Show less" else "Read more", onToggle, compact = true)
        }
    }
}

/** "In library" on a poster: the viewer's sources have this title. */
@Composable
fun LibraryAvailabilityBadge(copies: Int, modifier: Modifier = Modifier) {
    Text(
        if (copies > 1) "In library ×$copies" else "In library", style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
        color = MagColors.Night,
        modifier = modifier.clip(RoundedCornerShape(3.dp)).background(MagColors.Success).padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

/**
 * A large 2:3 poster for profile grids: title, year and kind, the rating, the role, and the In library badge.
 * The badge and rating sit on the artwork; text sits below it.
 */
@Composable
fun MediaPosterCard(
    title: String,
    posterUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    meta: String? = null,
    role: String? = null,
    rating: Double? = null,
    libraryCopies: Int = 0,
    width: Dp = 168.dp,
) {
    Column(modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MagFocusSurface(onClick = onClick, shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            if (posterUrl != null) AsyncImage(model = posterUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize().background(MagColors.artColor(title)).padding(10.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 4, modifier = Modifier.align(Alignment.Center))
            }
            if (libraryCopies > 0) LibraryAvailabilityBadge(libraryCopies, Modifier.align(Alignment.TopStart).padding(8.dp))
            rating?.let { RatingBadge(it, Modifier.align(Alignment.BottomEnd).padding(8.dp)) }
        }
        Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        meta?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1) }
        role?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** A wide row for list mode: artwork on the left, title, year, role and rating to the right. */
@Composable
fun MediaListRow(title: String, posterUrl: String?, onClick: () -> Unit, modifier: Modifier = Modifier, meta: String? = null, role: String? = null, rating: Double? = null, libraryCopies: Int = 0) {
    MagFocusSurface(onClick = onClick, shape = RoundedCornerShape(4.dp), focusedScale = 1.01f, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(60.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(3.dp)).background(MagColors.artColor(title))) {
                posterUrl?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                listOfNotNull(meta, role).takeIf { it.isNotEmpty() }?.let { Text(it.metaLine(), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (libraryCopies > 0) LibraryAvailabilityBadge(libraryCopies)
            rating?.let { Text("★ %.1f".format(it), style = MaterialTheme.typography.titleSmall, color = MagColors.TextPrimary) }
        }
    }
}

/** Loading placeholder for a profile: the hero frame with grey blocks where text and posters will be. */
@Composable
fun ProfileLoading(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().background(MagColors.Background).padding(56.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(120.dp).clip(RoundedCornerShape(6.dp)).background(MagColors.S1))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(width = 360.dp, height = 34.dp).clip(RoundedCornerShape(3.dp)).background(MagColors.S1))
                Box(Modifier.size(width = 200.dp, height = 18.dp).clip(RoundedCornerShape(3.dp)).background(MagColors.S1))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(6) { Box(Modifier.width(168.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp)).background(MagColors.S1)) }
        }
    }
}

