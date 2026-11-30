package com.magstrem.core.data.sports

import com.magstrem.core.model.Broadcast
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.StandingRow
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamLine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Explicit JSON codec for cached sports data (core:model stays free of serialization annotations). */
internal object SportsCodec {
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull

    private fun team(t: Team) = buildJsonObject {
        put("id", t.id); put("name", t.name); t.shortName?.let { put("short", it) }; t.badgeUrl?.let { put("badge", it) }; t.country?.let { put("country", it) }
        t.color?.let { put("color", it) }; t.alternateColor?.let { put("color2", it) }
        put("alt", buildJsonArray { t.alternates.forEach { add(JsonPrimitive(it)) } })
    }

    private fun team(o: JsonObject) = Team(
        o.s("id")!!, o.s("name")!!, o.s("short"), (o["alt"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(), o.s("badge"), o.s("country"), o.s("color"), o.s("color2"),
    )

    fun encodeFixtures(list: List<Fixture>): String = buildJsonArray {
        list.forEach { f ->
            add(buildJsonObject {
                put("id", f.id); put("sport", f.sport.name); put("start", f.startMillis); put("status", f.status.name)
                put("lid", f.league.id); put("lname", f.league.name); f.league.country?.let { put("lcountry", it) }; f.league.badgeUrl?.let { put("lbadge", it) }
                put("home", team(f.home)); put("away", team(f.away))
                f.clock?.let { put("clock", it) }; f.homeScore?.let { put("hs", it) }; f.awayScore?.let { put("as", it) }
                f.venue?.let { put("venue", it) }; f.round?.let { put("round", it) }
                put("bc", buildJsonArray { f.broadcasts.forEach { b -> add(buildJsonObject { put("n", b.name); b.region?.let { put("r", it) } }) } })
                f.homeLine?.let { put("hl", line(it)) }; f.awayLine?.let { put("al", line(it)) }
                f.statusDetail?.let { put("detail", it) }; f.lastPlay?.let { put("last", it) }
            })
        }
    }.toString()

    fun decodeFixtures(raw: String): List<Fixture> = Json.parseToJsonElement(raw).jsonArray.map { e ->
        val o = e.jsonObject
        Fixture(
            id = o.s("id")!!, sport = Sport.valueOf(o.s("sport")!!),
            league = League(o.s("lid")!!, o.s("lname")!!, o.s("lcountry"), o.s("lbadge")),
            home = team(o["home"]!!.jsonObject), away = team(o["away"]!!.jsonObject),
            startMillis = o.l("start")!!, status = MatchStatus.valueOf(o.s("status")!!), clock = o.s("clock"),
            homeScore = o.i("hs"), awayScore = o.i("as"), venue = o.s("venue"), round = o.s("round"),
            broadcasts = (o["bc"] as? JsonArray)?.map { b -> b.jsonObject.let { Broadcast(it.s("n")!!, it.s("r")) } }.orEmpty(),
            homeLine = (o["hl"] as? JsonObject)?.let(::line), awayLine = (o["al"] as? JsonObject)?.let(::line),
            statusDetail = o.s("detail"), lastPlay = o.s("last"),
        )
    }

    private fun line(l: TeamLine) = buildJsonObject {
        put("p", buildJsonArray { l.periods.forEach { add(JsonPrimitive(it)) } }); l.record?.let { put("rec", it) }; l.rank?.let { put("rank", it) }
    }

    private fun line(o: JsonObject) = TeamLine((o["p"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty(), o.s("rec"), o.i("rank"))

    fun encodeTable(rows: List<StandingRow>): String = buildJsonArray {
        rows.forEach { r ->
            add(buildJsonObject {
                put("pos", r.position); put("team", team(r.team)); put("p", r.played); put("w", r.won); put("d", r.drawn); put("l", r.lost)
                r.goalsFor?.let { put("gf", it) }; r.goalsAgainst?.let { put("ga", it) }; put("pts", r.points); r.form?.let { put("form", it) }
            })
        }
    }.toString()

    fun decodeTable(raw: String): List<StandingRow> = Json.parseToJsonElement(raw).jsonArray.map { e ->
        val o = e.jsonObject
        StandingRow(o.i("pos")!!, team(o["team"]!!.jsonObject), o.i("p")!!, o.i("w")!!, o.i("d")!!, o.i("l")!!, o.i("gf"), o.i("ga"), o.i("pts")!!, o.s("form"))
    }
}
