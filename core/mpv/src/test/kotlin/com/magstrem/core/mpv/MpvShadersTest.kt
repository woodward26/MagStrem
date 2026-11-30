package com.magstrem.core.mpv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MpvPicture
import com.magstrem.core.model.MpvSettings
import com.magstrem.core.model.MpvUpscaler
import org.junit.Test
import java.io.File
import java.util.Locale

class MpvShadersTest {
    /** The bundled shader as shipped (unit tests run in the module folder). */
    private fun asset(u: MpvUpscaler) = File("src/main/assets/mpv-shaders/${MpvShaders.assetName(u)}").readText()

    private val upscalers = MpvUpscaler.entries - MpvUpscaler.OFF

    @Test fun `every bundled shader is complete after filling in, at any sharpness`() {
        for (u in upscalers) for (sharp in listOf(0, 37, 50, 100)) {
            val text = MpvShaders.render(u, asset(u), sharp)
            assertThat(MpvShaders.unfilled(text)).isEmpty()
            assertThat(text).contains("//!HOOK")
        }
    }

    @Test fun `placeholders are found, comments are not`() {
        assertThat(MpvShaders.unfilled("#define A {{kSharpLimitMin}} // values ({{...}})")).containsExactly("{{kSharpLimitMin}}")
        assertThat(MpvShaders.unfilled(asset(MpvUpscaler.NIS))).hasSize(10)
        assertThat(MpvShaders.unfilled(asset(MpvUpscaler.ANIME4K))).isEmpty()
    }

    @Test fun `the enlarging passes only run when the picture is enlarged`() {
        // FSR's EASU, NIS and SGSR each have one guarded scaling pass; Anime4K guards its x2 upscale passes.
        for (u in listOf(MpvUpscaler.FSR, MpvUpscaler.NIS, MpvUpscaler.SGSR)) assertThat(asset(u)).contains("//!WHEN OUTPUT.w HOOKED.w 1.0 * >")
        assertThat(asset(MpvUpscaler.ANIME4K)).contains("//!WHEN OUTPUT.w MAIN.w / 1.200 >")
    }

    @Test fun `licences travel with the shaders`() {
        val licences = File("src/main/assets/mpv-shaders/SHADER_LICENSES.txt").readText()
        assertThat(licences).contains("Advanced Micro Devices")
        assertThat(licences).contains("NVIDIA CORPORATION")
        assertThat(licences).contains("Qualcomm")
        assertThat(licences).contains("bloc97")
        for (u in upscalers) assertThat(asset(u)).containsMatch("(?i)licen[cs]e|copyright")
    }

    @Test fun `sharpness maps as FFmpeg Forge maps it`() {
        val fsr = { s: Int -> MpvShaders.render(MpvUpscaler.FSR, "#define RCAS_STOPS {{RCAS_STOPS}}", s) }
        assertThat(fsr(100)).isEqualTo("#define RCAS_STOPS 0.0") // 0 stops = most sharpening
        assertThat(fsr(0)).isEqualTo("#define RCAS_STOPS 2.0")
        assertThat(fsr(50)).isEqualTo("#define RCAS_STOPS 1.0")
        assertThat(MpvShaders.render(MpvUpscaler.SGSR, "{{EDGE_SHARPNESS}}", 50)).isEqualTo("1.5")

        // NIS at 50 %: NVScalerUpdateConfig's neutral values.
        val nis = MpvShaders.render(MpvUpscaler.NIS, asset(MpvUpscaler.NIS), 50)
        assertThat(nis).contains("#define kSharpStrengthMin 0.4\n")
        assertThat(nis).contains("#define kSharpStrengthScale 1.2\n")
        assertThat(nis).contains("#define kSharpLimitMin 0.14\n")
        assertThat(nis).contains("#define kSharpLimitScale 0.36\n")
        assertThat(nis).contains("#define kDetectRatio 2.201172\n")
    }

    @Test fun `out-of-range sharpness is clamped`() {
        val t = "{{EDGE_SHARPNESS}}"
        assertThat(MpvShaders.render(MpvUpscaler.SGSR, t, 250)).isEqualTo(MpvShaders.render(MpvUpscaler.SGSR, t, 100))
        assertThat(MpvShaders.render(MpvUpscaler.SGSR, t, -5)).isEqualTo("1.0")
    }

    @Test fun `numbers are GLSL floats whatever the TV's language`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertThat(MpvShaders.num(0.5)).isEqualTo("0.5")
            assertThat(MpvShaders.num(2.0)).isEqualTo("2.0")
            assertThat(MpvShaders.num(1.0 / 8.0)).isEqualTo("0.125")
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun `only the GPU mode with an upscaler chosen asks for a shader`() {
        assertThat(MpvShaders.wanted(MpvSettings(MpvPicture.ENHANCED, upscaler = MpvUpscaler.FSR))).isTrue()
        assertThat(MpvShaders.wanted(MpvSettings(MpvPicture.ENHANCED, upscaler = MpvUpscaler.OFF))).isFalse()
        assertThat(MpvShaders.wanted(MpvSettings(MpvPicture.DIRECT, upscaler = MpvUpscaler.NIS))).isFalse()
    }

    @Test fun `mpv gets the shader only in the GPU mode`() {
        val path = "/data/mpv/shaders/FSR.glsl"
        val enhanced = MpvConfig.startOptions(MpvSettings(MpvPicture.ENHANCED, upscaler = MpvUpscaler.FSR), emptySet(), "/data/mpv", upscalerShader = path).toMap()
        assertThat(enhanced["glsl-shaders"]).isEqualTo(path)
        val direct = MpvConfig.startOptions(MpvSettings(MpvPicture.DIRECT), emptySet(), "/data/mpv", upscalerShader = path).toMap()
        assertThat(direct).doesNotContainKey("glsl-shaders")
        val none = MpvConfig.startOptions(MpvSettings(MpvPicture.ENHANCED), emptySet(), "/data/mpv").toMap()
        assertThat(none).doesNotContainKey("glsl-shaders")
    }
}
