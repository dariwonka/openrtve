package es.clanpeques.pluto

import es.clanpeques.domain.CatalogItem
import es.clanpeques.domain.ContentKind
import es.clanpeques.domain.PlaybackDecision
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID

/** Una serie o película infantil del catálogo bajo demanda de Pluto TV. */
data class PlutoTitle(val id: String, val title: String, val image: String?, val isSeries: Boolean, val seconds: Int = 0)

data class PlutoEpisode(val id: String, val title: String, val image: String?, val season: Int, val number: Int, val seconds: Int)

/** Sesión anónima de Pluto: sin cuenta, solo un token que dura unas horas. */
data class PlutoSession(val token: String, val stitcher: String, val params: String)

/**
 * Pluto TV (gratis, con anuncios). Su API no es oficial ni está documentada: el formato de las respuestas
 * se ha deducido de lo que cuentan otros proyectos, así que todo se lee con tolerancia y falla en silencio.
 */
object Pluto {
    const val PREFIX = "pluto:"
    private const val MIME_HLS = "application/x-mpegURL"
    private const val DEFAULT_STITCHER = "https://cfd-v4-service-channel-stitcher-use1-1.prd.pluto.tv"

    /** Categorías con contenido para niños (los nombres los pone Pluto, en español). */
    private val KIDS_CATEGORY = Regex("infantil|niñ|nino|kids|junior|dibujos|toons|peque|animaci|cartoon|familia|bebé|bebe|barbie|monster high", RegexOption.IGNORE_CASE)

    private fun JsonElement?.obj() = this as? JsonObject
    private fun JsonElement?.arr() = this as? JsonArray
    private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonElement?.int() = (this as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()

    fun parseSession(body: String): PlutoSession? = runCatching {
        val root = Json.parseToJsonElement(body).obj() ?: return null
        val token = root["sessionToken"].text() ?: return null
        val stitcher = root["servers"].obj()?.get("stitcher").text() ?: DEFAULT_STITCHER
        PlutoSession(token, stitcher.trimEnd('/'), root["stitcherParams"].text().orEmpty().trimStart('?', '&'))
    }.getOrNull()

    private const val IMAGE_HOST = "https://images.pluto.tv"
    private val IMAGE_KEYS = setOf("url", "path", "src", "imageUrl", "image")
    private val IMAGE_FILE = Regex("(?i)\\.(jpe?g|png|webp)(\\?|$)")
    private val LANDSCAPE = Regex("(?i)16:9|landscape|featured|tile|carousel|hero|thumbnail")

    /**
     * La dirección que Pluto da (`http://api.pluto.tv/v3/images/series/…/poster.jpg`) no sirve la imagen: está en
     * `images.pluto.tv` con la misma ruta sin `/v3/images`. Además Android solo carga https, y se pide pequeña.
     */
    internal fun imageUrl(raw: String): String {
        var url = raw.replaceFirst("http://", "https://")
        val marker = url.indexOf("/v3/images")
        if (marker >= 0) url = IMAGE_HOST + url.substring(marker + "/v3/images".length)
        else if (url.startsWith("/")) url = IMAGE_HOST + url
        if (url.startsWith(IMAGE_HOST) && !url.contains('?')) url += "?h=360&w=640"
        return url
    }

    /**
     * La carátula de un elemento. Pluto la guarda de formas distintas según la versión de su API
     * (`covers`, `images`, `featuredImage`, `thumbnail`…), con la dirección entera o solo la ruta, así que se
     * recorre todo el elemento y se elige la imagen apaisada si la hay. [fallback] es la última opción.
     */
    private fun image(item: JsonObject): String? {
        val found = mutableListOf<Pair<String, String>>()
        fun walk(e: JsonElement, trail: String) {
            when (e) {
                is JsonObject -> {
                    val hint = listOf("aspectRatio", "type", "name", "ratio", "kind").mapNotNull { e[it].text() }.joinToString(" ")
                    e.forEach { (key, value) ->
                        if (value is JsonPrimitive && value.isString) {
                            val text = value.content
                            if ((key in IMAGE_KEYS || IMAGE_FILE.containsMatchIn(text)) && (IMAGE_FILE.containsMatchIn(text) || text.contains("pluto") || key == "path")) {
                                found += text to "$trail/$key $hint"
                            }
                        } else {
                            walk(value, "$trail/$key")
                        }
                    }
                }
                is JsonArray -> e.forEach { walk(it, trail) }
                else -> Unit
            }
        }
        walk(item, "")
        val best = found
            .filter { (url, _) -> url.startsWith("http") || url.startsWith("/") }
            .maxByOrNull { (_, where) -> if (LANDSCAPE.containsMatchIn(where)) 1 else 0 }
            ?.first
        return best?.let(::imageUrl)
    }

    /** Las series y películas de las categorías infantiles, sin repetir. */
    fun parseKids(body: String): List<PlutoTitle> = runCatching {
        val root = Json.parseToJsonElement(body).obj() ?: return emptyList()
        root["categories"].arr().orEmpty().mapNotNull { it.obj() }
            .filter { KIDS_CATEGORY.containsMatchIn(it["name"].text().orEmpty()) }
            .flatMap { it["items"].arr().orEmpty().mapNotNull { item -> item.obj() } }
            .mapNotNull { item ->
                val id = (item["_id"].text() ?: item["id"].text()) ?: return@mapNotNull null
                val title = item["name"].text() ?: return@mapNotNull null
                val type = item["type"].text().orEmpty()
                if (type != "series" && type != "movie") return@mapNotNull null
                PlutoTitle(id, title, image(item), isSeries = type == "series", seconds = ((item["duration"].int() ?: item["originalContentDuration"].int() ?: 0) / 1000).takeIf { it > 0 } ?: (item["allotment"].int() ?: 0))
            }
            .distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun parseEpisodes(body: String): List<PlutoEpisode> = runCatching {
        val root = Json.parseToJsonElement(body).obj() ?: return emptyList()
        val seasons = root["seasons"].arr().orEmpty().mapNotNull { it.obj() }
        val episodes = if (seasons.isNotEmpty()) {
            seasons.flatMap { s -> s["episodes"].arr().orEmpty().mapNotNull { it.obj() }.map { it to s["number"].int() } }
        } else {
            root["episodes"].arr().orEmpty().mapNotNull { it.obj() }.map { it to null }
        }
        episodes.mapNotNull { (e, seasonNumber) ->
            val id = (e["_id"].text() ?: e["id"].text()) ?: return@mapNotNull null
            PlutoEpisode(
                id = id,
                title = e["name"].text() ?: return@mapNotNull null,
                image = image(e),
                season = e["season"].int() ?: seasonNumber ?: 0,
                number = e["number"].int() ?: 0,
                // `duration` llega en milisegundos.
                seconds = (e["duration"].int() ?: 0) / 1000,
            )
        }.distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.number == 0 }, { it.number }))
    }.getOrDefault(emptyList())

    fun streamUrl(session: PlutoSession, id: String): String =
        "${session.stitcher}/v2/stitch/hls/episode/$id/master.m3u8?" +
            (if (session.params.isNotEmpty()) session.params + "&" else "") +
            "jwt=${session.token}&masterJWTPassthrough=true"

    fun decision(session: PlutoSession, id: String, title: String) =
        PlaybackDecision.Ready(uri = streamUrl(session, id), mimeType = MIME_HLS, title = title, historyKey = PREFIX + id)

    fun PlutoTitle.asItem() = CatalogItem(
        id = PREFIX + id, playbackId = if (isSeries) null else id, assetId = null, title = title, subtitle = null,
        // Sin carátula en la respuesta, la ruta habitual de Pluto para las series.
        imageUrl = image ?: if (isSeries) imageUrl("$IMAGE_HOST/series/$id/featuredImage.jpg") else null, kind = if (isSeries) ContentKind.PROGRAM else ContentKind.VIDEO, allowedInCountry = null,
        loginRequired = false, paid = false, drm = false,
        durationMs = seconds.takeIf { !isSeries && it > 0 }?.let { it * 1000L },
    )

    fun PlutoEpisode.asItem(seriesTitle: String) = CatalogItem(
        id = PREFIX + id, playbackId = id, assetId = null, title = title, subtitle = seriesTitle,
        imageUrl = image, kind = ContentKind.VIDEO, allowedInCountry = null,
        loginRequired = false, paid = false, drm = false,
        durationMs = seconds.takeIf { it > 0 }?.let { it * 1000L }, episode = number.takeIf { it > 0 },
    )
}

/** Habla con Pluto TV. Todo es bloqueante: llamar fuera del hilo principal. */
class PlutoApi(private val client: OkHttpClient) {
    private val deviceId = UUID.randomUUID().toString()
    private val sid = UUID.randomUUID().toString()
    @Volatile private var session: Pair<Long, PlutoSession>? = null

    /** Sesión vigente; se renueva a los 20 minutos. `null` si Pluto no responde. */
    fun session(): PlutoSession? {
        session?.takeIf { System.currentTimeMillis() - it.first < SESSION_TTL_MS }?.let { return it.second }
        val url = "https://boot.pluto.tv/v4/start?appName=web&appVersion=9.18.0&deviceVersion=125.0.0&deviceModel=web&deviceMake=chrome" +
            "&deviceType=web&clientID=$deviceId&clientModelNumber=1.0.0&serverSideAds=false&drmCapabilities=widevine%3AL3" +
            "&blockingMode=&notificationVersion=1&appLaunchCount=0&deviceId=$deviceId&sid=$sid"
        val fresh = get(url, null)?.let(Pluto::parseSession) ?: return null
        session = System.currentTimeMillis() to fresh
        return fresh
    }

    /** Las dos versiones de la API (la nueva y la antigua); de la segunda salen las imágenes que falten en la primera. */
    private fun both(path: String, query: String, token: String): List<String?> = listOf(
        "https://service-vod.clusters.pluto.tv/v4/vod/$path?$query",
        "https://api.pluto.tv/v3/vod/$path?$query&includeItems=true&deviceType=web",
    ).map { get(it, token) }

    /** Lo infantil del catálogo bajo demanda; `null` si no se pudo pedir. */
    fun kids(): List<PlutoTitle>? {
        val s = session() ?: return null
        val lists = both("categories", "includeItems=true&offset=1000&page=1&sid=$sid&deviceId=$deviceId", s.token).map { it?.let(Pluto::parseKids).orEmpty() }
        val images = lists.flatten().filter { it.image != null }.associate { it.id to it.image }
        return lists.firstOrNull { it.isNotEmpty() }?.map { it.copy(image = it.image ?: images[it.id]) }
    }

    fun episodes(seriesId: String): List<PlutoEpisode>? {
        val s = session() ?: return null
        val lists = both("series/$seriesId/seasons", "offset=1000&page=1&sid=$sid&deviceId=$deviceId", s.token).map { it?.let(Pluto::parseEpisodes).orEmpty() }
        val images = lists.flatten().filter { it.image != null }.associate { it.id to it.image }
        return lists.firstOrNull { it.isNotEmpty() }?.map { it.copy(image = it.image ?: images[it.id]) }
    }

    fun decision(id: String, title: String) = session()?.let { Pluto.decision(it, id, title) }

    private fun get(url: String, token: String?): String? = runCatching {
        val request = Request.Builder().url(url).header("Accept", "application/json").header("Accept-Language", "es-ES,es;q=0.9")
            .apply { if (token != null) header("Authorization", "Bearer $token") }.build()
        es.clanpeques.ui.SyncActivity.track { client.newCall(request).execute().use { if (it.isSuccessful) it.body.string() else null } }
    }.getOrNull()

    private companion object {
        const val SESSION_TTL_MS = 20L * 60 * 1_000
    }
}
