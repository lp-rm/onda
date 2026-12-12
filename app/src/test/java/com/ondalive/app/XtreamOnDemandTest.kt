package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URI

class XtreamOnDemandTest {
    private val source =
        "https://provider.test:8443/tv/get.php?username=tv%2Btest&password=p%40ss%2Fword&type=m3u_plus&output=ts"

    @Test
    fun `builds credential-safe stream paths under the saved server directory`() {
        val catalog = requireNotNull(XtreamOnDemand.from(Playlist("account", "Test", emptyList(), source, xtream = true)))
        val title = OnDemandTitle("65", "A film", null, "MKV")
        val movie = catalog.movie(title)
        val episode = catalog.episode(title, OnDemandEpisode("65", "Episode 1", "m3u8"))

        assertEquals("https://provider.test:8443/tv/movie/tv%2Btest/p%40ss%2Fword/65.mkv", movie.url)
        assertEquals("https://provider.test:8443/tv/series/tv%2Btest/p%40ss%2Fword/65.m3u8", episode.url)
        assertEquals(HLS_MIME_TYPE, episode.mimeType)
        assertEquals(movie.id, catalog.movie(title.copy(name = "Renamed film")).id)
        assertNotEquals(movie.id, episode.id)
    }

    @Test
    fun `recognizes compatible saved M3U links and rejects an unrelated or incomplete source`() {
        assertNotNull(XtreamOnDemand.from(Playlist("account", "Test", emptyList(), source)))
        assertNull(XtreamOnDemand.from(Playlist("public", "Test", emptyList(), "https://provider.test/live.m3u")))
        assertNull(XtreamOnDemand.from(Playlist("missing", "Test", emptyList(), "https://provider.test/get.php?username=me")))
    }

    @Test
    fun `compressed search skips unmatched metadata and returns the later matching titles`() {
        val index = CatalogSearchIndex.build(URI("https://provider.test/catalog/player_api.php")) { add ->
            add(OnDemandTitle("1", "Coração 🎞", "art/科幻\u0000.png", "mp4"))
            add(OnDemandTitle("2", "Café na Neve", "art/poster.jpg", "mkv"))
            add(OnDemandTitle("2", "Café na Neve", null, "ts"))
            add(OnDemandTitle("3", "Entre as árvores", null, "mp4"))
            add(OnDemandTitle("4", "Neve no Café", null, null))
        }

        assertEquals(
            listOf(
                OnDemandTitle("2", "Café na Neve", "https://provider.test/catalog/art/poster.jpg", "mkv"),
                OnDemandTitle("4", "Neve no Café", null, null),
            ),
            index.find(channelSearchTerms("neve caf")) {},
        )
    }
}
