package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow

/** One bundled component and the licence it ships under (licence text from assets/licenses). */
internal data class Notice(val name: String, val detail: String, val asset: String?)

internal val NOTICES = listOf(
    Notice("MagStrem AI", "GNU GPL v3.0. Free software: you may redistribute and modify it under the GPL. The complete source code must be offered by whoever distributes this app.", "GPL-3.0.txt"),
    Notice("NextLib media3ext 1.11.1-0.17.0 (Anil Kumar Beesetti)", "GNU GPL v3.0. Connects FFmpeg decoders to Media3.", "GPL-3.0.txt"),
    Notice("FFmpeg 9.0.1 (libavcodec, libavutil, libswresample, libswscale)", "GNU LGPL v3.0 or later (built with --enable-version3, without GPL-only parts). Shipped as separate shared libraries; source at ffmpeg.org.", "LGPL-3.0.txt"),
    Notice("mpv media player (mpv authors), via libmpv-android 1.0.0 (Jarne Demeulemeester)", "mpv: GNU GPL v2.0 or later; libmpv-android wrapper: MIT License. Used for films and series when \"mpv\" is chosen as the player. Source: mpv.io and github.com/jarnedemeulemeester/libmpv-android.", "GPL-3.0.txt"),
    Notice("FFmpeg 8 as built for mpv (renamed libmvcodec, libmvformat, libmvutil, ...)", "Built with --enable-gpl --enable-version3: GNU GPL v3.0. A separate copy from the FFmpeg above, used only by mpv. Source at ffmpeg.org.", "GPL-3.0.txt"),
    Notice("Inside mpv: libass, FreeType, FriBidi, HarfBuzz, mbed TLS, libxml2", "libass: ISC; FreeType: FreeType License; FriBidi: GNU LGPL v2.1; HarfBuzz: MIT; mbed TLS: Apache 2.0; libxml2: MIT.", null),
    Notice("Upscaler shaders from FFmpeg Forge 3.0.1.1 (github.com/Aaronstanley78/FFmpeg-Forge-Desktop)", "GNU GPL v3.0. Ports of AMD FidelityFX Super Resolution 1.0 (MIT, © 2021 Advanced Micro Devices), NVIDIA Image Scaling 1.0.3 (MIT, © 2022 NVIDIA), Snapdragon Game Super Resolution 1 (BSD-3-Clause, © 2023-2025 Qualcomm Innovation Center) and Anime4K v4.0 (MIT, © 2019-2021 bloc97). Used by mpv's Upscaler setting.", "shaders-MIT-BSD.txt"),
    Notice("dav1d AV1 decoder", "Copyright © 2018-2025, VideoLAN and dav1d authors. BSD 2-Clause.", "dav1d-BSD-2-Clause.txt"),
    Notice("Plus Jakarta Sans typeface (The Plus Jakarta Sans Project Authors)", "SIL Open Font License 1.1.", "OFL-1.1-PlusJakartaSans.txt"),
    Notice("Barlow Condensed typeface (The Barlow Project Authors)", "SIL Open Font License 1.1.", "OFL-1.1-BarlowCondensed.txt"),
    Notice("aes-js (Richard Moore) and js-sha256 (Chen, Yi-Cyuan)", "MIT License. Served to your phone by Phone & web setup.", null),
    Notice("AndroidX, Jetpack Compose, Media3, Room, WorkManager, Hilt/Dagger, OkHttp, Coil, kotlinx, smbj, ZXing", "Apache License 2.0.", null),
)

@Composable
fun LicensesScreen() {
    val context = LocalContext.current
    var open by remember { mutableStateOf<String?>(null) }
    val text = remember(open) { open?.let { name -> runCatching { context.assets.open("licenses/$name").bufferedReader().use { it.readText() } }.getOrNull() } }
    AmbientBackground {
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Text("Open-source licences", style = MaterialTheme.typography.displaySmall)
                    Text("Press OK on an entry to read its licence.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                }
            }
            items(NOTICES) { n -> SettingRow(n.name, if (n.asset != null && open == n.asset) "Hide" else null, { open = if (open == n.asset) null else n.asset }, subtitle = n.detail) }
            if (text != null) {
                item { SectionTitle(open ?: "") }
                // Chunked so the TV list can scroll a 35 kB licence without one giant text node.
                items(text.split("\n\n")) { para -> Text(para, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary) }
            }
        }
    }
}
