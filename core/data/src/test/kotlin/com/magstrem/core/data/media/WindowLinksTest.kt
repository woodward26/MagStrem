package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaSourceType
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.StreamPlayability
import com.magstrem.core.model.VodLinks
import com.magstrem.core.playback.StreamTags
import org.junit.Test

class WindowLinksTest {
    private fun link(id: String, name: String, priority: Int = 0, size: Long? = null, playability: StreamPlayability = StreamPlayability.DIRECT, kind: SourceKind = SourceKind.ADDON) =
        VodSource(id, kind, "Links", name, null, StreamTags.parse(name), null, playability = playability, sizeBytes = size, priority = priority)

    @Test fun `only the IPTV provider's titles ask add-ons first, unless links are add-ons only`() {
        for (links in listOf(VodLinks.PROVIDER_FIRST, VodLinks.ADDONS_FIRST, VodLinks.ADDONS_ONLY)) {
            assertThat(WindowLinks.addonsFirst(MediaSourceType.XTREAM, links)).isTrue()
        }
        assertThat(WindowLinks.addonsFirst(MediaSourceType.XTREAM, VodLinks.PROVIDER_ONLY)).isFalse()
        // A server's own copy uses no IPTV stream: it plays as itself, except when only add-on links are wanted.
        assertThat(WindowLinks.addonsFirst(MediaSourceType.JELLYFIN, VodLinks.PROVIDER_FIRST)).isFalse()
        assertThat(WindowLinks.addonsFirst(MediaSourceType.PLEX, VodLinks.ADDONS_FIRST)).isFalse()
        assertThat(WindowLinks.addonsFirst(MediaSourceType.SMB, VodLinks.ADDONS_ONLY)).isTrue()
        // An add-on's own catalogue entry, and recordings or catch-up (no source), are never looked up again.
        assertThat(WindowLinks.addonsFirst(MediaSourceType.ADDON, VodLinks.ADDONS_ONLY)).isFalse()
        assertThat(WindowLinks.addonsFirst(null, VodLinks.ADDONS_ONLY)).isFalse()
    }

    @Test fun `a window takes direct links, 1080p or less first, then unknown size, then 4K`() {
        val ranked = WindowLinks.ranked(listOf(
            link("uhd", "2160p HDR10"),
            link("unknown", "Some stream"),
            link("hd", "1080p WEB-DL"),
            link("sd", "720p"),
            link("torrent", "1080p", playability = StreamPlayability.DEBRID_REQUIRED),
            link("page", "1080p", playability = StreamPlayability.EXTERNAL_ONLY),
            link("own", "1080p", kind = SourceKind.LIBRARY),
        ))
        // At most three kept to fall back on; torrents (need a go-ahead for the debrid service), web pages and
        // library copies are left out.
        assertThat(ranked.map { it.id }).containsExactly("hd", "sd", "unknown").inOrder()
        assertThat(WindowLinks.ranked(listOf(link("uhd", "2160p"), link("torrent", "720p", playability = StreamPlayability.DEBRID_REQUIRED))).map { it.id })
            .containsExactly("uhd")
    }

    @Test fun `equal links go by the viewer's add-on order, then the smaller file`() {
        val ranked = WindowLinks.ranked(listOf(
            link("second-big", "1080p", priority = 1, size = 9_000_000_000),
            link("second-small", "1080p", priority = 1, size = 2_000_000_000),
            link("first", "1080p", priority = 0, size = 30_000_000_000),
        ))
        assertThat(ranked.map { it.id }).containsExactly("first", "second-small", "second-big").inOrder()
    }

    @Test fun `the provider's copy comes after the add-on links, or not at all when links are add-ons only`() {
        val own = WindowLink.Own("Provider on demand", account = 7)
        val found = listOf(link("hd", "1080p"))
        assertThat(WindowLinks.order(found, own, addonsFirst = true, ownAllowed = true).map { it::class }).containsExactly(WindowLink.Addon::class, WindowLink.Own::class).inOrder()
        assertThat(WindowLinks.order(found, own, addonsFirst = true, ownAllowed = false)).containsExactly(WindowLink.Addon(found[0]))
        assertThat(WindowLinks.order(emptyList(), own, addonsFirst = true, ownAllowed = true)).containsExactly(own)
        assertThat(WindowLinks.order(emptyList(), own, addonsFirst = true, ownAllowed = false)).isEmpty()
        assertThat(WindowLinks.order(found, own, addonsFirst = false, ownAllowed = true)).containsExactly(own)
    }

    @Test fun `the menu says which copy plays`() {
        assertThat(WindowLink.Addon(link("hd", "1080p WEB-DL")).label).isEqualTo("Playing an add-on link: Links\u20031080p. Your IPTV streams stay free.")
        assertThat(WindowLink.Own("Provider on demand", account = 7).label).isEqualTo("Playing from your IPTV provider (uses one of its streams)")
        assertThat(WindowLink.Own("Home server", account = null).label).isEqualTo("Playing from Home server")
    }

    @Test fun `an add-on catalogue entry with the same title and year gives the IMDb id`() {
        fun hit(title: String, year: Int?, imdb: String?, type: MediaType = MediaType.MOVIE) = MediaItem(MediaKey(9, "movie|$imdb"), type, title, year = year, imdbId = imdb)
        val hits = listOf(hit("Dune", 1984, "tt0087182"), hit("Dune", 2021, "tt1160419"), hit("Dune: Part Two", 2024, "tt15239678"), hit("Dune", 2021, "tt1160419", MediaType.SERIES))
        // Provider names carry tags and the year; both are read.
        assertThat(WindowLinks.matchImdb("EN - Dune (2021) 4K", null, MediaType.MOVIE, hits)).isEqualTo("tt1160419")
        assertThat(WindowLinks.matchImdb("Dune", 1984, MediaType.MOVIE, hits)).isEqualTo("tt0087182")
        // No year: two different films share the name, so neither is guessed.
        assertThat(WindowLinks.matchImdb("Dune", null, MediaType.MOVIE, hits)).isNull()
        assertThat(WindowLinks.matchImdb("Dune: Part Two", null, MediaType.MOVIE, hits)).isEqualTo("tt15239678")
        assertThat(WindowLinks.matchImdb("Dune", 2000, MediaType.MOVIE, hits)).isNull()
        // Entries without an IMDb id cannot find links.
        assertThat(WindowLinks.matchImdb("Night Train", 2021, MediaType.MOVIE, listOf(hit("Night Train", 2021, null)))).isNull()
        assertThat(WindowLinks.searchText("|EN| Night Train (2021) 1080p")).isEqualTo("Night Train")
    }
}
