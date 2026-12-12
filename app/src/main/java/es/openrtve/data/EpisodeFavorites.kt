package es.openrtve.data

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Capítulos marcados con la estrella amarilla dentro de una serie: salen los primeros de su lista.
 * Solo se guarda el id del capítulo; vive en un fichero pequeño.
 */
class EpisodeFavorites(private val file: File) {
    private val state = MutableStateFlow(load())
    val ids: StateFlow<Set<String>> = state.asStateFlow()

    @Synchronized
    fun toggle(id: String) {
        state.value = if (id in state.value) state.value - id else state.value + id
        save()
    }

    private fun save() {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(JsonArray(state.value.map(::JsonPrimitive)).toString())
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        }
    }

    private fun load(): Set<String> = runCatching {
        if (!file.isFile) return@runCatching emptySet()
        (Json.parseToJsonElement(file.readText()) as JsonArray).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    }.getOrDefault(emptySet())
}

/** Los favoritos primero, sin tocar el orden del resto ni el de los favoritos entre sí. */
fun <T> List<T>.favoritesFirst(favorites: Set<String>, id: (T) -> String): List<T> =
    if (favorites.isEmpty()) this else partition { id(it) in favorites }.let { it.first + it.second }
