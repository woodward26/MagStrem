package com.magstrem.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryTest {
    @Test fun `android trim levels map to what the app does`() {
        assertThat(MemoryManager.levelOf(5)).isNull() // running moderate: nothing yet
        assertThat(MemoryManager.levelOf(10)).isEqualTo(TrimLevel.LOW)
        assertThat(MemoryManager.levelOf(15)).isEqualTo(TrimLevel.CRITICAL)
        assertThat(MemoryManager.levelOf(20)).isEqualTo(TrimLevel.UI_HIDDEN)
        assertThat(MemoryManager.levelOf(40)).isEqualTo(TrimLevel.BACKGROUND)
        assertThat(MemoryManager.levelOf(60)).isEqualTo(TrimLevel.BACKGROUND)
        assertThat(MemoryManager.levelOf(80)).isEqualTo(TrimLevel.CRITICAL)
        assertThat(TrimLevel.CRITICAL.atLeast(TrimLevel.LOW)).isTrue()
        assertThat(TrimLevel.UI_HIDDEN.atLeast(TrimLevel.LOW)).isFalse()
    }

    @Test fun `every part is trimmed, one failing part does not stop the others`() {
        val got = mutableListOf<String>()
        val a = object : Trimmable { override val trimName = "a"; override fun trim(level: TrimLevel) { got += "a:$level" } }
        val bad = object : Trimmable { override val trimName = "bad"; override fun trim(level: TrimLevel) { error("boom") } }
        val b = object : Trimmable { override val trimName = "b"; override fun trim(level: TrimLevel) { got += "b:$level" } }
        val m = MemoryManager(linkedSetOf(a, bad, b))
        m.trim(TrimLevel.BACKGROUND)
        assertThat(got).containsExactly("a:BACKGROUND", "b:BACKGROUND")
        assertThat(m.lastLevel.value).isEqualTo(TrimLevel.BACKGROUND)
        assertThat(m.trims).isEqualTo(1)
        assertThat(m.names).containsExactly("a", "b", "bad").inOrder()
    }

    @Test fun `the bounded map keeps the most recently used entries`() {
        val m = BoundedMap<String, Int>(3)
        m["a"] = 1; m["b"] = 2; m["c"] = 3
        assertThat(m["a"]).isEqualTo(1) // a used: b is now the oldest
        m["d"] = 4
        assertThat(m["b"]).isNull()
        assertThat(m.size).isEqualTo(3)
        m.trimTo(1)
        assertThat(m["d"]).isEqualTo(4)
        assertThat(m.size).isEqualTo(1)
        m["x1"] = 0; m.removeKeysIf { it.startsWith("x") }
        assertThat(m.size).isEqualTo(1)
    }
}
