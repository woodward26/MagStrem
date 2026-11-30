package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ServerFailoverTest {
    @Test fun `servers list the main first, without blanks or repeats, at most five backups`() {
        val s = ServerFailover.servers(" http://main.tv ", listOf("", "http://b1.tv", "HTTP://MAIN.TV", "b2.tv:8080", "b3", "b4", "b5", "b6"))
        assertThat(s).containsExactly("http://main.tv", "http://b1.tv", "b2.tv:8080", "b3", "b4", "b5").inOrder()
        assertThat(ServerFailover.servers("", listOf("b1"))).isEmpty()
        // The main playlist's own server again, by another spelling: not a backup.
        assertThat(ServerFailover.servers("http://main.tv/get.php?u=1", listOf("main.tv:80", "http://main.tv/", "b1.tv"))).containsExactly("http://main.tv/get.php?u=1", "b1.tv").inOrder()
    }

    @Test fun `typed backups split on lines, commas and spaces`() {
        assertThat(ServerFailover.parse("http://b1.tv\n b2.tv:8080 ,b3.tv\r\nb1.tv http://b1.tv")).containsExactly("http://b1.tv", "b2.tv:8080", "b3.tv", "b1.tv").inOrder()
        assertThat(ServerFailover.isValid("b2.tv:8080")).isTrue()
        assertThat(ServerFailover.isValid("ftp://b2.tv")).isFalse()
        assertThat(ServerFailover.isValid("not a server")).isFalse()
        assertThat(ServerFailover.isBareServer("b2.tv:8080")).isTrue()
        assertThat(ServerFailover.isBareServer("http://b2.tv/")).isTrue()
        assertThat(ServerFailover.isBareServer("http://b2.tv/get.php?username=u&password=p&type=m3u_plus")).isFalse()
    }

    @Test fun `a stream address moves to the chosen server and keeps its path, query and encoding`() {
        val servers = listOf("http://main.tv:8080", "https://backup.tv")
        assertThat(ServerFailover.moveTo("http://main.tv:8080/live/u/p%2Bq/12.ts?token=a%20b", servers, "https://backup.tv"))
            .isEqualTo("https://backup.tv/live/u/p%2Bq/12.ts?token=a%20b")
        // And back.
        assertThat(ServerFailover.moveTo("https://backup.tv/live/u/p/12.ts", servers, "http://main.tv:8080"))
            .isEqualTo("http://main.tv:8080/live/u/p/12.ts")
        // Same server: unchanged.
        assertThat(ServerFailover.moveTo("http://main.tv:8080/x.ts", servers, "main.tv:8080")).isEqualTo("http://main.tv:8080/x.ts")
    }

    @Test fun `addresses on other hosts are left alone`() {
        val servers = listOf("http://main.tv", "http://backup.tv")
        assertThat(ServerFailover.moveTo("http://cdn.other.net/a.m3u8", servers, "http://backup.tv")).isEqualTo("http://cdn.other.net/a.m3u8")
        // Same host, another port: not the playlist's server.
        assertThat(ServerFailover.moveTo("http://main.tv:9000/a.ts", servers, "http://backup.tv")).isEqualTo("http://main.tv:9000/a.ts")
        assertThat(ServerFailover.moveTo("not a url", servers, "http://backup.tv")).isEqualTo("not a url")
    }

    @Test fun `next wraps to the main server and needs a backup`() {
        assertThat(ServerFailover.next(3, 0)).isEqualTo(1)
        assertThat(ServerFailover.next(3, 2)).isEqualTo(0)
        assertThat(ServerFailover.next(1, 0)).isNull()
    }
}
