package com.magstrem.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Thin outline icons on a 24×24 grid (1.7 stroke), matching the navigation reference. */
object MagIcons {
    private fun outline(name: String, vararg paths: String, filled: List<String> = emptyList()): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach {
                addPath(PathParser().parsePathString(it).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 1.7f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            }
            filled.forEach { addPath(PathParser().parsePathString(it).toNodes(), fill = SolidColor(Color.White)) }
        }.build()

    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx + r} ${cy}a$r $r 0 1 1 ${-2 * r} 0a$r $r 0 1 1 ${2 * r} 0z"
    private fun rect(x: Float, y: Float, w: Float, h: Float, rx: Float) =
        "M${x + rx} ${y}h${w - 2 * rx}a$rx $rx 0 0 1 $rx ${rx}v${h - 2 * rx}a$rx $rx 0 0 1 ${-rx} ${rx}h${-(w - 2 * rx)}a$rx $rx 0 0 1 ${-rx} ${-rx}v${-(h - 2 * rx)}a$rx $rx 0 0 1 $rx ${-rx}z"

    val Home = outline("home", "M3 11l9-8 9 8v10h-6v-6H9v6H3z")
    val Guide = outline("guide", rect(3f, 4f, 18f, 16f, 2f), "M3 10h18M9 10v10")
    val Sports = outline("sports", circle(12f, 12f, 9f), "M12 3c3 3 3 15 0 18M3 12h18")
    val MultiView = outline("multiview", rect(3f, 3f, 8f, 8f, 1f), rect(13f, 3f, 8f, 8f, 1f), rect(3f, 13f, 8f, 8f, 1f), rect(13f, 13f, 8f, 8f, 1f))
    val OnDemand = outline("ondemand", rect(3f, 4f, 18f, 16f, 2f), "M10 9l5 3-5 3z")
    val Recordings = outline("recordings", circle(12f, 12f, 8f), filled = listOf(circle(12f, 12f, 3f)))
    val Settings = outline("settings", circle(12f, 12f, 3f), "M12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2")
    val Mic = outline("mic", rect(9f, 3f, 6f, 11f, 3f), "M5 11a7 7 0 0 0 14 0M12 18v3")
    val Search = outline("search", circle(11f, 11f, 7f), "M20 20l-4-4")
    val Channels = outline("channels", "M8 6h13M8 12h13M8 18h13M3.5 6h.01M3.5 12h.01M3.5 18h.01")
    val Lock = outline("lock", rect(5f, 11f, 14f, 10f, 2f), "M8 11V7a4 4 0 0 1 8 0v4")
    val Play = outline("play", filled = listOf("M7 4.5v15l12.5-7.5z"))
    val News = outline("news", rect(3f, 4f, 15f, 16f, 1.5f), "M18 8h3v10a2 2 0 0 1-2 2h-1M7 8h7M7 12h7M7 16h4")
    /** A TV set on its stand: the TV Shows tab. */
    val TvShows = outline("tvshows", rect(3f, 4f, 18f, 13f, 2f), "M8 21h8M12 17v4")
    val Film = outline("film", rect(3f, 4f, 18f, 16f, 2f), "M7 4v16M17 4v16M3 9h4M3 15h4M17 9h4M17 15h4")
    val Kids = outline("kids", circle(12f, 12f, 9f), "M8.5 14.5c1.8 2 5.2 2 7 0", filled = listOf(circle(9f, 10f, 1.1f), circle(15f, 10f, 1.1f)))
    val Music = outline("music", "M9 18V5l11-2v13", circle(6.5f, 18f, 2.5f), circle(17.5f, 16f, 2.5f))
    val Globe = outline("globe", circle(12f, 12f, 9f), "M3 12h18M12 3c3 3.2 3 14.8 0 18M12 3c-3 3.2-3 14.8 0 18")
    val Heart = outline("heart", "M12 20s-7.5-4.6-7.5-10.2A4.3 4.3 0 0 1 12 7.2a4.3 4.3 0 0 1 7.5 2.6C19.5 15.4 12 20 12 20z")
    val History = outline("history", "M3.5 12a8.5 8.5 0 1 0 2.6-6.1M3.5 4.5v4h4M12 7.5V12l3 2")
    val Star = outline("star", "M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9 6.8 19.6l1-5.8L3.5 9.7l5.9-.9z")
    val Info = outline("info", circle(12f, 12f, 9f), "M12 11v6M12 7.5h.01")
    val Plus = outline("plus", "M12 5v14M5 12h14")
    val Check = outline("check", "M5 12.5l4.5 4.5L19 7")
    /** A power symbol: Exit in the side menu. */
    val Power = outline("power", "M12 3v8", "M7.05 6.05a7 7 0 1 0 9.9 0")
    val Pause = outline("pause", filled = listOf("M6 5h4v14H6zM14 5h4v14h-4z"))
    val Back10 = outline("back10", "M3 12a9 9 0 1 0 9-9H8M8 0v6H2")
    val Forward10 = outline("fwd10", "M21 12a9 9 0 1 1-9-9h4M16 0v6h6")
    val Restart = outline("restart", "M4 12a8 8 0 1 0 2.3-5.7M4 4v4h4")
    val Record = outline("record", filled = listOf(circle(12f, 12f, 5f)))
    val Profile = outline("profile", circle(12f, 8f, 4f), "M4 21c1.5-4 4.5-6 8-6s6.5 2 8 6")
    /** A reminder is set (guide cells). */
    val Bell = outline("bell", "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 2h-15z", "M10 20.5a2 2 0 0 0 4 0")
    /** This window has the sound (MultiView). */
    val Speaker = outline("speaker", "M4 9.5h3.5L12 5.5v13l-4.5-4H4z", "M15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11")
    /** The next episode. */
    val Next = outline("next", "M18.5 5.5v13", filled = listOf("M5 5v14l10.5-7z"))
    val Subtitles = outline("subtitles", rect(3f, 5f, 18f, 14f, 2.5f), "M10.7 10.4a2.2 2.2 0 1 0 0 3.2", "M17.2 10.4a2.2 2.2 0 1 0 0 3.2")
    val ChevronRight = outline("chevron_right", "M9.5 5.5l6.5 6.5-6.5 6.5")
}
