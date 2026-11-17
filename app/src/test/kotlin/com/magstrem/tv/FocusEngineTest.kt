package com.magstrem.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.designsystem.ActiveTheme
import com.magstrem.core.designsystem.FocusMemory
import com.magstrem.core.designsystem.LocalFocusMemory
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagStremTheme
import com.magstrem.core.designsystem.Parallax
import com.magstrem.core.designsystem.TvLazyRow
import com.magstrem.core.designsystem.focusMemory
import com.magstrem.core.designsystem.rememberFocusMemory
import com.magstrem.core.designsystem.requestWhenReady
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The focus engine on its own: leading-edge pinning, rows keeping their place, screens giving focus back,
 * the ring on the first frame, parallax only on layered art. (Lineage: Apple TV focus, Netflix rows.)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class FocusEngineTest {
    @get:Rule val compose = createComposeRule()

    private val lead = 40.dp

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun focused(): SemanticsNode =
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes().single()

    private fun SemanticsNode.label(): String {
        // The card's own text lives in a child node.
        fun walk(n: SemanticsNode): String? =
            n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.takeIf { it.isNotEmpty() }?.joinToString { t -> t.text } ?: n.children.firstNotNullOfOrNull(::walk)
        return walk(this).orEmpty()
    }

    @Composable
    private fun Row(id: String, count: Int = 20, cardWidth: Dp = 100.dp, first: FocusRequester? = null, memory: FocusMemory? = null) {
        val rowFocus = remember { FocusRequester() }
        TvLazyRow(
            anchorKey = cardWidth,
            modifier = if (memory != null) Modifier.focusMemory(memory, id, rowFocus) else Modifier,
            focusRequester = rowFocus,
            contentPadding = PaddingValues(start = lead, end = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items((0 until count).toList(), key = { "$id-$it" }) { i ->
                MagFocusSurface(onClick = {}, modifier = Modifier.width(cardWidth).height(60.dp).then(if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier)) {
                    Text("$id-$i")
                }
            }
        }
    }

    @Test fun `the focused card stays at the leading edge while the row slides, and stops at the end`() {
        val first = FocusRequester()
        compose.setContent { MagStremTheme { Row("r", count = 30, first = first) } }
        compose.runOnIdle { first.requestFocus() }
        compose.waitForIdle()
        val xs = mutableListOf<Float>()
        repeat(4) { press(Key.DirectionRight); xs += focused().boundsInRoot.center.x - focused().boundsInRoot.width / 2 }
        // Every press puts the new card in the same place: the row moved, not the cursor.
        xs.zipWithNext().forEach { (a, b) -> assertWithMessage("pinned x: $xs").that(kotlin.math.abs(a - b)).isLessThan(2f) }
        // At the end the row cannot slide further: focus walks on and nothing overscrolls past the last card.
        repeat(40) { press(Key.DirectionRight) }
        assertThat(focused().label()).isEqualTo("r-29")
        assertThat(focused().boundsInRoot.right).isAtMost(1920f)
    }

    @Test fun `a row keeps its place and its card after scrolling away and back`() {
        val first = FocusRequester()
        compose.setContent {
            MagStremTheme {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items((0 until 30).toList(), key = { "row$it" }) { r -> Row("$r", first = if (r == 0) first else null) }
                }
            }
        }
        compose.runOnIdle { first.requestFocus() }
        compose.waitForIdle()
        repeat(5) { press(Key.DirectionRight) }
        assertThat(focused().label()).isEqualTo("0-5")
        val x = focused().boundsInRoot.left
        repeat(14) { press(Key.DirectionDown) } // far enough for row 0 to leave composition
        assertThat(focused().label()).startsWith("14-")
        repeat(14) { press(Key.DirectionUp) }
        assertThat(focused().label()).isEqualTo("0-5")
        assertThat(kotlin.math.abs(focused().boundsInRoot.left - x)).isAtMost(3f)
    }

    @Test fun `changing card size keeps the focused card at the leading edge`() {
        val first = FocusRequester()
        var width by mutableStateOf(150.dp) // four up
        compose.setContent { MagStremTheme { Row("d", count = 20, cardWidth = width, first = first) } }
        compose.runOnIdle { first.requestFocus() }
        compose.waitForIdle()
        repeat(6) { press(Key.DirectionRight) }
        val before = focused().boundsInRoot
        assertThat(focused().label()).isEqualTo("d-6")
        width = 100.dp // six up
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300); compose.waitForIdle()
        val after = focused().boundsInRoot
        assertThat(focused().label()).isEqualTo("d-6")
        assertWithMessage("after resize: $before -> $after").that(kotlin.math.abs(after.left - before.left)).isLessThan(8f)
        // Still pinned on the denser row.
        press(Key.DirectionRight)
        compose.mainClock.advanceTimeBy(300); compose.waitForIdle()
        val next = focused().boundsInRoot
        assertWithMessage("next: $next after: $after").that(kotlin.math.abs(next.left - after.left)).isLessThan(8f)
    }

    @Test fun `a screen gives focus back to the row it was left on`() {
        var screen by mutableStateOf("A")
        compose.setContent {
            MagStremTheme {
                val holder = rememberSaveableStateHolder()
                holder.SaveableStateProvider(screen) {
                    if (screen == "A") {
                        val memory = rememberFocusMemory()
                        val first = remember { FocusRequester() }
                        // The screen's default focus (first row) waits while a remembered row takes focus back.
                        LaunchedEffect(Unit) { if (!memory.pending()) first.requestWhenReady() }
                        androidx.compose.runtime.CompositionLocalProvider(LocalFocusMemory provides memory) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row("top", first = first, memory = memory)
                                Row("second", memory = memory)
                            }
                        }
                    } else {
                        val f = remember { FocusRequester() }
                        LaunchedEffect(Unit) { f.requestWhenReady() }
                        MagFocusSurface(onClick = {}, modifier = Modifier.size(100.dp).focusRequester(f)) { Text("details") }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertThat(focused().label()).isEqualTo("top-0")
        press(Key.DirectionDown)
        repeat(3) { press(Key.DirectionRight) }
        assertThat(focused().label()).isEqualTo("second-3")
        screen = "B"; compose.waitForIdle()
        assertThat(focused().label()).isEqualTo("details")
        screen = "A"; compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
        assertThat(focused().label()).isEqualTo("second-3")
    }

    @Test fun `the focus ring is drawn on the first frame focus arrives`() {
        val f = FocusRequester()
        compose.setContent {
            MagStremTheme {
                MagFocusSurface(onClick = {}, border = null, modifier = Modifier.size(120.dp, 70.dp).testTag("card").focusRequester(f)) {}
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { f.requestFocus() }
        compose.mainClock.advanceTimeByFrame()
        val img = compose.onRoot().captureToImage().asAndroidBitmap()
        val b = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        // Across the left edge at mid-height (the card is already starting to grow): some pixel is the ring's colour
        // at full strength, not a fade towards it.
        val ring = ActiveTheme.tokens.focusRing.toArgb()
        fun ch(c: Int, s: Int) = (c shr s) and 0xFF
        fun close(c: Int) = listOf(16, 8, 0).all { s -> kotlin.math.abs(ch(c, s) - ch(ring, s)) <= 40 }
        val y = b.center.y.toInt()
        val xs = ((b.left.toInt() - 6).coerceAtLeast(0)..(b.left.toInt() + 8))
        assertWithMessage("ring colour on the first frame along x=$xs: " + xs.joinToString { "%06X".format(img.getPixel(it, y) and 0xFFFFFF) })
            .that(xs.any { close(img.getPixel(it, y)) }).isTrue()
        compose.mainClock.autoAdvance = true
    }

    @Test fun `parallax only for art with two real layers and only when switched on`() {
        assertThat(Parallax.applies(enabled = true, layers = Parallax.layersOf("poster.jpg", null))).isFalse()
        assertThat(Parallax.applies(enabled = true, layers = Parallax.layersOf("poster.jpg", "logo.png"))).isTrue()
        assertThat(Parallax.applies(enabled = false, layers = 2)).isFalse()
        assertThat((Parallax.Front + Parallax.Back).value).isAtMost(9f) // stays subtle: under 8 dp of relative movement
        assertThat(Parallax.Front.value).isAtMost(8f)
    }
}
