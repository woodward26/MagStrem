package com.magstrem.core.designsystem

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage

/** Standard focus treatment: 1.1× scale, accent border and soft glow. */
@Composable
fun MagFocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: RoundedCornerShape = RoundedCornerShape(14.dp),
    focusedScale: Float = 1.1f,
    content: @Composable BoxScope.() -> Unit,
) {
    val accent = LocalMagAccent.current.color
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MagColors.Surface,
            contentColor = MagColors.TextPrimary,
            focusedContainerColor = MagColors.SurfaceRaised,
            focusedContentColor = MagColors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, MagColors.GlassBorder), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, accent), shape = shape),
        ),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(elevationColor = accent.copy(alpha = 0.45f), elevation = 12.dp)),
        content = content,
    )
}

/** Frosted panel used for overlays and side sheets. */
@Composable
fun GlassPanel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(20.dp), content: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xCC1A2032), Color(0xE60B0E18))))
            .border(1.dp, MagColors.GlassBorder, shape)
            .padding(padding),
        content = content,
    )
}

/** Full-screen backdrop with a subtle ambient gradient tinted by the current accent. */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val accent = LocalMagAccent.current.color
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MagColors.Background)
            .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.10f), Color.Transparent), radius = 1400f))
            .background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.Background.copy(alpha = 0.6f)))),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleLarge, color = MagColors.TextPrimary)
}

/** Channel logo with a readable initials fallback when the image is missing or fails. */
@Composable
fun ChannelLogo(url: String?, name: String, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    var failed by remember(url) { mutableStateOf(false) }
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MagColors.SurfaceRaised),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank() || failed) {
            Text(initials(name), style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(6.dp),
                onError = { failed = true },
            )
        }
    }
}

private fun initials(name: String): String =
    name.split(' ', '-', ':', '|').filter { it.isNotBlank() && it.first().isLetterOrDigit() }.take(2)
        .joinToString("") { it.first().uppercase() }.ifEmpty { "TV" }

@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = MagColors.SurfaceRaised, textColor: Color = MagColors.TextPrimary) {
    Text(
        text = text,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 8.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelMedium,
        color = textColor,
        maxLines = 1,
    )
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier, color: Color = LocalMagAccent.current.color) {
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(color))
    }
}

/** tv-material3 has no progress indicator; a lightweight rotating arc. */
@Composable
fun LoadingSpinner(modifier: Modifier = Modifier, size: Dp = 48.dp, color: Color = LocalMagAccent.current.color) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Canvas(modifier.size(size).semantics { contentDescription = "Loading" }) {
        drawArc(color, startAngle = angle, sweepAngle = 270f, useCenter = false, style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Empty / error / info states with an optional action. */
@Composable
fun StateMessage(
    title: String,
    message: String? = null,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = MagColors.TextPrimary)
        if (message != null) Text(message, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
        if (actionLabel != null && onAction != null) {
            MagButton(actionLabel, onClick = onAction, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
fun MagButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    androidx.tv.material3.Button(onClick = onClick, modifier = modifier, enabled = enabled) {
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * D-pad friendly text field: focus shows the accent ring, OK opens the system IME.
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
) {
    var focused by remember { mutableStateOf(false) }
    val accent = LocalMagAccent.current.color
    val shape = RoundedCornerShape(12.dp)
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 6.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MagColors.TextPrimary),
            cursorBrush = SolidColor(accent),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (isPassword) KeyboardType.Password else keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(onAny = { onImeAction() }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .clip(shape)
                .background(if (focused) MagColors.SurfaceRaised else MagColors.Surface)
                .border(if (focused) 2.dp else 1.dp, if (focused) accent else MagColors.GlassBorder, shape)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .semantics { contentDescription = label },
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary.copy(alpha = 0.6f))
                    inner()
                }
            },
        )
    }
}

@Composable
fun SettingRow(title: String, value: String?, onClick: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = null) {
    MagFocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) Text(value, style = MaterialTheme.typography.bodyLarge, color = LocalMagAccent.current.color)
        }
    }
}
