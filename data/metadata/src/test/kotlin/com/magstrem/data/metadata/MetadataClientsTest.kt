package com.magstrem.data.metadata

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.RatingSource
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class MetadataClientsTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                val key = request.url.queryParameter("api_key") ?: request.url.queryParameter("apikey")
                val bearer = request.headers["Authorization"]
                if (key == "bad") return MockResponse.Builder().code(401).body("{}").build()
                return when {
                    path.endsWith("/search/movie") -> ok("""{"results":[
                        {"id":603,"title":"The Matrix","release_date":"1999-03-30","poster_path":"/m.jpg","popularity":80.0},
                        {"id":604,"title":"The Matrix Reloaded","release_date":"2003-05-15","popularity":60.0},
                        {"id":9,"title":"Matrix","release_date":"1973-01-01","popularity":1.0}]}""")
                    path.endsWith("/movie/603") -> ok(MOVIE.replace("BEARER", bearer.orEmpty()))
                    path.endsWith("/tv/90") -> ok(SERIES)
                    path.endsWith("/find/tt0133093") -> ok("""{"movie_results":[{"id":603,"title":"The Matrix","release_date":"1999-03-30"}],"tv_results":[]}""")
                    path == "/omdb/" && request.url.queryParameter("i") == "tt0133093" -> ok(OMDB)
                    path == "/omdb/" -> ok("""{"Response":"False","Error":"Incorrect IMDb ID."}""")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun ok(body: String) = MockResponse.Builder().body(body).build()
    private fun tmdb(key: String = "k") = TmdbClient(http, key, apiBase = server.url("/3/"), imageBase = "https://img/")

    @Test fun `search, match and details`() {
        val results = tmdb().searchMovie("The Matrix", 1999)
        val best = MetadataMatcher.best(CleanTitle("The Matrix", 1999), results)!!
        assertThat(best.tmdbId).isEqualTo(603)
        assertThat(best.posterUrl).isEqualTo("https://img/w342/m.jpg")

        val d = tmdb().details(603, isTv = false)
        assertThat(d.studioName).isEqualTo("Village Roadshow Pictures") // first company that has a logo
        assertThat(d.studioLogoUrl).endsWith("/w300/vrp.png")
        assertThat(d.title).isEqualTo("The Matrix")
        assertThat(d.year).isEqualTo(1999)
        assertThat(d.runtimeMinutes).isEqualTo(136)
        assertThat(d.genres).containsExactly("Action", "Science Fiction")
        assertThat(d.imdbId).isEqualTo("tt0133093")
        assertThat(d.certification).isEqualTo("R")
        assertThat(d.cast.map { it.name to it.role }).containsExactly("Keanu Reeves" to "Neo", "Carrie-Anne Moss" to "Trinity").inOrder()
        assertThat(d.directors.map { it.name }).containsExactly("Lana Wachowski", "Lilly Wachowski")
        assertThat(d.writers.single().name).isEqualTo("Lilly Wachowski")
        assertThat(d.similar.single().title).isEqualTo("Dark City")
        assertThat(server.takeRequest().url.queryParameter("api_key")).isEqualTo("k")
    }

    @Test fun `title logo, network and where it streams come with the details`() {
        val d = TmdbClient(http, "k", language = "en-GB", apiBase = server.url("/3/"), imageBase = "https://img/").details(90, isTv = true)
        // English PNG logo with the best vote; the Italian one and the SVG are skipped.
        assertThat(d.logoUrl).isEqualTo("https://img/w500/en-best.png")
        // The first network with a PNG wordmark.
        assertThat(d.network).isEqualTo(ProviderDto("Streamflix", "https://img/w300/sf.png", fromJustWatch = false))
        // The viewer's country (GB), subscription only, by display priority.
        assertThat(d.streaming).isEqualTo(ProviderDto("Streamflix", "https://img/w154/sf-icon.jpg", fromJustWatch = true))
        val req = server.takeRequest().url
        assertThat(req.queryParameter("append_to_response")).contains("images,watch/providers")
        assertThat(req.queryParameter("include_image_language")).isEqualTo("en,en,null")
    }

    @Test fun `no provider when TMDB lists none for the viewer's country, and none of it for a film without it`() {
        val d = TmdbClient(http, "k", language = "fr-CA", apiBase = server.url("/3/"), imageBase = "https://img/").details(90, isTv = true)
        assertThat(d.logoUrl).isEqualTo("https://img/w500/en-best.png") // no French logo: the English one
        assertThat(d.streaming).isNull() // nothing listed for Canada
        val m = tmdb().details(603, isTv = false)
        assertThat(m.logoUrl).isNull()
        assertThat(m.network).isNull()
        assertThat(m.streaming).isNull()
    }

    @Test fun `v4 token is sent as bearer, not as a query parameter`() {
        val token = "eyJhbGciOiJIUzI1NiJ9." + "a".repeat(60) + ".signature"
        tmdb(token).findByImdb("tt0133093")
        val req = server.takeRequest()
        assertThat(req.headers["Authorization"]).isEqualTo("Bearer $token")
        assertThat(req.url.queryParameter("api_key")).isNull()
    }

    @Test fun `ambiguous or wrong-year results are not matched`() {
        val results = tmdb().searchMovie("Matrix", null)
        assertThat(MetadataMatcher.best(CleanTitle("Matrix", 2021), results)).isNull()
        assertThat(MetadataMatcher.best(CleanTitle("Completely Different Film", 1999), results)).isNull()
    }

    @Test fun `omdb ratings map to the three published sources`() {
        val ratings = OmdbClient(http, "k", server.url("/omdb/")).ratings("tt0133093")
        assertThat(ratings.map { RatingSource.valueOf(it.source) to it.percent }).containsExactly(
            RatingSource.IMDB to 87, RatingSource.ROTTEN_TOMATOES to 83, RatingSource.METACRITIC to 73,
        ).inOrder()
        val e = assertThrows(MetadataException::class.java) { OmdbClient(http, "k", server.url("/omdb/")).ratings("tt000") }
        assertThat(e.kind).isEqualTo(MetadataException.Kind.NOT_FOUND)
    }

    @Test fun `bad keys are reported as such`() {
        assertThat(assertThrows(MetadataException::class.java) { tmdb("bad").searchMovie("x", null) }.kind).isEqualTo(MetadataException.Kind.INVALID_KEY)
        assertThat(assertThrows(MetadataException::class.java) { OmdbClient(http, "bad", server.url("/omdb/")).ratings("tt0133093") }.kind)
            .isEqualTo(MetadataException.Kind.INVALID_KEY)
    }

    private companion object {
        const val MOVIE = """{"id":603,"title":"The Matrix","release_date":"1999-03-30","runtime":136,"overview":"A hacker...","tagline":"Free your mind",
            "genres":[{"id":28,"name":"Action"},{"id":878,"name":"Science Fiction"}],"poster_path":"/m.jpg","backdrop_path":"/b.jpg",
            "vote_average":8.2,"vote_count":25000,"external_ids":{"imdb_id":"tt0133093"},
            "production_companies":[{"id":1,"name":"Groucho II","logo_path":null},{"id":79,"name":"Village Roadshow Pictures","logo_path":"/vrp.png"}],
            "release_dates":{"results":[{"iso_3166_1":"US","release_dates":[{"certification":""},{"certification":"R"}]}]},
            "credits":{"cast":[{"id":6384,"name":"Keanu Reeves","character":"Neo","profile_path":"/k.jpg"},{"id":530,"name":"Carrie-Anne Moss","character":"Trinity"}],
              "crew":[{"id":1,"name":"Lana Wachowski","job":"Director","department":"Directing"},{"id":2,"name":"Lilly Wachowski","job":"Director","department":"Directing"},
                      {"id":2,"name":"Lilly Wachowski","job":"Writer","department":"Writing"},{"id":3,"name":"Bill Pope","job":"Director of Photography","department":"Camera"}]},
            "similar":{"results":[{"id":2666,"title":"Dark City","release_date":"1998-02-27"}]}}"""
        const val SERIES = """{"id":90,"name":"The Envoy","first_air_date":"2023-04-20","genres":[{"id":18,"name":"Drama"}],
            "networks":[{"id":1,"name":"Old Net","logo_path":"/old.svg"},{"id":213,"name":"Streamflix","logo_path":"/sf.png"}],
            "images":{"logos":[{"file_path":"/it.png","iso_639_1":"it","vote_average":9.0},{"file_path":"/en-low.png","iso_639_1":"en","vote_average":3.0},
              {"file_path":"/en-best.png","iso_639_1":"en","vote_average":5.2},{"file_path":"/en.svg","iso_639_1":"en","vote_average":8.0},
              {"file_path":"/plain.png","iso_639_1":null,"vote_average":9.9}]},
            "watch/providers":{"results":{"GB":{"link":"https://example.org","flatrate":[
              {"provider_name":"Second","logo_path":"/second.jpg","display_priority":7},{"provider_name":"Streamflix","logo_path":"/sf-icon.jpg","display_priority":1}],
              "buy":[{"provider_name":"Shop","logo_path":"/shop.jpg","display_priority":0}]},
              "US":{"flatrate":[{"provider_name":"Other","logo_path":"/o.jpg","display_priority":1}]}}}}"""
        const val OMDB = """{"Title":"The Matrix","Response":"True","Ratings":[{"Source":"Internet Movie Database","Value":"8.7/10"},
            {"Source":"Rotten Tomatoes","Value":"83%"},{"Source":"Metacritic","Value":"73/100"}]}"""
    }
}
