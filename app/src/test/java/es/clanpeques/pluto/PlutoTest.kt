package es.clanpeques.pluto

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
              {"_id":"s1","name":"Willy Fog","type":"series","covers":[{"aspectRatio":"2:3","url":"https://x.test/p.jpg"},{"aspectRatio":"16:9","url":"https://x.test/w.jpg"}]},
              {"_id":"m1","name":"Peli","type":"movie"},
              {"id":"x","name":"Otro","type":"live"}]},
            {"name":"Acción","items":[{"_id":"a1","name":"Rambo","type":"movie"}]},
            {"name":"Dibujos","items":[{"_id":"s1","name":"Willy Fog","type":"series"}]}]}"""
        val titles = Pluto.parseKids(body)
        assertEquals(listOf("s1", "m1"), titles.map { it.id })
        assertEquals("https://x.test/w.jpg", titles[0].image)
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

    @Test
    fun `the cover is found whatever shape the api gives it`() {
        val body = """{"categories":[{"name":"Kids","items":[
            {"_id":"a","name":"A","type":"series","images":[{"type":"poster","url":"https://x.test/p.jpg"},{"type":"featuredImage","url":"https://x.test/f.jpg"}]},
            {"_id":"b","name":"B","type":"series","featuredImage":{"path":"/series/b/f.jpg"}},
            {"_id":"c","name":"C","type":"series"},
            {"_id":"d","name":"D","type":"movie"}]}]}"""
        val titles = Pluto.parseKids(body).associateBy { it.id }
        assertEquals("https://x.test/f.jpg", titles.getValue("a").image)
        assertEquals("https://images.pluto.tv/series/b/f.jpg?h=360&w=640", titles.getValue("b").image)
        assertNull(titles.getValue("c").image)
        with(Pluto) { assertEquals("https://images.pluto.tv/series/c/featuredImage.jpg?h=360&w=640", titles.getValue("c").asItem().imageUrl) }
        assertNull(titles.getValue("d").image)
    }

    @Test
    fun `http images are upgraded to https`() {
        val body = """{"categories":[{"name":"Kids","items":[{"_id":"a","name":"A","type":"series","covers":[{"aspectRatio":"16:9","url":"http://images.pluto.tv/a.jpg"}]}]}]}"""
        assertEquals("https://images.pluto.tv/a.jpg?h=360&w=640", Pluto.parseKids(body).single().image)
    }

    @Test
    fun `api image addresses move to the image host`() {
        assertEquals("https://images.pluto.tv/series/s/poster.jpg?h=360&w=640", Pluto.imageUrl("http://api.pluto.tv/v3/images/series/s/poster.jpg"))
        assertEquals("https://images.pluto.tv/episodes/e/thumb.jpg?h=360&w=640", Pluto.imageUrl("/v3/images/episodes/e/thumb.jpg"))
        assertEquals("https://otro.test/a.jpg", Pluto.imageUrl("https://otro.test/a.jpg"))
    }
}
