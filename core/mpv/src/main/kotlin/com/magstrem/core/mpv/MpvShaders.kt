package com.magstrem.core.mpv

import android.content.Context
import android.util.Log
import com.magstrem.core.model.MpvPicture
import com.magstrem.core.model.MpvSettings
import com.magstrem.core.model.MpvUpscaler
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * The upscaler shaders (assets/mpv-shaders, from FFmpeg Forge; licences beside them): the chosen one is filled in
 * with the viewer's sharpness and written to the app's own mpv folder, and its path handed to mpv as
 * `glsl-shaders`. The enlarging passes carry a `//!WHEN` that keeps them off unless the picture is being enlarged;
 * FSR's RCAS sharpening and Anime4K's de-ring / restore passes run at any size.
 */
object MpvShaders {
    private const val TAG = "MagMpv"
    private const val ASSET_DIR = "mpv-shaders"

    /** The bundled shader for [u]; null for [MpvUpscaler.OFF]. */
    fun assetName(u: MpvUpscaler): String? = when (u) {
        MpvUpscaler.OFF -> null
        MpvUpscaler.FSR -> "FSR.glsl"
        MpvUpscaler.NIS -> "NIS.glsl"
        MpvUpscaler.SGSR -> "SGSR.glsl"
        MpvUpscaler.ANIME4K -> "Anime4K.glsl"
    }

    /** Whether mpv should get a shader at all: only the GPU mode can run one. */
    fun wanted(settings: MpvSettings): Boolean = settings.picture == MpvPicture.ENHANCED && settings.upscaler != MpvUpscaler.OFF

    /**
     * [template] with its `{{...}}` values filled in for [sharpness] (0..100), using the formulas FFmpeg Forge
     * uses (FSR: RCAS stops; NIS: NVScalerUpdateConfig; SGSR: edge sharpness). Pure, so it is unit-tested.
     */
    fun render(u: MpvUpscaler, template: String, sharpness: Int): String {
        val sharp = sharpness.coerceIn(0, 100) / 100.0
        return when (u) {
            MpvUpscaler.OFF, MpvUpscaler.ANIME4K -> template
            MpvUpscaler.FSR -> template.replace("{{RCAS_STOPS}}", num(round(2.0 * (1.0 - sharp) * 10_000) / 10_000))
            MpvUpscaler.SGSR -> template.replace("{{EDGE_SHARPNESS}}", num(1.0 + sharp))
            MpvUpscaler.NIS -> {
                val sl = sharp - 0.5
                val maxS = if (sl >= 0) 1.25 else 1.75
                val minS = if (sl >= 0) 1.25 else 1.0
                val limS = if (sl >= 0) 1.25 else 1.0
                val sMin = max(0.0, 0.4 + sl * minS * 1.2)
                val sMax = 1.6 + sl * maxS * 1.8
                val lMin = max(0.1, 0.14 + sl * limS * 0.32)
                val lMax = 0.5 + sl * limS * 0.6
                template
                    .replace("{{kDetectRatio}}", num(2 * 1127.0 / 1024.0)).replace("{{kDetectThres}}", num(64.0 / 1024.0))
                    .replace("{{kMinContrastRatio}}", "2.0").replace("{{kRatioNorm}}", num(1.0 / 8.0))
                    .replace("{{kSharpStartY}}", "0.45").replace("{{kSharpScaleY}}", num(1.0 / 0.45))
                    .replace("{{kSharpStrengthMin}}", num(sMin)).replace("{{kSharpStrengthScale}}", num(sMax - sMin))
                    .replace("{{kSharpLimitMin}}", num(lMin)).replace("{{kSharpLimitScale}}", num(lMax - lMin))
            }
        }
    }

    private val PLACEHOLDER = Regex("""\{\{[A-Za-z_]\w*}}""")

    /** Template values still in [text] (a comment's "{{...}}" is not one). */
    fun unfilled(text: String): List<String> = PLACEHOLDER.findAll(text).map { it.value }.toList()

    /** A GLSL float literal whatever the TV's language ("0.5", never "0,5"), always with a decimal point. */
    internal fun num(d: Double): String {
        val s = String.format(Locale.US, "%.6f", min(max(d, -1e6), 1e6)).trimEnd('0')
        return if (s.endsWith('.')) s + "0" else s
    }

    /**
     * Writes the shader [settings] ask for into [mpvDir]/shaders and returns its path, or null when none is wanted
     * or it could not be written (mpv then plays without it). Reads assets and writes a file: call off the main thread.
     */
    fun prepare(context: Context, settings: MpvSettings, mpvDir: File): String? {
        if (!wanted(settings)) return null
        val name = assetName(settings.upscaler) ?: return null
        return try {
            val template = context.assets.open("$ASSET_DIR/$name").bufferedReader().use { it.readText() }
            val text = render(settings.upscaler, template, settings.sharpness)
            check(unfilled(text).isEmpty()) { "unfilled template value" }
            val dir = File(mpvDir, "shaders").apply { mkdirs() }
            File(dir, name).apply { writeText(text) }.absolutePath
        } catch (e: Exception) {
            Log.w(TAG, "upscaler shader not prepared: ${e.javaClass.simpleName}")
            null
        }
    }

    /** The app's mpv folder (config dir and shaders). */
    fun mpvDir(context: Context): File = File(context.filesDir, "mpv").apply { mkdirs() }
}
