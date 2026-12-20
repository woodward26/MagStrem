package com.magstrem.core.designsystem

import androidx.compose.ui.layout.layout

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.model.metaLine

/** Noir keeps every corner nearly square: buttons and chips are crisp slabs, not pills. */
val PillShape = RoundedCornerShape(2.dp)
val CardShape = RoundedCornerShape(3.dp)

/** True inside a focused [MagFocusSurface] in every theme style ([LocalMagFocused] only in fill themes). */
val LocalMagHasFocus = androidx.compose.runtime.compositionLocalOf { false }

/**
 * The one focus language for every focusable element (see [FocusSpec]). Focus scales the surface (1.04× for rows
 * and buttons, 1.08× for cards), lifts it with a shadow and draws the theme's ring at full colour on the frame focus
 * arrives; scale, shadow and ring width then settle over 120 ms. Fill themes also turn the surface light with dark
 * text: content reads [LocalMagFocused] (through [MagColors.TextPrimary] / [MagColors.TextSecondary]) to stay
 * legible. [marker] marks what plays or records whether or not it has focus.
 */
@Composable
fun MagFocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = CardShape,
    focusedScale: Float = FocusSpec.ROW_SCALE,
    container: Color = MagColors.Veil,
    containerBrush: Brush? = null,
    border: Color? = MagColors.VeilLine,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    selected: Boolean = false,
    marker: FocusMarker? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val t = themeTokens()
    val fillStyle = t.focusStyle == FocusStyle.FILL
    val state = FocusSpec.stateOf(focused, pressed, selected, marker)
    val ease = androidx.compose.animation.core.tween<Float>(FocusSpec.ANIM_MS, easing = androidx.compose.animation.core.EaseOut)
    // Read inside the graphics layer and the draw blocks: animation frames repaint, they do not recompose.
    val scale = androidx.compose.animation.core.animateFloatAsState(FocusSpec.scale(state, focusedScale), ease, label = "lift")
    val elevation = androidx.compose.animation.core.animateDpAsState(
        FocusSpec.elevation(state), androidx.compose.animation.core.tween(FocusSpec.ANIM_MS, easing = androidx.compose.animation.core.EaseOut), label = "shadow",
    )
    // With an idle border the ring thickens from it; without one the ring appears at full width at once (growing it
    // from nothing would leave the first frames without a visible ring).
    val targetWidth = if (state == FocusVisualState.UNFOCUSED && border == null) 0.dp else FocusSpec.borderWidth(state, t)
    val animatedWidth = androidx.compose.animation.core.animateDpAsState(
        targetWidth, androidx.compose.animation.core.tween(FocusSpec.ANIM_MS, easing = androidx.compose.animation.core.EaseOut), label = "ring",
    )
    val ringWidth = if (border == null) androidx.compose.runtime.rememberUpdatedState(targetWidth) else animatedWidth
    val fill = androidx.compose.animation.animateColorAsState(
        when {
            !enabled -> container.copy(alpha = container.alpha * 0.5f)
            focused && fillStyle -> t.focusFill
            containerBrush != null -> Color.Transparent
            else -> container
        },
        MagMotion.quick(), label = "fill",
    )
    // The ring's colour is not animated: it is there on the same frame as focus.
    val ring = FocusSpec.borderColor(state, t, border ?: Color.Transparent)
    val wash = if (fillStyle) Color.Transparent else t.overlay.copy(alpha = FocusSpec.brightness(state))
    val onFocus = if (fillStyle) t.onFocusFill else t.textPrimary
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.graphicsLayer {
            scaleX = scale.value; scaleY = scale.value
            shadowElevation = elevation.value.toPx()
            this.shape = shape
            clip = false
        },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = t.textPrimary,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = onFocus,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = onFocus,
            disabledContainerColor = Color.Transparent,
        ),
        border = ClickableSurfaceDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        glow = ClickableSurfaceDefaults.glow(glow = Glow.None, focusedGlow = Glow.None, pressedGlow = Glow.None),
        interactionSource = source,
    ) {
        Box(Modifier.matchParentSize().drawBehind { drawRect(fill.value) })
        if (containerBrush != null && !(focused && fillStyle)) Box(Modifier.matchParentSize().background(containerBrush))
        CompositionLocalProvider(LocalMagFocused provides (focused && fillStyle), LocalMagHasFocus provides focused) { content() }
        Box(Modifier.matchParentSize().focusDecoration(shape, { ringWidth.value }, ring, wash, marker, t))
    }
}

/** Frosted panel used for overlays and side sheets. */
@Composable
fun GlassPanel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(13.dp), content: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(5.dp)  // large
    Box(
        modifier = modifier.clip(shape).background(MagColors.Glass).border(1.dp, MagColors.GlassBorder, shape).padding(padding),
        content = content,
    )
}

/** Solid content panel (settings groups, stat tables). */
@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(5.dp)  // large
    Column(modifier.clip(shape).background(MagColors.S1).border(1.dp, MagColors.Line, shape).padding(horizontal = 15.dp, vertical = 13.dp)) {
        if (title != null) Text(title, style = MagType.Section.copy(fontSize = 16.sp), color = MagColors.Text, modifier = Modifier.padding(bottom = 7.dp))
        content()
    }
}

/** Night backdrop with a low, soft glow from below, tinted by the current accent. */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val accent = LocalMagAccent.current.color
    Box(modifier = modifier.fillMaxSize()) {
        // The backdrop reaches the screen's left edge, under the app's margin (see LocalScreenBleed).
        Box(
            Modifier.matchParentSize().bleedStart()
                .background(MagColors.Night)
                .drawBehind {
                    // One low warm light from below, like the spill of a screen in a dark room: nothing bright up top,
                    // where headers and billboards sit, so they meet the backdrop without a seam.
                    drawRect(Brush.radialGradient(listOf(MagColors.GlowSoft.copy(alpha = 0.34f), Color.Transparent), center = Offset(size.width * 0.72f, size.height * 1.25f), radius = size.width * 0.55f))
                    drawRect(Brush.radialGradient(listOf(accent.copy(alpha = 0.06f), Color.Transparent), center = Offset(0f, size.height), radius = size.width * 0.35f))
                },
        )
        content()
    }
}

/**
 * How far past its left edge a screen's backdrop should reach: the app keeps a small margin on the left of every
 * screen, and without this the margin shows as a darker strip beside the screen's own background.
 */
val LocalScreenBleed = androidx.compose.runtime.staticCompositionLocalOf { 0.dp }

/** Widens a backdrop to the left by [LocalScreenBleed], so it starts at the screen's edge. Only for backgrounds. */
@Composable
fun Modifier.bleedStart(): Modifier {
    val bleed = LocalScreenBleed.current
    if (bleed <= 0.dp) return this
    return this.layout { measurable, constraints ->
        val b = bleed.roundToPx()
        val wide = if (constraints.hasBoundedWidth) constraints.copy(minWidth = constraints.minWidth + b, maxWidth = constraints.maxWidth + b) else constraints
        val placeable = measurable.measure(wide)
        val width = (placeable.width - b).coerceAtLeast(constraints.minWidth)
        layout(width, placeable.height) { placeable.place(-b, 0) }
    }
}

/** Section header: condensed uppercase title with an optional quiet note after it. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, note: String? = null) {
    Row(modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        // Set in capitals like a film title card; the words themselves are what TalkBack reads and tests look for.
        Text(text.uppercase(), style = MagType.Section, color = MagColors.Text, modifier = Modifier.readsAs(text))
        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, modifier = Modifier.padding(bottom = 2.dp))
    }
}

/**
 * For text drawn in capitals (titles, buttons, section names): TalkBack, and anything that looks the text up, gets
 * the words as written rather than shouted letters.
 */
fun Modifier.readsAs(words: String): Modifier = clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString(words) }

/**
 * Screen header: a big condensed title in one colour, and under it an optional [caption] with the facts the screen
 * is about ("8 live of 36 games"). Nothing sits above the title: a line of small type that only names what comes
 * next adds nothing, and the facts read better after the name than before it.
 */
@Composable
fun ScreenHeader(title: String, modifier: Modifier = Modifier, caption: String? = null) {
    Column(modifier) {
        Text(title, style = MagType.ScreenTitle, color = MagColors.Text)
        if (caption != null) Text(caption, style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Small label in the body face: sentence case, untracked, shown as written. */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = MagColors.TextSecondary) {
    Text(text, style = MagType.Tag, color = color, modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Red live badge with a steady dot (no endless pulse: several of these share a screen while a channel plays). */
@Composable
fun LiveBadge(modifier: Modifier = Modifier, text: String = "Live") {
    Row(
        modifier.clip(RoundedCornerShape(2.dp)).background(MagColors.Live).padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(4.dp).clip(CircleShape).background(Color.White))
        Text(text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold, fontSize = 12.sp), color = Color.White)
    }
}

/** Translucent status pill ("● 3 playlists  1,284 ch", the clock). */
@Composable
fun StatusPill(text: String, modifier: Modifier = Modifier, dot: Color? = null) {
    Row(
        modifier.clip(PillShape).background(MagColors.Veil).border(1.dp, MagColors.VeilLine, PillShape).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dot != null) Box(Modifier.size(5.dp).clip(CircleShape).background(dot))
        Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.Text, maxLines = 1)
    }
}

/**
 * Channel logo, or a coloured tile with the first letters of the name (as in the guide reference). When the
 * channel's own logo is missing or does not load, [alternates] are tried in turn (the logos of the channel's other
 * versions) before the lettered tile.
 */
@Composable
fun ChannelLogo(url: String?, name: String, modifier: Modifier = Modifier, size: Dp = 25.dp, alternates: List<String> = emptyList()) {
    val candidates = remember(url, alternates) { logoCandidates(url, alternates) }
    var index by remember(candidates) { mutableIntStateOf(0) }
    val current = candidates.getOrNull(index)
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(size * 0.08f)).background(if (current == null) MagColors.artColor(name) else MagColors.S2),
        contentAlignment = Alignment.Center,
    ) {
        if (current == null) {
            Text(logoLetters(name), style = MagType.Score.copy(fontSize = (size.value * 0.36f).sp), color = Color.White, maxLines = 1)
        } else {
            AsyncImage(model = current, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(size * 0.1f), onError = { index++ })
        }
    }
}

/** The addresses to try for a logo, in order: the channel's own, then the others, without blanks or repeats. */
internal fun logoCandidates(url: String?, alternates: List<String>): List<String> =
    (listOfNotNull(url) + alternates).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal fun logoLetters(name: String): String {
    val words = name.split(' ', '-', ':', '|', '.').filter { it.isNotBlank() && it.first().isLetterOrDigit() }
    if (words.isEmpty()) return "TV"
    return if (words.size == 1 || words.first().length <= 4 && words.first().all { it.isUpperCase() || it.isDigit() }) words.first().take(3).uppercase()
    else words.take(3).joinToString("") { it.first().uppercase() }
}

/**
 * Team crest: the provider's logo on its own, filling the whole [size] (no disc or pill behind it, so the logo is as
 * big as the space allows), otherwise the abbreviation on a coloured disc. Always square: where the parent has less
 * height than [size] (a short card), the crest shrinks evenly instead of being squashed into a pill.
 */
@Composable
fun TeamCrest(abbreviation: String, logoUrl: String?, modifier: Modifier = Modifier, size: Dp = 22.dp, neutral: Boolean = false, teamColor: String? = null) {
    var failed by remember(logoUrl) { mutableStateOf(false) }
    val logo = !logoUrl.isNullOrBlank() && !failed
    val square = modifier.heightIn(max = size).widthIn(max = size).aspectRatio(1f, matchHeightConstraintsFirst = true)
    if (logo) {
        AsyncImage(model = logoUrl, contentDescription = null, contentScale = ContentScale.Fit, modifier = square, onError = { failed = true })
        return
    }
    // No logo (or it failed): the team's monogram in its own colour when the data has one ("#rrggbb").
    val own = remember(teamColor) { teamColorOrNull(teamColor) }
    // A neutral monogram is a faint light disc; on a focused card that fills light it turns dark, so the white
    // letters stay readable.
    val fallback = own ?: if (neutral) (if (LocalMagFocused.current) MagColors.panel(0.85f) else MagColors.overlay(0.15f)) else MagColors.artColor(abbreviation)
    val onFallback = if (own != null && Contrast.ratio(Color.Black, own) > Contrast.ratio(Color.White, own)) Color.Black else Color.White
    androidx.compose.foundation.layout.BoxWithConstraints(square.clip(CircleShape).background(fallback), contentAlignment = Alignment.Center) {
        // Lettering sized to the disc as laid out, which can be smaller than asked on a short card.
        Text(abbreviation.take(3).uppercase(), fontSize = (minOf(maxWidth, maxHeight).value * 0.32f).sp, fontWeight = FontWeight.Bold, color = onFallback, maxLines = 1)
    }
}

/** Filled label (counts, states). */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = MagColors.S2, textColor: Color = MagColors.Text) {
    Text(
        text = text,
        modifier = modifier.clip(RoundedCornerShape(2.dp)).background(color).padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelMedium,
        color = textColor,
        maxLines = 1,
    )
}

/** Outlined badge, shown as written ("HD", "5.1", "Catch-up" in the accent). */
@Composable
fun OutlineBadge(text: String, modifier: Modifier = Modifier, color: Color = MagColors.TextOnArt, large: Boolean = false) {
    val shape = RoundedCornerShape(3.dp)
    Text(
        text, style = if (large) MagType.Badge.copy(fontSize = 13.sp) else MagType.Badge, color = color, maxLines = 1,
        modifier = modifier.border(1.dp, if (color == MagColors.TextOnArt) MagColors.overlay(0.3f) else color, shape)
            .padding(horizontal = if (large) 9.dp else 6.dp, vertical = if (large) 4.dp else 2.dp),
    )
}

/**
 * What is playing, as small outlined badges: the picture first (resolution, HDR format, frame rate, codec),
 * then the sound format, then how the sound leaves the box (decoded here, or sent on as a bitstream).
 */
@Composable
fun StreamBadges(
    picture: List<String>, sound: String?, output: String?, modifier: Modifier = Modifier, large: Boolean = false,
    /** The audio track's language and how many there are ("English", "3 audio"). */
    audio: List<String> = emptyList(),
) {
    if (picture.isEmpty() && sound.isNullOrEmpty() && output.isNullOrEmpty() && audio.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(if (large) 8.dp else 5.dp), verticalAlignment = Alignment.CenterVertically) {
        picture.forEach { OutlineBadge(it, color = MagColors.Sky, large = large) }
        sound?.takeIf { it.isNotEmpty() }?.let { OutlineBadge(it, large = large) }
        audio.forEach { OutlineBadge(it, large = large) }
        output?.takeIf { it.isNotEmpty() }?.let { OutlineBadge(it, color = if ("bitstream" in it) MagColors.Ok else MagColors.TextOnArt, large = large) }
    }
}

/** Source label on artwork ("Xtream", "Plex"), shown as written. */
@Composable
fun SourceBadge(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MagType.Badge.copy(fontSize = 12.sp), color = Color.White, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(2.dp)).background(MagColors.scrim(0.67f)).padding(horizontal = 4.5.dp, vertical = 1.5.dp))
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier, color: Color = LocalMagAccent.current.color, height: Dp = 3.dp) =
    ProgressLine({ progress }, modifier, color, height)

/**
 * A thin progress track. Drawn, not laid out: [progress] is read in the draw phase, so a moving value (a clock,
 * playback position) only repaints the line; callers that pass a lambda reading state never recompose for it.
 */
@Composable
fun ProgressLine(progress: () -> Float, modifier: Modifier = Modifier, color: Color = LocalMagAccent.current.color, height: Dp = 3.dp) {
    Box(
        modifier.fillMaxWidth().height(height).drawBehind {
            val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
            drawRoundRect(MagColors.overlay(0.25f), cornerRadius = r)
            val w = size.width * progress().coerceIn(0f, 1f)
            if (w > 0f) drawRoundRect(color, size = androidx.compose.ui.geometry.Size(w, size.height), cornerRadius = r)
        },
    )
}

/** tv-material3 has no progress indicator; a lightweight rotating arc. */
@Composable
fun LoadingSpinner(modifier: Modifier = Modifier, size: Dp = 32.dp, color: Color = LocalMagAccent.current.color) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Canvas(modifier.size(size).semantics { contentDescription = "Loading" }) {
        drawArc(color, startAngle = angle, sweepAngle = 270f, useCenter = false, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Empty / error / info states with an optional action. */
@Composable
fun StateMessage(
    title: String,
    message: String?,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(title, style = MaterialTheme.typography.displaySmall, color = MagColors.Text)
        if (message != null) Text(message, style = MaterialTheme.typography.bodyLarge, color = MagColors.Mute)
        if (actionLabel != null && onAction != null) {
            if (secondaryLabel != null && onSecondary != null) TvButtonRow(Modifier.padding(top = 6.dp)) {
                MagButton(actionLabel, onClick = onAction)
                MagButton(secondaryLabel, onClick = onSecondary)
            } else MagButton(actionLabel, onClick = onAction, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Button: a 36 dp slab with its label in condensed capitals; translucent idle, solid on focus. [live] makes it red ("● Go live"). */
@Composable
fun MagButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    live: Boolean = false,
    compact: Boolean = false,
) {
    MagFocusSurface(
        onClick = onClick, enabled = enabled, shape = PillShape, border = null,
        container = if (live) MagColors.Live else MagColors.overlay(0.12f),
        modifier = modifier.heightIn(min = if (compact) 30.dp else 36.dp),
    ) {
        Row(
            Modifier.align(Alignment.Center).padding(horizontal = if (compact) 14.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 14.dp else 17.dp))
            Text(
                text.uppercase(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MagType.Section.copy(fontSize = if (compact) 15.sp else 17.sp, lineHeight = 18.sp, letterSpacing = 0.03.em, fontWeight = FontWeight.Bold),
                color = if (enabled) MagColors.TextPrimary else MagColors.Mute, modifier = Modifier.readsAs(text),
            )
        }
    }
}

/** Round icon button (player transport). */
@Composable
fun MagIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 42.dp) {
    MagFocusSurface(onClick = onClick, shape = PillShape, border = null, container = MagColors.overlay(0.09f), modifier = modifier.size(size).semantics { this.contentDescription = contentDescription }) {
        Icon(icon, contentDescription = null, modifier = Modifier.align(Alignment.Center).size(size * 0.45f))
    }
}

/** Filter chip; the selected one carries an amber underline. */
@Composable
fun MagChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    MagFocusSurface(onClick = onClick, shape = PillShape, border = null, container = MagColors.overlay(0.07f), modifier = modifier.height(28.dp)) {
        Row(
            Modifier.align(Alignment.Center).padding(horizontal = 14.dp).drawBehind {
                if (selected) drawRoundRect(MagColors.Sky, topLeft = Offset(0f, size.height + 4.dp.toPx()), size = androidx.compose.ui.geometry.Size(size.width, 2.dp.toPx()), cornerRadius = CornerRadius(1.dp.toPx()))
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.TextPrimary, maxLines = 1)
        }
    }
}

/** A team for a card: its abbreviation and the provider's crest, when there is one. */
@androidx.compose.runtime.Immutable
data class CardCrest(val abbreviation: String, val logoUrl: String?)

/**
 * 220×124 dp landscape card on a quiet dark surface. What fills it, in order: [imageUrl] (programme or title
 * artwork, cropped to fill), the two teams' [crests] for a game, the channel's [logoUrl], or the name's
 * initials. No made-up colours: the picture comes from the guide, the sports provider or the playlist.
 */
@Composable
fun WideCard(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    live: Boolean = false,
    source: String? = null,
    progress: Float? = null,
    onLongClick: (() -> Unit)? = null,
    logoUrl: String? = null,
    crests: Pair<CardCrest, CardCrest>? = null,
) {
    val wideW = shelfCardWidth(ShelfCard.WIDE, 220.dp)
    var imageFailed by remember(imageUrl) { mutableStateOf(false) }
    var logoFailed by remember(logoUrl) { mutableStateOf(false) }
    val art = imageUrl?.takeIf { it.isNotBlank() && !imageFailed }
    MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, onLongClick = onLongClick, containerBrush = if (art == null) CardSurface else null, border = null, modifier = modifier.width(wideW).height(ShelfSizing.height(ShelfCard.WIDE, wideW))) {
        if (art != null) {
            AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().artworkFocusDim(), onError = { imageFailed = true })
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.scrim(0.85f)))))
            // The channel stays recognisable on programme artwork.
            if (!logoUrl.isNullOrBlank() && !logoFailed) Box(
                Modifier.align(Alignment.TopEnd).padding(top = if (source != null) 26.dp else 7.dp, end = 7.dp).size(width = 46.dp, height = 26.dp)
                    .clip(RoundedCornerShape(2.dp)).background(MagColors.panel(0.7f)).padding(3.dp),
            ) { AsyncImage(model = logoUrl, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(), onError = { logoFailed = true }) }
        }
        if (art == null && crests != null) {
            // A game: the two logos are the card. They take all the height above the text (up to 64 dp), square, with
            // nothing behind them; LIVE and the channel move down beside the details so the badge row's height goes
            // to the logos instead.
            Column(Modifier.fillMaxSize().padding(9.dp)) {
                Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TeamCrest(crests.first.abbreviation, crests.first.logoUrl, size = 64.dp, neutral = true)
                    Text("v", style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
                    TeamCrest(crests.second.abbreviation, crests.second.logoUrl, size = 64.dp, neutral = true)
                }
                Text(title, style = MaterialTheme.typography.titleMedium, color = if (LocalMagFocused.current) MagColors.FocusText else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val details = listOfNotNull(source, subtitle).metaLine().ifEmpty { null }
                if (live || details != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (live) LiveBadge()
                    if (details != null) Text(details, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = if (LocalMagFocused.current) MagColors.FocusMute else MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (progress != null) ProgressLine(progress, Modifier.padding(top = 5.dp), color = MagColors.Sky, height = 2.dp)
            }
        } else if (art == null) {
            // No artwork: badges on top, the logo / initials in whatever room is left, then the text. A column,
            // so the logo can never run under a two-line title on a short card (it shrinks, or goes, instead).
            Column(Modifier.fillMaxSize().padding(9.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    if (live) LiveBadge()
                    Spacer(Modifier.weight(1f))
                    if (source != null) SourceBadge(source)
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
                    when {
                        !logoUrl.isNullOrBlank() && !logoFailed ->
                            AsyncImage(model = logoUrl, contentDescription = null, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                                modifier = Modifier.fillMaxHeight().widthIn(max = 120.dp).heightIn(max = 46.dp), onError = { logoFailed = true })
                        else -> Text(logoLetters(title), style = MagType.Score.copy(fontSize = 22.sp), color = MagColors.overlay(0.25f), maxLines = 1)
                    }
                }
                Text(title, style = MaterialTheme.typography.titleMedium, color = if (LocalMagFocused.current) MagColors.FocusText else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = if (LocalMagFocused.current) MagColors.FocusMute else MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress != null) ProgressLine(progress, Modifier.padding(top = 5.dp), color = MagColors.Sky, height = 2.dp)
            }
        } else Column(Modifier.fillMaxSize().padding(9.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth()) {
                if (live) LiveBadge()
                Spacer(Modifier.weight(1f))
                if (source != null) SourceBadge(source)
            }
            Column {
                // Over artwork the focus fill is hidden, so the text stays light whatever the theme's focus style.
                Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress != null) ProgressLine(progress, Modifier.padding(top = 5.dp), color = MagColors.Sky, height = 2.5.dp)
            }
        }
    }
}

/** The quiet surface of a card without artwork. */
private val CardSurface: Brush get() = Brush.linearGradient(listOf(MagColors.S2, Contrast.over(MagColors.AccentDeep.copy(alpha = 0.22f), MagColors.S1)))

/** 120×175 dp portrait poster: artwork or gradient, source label, condensed uppercase title. */
@Composable
fun PosterCard(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    source: String? = null,
    onLongClick: (() -> Unit)? = null,
    art: com.magstrem.core.model.PosterRef? = null,
) {
    val posterW = shelfCardWidth(ShelfCard.POSTER, 120.dp)
    val model = rememberPosterModel(imageUrl, art)
    MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, onLongClick = onLongClick, containerBrush = if (imageUrl == null) MagColors.artBrush(title) else null, border = null, modifier = modifier.width(posterW).height(ShelfSizing.height(ShelfCard.POSTER, posterW))) {
        if (imageUrl != null) {
            AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().artworkFocusDim())
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to MagColors.scrim(0.9f))))
        }
        if (source != null) SourceBadge(source, Modifier.align(Alignment.TopEnd).padding(7.dp))
        // Artwork speaks for itself; focus reveals the title over it. Light text: the focus fill is under the artwork.
        val onArt = imageUrl != null
        if (!onArt || LocalMagHasFocus.current) Column(Modifier.align(Alignment.BottomStart).padding(9.dp)) {
            val dark = !onArt && LocalMagFocused.current
            Text(title, style = MagType.Section.copy(fontSize = 19.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold), color = if (dark) MagColors.FocusText else Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = if (dark) MagColors.FocusMute else Color.White.copy(alpha = 0.85f), maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/**
 * Head-to-head stat: home value, label, away value, and a split bar (amber home, blue away). Values that are
 * not numbers still show; the bar is drawn only when both sides parse.
 */
@Composable
fun StatComparison(label: String, home: String, away: String, modifier: Modifier = Modifier, homeShare: Float? = null) {
    Column(modifier.padding(vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 3.5.dp)) {
            Text(home, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.Text)
            Text(label, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.Text, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(away, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.Text)
        }
        val share = homeShare ?: shareOf(home, away)
        Row(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(MagColors.overlay(0.25f))) {
            if (share != null) {
                if (share > 0f) Box(Modifier.weight(share).fillMaxSize().background(MagColors.Amber))
                if (share < 1f) Box(Modifier.weight(1f - share).fillMaxSize().background(MagColors.Blue))
            }
        }
    }
}

/** Home share of two displayed values ("54%", "11", "3-12", "1.42"); null when they are not comparable. */
fun shareOf(home: String, away: String): Float? {
    fun num(s: String): Double? = s.trim().removeSuffix("%").let { t -> t.toDoubleOrNull() ?: t.substringBefore('-').toDoubleOrNull()?.takeIf { t.contains('-') } }
    val h = num(home) ?: return null
    val a = num(away) ?: return null
    if (h < 0 || a < 0) return null
    return if (h + a == 0.0) 0.5f else (h / (h + a)).toFloat()
}

/**
 * D-pad friendly text field: focus shows the amber ring, OK opens the system IME.
 * Secrets use [isPassword] so they are never rendered in clear text.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isPassword: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    /** Off for keys and addresses: no autocorrect, no capitals, no suggestions learnt from what is typed. */
    secretInput: Boolean = false,
    /**
     * Type with the remote: OK opens [DpadKeyboard] under the field instead of the TV's keyboard (which never opens
     * unless the viewer picks "TV keyboard" on it). The layout follows the field: address, password or text.
     */
    onScreenKeyboard: Boolean = false,
) {
    var useSystemKeyboard by remember { mutableStateOf(false) }
    if (onScreenKeyboard && !useSystemKeyboard) {
        var open by remember { mutableStateOf(false) }
        var opened by remember { mutableStateOf(false) }
        var revealed by remember { mutableStateOf(false) }
        val fieldFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(open) { if (!open && opened) fieldFocus.requestWhenReady() }
        val layout = when {
            isPassword -> KeyboardLayout.PASSWORD
            keyboardType == KeyboardType.Uri -> KeyboardLayout.URL
            else -> KeyboardLayout.TEXT
        }
        val context = androidx.compose.ui.platform.LocalContext.current
        // Typed text and Paste from a keyboard or a phone app land here too, with the cursor on the field or its keys.
        Column(modifier.typedInput(value, onValueChange)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MagColors.Mute, modifier = Modifier.padding(bottom = 5.dp))
            DpadFieldBox(
                value, onValueChange, label, placeholder, masked = isPassword && !revealed, open = open,
                onOpen = { open = true; opened = true }, modifier = Modifier.focusRequester(fieldFocus),
            )
            if (open) DpadKeyboard(
                value, onValueChange, layout,
                onDone = { open = false; onImeAction() }, onClose = { open = false },
                modifier = Modifier.padding(top = 8.dp),
                onSystemKeyboard = { open = false; useSystemKeyboard = true },
                // Secret entry screens have their own timed reveal; the keyboard does not add a second one.
                onReveal = if (secretInput) null else ({ revealed = !revealed }), revealed = revealed,
                // Checked as the keyboard opens without reading the clipboard; it is read only when Paste is pressed.
                onPaste = if (remember { TypedInput.hasClipText(context) }) ({
                    onValueChange(TypedInput.apply(value, TypedEdit.Paste, { TypedInput.clipboard(context) }))
                }) else null,
            )
        }
        return
    }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(3.dp)
    // Switched from the on-screen keyboard: the text box takes focus so the TV's keyboard comes up.
    val systemFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    if (onScreenKeyboard) LaunchedEffect(Unit) { systemFocus.requestWhenReady() }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MagColors.Mute, modifier = Modifier.padding(bottom = 5.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MagColors.Text),
            cursorBrush = SolidColor(MagColors.Sky),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (isPassword) KeyboardType.Password else keyboardType, imeAction = imeAction,
                capitalization = if (secretInput) androidx.compose.ui.text.input.KeyboardCapitalization.None else KeyboardOptions.Default.capitalization,
                autoCorrectEnabled = if (secretInput) false else null,
            ),
            keyboardActions = KeyboardActions(onAny = { onImeAction() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(systemFocus)
                .onFocusChanged { focused = it.isFocused }
                .clip(shape)
                .background(if (focused) MagColors.S2 else MagColors.Veil)
                .border(if (focused) 2.dp else 1.dp, if (focused) MagColors.Sky else MagColors.VeilLine, shape)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .semantics { contentDescription = label },
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = MagColors.Mute.copy(alpha = 0.7f))
                    inner()
                }
            },
        )
    }
}

/**
 * Settings screens provide true: rows read from across the room (bigger title, value and description, taller rows),
 * and the focused row shows its whole description instead of two lines.
 */
val LocalLargeRows = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Row text styles: the settings size when [LocalLargeRows] is on, the compact size elsewhere (guide, sports panels). */
internal object RowText {
    @Composable fun title(): androidx.compose.ui.text.TextStyle = if (LocalLargeRows.current) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge.copy(fontSize = 12.5.sp)
    @Composable fun subtitle(): androidx.compose.ui.text.TextStyle = if (LocalLargeRows.current) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall
    @Composable fun value(): androidx.compose.ui.text.TextStyle = if (LocalLargeRows.current) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp)
}

/** Settings row: label on the left, value (or a trailing control) on the right. */
@Composable
fun SettingRow(
    title: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val large = LocalLargeRows.current
    var focused by remember { mutableStateOf(false) }
    MagFocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }, shape = RoundedCornerShape(if (large) 4.dp else 3.dp), border = null, focusedScale = 1.02f) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = if (large) 56.dp else 36.dp).padding(horizontal = if (large) 16.dp else 10.dp, vertical = if (large) 11.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (large) 3.dp else 0.dp)) {
                Text(title, style = RowText.title(), color = MagColors.TextPrimary)
                // In settings the focused row explains itself in full; other rows keep to two lines.
                if (subtitle != null) Text(subtitle, style = RowText.subtitle(), color = MagColors.TextSecondary, maxLines = if (large && focused) 8 else 2, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) Text(value, style = RowText.value(), color = if (large) MagColors.TextPrimary else MagColors.TextSecondary, modifier = Modifier.padding(start = if (large) 16.dp else 8.dp))
            trailing?.invoke(this)
        }
    }
}

/** On/off switch drawn in the reference style (green when on). */
@Composable
fun MagSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val large = LocalLargeRows.current
    Box(modifier.padding(start = if (large) 16.dp else 10.dp).width(if (large) 44.dp else 32.dp).height(if (large) 24.dp else 17.dp).clip(PillShape).background(if (checked) MagColors.Ok else MagColors.overlay(0.3f))) {
        Box(Modifier.align(if (checked) Alignment.CenterEnd else Alignment.CenterStart).padding(if (large) 3.dp else 2.dp).size(if (large) 18.dp else 13.dp).clip(RoundedCornerShape(1.dp)).background(Color.White))
    }
}

/** Settings row with a switch. */
@Composable
fun SwitchRow(title: String, checked: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, value: String? = null) {
    SettingRow(title = title, value = value, subtitle = subtitle, onClick = { onToggle(!checked) }, modifier = modifier) { MagSwitch(checked) }
}

/**
 * A setting with a range: Left and Right step the value while the row has the cursor (Up and Down leave it, as on
 * every row). The track shows where the value sits in its range.
 */
@Composable
fun SliderRow(
    title: String,
    valueLabel: String,
    fraction: Float,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val accent = LocalMagAccent.current.color
    var focused by remember { mutableStateOf(false) }
    MagFocusSurface(
        onClick = {},
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }.onPreviewKeyEvent { e ->
            if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                androidx.compose.ui.input.key.Key.DirectionLeft -> { onStep(-1); true }
                androidx.compose.ui.input.key.Key.DirectionRight -> { onStep(1); true }
                else -> false
            }
        },
        shape = RoundedCornerShape(if (LocalLargeRows.current) 4.dp else 3.dp), border = null, focusedScale = 1.02f,
    ) {
        val large = LocalLargeRows.current
        Column(Modifier.fillMaxWidth().padding(horizontal = if (large) 16.dp else 10.dp, vertical = if (large) 11.dp else 7.dp), verticalArrangement = Arrangement.spacedBy(if (large) 8.dp else 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (large) 3.dp else 0.dp)) {
                    Text(title, style = RowText.title(), color = MagColors.TextPrimary)
                    if (subtitle != null) Text(subtitle, style = RowText.subtitle(), color = MagColors.TextSecondary, maxLines = if (large && focused) 8 else 2, overflow = TextOverflow.Ellipsis)
                }
                Text("‹  $valueLabel  ›", style = RowText.value(), color = if (large) MagColors.TextPrimary else MagColors.TextSecondary, modifier = Modifier.padding(start = if (large) 16.dp else 8.dp))
            }
            Box(
                Modifier.fillMaxWidth().height(4.dp).drawBehind {
                    val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                    drawRoundRect(MagColors.overlay(0.2f), cornerRadius = r)
                    drawRoundRect(accent, size = androidx.compose.ui.geometry.Size(size.width * fraction.coerceIn(0f, 1f), size.height), cornerRadius = r)
                },
            )
        }
    }
}

/**
 * Requests focus once the target exists. Lazy lists compose their items during layout, a frame after the
 * effect that wants to focus them, so a single request often finds nothing and focus is silently lost.
 */
suspend fun androidx.compose.ui.focus.FocusRequester.requestWhenReady(frames: Int = 30): Boolean {
    repeat(frames) {
        androidx.compose.runtime.withFrameNanos { }
        if (runCatching { requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) }.getOrDefault(false)) return true
    }
    return false
}
