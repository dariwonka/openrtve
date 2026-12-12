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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Capítulos marcados con la estrella amarilla dentro de una serie: salen los primeros de su lista, el último marcado
 * el primero. Se guarda el capítulo entero (no solo su id) para poder enseñarlo desde el primer momento aunque la
 * lista de la serie, que llega por páginas, aún no lo haya traído. Vive en un fichero pequeño.
 */
class EpisodeFavorites(private val file: File) {
    /** Más reciente primero. El capítulo es `null` en los favoritos de versiones anteriores hasta que se vuelve a ver. */
    class Entry(val id: String, val item: CatalogItem?)

    private val state = MutableStateFlow(load())
    val entries: StateFlow<List<Entry>> = state.asStateFlow()

    /** Ids en orden (el último marcado primero). */
    private val idsState = MutableStateFlow(idsOf(state.value))
    val ids: StateFlow<Set<String>> = idsState.asStateFlow()

    private fun idsOf(list: List<Entry>): Set<String> = list.map { it.id }.toCollection(LinkedHashSet())

    @Synchronized
    fun toggle(id: String, item: CatalogItem? = null) {
        val current = state.value
        state.value = if (current.any { it.id == id }) current.filter { it.id != id } else listOf(Entry(id, item)) + current
        commit()
    }

    /** Completa un favorito antiguo (solo con id) con el capítulo cuando la lista lo trae. */
    @Synchronized
    fun fill(item: CatalogItem) {
        val current = state.value
        if (current.none { it.id == item.id && it.item == null }) return
        state.value = current.map { if (it.id == item.id) Entry(it.id, item) else it }
        commit()
    }

    private fun commit() {
        idsState.value = idsOf(state.value)
        save()
    }

    private fun save() {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(
                buildJsonArray {
                    state.value.forEach { entry ->
                        val item = entry.item
                        if (item == null) add(JsonPrimitive(entry.id)) else add(item.toJson())
                    }
                }.toString(),
            )
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        }
    }

    private fun load(): List<Entry> = runCatching {
        if (!file.isFile) return@runCatching emptyList()
        (Json.parseToJsonElement(file.readText()) as JsonArray).mapNotNull { element ->
            when (element) {
                is JsonObject -> element.toItem()?.let { Entry(it.id, it) }
                is JsonPrimitive -> element.contentOrNull?.let { Entry(it, null) }
                else -> null
            }
        }
    }.getOrDefault(emptyList())

    private fun CatalogItem.toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("title", title)
        put("kind", kind.name)
        playbackId?.let { put("playbackId", it) }
        assetId?.let { put("assetId", it) }
        imageUrl?.let { put("imageUrl", it) }
        programId?.let { put("programId", it) }
        seasonId?.let { put("seasonId", it) }
        durationMs?.let { put("durationMs", it) }
        publicationDate?.let { put("publicationDate", it) }
        episode?.let { put("episode", it) }
        seasonTitle?.let { put("seasonTitle", it) }
        webUrl?.let { put("webUrl", it) }
        mediaTypeId?.let { put("mediaTypeId", it) }
        mediaSubtypeId?.let { put("mediaSubtypeId", it) }
        allowedInCountry?.let { put("allowedInCountry", it) }
        put("loginRequired", loginRequired)
        put("paid", paid)
        put("drm", drm)
    }

    private fun JsonObject.toItem(): CatalogItem? {
        fun text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        fun flag(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull
        return CatalogItem(
            id = text("id") ?: return null,
            playbackId = text("playbackId"),
            assetId = text("assetId"),
            title = text("title") ?: return null,
            subtitle = null,
            imageUrl = text("imageUrl"),
            kind = runCatching { ContentKind.valueOf(text("kind").orEmpty()) }.getOrNull() ?: return null,
            allowedInCountry = flag("allowedInCountry"),
            loginRequired = flag("loginRequired") ?: false,
            paid = flag("paid") ?: false,
            drm = flag("drm") ?: false,
            programId = text("programId"),
            seasonId = text("seasonId"),
            mediaTypeId = text("mediaTypeId"),
            mediaSubtypeId = text("mediaSubtypeId"),
            durationMs = (get("durationMs") as? JsonPrimitive)?.longOrNull,
            publicationDate = text("publicationDate"),
            episode = text("episode")?.toIntOrNull(),
            seasonTitle = text("seasonTitle"),
            webUrl = text("webUrl"),
        )
    }
}

/** Los favoritos primero, cada grupo en el orden que ya tenía la lista (no el orden en que se marcaron). */
fun <T> List<T>.favoritesFirst(favorites: Set<String>, id: (T) -> String): List<T> {
    if (favorites.isEmpty()) return this
    val (marked, rest) = partition { id(it) in favorites }
    return marked + rest
}

/** Fecha de emisión como texto ordenable (AAAA-MM-DD…), venga como "2024-03-15…" o como "15-03-2024…". */
fun CatalogItem.sortableDate(): String? {
    val d = publicationDate ?: return null
    return if (d.length >= 10 && d[2] == '-' && d[5] == '-') d.substring(6, 10) + "-" + d.substring(3, 5) + "-" + d.substring(0, 2) + d.drop(10) else d
}
