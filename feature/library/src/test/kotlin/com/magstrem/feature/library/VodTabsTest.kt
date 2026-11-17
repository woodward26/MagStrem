package com.magstrem.feature.library

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.VodContentType
import org.junit.Test

class VodTabsTest {
    @Test fun `the on-demand button opens the landing tab, or the last one used`() {
        assertThat(vodLandingKind("MOVIE", "SERIES")).isEqualTo(LibraryKind.MOVIES)
        assertThat(vodLandingKind("SERIES", "MOVIE")).isEqualTo(LibraryKind.SERIES)
        assertThat(vodLandingKind("LAST", "SERIES")).isEqualTo(LibraryKind.SERIES)
        assertThat(vodLandingKind("LAST", "MOVIE")).isEqualTo(LibraryKind.MOVIES)
        assertThat(vodLandingKind("garbage", "SERIES")).isEqualTo(LibraryKind.MOVIES)
    }

    @Test fun `each tab has its own route and content type`() {
        assertThat(LibraryKind.MOVIES.route()).isEqualTo(MoviesRoute)
        assertThat(LibraryKind.SERIES.route()).isEqualTo(TvShowsRoute)
        assertThat(LibraryKind.SERIES.contentType).isEqualTo(VodContentType.SERIES)
        assertThat(emptyTitle(LibraryKind.MOVIES)).isEqualTo("No movies in this playlist")
        assertThat(emptyTitle(LibraryKind.SERIES)).isEqualTo("No TV shows in this playlist")
    }
}
