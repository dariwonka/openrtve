package es.clanpeques.data

import es.clanpeques.domain.CatalogItem
import es.clanpeques.domain.ContentKind
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Lo que se ha reproducido llegando desde el buscador (no lo que solo se ha buscado): el más reciente primero,
 * sin repetir. Vive en un fichero pequeño y sale como una fila de botones bajo el campo de búsqueda.
 */
class SearchHistory(private val file: File) {
    private val state = MutableStateFlow(load())
    val entries: StateFlow<List<CatalogItem>> = state.asStateFlow()

    /** Un programa que se acaba de reproducir sube al principio, aunque ya estuviera. */
    @Synchronized
    fun add(item: CatalogItem) {
        val entry = CatalogItem(
            id = item.id, playbackId = null, assetId = null, title = item.title, subtitle = null,
            imageUrl = item.imageUrl, kind = if (item.kind == ContentKind.VIDEO) ContentKind.VIDEO else ContentKind.PROGRAM,
            allowedInCountry = null, loginRequired = false, paid = false, drm = false,
        )
        state.value = (listOf(entry) + state.value.filter { it.id != item.id }).take(MAX)
        save()
    }

    @Synchronized
    fun remove(id: String) {
        state.value = state.value.filter { it.id != id }
        save()
    }

    private fun save() {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(buildJsonArray {
                state.value.forEach { add(buildJsonObject { put("i", it.id); put("t", it.title); put("q", it.imageUrl); put("v", it.kind == ContentKind.VIDEO) }) }
            }.toString())
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        }
    }

    private fun load(): List<CatalogItem> = runCatching {
        if (!file.isFile) return@runCatching emptyList()
        (Json.parseToJsonElement(file.readText()) as JsonArray).mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = (o["i"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val title = (o["t"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            CatalogItem(
                id = id, playbackId = null, assetId = null, title = title, subtitle = null,
                imageUrl = (o["q"] as? JsonPrimitive)?.contentOrNull,
                kind = if ((o["v"] as? JsonPrimitive)?.contentOrNull == "true") ContentKind.VIDEO else ContentKind.PROGRAM,
                allowedInCountry = null, loginRequired = false, paid = false, drm = false,
            )
        }
    }.getOrDefault(emptyList())

    private companion object { const val MAX = 30 }
}
