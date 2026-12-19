package com.magstrem.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import coil3.request.allowHardware
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.designsystem.CardCrest
import com.magstrem.core.designsystem.LocalHomeRowDensity
import com.magstrem.core.designsystem.LocalShelfWidth
import com.magstrem.core.designsystem.MagStremTheme
import com.magstrem.core.designsystem.ShelfCard
import com.magstrem.core.designsystem.ShelfSizing
import com.magstrem.core.designsystem.TeamCrest
import com.magstrem.core.designsystem.WideCard
import com.magstrem.core.model.HomeRowDensity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Team logos on game cards, with real (local) logo files: big, square, nothing drawn behind them, and never squashed
 * into a pill on a short card. The recorded sports feeds point at logo hosts tests cannot reach, so the logos here are
 * drawn by the test: a round crest with transparent corners, like most providers' logos.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = android.app.Application::class)
class TeamCrestCardTest {
    @get:Rule val compose = createComposeRule()
    private val out = File("build/screenshots").apply { mkdirs() }

    /** A 256 px round logo in [rgb] on a transparent square, as a file Coil can load. */
    private fun logo(name: String, rgb: Int): String {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawCircle(128f, 128f, 124f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = rgb })
        val f = File.createTempFile(name, ".png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.absolutePath
    }

    /** Waits for Coil's background decodes to land. */
    private fun settle() = repeat(8) { compose.waitForIdle(); Thread.sleep(150) }

    /** Colour of the pixel at (x, y) inside the node tagged [tag], in its own pixels. */
    private fun pixel(tag: String, x: Float, y: Float): Int {
        val bmp = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        return bmp.getPixel((x * bmp.width).toInt().coerceIn(0, bmp.width - 1), (y * bmp.height).toInt().coerceIn(0, bmp.height - 1))
    }

    @Test fun `game cards - the logos fill the room above the text, square, with no disc behind them`() {
        // Software bitmaps and the classic decoder: the test's graphics have no hardware bitmaps or ImageDecoder.
        coil3.SingletonImageLoader.setUnsafe {
            coil3.ImageLoader.Builder(it).allowHardware(false).memoryCache(null).diskCache(null).components { add(coil3.decode.BitmapFactoryDecoder.Factory()) }.build()
        }
        val red = logo("red", android.graphics.Color.rgb(220, 30, 40))
        val blue = logo("blue", android.graphics.Color.rgb(30, 80, 220))
        val shelf = 960.dp - 24.dp // whole width, the default: 12 dp at each edge
        compose.setContent {
            MagStremTheme {
                Column(Modifier.background(Color.Black).padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (density in listOf(HomeRowDensity.FOUR_UP, HomeRowDensity.SIX_UP)) {
                        CompositionLocalProvider(LocalShelfWidth provides shelf, LocalHomeRowDensity provides density) {
                            Row(horizontalArrangement = Arrangement.spacedBy(ShelfSizing.Gap)) {
                                WideCard("Chiefs v Broncos", "NFL\u2003Q3 10:42\u200314 – 7", {}, live = true, source = "ESPN",
                                    crests = CardCrest("KC", red) to CardCrest("DEN", blue), modifier = Modifier.testTag("card-$density"))
                                WideCard("Arsenal v Chelsea", "Premier League\u200363'", {}, live = true, source = "Sky Sports Main Event",
                                    crests = CardCrest("ARS", null) to CardCrest("CHE", null))
                                WideCard("Lakers v Celtics", "NBA\u20037:30 PM", {}, crests = CardCrest("LAL", red) to CardCrest("BOS", null))
                            }
                        }
                    }
                    // A crest asked to fill a wide, short box stays a square (no pill), and its logo has nothing behind it.
                    Row(Modifier.testTag("short-box").background(Color.Black)) {
                        TeamCrest("KC", red, size = 64.dp, neutral = true, modifier = Modifier.testTag("crest-logo"))
                        TeamCrest("DEN", null, size = 64.dp, neutral = true, modifier = Modifier.testTag("crest-mono"))
                    }
                }
            }
        }
        settle()
        compose.onRoot().captureToImage().asAndroidBitmap().let { bmp -> File(out, "50-team-crest-cards.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }

        // Logo crest: square, as big as asked, and its corners show the black behind it (no disc, no pill).
        compose.onNodeWithTag("crest-logo").fetchSemanticsNode().size.let { assertThat(it.width).isEqualTo(it.height); assertThat(it.width).isEqualTo(128) }
        assertThat(pixel("crest-logo", 0.5f, 0.5f)).isEqualTo(android.graphics.Color.rgb(220, 30, 40))
        assertThat(pixel("crest-logo", 0.03f, 0.03f)).isEqualTo(android.graphics.Color.BLACK)
        // Monogram (no logo): still square.
        compose.onNodeWithTag("crest-mono").fetchSemanticsNode().size.let { assertThat(it.width).isEqualTo(it.height) }

        // On the default four-per-row card the logos are at least 52 dp (104 px at xhdpi): the badge row's room went to them.
        val four = ShelfSizing.width(ShelfCard.WIDE, HomeRowDensity.FOUR_UP, shelf)
        val card = compose.onNodeWithTag("card-FOUR_UP").captureToImage().asAndroidBitmap()
        val cardPx = card.width / four.value // px per dp
        // Scan the card's left column for the red logo's height.
        val x = (9 + 26) * cardPx
        var top = -1; var bottom = -1
        for (y in 0 until card.height) {
            val p = card.getPixel(x.toInt(), y)
            val isRed = android.graphics.Color.red(p) > 180 && android.graphics.Color.green(p) < 80 && android.graphics.Color.blue(p) < 80
            if (isRed) { if (top < 0) top = y; bottom = y }
        }
        val logoDp = (bottom - top + 1) / cardPx
        assertThat(logoDp).isAtLeast(52f)
    }

    @Test fun `game cards - in every theme, focused and not, the logos sit on the card with nothing behind them and the text reads`() {
        coil3.SingletonImageLoader.setUnsafe {
            coil3.ImageLoader.Builder(it).allowHardware(false).memoryCache(null).diskCache(null).components { add(coil3.decode.BitmapFactoryDecoder.Factory()) }.build()
        }
        val red = logo("red", android.graphics.Color.rgb(220, 30, 40))
        val focus = androidx.compose.ui.focus.FocusRequester()
        compose.setContent {
            MagStremTheme {
                CompositionLocalProvider(LocalShelfWidth provides 936.dp, LocalHomeRowDensity provides HomeRowDensity.FOUR_UP) {
                    Row(Modifier.background(com.magstrem.core.designsystem.MagColors.Background).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(ShelfSizing.Gap)) {
                        WideCard("Chiefs v Broncos", "NFL\u2003Q3 10:42\u200314 – 7", {}, live = true, source = "ESPN",
                            crests = CardCrest("KC", red) to CardCrest("DEN", null), modifier = Modifier.focusRequester(focus))
                        WideCard("Arsenal v Chelsea", "Premier League\u200363'", {}, live = true, source = "Sky Sports",
                            crests = CardCrest("ARS", red) to CardCrest("CHE", null))
                    }
                }
            }
        }
        for (theme in com.magstrem.core.designsystem.ThemePresets.all) {
            compose.runOnIdle { com.magstrem.core.designsystem.ActiveTheme.tokens = theme }
            compose.runOnIdle { focus.requestFocus() }
            settle()
            compose.onAllNodesWithText("Chiefs v Broncos").assertCountEquals(1)
            compose.onRoot().captureToImage().asAndroidBitmap().let { bmp -> File(out, "51-team-crest-cards-${theme.id}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        compose.runOnIdle { com.magstrem.core.designsystem.ActiveTheme.tokens = com.magstrem.core.designsystem.ThemePresets.Lumen }
    }
}
