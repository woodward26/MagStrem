package com.magstrem.data.metadata

import com.google.common.truth.Truth.assertThat
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class TmdbPeopleTest {
    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<RecordedRequest>()

    private val person = """{"id":6193,"name":"Leonardo DiCaprio","biography":"An American actor.","birthday":"1974-11-11","deathday":null,
        "place_of_birth":"Los Angeles, California, USA","known_for_department":"Acting","profile_path":"/leo.jpg","imdb_id":"tt0000138",
        "images":{"profiles":[{"file_path":"/a.jpg"},{"file_path":"/b.jpg"}]},"external_ids":{"imdb_id":"nm0000138"},
        "combined_credits":{
          "cast":[{"id":27205,"media_type":"movie","title":"Inception","release_date":"2010-07-15","poster_path":"/i.jpg","backdrop_path":"/ib.jpg","vote_average":8.4,"vote_count":35000,"popularity":90.5,"character":"Cobb"},
                  {"id":1,"media_type":"tv","name":"A Talk Show","first_air_date":"2009-01-01","genre_ids":[10767,35],"vote_count":900,"character":"Himself"},
                  {"id":2,"media_type":"tv","name":"A Miniseries","first_air_date":"","genre_ids":[18],"vote_count":0,"character":"Jack"}],
          "crew":[{"id":11324,"media_type":"movie","title":"Shutter Island","release_date":"2010-02-14","department":"Production","job":"Executive Producer","vote_average":8.2,"vote_count":20000,"popularity":40.0}]}}"""

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val body = when (request.url.encodedPath) {
                    "/3/person/6193" -> person
                    "/3/company/41077" -> """{"id":41077,"name":"A24","description":"","headquarters":"New York City, New York, USA","origin_country":"US","logo_path":"/a24.png","parent_company":null}"""
                    "/3/discover/movie" -> """{"results":[{"id":1,"title":"Moonlight","release_date":"2016-10-21","poster_path":"/m.jpg","popularity":30}]}"""
                    "/3/genre/movie/list" -> """{"genres":[{"id":27,"name":"Horror"},{"id":878,"name":"Science Fiction"}]}"""
                    else -> return MockResponse.Builder().code(404).build()
                }
                return MockResponse.Builder().body(body).build()
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun tmdb() = TmdbClient(OkHttpClient(), "k", apiBase = server.url("/3/"), imageBase = "https://img/")

    @Test fun `a person's page comes in one request with every credit, role and department`() {
        val p = tmdb().person(6193)
        assertThat(seen.single().url.queryParameter("append_to_response")).isEqualTo("combined_credits,images,external_ids")
        assertThat(p.name).isEqualTo("Leonardo DiCaprio")
        assertThat(p.deathday).isNull()
        assertThat(p.placeOfBirth).isEqualTo("Los Angeles, California, USA")
        assertThat(p.imdbId).isEqualTo("nm0000138")
        assertThat(p.profileUrl).isEqualTo("https://img/w300/leo.jpg")
        assertThat(p.images).containsExactly("https://img/h632/a.jpg", "https://img/h632/b.jpg")
        val inception = p.credits.single { it.tmdbId == 27205L }
        assertThat(inception.character).isEqualTo("Cobb")
        assertThat(inception.department).isEqualTo("Acting")
        assertThat(inception.backdropUrl).isEqualTo("https://img/w1280/ib.jpg")
        assertThat(inception.year).isEqualTo(2010)
        val crew = p.credits.single { it.tmdbId == 11324L }
        assertThat(crew.job).isEqualTo("Executive Producer")
        assertThat(crew.department).isEqualTo("Production")
        assertThat(p.credits.none { it.title == "A Talk Show" }).isTrue() // talk shows and news are not a filmography
        val series = p.credits.single { it.isTv }
        assertThat(series.year).isNull() // no date
        assertThat(series.rating).isNull() // no votes: no rating shown
    }

    @Test fun `company, discover and genres`() {
        val c = tmdb().company(41077)
        assertThat(c.description).isNull() // empty is not a description
        assertThat(c.headquarters).isEqualTo("New York City, New York, USA")
        assertThat(c.logoUrl).isEqualTo("https://img/w300/a24.png")
        assertThat(tmdb().discover(false, companyId = 41077).map { it.title }).containsExactly("Moonlight")
        val q = seen.last()
        assertThat(q.url.queryParameter("with_companies")).isEqualTo("41077")
        assertThat(q.url.queryParameter("sort_by")).isEqualTo("popularity.desc")
        assertThat(tmdb().genres(false).map { it.name }).containsExactly("Horror", "Science Fiction")
    }
}
