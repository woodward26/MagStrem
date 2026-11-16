package com.magstrem.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BackLayersTest {
    @Test fun `back closes the newest open layer first, one at a time`() {
        val closed = mutableListOf<String>()
        val layers = BackLayers()
        layers.add { closed += "channel list" }
        val flyout = layers.add { closed += "versions" }
        assertThat(layers.dismissTop()).isTrue()
        assertThat(closed).containsExactly("versions")
        // Closing the flyout takes it out of composition, which removes its layer: the list is on top again.
        layers.remove(flyout)
        assertThat(layers.dismissTop()).isTrue()
        assertThat(closed).containsExactly("versions", "channel list").inOrder()
    }

    @Test fun `with nothing open, back is left to the screen`() {
        val layers = BackLayers()
        assertThat(layers.dismissTop()).isFalse()
        val token = layers.add { }
        layers.remove(token)
        assertThat(layers.dismissTop()).isFalse()
    }
}
