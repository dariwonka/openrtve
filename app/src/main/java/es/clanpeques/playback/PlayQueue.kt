package es.clanpeques.playback

import es.clanpeques.domain.CatalogItem

/**
 * Los capítulos de la lista desde la que se ha empezado a ver algo, en el orden en que aparecen.
 * Al acabar uno, el siguiente es el que viene detrás en esa lista, sea de RTVE, Boing o SVT; tras el
 * último vuelve el primero.
 */
class PlayQueue {
    @Volatile private var items: List<CatalogItem> = emptyList()

    fun set(list: List<CatalogItem>) {
        items = list
    }

    /**
     * El que sigue a [id] en la lista. Tras el último vuelve el primero (bucle infinito); `null` si
     * [id] no está en la lista o es el único.
     */
    fun after(id: String?): CatalogItem? {
        if (id == null) return null
        val list = items
        val index = list.indexOfFirst { it.id == id }
        if (index < 0 || list.size < 2) return null
        return list[(index + 1) % list.size]
    }
}
