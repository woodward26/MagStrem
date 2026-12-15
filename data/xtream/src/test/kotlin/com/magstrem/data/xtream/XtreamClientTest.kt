package com.magstrem.data.xtream

import com.google.common.truth.Truth.assertThat
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class XtreamClientTest {
    private lateinit var server: MockWebServer
    private val client = XtreamClient(OkHttpClient(), userAgent = "MagStremTest")
    private lateinit var creds: XtreamCredentials

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        // Users paste all sorts of URLs; path and query must be discarded.
        creds = XtreamCredentials(server.url("/player_api.php?foo=bar").toString(), "alice", "s3cr et")
    }

    @After fun tearDown() = server.close()

    private fun enqueue(body: String, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test fun `authenticates with string-typed numbers`() {
        enqueue("""{"user_info":{"auth":1,"status":"Active","exp_date":"1790000000","max_connections":"2","active_cons":"0","allowed_output_formats":["m3u8","ts"]},"server_info":{"timezone":"Europe/London"}}""")
        val info = client.authenticate(creds)
        assertThat(info.maxConnections).isEqualTo(2)
        assertThat(info.expiresAtEpochSeconds).isEqualTo(1_790_000_000L)
        assertThat(info.allowedOutputFormats).containsExactly("m3u8", "ts")
        val req = server.takeRequest()
        assertThat(req.url.encodedPath).isEqualTo("/player_api.php")
        assertThat(req.url.queryParameter("password")).isEqualTo("s3cr et")
        assertThat(req.url.queryParameter("foo")).isNull()
        assertThat(req.headers["User-Agent"]).isEqualTo("MagStremTest")
    }

    @Test fun `auth failures are typed`() {
        enqueue("""{"user_info":{"auth":0}}""")
        assertThrows(XtreamException.AuthFailed::class.java) { client.authenticate(creds) }
        enqueue("", code = 403)
        assertThrows(XtreamException.AuthFailed::class.java) { client.authenticate(creds) }
        enqueue("<html>", code = 200)
        assertThrows(XtreamException.Malformed::class.java) { client.authenticate(creds) }
    }

    @Test fun `streams live channels tolerating messy fields`() {
        enqueue(
            """[
              {"num":1,"name":" BBC One ","stream_id":"101","stream_icon":"http://l/1.png","epg_channel_id":"BBCOne.uk","category_id":"5","tv_archive":1,"tv_archive_duration":"7"},
              {"num":"2","name":"No EPG","stream_id":102,"stream_icon":"","epg_channel_id":null,"category_id":5,"tv_archive":0,"tv_archive_duration":0},
              {"name":"Missing id"}
            ]""",
        )
        val out = mutableListOf<XtreamLiveStream>()
        val count = client.liveStreams(creds) { out += it }
        assertThat(count).isEqualTo(2)
        assertThat(out[0]).isEqualTo(XtreamLiveStream(101, "BBC One", 1, "http://l/1.png", "BBCOne.uk", "5", 7))
        assertThat(out[1].iconUrl).isNull()
        assertThat(out[1].epgChannelId).isNull()
        assertThat(out[1].tvArchiveDays).isNull()
    }

    @Test fun `newer panels give the group in category_ids`() {
        enqueue("""[{"stream_id":1,"name":"A","category_id":null,"category_ids":[40,12]},{"stream_id":2,"name":"B","category_ids":[]}]""")
        val out = mutableListOf<XtreamLiveStream>()
        client.liveStreams(creds) { out += it }
        assertThat(out.map { it.categoryId }).containsExactly("40", null).inOrder()
    }

    @Test fun `lists sent as index-keyed objects are read like arrays`() {
        enqueue("""{"1":{"stream_id":"102","name":"Two"},"0":{"stream_id":"101","name":"One"},"2":"junk"}""")
        val out = mutableListOf<XtreamLiveStream>()
        assertThat(client.liveStreams(creds) { out += it }).isEqualTo(2)
        assertThat(out.map { it.name }).containsExactly("One", "Two").inOrder()
        enqueue("""{"0":{"category_id":"5","category_name":"News"}}""")
        assertThat(client.liveCategories(creds)).containsExactly(XtreamCategory("5", "News"))
        // An object that is not a list: nothing, not an error.
        enqueue("""{"user_info":{"auth":0}}""")
        assertThat(client.actionStream(creds, "get_vod_streams") { }).isEqualTo(0)
        enqueue("false")
        assertThat(client.actionStream(creds, "get_vod_streams") { }).isEqualTo(0)
    }

    @Test fun `the panel's time zone by name, else from its clock`() {
        assertThat(panelZone("Europe/Paris", null, null)).isEqualTo(java.time.ZoneId.of("Europe/Paris"))
        // No usable name: wall clock 2 h ahead of the real time (seconds off rounded to the quarter hour).
        val epoch = java.time.LocalDateTime.of(2026, 11, 30, 12, 0).toEpochSecond(java.time.ZoneOffset.UTC)
        assertThat(panelZone("Not/AZone", "2026-11-30 14:00:07", epoch)).isEqualTo(java.time.ZoneOffset.ofHours(2))
        assertThat(panelZone(null, "2026-11-30 06:30:00", epoch)).isEqualTo(java.time.ZoneOffset.ofHoursMinutes(-5, -30))
        assertThat(panelZone(null, "2026-11-30 14:00:00", null)).isNull()
        assertThat(panelZone(null, "garbled", epoch)).isNull()
        assertThat(panelZone(null, "2026-12-03 14:00:00", epoch)).isNull() // days off: not a zone
        enqueue("""{"user_info":{"auth":1,"status":"Active"},"server_info":{"time_now":"2026-11-30 13:00:00","timestamp_now":$epoch}}""")
        assertThat(client.authenticate(creds).serverZone).isEqualTo(java.time.ZoneOffset.ofHours(1))
    }

    @Test fun `an archive address answers with a stream, or with an error page`() {
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Type", "video/mp2t").body("G....").build())
        assertThat(client.answersWithStream(server.url("/timeshift/a/b/60/2026-11-30:12-00/1.ts").toString())).isTrue()
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "text/html").body("<html>no</html>").build())
        assertThat(client.answersWithStream(server.url("/timeshift/x.ts").toString())).isFalse()
        server.enqueue(MockResponse.Builder().code(404).body("").build())
        assertThat(client.answersWithStream(server.url("/timeshift/y.ts").toString())).isFalse()
        assertThat(server.takeRequest().headers["Range"]).isEqualTo("bytes=0-1023")
    }

    @Test fun `empty category returns no streams`() {
        enqueue("{}")
        assertThat(client.liveStreams(creds, "9") { }).isEqualTo(0)
    }

    @Test fun `builds stream and xmltv urls with encoded credentials`() {
        val url = client.liveStreamUrl(creds, 101, listOf("m3u8"))
        assertThat(url).endsWith("/live/alice/s3cr%20et/101.m3u8")
        assertThat(client.xmltvUrl(creds)).contains("/xmltv.php?username=alice&password=s3cr%20et")
        assertThat(creds.toString()).doesNotContain("s3cr")
    }

    @Test fun `panel listing decodes titles and uses unix times`() {
        enqueue("""{"epg_listings":[
            {"title":"Q29sbGVnZSBGb290YmFsbDogU01VIGF0IFdha2UgRm9yZXN0","description":"TGl2ZSBmcm9tIFdpbnN0b24tU2FsZW0u","start":"2026-11-14 12:00:00","start_timestamp":"1794657600","stop_timestamp":"1794668400"},
            {"title":"Plain title","description":"","start_timestamp":1794668400,"stop_timestamp":"1794672000"},
            {"title":"","start_timestamp":"1794672000","stop_timestamp":"1794675600"},
            {"title":"QmFk","start_timestamp":"1794675600","stop_timestamp":"1794675600"}
        ]}""")
        val list = client.shortEpg(creds, 42)
        assertThat(list.map { it.title }).containsExactly("College Football: SMU at Wake Forest", "Plain title").inOrder()
        assertThat(list.first().description).isEqualTo("Live from Winston-Salem.")
        assertThat(list.first().startMillis).isEqualTo(1_794_657_600_000L)
        assertThat(server.takeRequest().url.queryParameter("action")).isEqualTo("get_short_epg")
        enqueue("[]")
        assertThat(client.shortEpg(creds, 42)).isEmpty()
        // Plain words that happen to be valid Base64 stay as they are.
        assertThat(decode64("News")).isEqualTo("News")
        assertThat(decode64("TmV3cw==")).isEqualTo("News")
    }
}
