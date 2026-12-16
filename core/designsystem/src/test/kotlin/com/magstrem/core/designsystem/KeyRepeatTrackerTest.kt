package com.magstrem.core.designsystem

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyRepeatTrackerTest {
    private val left = 21
    private val right = 22

    @Test
    fun `a fresh press is not a repeat, the system's repeats are, and letting go ends it`() {
        val t = KeyRepeatTracker()
        t.on(true, left, 0); assertFalse(t.repeating)
        t.on(true, left, 1); assertTrue(t.repeating)
        t.on(true, left, 2); assertTrue(t.repeating)
        t.on(false, left, 0); assertFalse(t.repeating)
        t.on(true, left, 0); assertFalse("pressed again after letting go", t.repeating)
    }

    @Test
    fun `a remote that resends the press without a release still counts as held`() {
        val t = KeyRepeatTracker()
        t.on(true, right, 0); assertFalse(t.repeating)
        t.on(true, right, 0); assertTrue(t.repeating)
        t.on(false, right, 0); assertFalse(t.repeating)
    }

    @Test
    fun `another key is a fresh press`() {
        val t = KeyRepeatTracker()
        t.on(true, left, 0)
        t.on(true, right, 0); assertFalse(t.repeating)
        // Letting go of the first key leaves the second one held.
        t.on(false, left, 0); assertFalse(t.repeating)
        t.on(true, right, 0); assertTrue("right still held, no release seen", t.repeating)
    }
}
