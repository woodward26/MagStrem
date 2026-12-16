package com.magstrem.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.magstrem.core.data.UpdateInstall
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagColors

/** The Home card for a downloaded update ("Install updates automatically"). */
internal object UpdatePrompt {
    /**
     * What the card shows for [state], or null for no card. A ready update (or Android's one-time permission) is
     * offered until the viewer leaves that version for [later]; installing and failures only follow a press on the
     * card itself ([asked]), so an update started in Settings does not pop up on Home.
     */
    fun shown(state: UpdateInstall, later: String?, asked: String?): UpdateInstall? = when (state) {
        is UpdateInstall.Ready -> state.takeIf { it.version != later }
        is UpdateInstall.NeedsPermission -> state.takeIf { it.version != later }
        is UpdateInstall.Installing -> state.takeIf { it.version == asked }
        is UpdateInstall.Failed -> state.takeIf { asked != null }
        else -> null
    }

    @Composable
    fun Panel(state: UpdateInstall) {
        GlassPanel(Modifier.width(520.dp).testTag("update-prompt")) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Update", style = MaterialTheme.typography.labelLarge, color = MagColors.Accent)
                val (title, body, keys) = when (state) {
                    is UpdateInstall.Ready -> Triple(
                        "MagStrem ${state.version} is ready to install",
                        "It is downloaded and checked. Installing closes MagStrem for a moment; open it again afterwards.",
                        "Press OK to install · Back for later",
                    )
                    is UpdateInstall.NeedsPermission -> Triple(
                        "Allow MagStrem to install its update",
                        "Android asks this once. Turn MagStrem on in the page that opens, then press Back: the update installs.",
                        "Press OK to open Android's setting · Back for later",
                    )
                    is UpdateInstall.Installing -> Triple(
                        "Installing ${state.version}…",
                        "Android may ask you to confirm. MagStrem closes while it updates.",
                        "Back to hide",
                    )
                    is UpdateInstall.Failed -> Triple("The update did not install", state.reason, "Press OK to try again · Back for later")
                    else -> return@Column
                }
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = if (state is UpdateInstall.Failed) MagColors.Warning else MagColors.TextSecondary)
                Text(keys, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
            }
        }
    }
}
