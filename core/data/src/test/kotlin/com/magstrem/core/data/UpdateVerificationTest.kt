package com.magstrem.core.data

import android.content.pm.PackageInstaller
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UpdateVerificationTest {
    private val sha = "fd23d55ad38328e4655441b46448f9e0952b6794806c5a5f1dcb7d115cc351c3"

    @Test fun `the checksum is read for the exact file name from sha256sum output`() {
        // As the release workflow writes it ("hash  name"), plus the binary-mode form ("hash *name").
        val sums = "0d4687b78f11bf4c559b9671846389eb9b06d2901bf93442e18c429f574845b2  magstrem-ai-0.85.0-debug.apk\n$sha  magstrem-ai-0.85.0.apk\n"
        assertThat(UpdateVerification.checksumFor(sums, "magstrem-ai-0.85.0.apk")).isEqualTo(sha)
        assertThat(UpdateVerification.checksumFor("${sha.uppercase()} *magstrem-ai-0.85.0.apk", "magstrem-ai-0.85.0.apk")).isEqualTo(sha)
        assertThat(UpdateVerification.checksumFor(sums, "magstrem-ai-0.85.apk")).isNull()
        assertThat(UpdateVerification.checksumFor("not-a-hash  magstrem-ai-0.85.0.apk", "magstrem-ai-0.85.0.apk")).isNull()
        assertThat(UpdateVerification.checksumFor("", "magstrem-ai-0.85.0.apk")).isNull()
    }

    private fun problem(
        expected: String? = sha, actual: String = sha, pkg: String? = "com.magstrem.tv",
        archiveCode: Long = 99, ourCode: Long = 98, archiveSigners: Set<String> = setOf("k"), ourSigners: Set<String> = setOf("k"),
    ) = UpdateVerification.problem(expected, actual, pkg, "com.magstrem.tv", archiveCode, ourCode, archiveSigners, ourSigners)

    @Test fun `an update installs only when checksum, app, version and signing key all match`() {
        assertThat(problem()).isNull()
        assertThat(problem(actual = sha.uppercase())).isNull()
        assertThat(problem(expected = null)).contains("does not list a checksum")
        assertThat(problem(actual = "0".repeat(64))).contains("does not match the release's checksum")
        assertThat(problem(pkg = null)).contains("not an app")
        assertThat(problem(pkg = "com.example.other")).contains("different app")
        assertThat(problem(archiveCode = 98)).contains("not newer")
        assertThat(problem(archiveCode = 97)).contains("not newer")
        assertThat(problem(archiveSigners = setOf("other"))).contains("different key")
        // When Android could not read the certificates, its own installer still refuses a different key.
        assertThat(problem(archiveSigners = emptySet())).isNull()
    }

    @Test fun `the installer's answers are said in plain words`() {
        assertThat(UpdateVerification.installerProblem(PackageInstaller.STATUS_FAILURE_ABORTED)).contains("cancelled")
        assertThat(UpdateVerification.installerProblem(PackageInstaller.STATUS_FAILURE_CONFLICT)).contains("different key")
        assertThat(UpdateVerification.installerProblem(PackageInstaller.STATUS_FAILURE_STORAGE)).contains("storage")
        assertThat(UpdateVerification.installerProblem(PackageInstaller.STATUS_FAILURE)).contains("QR code")
    }
}
