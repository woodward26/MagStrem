package com.magstrem.data.mediaservers

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaType
import com.magstrem.data.xtream.XtreamClient
import com.magstrem.data.xtream.XtreamCredentials
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Panels whose full film list is empty or too slow still list their films per category. */
class XtreamVodFallbackTest {
    private lateinit var server: MockWebServer
    private val asked = CopyOnWriteArrayList<String>()
    private var fullList: () -> MockResponse = { ok("[]") }

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val q = request.url
                val action = q.queryParameter("action")
                val cat = q.queryParameter("category_id")
                asked += listOfNotNull(action, cat).joinToString(":")
                return when {
                    // Categories as an index-keyed object, as some panels send them.
                    action == "get_vod_categories" -> ok("""{"0":{"category_id":"1","category_name":"A"},"1":{"category_id":"2","category_name":"B"}}""")
                    action == "get_vod_streams" && cat == null -> fullList()
                    action == "get_vod_streams" && cat == "1" -> ok("""[{"stream_id":11,"name":"Old","container_extension":"mp4","added":"100"}]""")
                    action == "get_vod_streams" && cat == "2" -> ok("""{"0":{"stream_id":21,"name":"New","container_extension":"mkv","added":"300"},"1":{"stream_id":22,"name":"Mid","container_extension":"mp4","added":"200"}}""")
                    else -> ok("[]")
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun ok(body: String) = MockResponse.Builder().body(body).build()
    private fun client(http: OkHttpClient = OkHttpClient()) = XtreamVodClient(XtreamClient(http), 3, XtreamCredentials(server.url("/").toString(), "u", "p"))

    @Test fun `an empty full list is loaded per category, newest first`() {
        val c = client()
        assertThat(c.recentlyAdded(10, MediaType.MOVIE).map { it.title }).containsExactly("New", "Mid", "Old").inOrder()
        assertThat(asked.toList()).containsAtLeast("get_vod_streams", "get_vod_categories", "get_vod_streams:1", "get_vod_streams:2")
    }

    @Test fun `a full list that times out is loaded per category, and not asked again for a while`() {
        fullList = { ok("[]").newBuilder().headersDelay(3, TimeUnit.SECONDS).build() }
        val c = client(OkHttpClient.Builder().readTimeout(500, TimeUnit.MILLISECONDS).build())
        assertThat(c.recentlyAdded(2, MediaType.MOVIE).map { it.title }).containsExactly("New", "Mid").inOrder()
        asked.clear()
        // A larger request than the kept list goes back to the panel: straight to the categories this time.
        c.recentlyAdded(100, MediaType.MOVIE)
        assertThat(asked.toList()).doesNotContain("get_vod_streams")
        assertThat(asked.toList()).contains("get_vod_streams:2")
    }

    @Test fun `category libraries read index-keyed lists`() {
        assertThat(client().libraries().filter { it.kind == MediaType.MOVIE }.map { it.name }).containsExactly("A", "B").inOrder()
        assertThat(client().items("vod:2", 0, 10).items.map { it.title }).containsExactly("New", "Mid").inOrder()
    }
}
