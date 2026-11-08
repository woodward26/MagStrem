package com.magstrem.data.mediaservers

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaType
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.security.MessageDigest

/**
 * Runs against a REAL Samba server. Skipped unless MAGSTREM_SMB_TEST is set to
 * `host:port:share:user:password:expectedSha256OfMatrixFile` (see docs/STATUS.md for the fixture layout).
 */
class SmbShareIntegrationTest {
    private val cfg = System.getenv("MAGSTREM_SMB_TEST")?.split(':')

    private fun share(password: String? = cfg!![4]): SmbShare {
        val (target, _) = SmbTarget.parse("smb://${cfg!![0]}:${cfg[1]}/${cfg[2]}", cfg[3], password)
        return SmbShare(target)
    }

    @Test fun `parse share urls`() {
        val (t, path) = SmbTarget.parse("smb://nas.local:1445/media/Movies/HD", "user1", "pw-secret")
        assertThat(t.host).isEqualTo("nas.local"); assertThat(t.port).isEqualTo(1445); assertThat(t.share).isEqualTo("media")
        assertThat(path).isEqualTo("Movies\\HD")
        assertThat(SmbTarget.parse("\\\\nas\\media", null, null).first.port).isEqualTo(445)
        assertThat(t.toString()).doesNotContain("pw-secret")
        assertThat(t.toString()).doesNotContain("user1")
        val uri = SmbMediaClient.uri(4, "Movies\\The Matrix (1999)\\a b.mkv")
        assertThat(uri).isEqualTo("smb://4/Movies/The%20Matrix%20%281999%29/a%20b.mkv")
        assertThat(SmbMediaClient.parseUri(uri)).isEqualTo(4L to "Movies\\The Matrix (1999)\\a b.mkv")
    }

    @Test fun `browse and read a real share`() {
        assumeTrue("MAGSTREM_SMB_TEST not set; skipping real SMB test", cfg != null)
        share().use { s ->
            val client = SmbMediaClient(s, 5, "", cfg!![2])
            assertThat(client.libraries().map { it.name }).containsExactly("Movies", "TV").inOrder()
            val movies = client.items("Movies", 0, 50).items
            assertThat(movies.map { it.title to it.type }).containsExactly("The Matrix (1999)" to MediaType.FOLDER) // readme.txt filtered
            val file = client.children(movies.single()).single()
            assertThat(file.title).isEqualTo("The Matrix")
            assertThat(file.year).isEqualTo(1999)

            val ep = client.children(client.children(client.items("TV", 0, 10).items.single()).single()).single()
            assertThat(ep.seasonNumber to ep.episodeNumber).isEqualTo(1 to 1)

            // Sibling subtitle file next to the video (the fixture share has The.Matrix…en.srt).
            val stream = client.stream(file)
            assertThat(stream.subtitles.map { it.language to it.mimeType }).containsExactly("en" to "application/x-subrip")
            val (_, subPath) = SmbMediaClient.parseUri(stream.subtitles.single().url)!!
            s.open(subPath).use { sub ->
                val b = ByteArray(sub.length.toInt())
                assertThat(sub.read(0, b, 0, b.size)).isEqualTo(b.size)
                assertThat(String(b)).contains("Wake up, Neo.")
            }

            // Random-access read of the whole file, in odd-sized chunks, must reproduce it byte for byte.
            val (_, path) = SmbMediaClient.parseUri(stream.url)!!
            s.open(path).use { src ->
                assertThat(src.length).isEqualTo(3_000_000)
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(65_521)
                var pos = 0L
                while (true) {
                    val n = src.read(pos, buf, 0, buf.size)
                    if (n < 0) break
                    md.update(buf, 0, n); pos += n
                }
                assertThat(md.digest().joinToString("") { "%02x".format(it) }).isEqualTo(cfg[5])
                // Seek into the middle.
                val mid = ByteArray(16)
                assertThat(src.read(1_500_000, mid, 0, 16)).isEqualTo(16)
                assertThat(src.read(3_000_000, mid, 0, 16)).isEqualTo(-1)
            }
        }
    }

    @Test fun `wrong password is reported as auth failure`() {
        assumeTrue(cfg != null)
        share("nope").use { s -> assertThat(assertThrows(MediaServerException::class.java) { s.list("") }.kind).isEqualTo(MediaServerException.Kind.AUTH) }
    }
}
