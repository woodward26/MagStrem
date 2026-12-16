package com.magstrem.tv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.UpdateInstall
import org.junit.Test

class UpdatePromptTest {
    @Test fun `a ready update is offered on Home until left for later, and only the card's own install follows on`() {
        val ready = UpdateInstall.Ready("0.86.0")
        assertThat(UpdatePrompt.shown(ready, later = null, asked = null)).isEqualTo(ready)
        assertThat(UpdatePrompt.shown(ready, later = "0.86.0", asked = null)).isNull()
        // A newer one after leaving the last for later is offered again.
        assertThat(UpdatePrompt.shown(UpdateInstall.Ready("0.87.0"), later = "0.86.0", asked = null)).isNotNull()
        assertThat(UpdatePrompt.shown(UpdateInstall.NeedsPermission("0.86.0"), later = null, asked = null)).isNotNull()
        // Installing or failing after a press in Settings does not pop up on Home.
        assertThat(UpdatePrompt.shown(UpdateInstall.Installing("0.86.0"), later = null, asked = null)).isNull()
        assertThat(UpdatePrompt.shown(UpdateInstall.Installing("0.86.0"), later = null, asked = "0.86.0")).isNotNull()
        assertThat(UpdatePrompt.shown(UpdateInstall.Failed("x"), later = null, asked = null)).isNull()
        assertThat(UpdatePrompt.shown(UpdateInstall.Failed("x"), later = null, asked = "0.86.0")).isNotNull()
        // Nothing to offer while downloading (in the background) or idle.
        assertThat(UpdatePrompt.shown(UpdateInstall.Downloading("0.86.0", 40), later = null, asked = null)).isNull()
        assertThat(UpdatePrompt.shown(UpdateInstall.Idle, later = null, asked = null)).isNull()
    }
}
