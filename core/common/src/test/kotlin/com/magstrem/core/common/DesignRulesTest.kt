package com.magstrem.core.common

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/** Design-system rules that can be checked in the sources themselves (the rest are in ThemeRulesTest). */
class DesignRulesTest {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private val mainSources: List<File> by lazy {
        root.walkTopDown()
            .onEnter { d -> d.name !in setOf("build", ".gradle", ".git", "test", "androidTest", "build-logic") }
            .filter { it.isFile && it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }
            .toList()
    }

    private fun violations(regex: Regex, allowFile: (File) -> Boolean = { false }, allowLine: (String) -> Boolean = { false }) =
        mainSources.filterNot(allowFile).flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (regex.containsMatchIn(line) && !allowLine(line)) "${f.relativeTo(root)}:${i + 1}: ${line.trim()}" else null }
        }

    /** Token objects: the only files allowed to spell out colours. */
    private val tokenFiles = setOf("ThemePresets.kt", "Theme.kt")

    @Test fun `colours come only from theme token objects`() {
        val v = violations(Regex("""Color\(0x[0-9A-Fa-f]{6,8}\)"""), allowFile = { it.name in tokenFiles && "/core/designsystem/" in it.invariantSeparatorsPath })
        assertWithMessage("colour literals outside the token objects").that(v).isEmpty()
    }

    @Test fun `no text below 12 sp`() {
        val v = violations(Regex("""fontSize = ([0-9]+(\.[0-9]+)?)\.sp""")).filter { line ->
            Regex("""fontSize = ([0-9]+(\.[0-9]+)?)\.sp(?! \*)""").findAll(line).any { it.groupValues[1].toDouble() < 12.0 }
        }
        assertWithMessage("text sizes under 12 sp").that(v).isEmpty()
        val scaled = violations(Regex("""fontSize = [0-9.]+\.sp \*""")) { line -> "MagType.atLeast(" in line }
        assertWithMessage("scaled text sizes without the 12 sp floor").that(scaled).isEmpty()
    }

    @Test fun `no font weight below Medium`() {
        val v = violations(Regex("""FontWeight\.(Thin|ExtraLight|Light|Normal|W100|W200|W300|W400)\b"""))
        assertWithMessage("weights below Medium").that(v).isEmpty()
    }

    // The next four follow the Hallmark design rules (github.com/nutlope/hallmark, MIT), used as a reference only:
    // the habits that make a screen look machine-made rather than designed.

    @Test fun `no wide letter spacing outside the wordmark`() {
        // Capitals belong to the wordmark and the condensed display face; anything spaced wider than 0.04 em reads
        // as a tracked-caps label.
        val wide = Regex("""letterSpacing = ([0-9.]+)\.(em|sp)""")
        val v = violations(wide, allowLine = { "MAGSTREM" in it }).filter { line ->
            wide.findAll(line).any { m -> val n = m.groupValues[1].toDouble(); if (m.groupValues[2] == "em") n > 0.04 else n > 0.0 }
        }
        assertWithMessage("letter spacing past 0.04 em").that(v).isEmpty()
    }

    @Test fun `small labels keep the case they are written in`() {
        val components = mainSources.first { it.name == "Components.kt" && "/core/designsystem/" in it.invariantSeparatorsPath }.readText()
        for (name in listOf("Tag", "OutlineBadge", "SourceBadge", "LiveBadge")) {
            val body = components.substringAfter("fun $name(").substringBefore("\n}\n")
            assertWithMessage("$name must not set its text in capitals").that(body).doesNotContain(".uppercase()")
        }
    }

    @Test fun `no middle dots joining facts in text`() {
        // "2010 · Drama · 14 min" is the separator of generated pages: facts are set apart by a gap (MetaLine), and
        // instructions are sentences ("In the window. OK: full screen").
        val v = violations(Regex(""" \u00b7 |joinToString\(" \u00b7"""), allowLine = { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") })
        assertWithMessage("middle-dot separators in text").that(v).isEmpty()
    }

    @Test fun `no em dashes in text`() {
        val v = violations(Regex("\"[^\"]*\u2014[^\"]*\""), allowLine = { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") || "Regex(" in it })
        assertWithMessage("em dashes in user-facing text: use a colon, a comma or a full stop").that(v).isEmpty()
    }

    @Test fun `one-pixel strokes appear only in the hairline divider`() {
        val v = violations(
            Regex("""Size\(1f, |strokeWidth = 1f|1f / density|\.border\(0\.5\.dp"""),
            allowFile = { it.name == "Spacing.kt" },
        )
        assertWithMessage("hairlines outside hairlineDivider").that(v).isEmpty()
    }
}
