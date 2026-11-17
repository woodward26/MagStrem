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

    /** An overlay as a screen has it: open adds a layer, and being dismissed takes it out of composition, which removes the layer. */
    private class Overlay(val name: String, private val layers: BackLayers, private val closed: MutableList<String>) {
        private var token: Any? = null
        val isOpen get() = token != null
        fun open() { check(token == null); token = layers.add { closed += name; close() } }
        fun close() { token?.let(layers::remove); token = null }
    }

    private fun <T> permutations(items: List<T>): List<List<T>> =
        if (items.size <= 1) listOf(items) else items.flatMap { head -> permutations(items - head).map { listOf(head) + it } }

    @Test fun `whatever order the overlays opened in, each back press closes exactly the newest, then back goes to the screen`() {
        val names = listOf("channel list", "guide", "versions", "stream details", "settings")
        // Every subset, in every opening order: 325 arrangements of up to five overlays.
        val subsets = (1 until (1 shl names.size)).map { mask -> names.filterIndexed { i, _ -> mask and (1 shl i) != 0 } }
        var arrangements = 0
        for (subset in subsets) for (order in permutations(subset)) {
            arrangements++
            val layers = BackLayers()
            val closed = mutableListOf<String>()
            val overlays = order.map { Overlay(it, layers, closed).also(Overlay::open) }
            assertThat(layers.size).isEqualTo(order.size)
            repeat(order.size) { press ->
                assertThat(layers.dismissTop()).isTrue()
                assertThat(closed).hasSize(press + 1) // one press, one overlay: never two, never none
            }
            assertThat(closed).containsExactlyElementsIn(order.reversed()).inOrder()
            assertThat(overlays.none { it.isOpen }).isTrue()
            assertThat(layers.dismissTop()).isFalse() // nothing left: the screen's own rule (or leaving) is next
            assertThat(layers.size).isEqualTo(0)
        }
        assertThat(arrangements).isEqualTo(325)
    }

    @Test fun `an overlay that closes by itself, or opens again, never confuses the order`() {
        val layers = BackLayers()
        val closed = mutableListOf<String>()
        val list = Overlay("channel list", layers, closed).also(Overlay::open)
        val guide = Overlay("guide", layers, closed).also(Overlay::open)
        val details = Overlay("stream details", layers, closed).also(Overlay::open)
        guide.close() // closed from inside (its own Close button, or a timeout), not by Back
        assertThat(layers.dismissTop()).isTrue()
        assertThat(closed).containsExactly("stream details")
        guide.open() // opened again: it is the newest now, above the channel list that was there all along
        assertThat(layers.dismissTop()).isTrue()
        assertThat(layers.dismissTop()).isTrue()
        assertThat(closed).containsExactly("stream details", "guide", "channel list").inOrder()
        assertThat(layers.dismissTop()).isFalse()
        assertThat(list.isOpen || guide.isOpen || details.isOpen).isFalse()
    }

    @Test fun `an overlay whose close does nothing does not trap back in a loop of its own making`() {
        // A layer that stays registered after its dismiss ran (a slow exit animation): the next press reaches it
        // again, which is that overlay's choice, but the stack itself never skips to a layer beneath it.
        val layers = BackLayers()
        val closed = mutableListOf<String>()
        layers.add { closed += "under" }
        layers.add { closed += "stubborn" }
        layers.dismissTop(); layers.dismissTop()
        assertThat(closed).containsExactly("stubborn", "stubborn").inOrder()
    }
}
