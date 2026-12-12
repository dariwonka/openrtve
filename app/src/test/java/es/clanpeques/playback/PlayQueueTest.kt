package es.clanpeques.playback

import es.clanpeques.testing.catalogItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayQueueTest {
    @Test
    fun `next is the one after in the list order`() {
        val queue = PlayQueue()
        queue.set(listOf(catalogItem("c"), catalogItem("a"), catalogItem("b")))
        assertEquals("a", queue.after("c")?.id)
        assertEquals("b", queue.after("a")?.id)
        assertEquals("c", queue.after("b")?.id) // tras el último, el primero
        assertNull(queue.after("zzz"))
        assertNull(queue.after(null))
    }

    @Test
    fun `a single item has no next`() {
        val queue = PlayQueue()
        queue.set(listOf(catalogItem("a")))
        assertNull(queue.after("a"))
    }
}
