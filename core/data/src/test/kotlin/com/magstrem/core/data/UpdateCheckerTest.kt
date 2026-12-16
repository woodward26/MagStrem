package com.magstrem.core.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UpdateCheckerTest {
    @Test fun `versions compare part by part, ignoring suffixes`() {
        assertThat(UpdateChecker.isNewer("0.46.0", "0.45.0")).isTrue()
        assertThat(UpdateChecker.isNewer("0.45.10", "0.45.9")).isTrue()
        assertThat(UpdateChecker.isNewer("0.45.0", "0.45.0")).isFalse()
        assertThat(UpdateChecker.isNewer("0.44.9", "0.45.0")).isFalse()
        assertThat(UpdateChecker.isNewer("1.0", "0.99.99")).isTrue()
        assertThat(UpdateChecker.isNewer("0.46.0-beta", "0.45.0")).isTrue()
    }

    @Test fun `a latest-release answer becomes available or current, and anything else is not understood`() {
        val body = """{"tag_name":"v0.46.0","html_url":"https://github.com/o/r/releases/tag/v0.46.0","assets":[]}"""
        assertThat(UpdateChecker.parse(body, "0.45.0")).isEqualTo(UpdateStatus.Available("0.46.0", "https://github.com/o/r/releases/tag/v0.46.0"))
        assertThat(UpdateChecker.parse(body, "0.46.0")).isEqualTo(UpdateStatus.Current("0.46.0"))
        assertThat(UpdateChecker.parse("""{"message":"Not Found"}""", "0.45.0")).isNull()
        // Only an https page is ever offered as a QR code.
        assertThat(UpdateChecker.parse("""{"tag_name":"v9","html_url":"http://evil.example/x"}""", "0.45.0")).isNull()
        assertThat(UpdateChecker.parse("not json", "0.45.0")).isNull()
    }

    @Test fun `a release's signed app file and checksum list are taken only from the project's own downloads`() {
        val base = UpdateChecker.DOWNLOAD_PREFIX + "v0.86.0/"
        val body = """{"tag_name":"v0.86.0","html_url":"https://github.com/woodward26/MagStrem/releases/tag/v0.86.0","assets":[
            {"name":"magstrem-ai-0.86.0-debug.apk","browser_download_url":"${base}magstrem-ai-0.86.0-debug.apk","size":90000000},
            {"name":"magstrem-ai-0.86.0.apk","browser_download_url":"${base}magstrem-ai-0.86.0.apk","size":41000000},
            {"name":"SHA256SUMS","browser_download_url":"${base}SHA256SUMS","size":200}]}"""
        val st = UpdateChecker.parse(body, "0.85.0") as UpdateStatus.Available
        assertThat(st.apkName).isEqualTo("magstrem-ai-0.86.0.apk") // never the debug build
        assertThat(st.apkUrl).isEqualTo(base + "magstrem-ai-0.86.0.apk")
        assertThat(st.apkBytes).isEqualTo(41_000_000)
        assertThat(st.sumsUrl).isEqualTo(base + "SHA256SUMS")
        assertThat(st.installable).isTrue()

        // Files served from anywhere else are ignored: the release is then offered as a QR code only.
        val foreign = body.replace(UpdateChecker.DOWNLOAD_PREFIX, "https://evil.example/woodward26/MagStrem/releases/download/")
        val qrOnly = UpdateChecker.parse(foreign, "0.85.0") as UpdateStatus.Available
        assertThat(qrOnly.apkUrl).isNull()
        assertThat(qrOnly.installable).isFalse()
        // A release without a checksum list cannot be installed from the TV either.
        val noSums = body.replace("\"SHA256SUMS\"", "\"notes.txt\"")
        assertThat((UpdateChecker.parse(noSums, "0.85.0") as UpdateStatus.Available).installable).isFalse()
    }
}
