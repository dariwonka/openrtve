package es.clanpeques.ui

import es.clanpeques.domain.CatalogItem
import es.clanpeques.domain.ContentKind
import org.junit.Assert.assertEquals
import org.junit.Test

class TitleFoldersTest {
    private fun item(id: String, title: String) = CatalogItem(
        id = id, playbackId = null, assetId = null, title = title, subtitle = null, imageUrl = null,
        kind = ContentKind.PROGRAM, allowedInCountry = null, loginRequired = false, paid = false, drm = false,
    )

    private fun folderOf(title: String) = TitleFolders.group(listOf(item("1", title))).keys.singleOrNull()

    @Test fun matchesWordFollowedByAnything() {
        assertEquals("collection:hot-wheels", folderOf("Hot Wheels: Rally"))
        assertEquals("collection:hot-wheels", folderOf("HotWheels2"))
        assertEquals("collection:monster-high", folderOf("Monster High 2"))
        assertEquals("collection:lunnis", folderOf("Lunni.Cuentos"))
        assertEquals("collection:lunnis", folderOf("Los Lunnis"))
        assertEquals("collection:pokemon", folderOf("Pokémon"))
        assertEquals("collection:pokemon", folderOf("Pokemon Journeys"))
        assertEquals("collection:barbie", folderOf("Barbie y sus amigas"))
        assertEquals(null, folderOf("Bluey"))
    }

    @Test fun stripsCinePrefix() {
        assertEquals("Trolls", TitleFolders.withoutCine(item("1", "Cine: Trolls")).title)
        assertEquals("Trolls", TitleFolders.withoutCine(item("1", "cine:Trolls")).title)
        assertEquals("Cinema Paradiso", TitleFolders.withoutCine(item("1", "Cinema Paradiso")).title)
    }
}
