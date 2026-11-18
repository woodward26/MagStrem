package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.fail
import org.junit.Test
import java.util.zip.GZIPInputStream
import kotlin.random.Random

/**
 * ESPN's feed is unofficial and changes without notice. The recorded NBA summary (LAL at DET, 2026-11-08) is served
 * as recorded, with new fields added everywhere, with parts in unexpected shapes, and broken: new fields must change
 * nothing, and anything the app cannot read must come back as [SportsException.Kind.MALFORMED], never as a crash.
 */
class EspnResilienceTest {
    private val recorded: String = GZIPInputStream(javaClass.getResourceAsStream("/espn/live-2026-11-08/sum_basketball_nba.json.gz")!!).bufferedReader().use { it.readText() }
    @Volatile private var body: String = recorded
    @Volatile private var code: Int = 200
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().code(code).body(Buffer().writeUtf8(body)).build()
        }
        start()
    }
    private val espn = EspnProvider(OkHttpClient(), base = server.url("/"))
    private val id = "ESPN:basketball/nba:401909946"

    @After fun stop() = server.close()

    /** Adds 1–3 unknown fields (strings, numbers, nested objects and arrays) to every object in the tree. */
    private fun withExtraFields(e: JsonElement, rnd: Random): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { (_, v) -> withExtraFields(v, rnd) } + (0 until 1 + rnd.nextInt(3)).associate { i ->
            "zz_new_${rnd.nextInt(1_000_000)}_$i" to when (rnd.nextInt(4)) {
                0 -> JsonPrimitive("added by the source")
                1 -> JsonPrimitive(rnd.nextDouble())
                2 -> JsonObject(mapOf("nested" to JsonArray(listOf(JsonPrimitive(1), JsonPrimitive("x")))))
                else -> JsonArray(listOf(JsonObject(emptyMap())))
            }
        })
        is JsonArray -> JsonArray(e.map { withExtraFields(it, rnd) })
        else -> e
    }

    @Test fun `new fields anywhere change nothing`() {
        val plain = espn.detail(id)
        repeat(3) { seed ->
            body = withExtraFields(Json.parseToJsonElement(recorded), Random(seed)).toString()
            val mutated = espn.detail(id)
            assertThat(mutated.fixture).isEqualTo(plain.fixture)
            assertThat(mutated.basketball).isEqualTo(plain.basketball)
            assertThat(mutated.players).isEqualTo(plain.players)
            assertThat(mutated.winProbabilityHome).isEqualTo(plain.winProbabilityHome)
            assertThat(mutated.basketball!!.shots).hasSize(159)
        }
    }

    @Test fun `optional parts in an unexpected shape are left out, the rest still reads`() {
        val root = Json.parseToJsonElement(recorded).jsonObject
        body = JsonObject(root + mapOf("plays" to JsonPrimitive("moved"), "boxscore" to JsonArray(emptyList()), "winprobability" to JsonObject(emptyMap()))).toString()
        val d = espn.detail(id)
        assertThat(d.fixture.home.color).isEqualTo("#1d428a")
        assertThat(d.basketball).isNull() // no plays to chart
        assertThat(d.players).isEmpty()
        assertThat(d.winProbabilityHome).isEmpty()
    }

    private fun expectMalformed() {
        try {
            espn.detail(id)
            fail("expected MALFORMED")
        } catch (e: SportsException) {
            assertThat(e.kind).isEqualTo(SportsException.Kind.MALFORMED)
        }
    }

    @Test fun `broken JSON is reported as malformed`() {
        body = recorded.substring(0, recorded.length / 2) // cut off mid-answer
        expectMalformed()
        body = "<html>Service Unavailable</html>"
        expectMalformed()
        body = "[1, 2, 3]" // valid JSON, not an object
        expectMalformed()
    }

    @Test fun `a game whose teams can no longer be read is reported as malformed`() {
        val root = Json.parseToJsonElement(recorded).jsonObject
        val header = root["header"]!!.jsonObject
        val comp = (header["competitions"] as JsonArray)[0].jsonObject
        body = JsonObject(root + ("header" to JsonObject(header + ("competitions" to JsonArray(listOf(JsonObject(comp + ("competitors" to JsonPrimitive("renamed"))))))))).toString()
        expectMalformed()
    }

    @Test fun `a server error is an HTTP failure, not a crash`() {
        code = 500
        body = "oops"
        try {
            espn.detail(id)
            fail("expected HTTP")
        } catch (e: SportsException) {
            assertThat(e.kind).isEqualTo(SportsException.Kind.HTTP)
        }
    }
}
