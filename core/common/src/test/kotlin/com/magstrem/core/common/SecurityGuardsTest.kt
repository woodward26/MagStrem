package com.magstrem.core.common

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Codebase-wide security guards, run with every test build. They scan all main sources (not tests) for
 * patterns that must never ship: unredacted logging of secrets, hardcoded keys, trust-all TLS, dynamic code
 * loading, WebViews with JavaScript, and debug printing.
 */
class SecurityGuardsTest {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private val mainSources: List<File> by lazy {
        root.walkTopDown()
            .onEnter { d -> d.name !in setOf("build", ".gradle", ".git", "test", "androidTest", "build-logic") }
            .filter { it.isFile && it.extension in setOf("kt", "java") && "/src/main/" in it.invariantSeparatorsPath }
            .toList()
    }

    private fun violations(regex: Regex, allow: (String) -> Boolean = { false }) = mainSources.flatMap { f ->
        f.readLines().mapIndexedNotNull { i, line -> if (regex.containsMatchIn(line) && !allow(line)) "${f.relativeTo(root)}:${i + 1}: ${line.trim()}" else null }
    }

    @Test fun `sources were found`() {
        assertWithMessage("main sources scanned").that(mainSources.size).isGreaterThan(150)
    }

    @Test fun `logs never include urls, passwords, tokens or keys unless redacted`() {
        val v = violations(Regex("""Log\.[dviwe]\(.*(\burl\b|[Pp]assword|[Tt]oken|apiKey|api_key|secret|\.url\b)""")) { "Redaction." in it }
        assertWithMessage("unredacted sensitive logging").that(v).isEmpty()
    }

    @Test fun `no hardcoded secrets`() {
        val v = violations(Regex("""(sk-[A-Za-z0-9]{20,}|AIza[0-9A-Za-z_\-]{35}|ghp_[A-Za-z0-9]{30,}|xox[bp]-[A-Za-z0-9-]{20,}|(api[_-]?key|apikey)\s*=\s*"[A-Za-z0-9]{16,}")"""))
        assertWithMessage("hardcoded secrets").that(v).isEmpty()
    }

    @Test fun `no trust-all TLS, dynamic code loading, JavaScript WebViews or shell execution`() {
        val v = violations(Regex("""X509TrustManager|HostnameVerifier|ALLOW_ALL_HOSTNAME|setJavaScriptEnabled\(true\)|DexClassLoader|InMemoryDexClassLoader|PathClassLoader|Runtime\.getRuntime\(\)\.exec|ProcessBuilder\("""))
        assertWithMessage("forbidden APIs").that(v).isEmpty()
    }

    @Test fun `no debug printing in shipped code`() {
        val v = violations(Regex("""^\s*(println|print)\(|printStackTrace\(\)"""))
        assertWithMessage("debug output").that(v).isEmpty()
    }

    @Test fun `pending intents are immutable`() {
        val v = mainSources.flatMap { f ->
            val text = f.readText()
            Regex("""PendingIntent\.get\w+\((?:[^()]|\([^()]*\))*\)""").findAll(text)
                // One exception: the package installer's status PendingIntent has to be mutable (the installer adds the
                // result to it); its Intent names the app's own non-exported receiver, so it cannot be redirected.
                .filter { "FLAG_IMMUTABLE" !in it.value && !(f.name == "AppUpdater.kt" && "REQUEST_STATUS" in it.value) }
                .map { "${f.relativeTo(root)}: ${it.value.take(120)}" }.toList()
        }
        assertWithMessage("mutable PendingIntents").that(v).isEmpty()
    }

    @Test fun `only the app updater installs packages`() {
        val v = violations(Regex("""PackageInstaller|ACTION_INSTALL_PACKAGE|application/vnd\.android\.package-archive"""))
            .filterNot { it.startsWith("core/data/src/main/kotlin/com/magstrem/core/data/AppUpdater.kt:") }
        assertWithMessage("package installs outside AppUpdater").that(v).isEmpty()
    }
}
