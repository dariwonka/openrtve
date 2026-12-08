package es.openrtve.pluto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlutoTest {
    @Test
    fun `a session needs a token and builds the episode stream url`() {
        val session = Pluto.parseSession("""{"sessionToken":"T","stitcherParams":"?a=1&b=2","servers":{"stitcher":"https://s.example/"}}""")!!
        assertEquals("https://s.example/v2/stitch/hls/episode/E1/master.m3u8?a=1&b=2&jwt=T&masterJWTPassthrough=true", Pluto.streamUrl(session, "E1"))
        assertNull(Pluto.parseSession("""{"nada":1}"""))
        assertNull(Pluto.parseSession("no es json"))
    }

    @Test
    fun `only kids categories are kept, series and movies, without repeats`() {
        val body = """{"categories":[
            {"name":"Infantil","items":[
              {"_id":"s1","name":"Willy Fog","type":"series","covers":[{"aspectRatio":"2:3","url":"p"},{"aspectRatio":"16:9","url":"w"}]},
              {"_id":"m1","name":"Peli","type":"movie"},
              {"id":"x","name":"Otro","type":"live"}]},
            {"name":"Acción","items":[{"_id":"a1","name":"Rambo","type":"movie"}]},
            {"name":"Dibujos","items":[{"_id":"s1","name":"Willy Fog","type":"series"}]}]}"""
        val titles = Pluto.parseKids(body)
        assertEquals(listOf("s1", "m1"), titles.map { it.id })
        assertEquals("w", titles[0].image)
        assertTrue(titles[0].isSeries)
        assertTrue(!titles[1].isSeries)
        assertEquals(emptyList<PlutoTitle>(), Pluto.parseKids("{"))
    }

    @Test
    fun `episodes come ordered by season and number with their duration in seconds`() {
        val body = """{"seasons":[
            {"number":2,"episodes":[{"_id":"b","name":"B","number":1,"duration":600000}]},
            {"number":1,"episodes":[{"_id":"a2","name":"A2","number":2},{"_id":"a1","name":"A1","number":1,"season":1}]}]}"""
        val episodes = Pluto.parseEpisodes(body)
        assertEquals(listOf("a1", "a2", "b"), episodes.map { it.id })
        assertEquals(600, episodes.last().seconds)
        assertEquals(2, episodes.last().season)
    }
}
