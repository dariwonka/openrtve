package es.clanpeques.svt

import java.io.File
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class SvtProgramListTest {
    @Test
    fun `la lista guardada vuelve igual y sin episodios`() {
        val file = File.createTempFile("svt-programs", ".json").apply { delete() }
        val list = SvtProgramList(file)
        assertTrue(list.read().isEmpty())
        val programs = listOf(SvtProgram("a1", "Bolibompa", "bolibompa", "1/2"), SvtProgram("b2", "Ögonblick", "ogonblick", ""))
        list.write(programs)
        assertEquals(programs, list.read())
        assertTrue(list.savedAt > 0)
        file.delete()
    }

    @Test
    fun `una lista vacia no borra la guardada`() {
        val file = File.createTempFile("svt-programs", ".json").apply { delete() }
        val list = SvtProgramList(file)
        list.write(listOf(SvtProgram("a1", "X", "x", "")))
        list.write(emptyList())
        assertEquals(1, list.read().size)
        file.delete()
    }
}
