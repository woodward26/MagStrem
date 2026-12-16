package com.magstrem.tv

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.atomic.AtomicReference

/**
 * Turns a UI test that hangs into a failure. Robolectric runs a test and its rules on one thread; when a test runs
 * past [limitMs], this prints where that thread is stuck and interrupts it (sleeps, waits and runBlocking end with an
 * InterruptedException), again every [repeatMs] until it lets go. The failure then names the test and carries the
 * stuck stack, and the CI workflow runs a failed UI test once more, where a hang only ever ended the whole job at its
 * time limit with no word of which test it was.
 */
class TestWatchdog(private val limitMs: Long = 5 * 60_000L, private val repeatMs: Long = 30_000L) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val testThread = Thread.currentThread()
            val stuckAt = AtomicReference<String?>(null)
            val dog = Thread({
                try {
                    Thread.sleep(limitMs)
                    while (true) {
                        val stack = testThread.stackTrace.joinToString("\n") { "    at $it" }
                        if (stuckAt.get() == null) stuckAt.set(stack)
                        System.err.println("WATCHDOG: ${description.methodName} ran past ${limitMs / 1000} s; its thread is at:\n$stack")
                        testThread.interrupt()
                        Thread.sleep(repeatMs)
                    }
                } catch (_: InterruptedException) {
                    // The test finished: nothing to do.
                }
            }, "test-watchdog").apply { isDaemon = true; start() }
            try {
                base.evaluate()
            } catch (t: Throwable) {
                val stack = stuckAt.get() ?: throw t
                throw AssertionError("Test ran past ${limitMs / 1000} s and was stopped; it was stuck at:\n$stack", t)
            } finally {
                dog.interrupt()
                Thread.interrupted() // never leave the interrupt flag set for the next test
            }
            stuckAt.get()?.let { throw AssertionError("Test ran past ${limitMs / 1000} s; it was stuck at:\n$it") }
        }
    }
}
