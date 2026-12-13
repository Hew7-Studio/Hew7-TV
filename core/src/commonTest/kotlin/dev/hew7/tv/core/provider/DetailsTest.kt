package dev.hew7.tv.core.provider

import dev.hew7.tv.core.provider.xtream.XtreamParser
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

private fun src(text: String) = Buffer().writeUtf8(text)

class DetailsTest {

    @Test
    fun readsMovieDetails() {
        val d = XtreamParser.movieDetails(src("""
            {"info":{"plot":"A ‮heist‬ story.","genre":"Crime","cast":"A, B","director":"C",
              "duration":"01:52:10","releasedate":"2019-05-01","rating":"7.4",
              "movie_image":"https://img.example/p.jpg","backdrop_path":["https://img.example/b.jpg"]},
             "movie_data":{"stream_id":5}}
        """))
        assertEquals("A heist story.", d.plot)
        assertEquals("2019", d.year)
        assertEquals("7.4", d.rating)
        assertEquals("https://img.example/p.jpg", d.poster)
        assertEquals("https://img.example/b.jpg", d.backdrop)
    }

    @Test
    fun toleratesEmptyOrOddMovieInfo() {
        val d = XtreamParser.movieDetails(src("""{"info":[],"movie_data":{}}"""))
        assertNull(d.plot)
        val bad = XtreamParser.movieDetails(src("""{"info":{"movie_image":"javascript:alert(1)","rating":"0","backdrop_path":"file:///x"}}"""))
        assertNull(bad.poster)
        assertNull(bad.backdrop)
        assertNull(bad.rating)
        assertFailsWith<ProviderException> { XtreamParser.movieDetails(src("[1,2]")) }
        assertFailsWith<ProviderException> { XtreamParser.movieDetails(src("not json")) }
    }

    @Test
    fun readsSeriesWithEpisodesAsObject() {
        val s = XtreamParser.seriesDetails(src("""
            {"seasons":[{"season_number":1,"name":"First"}],
             "info":{"name":"Show","plot":"P"},
             "episodes":{"2":[{"id":"21","episode_num":1,"season":2,"title":"Two-one","container_extension":"mkv"}],
                         "1":[{"id":"12","episode_num":2,"season":1,"title":"One-two","info":{"duration_secs":"1500"}},
                              {"id":"11","episode_num":1,"season":1,"title":"One-one"},
                              {"id":"../bad","episode_num":3,"season":1,"title":"Bad"}]}}
        """))
        assertEquals(listOf(1, 2), s.seasons.map { it.number })
        assertEquals("First", s.seasons[0].name)
        assertEquals("Season 2", s.seasons[1].name)
        assertEquals(listOf("11", "12"), s.seasons[0].episodes.map { it.id })
        assertEquals(1500, s.seasons[0].episodes[1].durationSeconds)
        assertEquals(StreamLocator.Xtream(ContentKind.SERIES, "21", "mkv"), s.seasons[1].episodes[0].stream)
    }

    @Test
    fun readsSeriesWithEpisodesAsList() {
        val s = XtreamParser.seriesDetails(src("""{"episodes":[[{"id":"1","season":1,"episode_num":1}]],"info":{}}"""))
        assertEquals("Episode 1", s.seasons.single().episodes.single().title)
    }
}
