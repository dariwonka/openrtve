package es.openrtve

import android.content.Context
import es.openrtve.data.AppSettings
import es.openrtve.data.CatalogBackup
import es.openrtve.data.CatalogRepository
import es.openrtve.data.ClanCatalogStore
import es.openrtve.data.DefaultCatalogRepository
import es.openrtve.data.DrmTokenClient
import es.openrtve.data.RawDocumentCache
import es.openrtve.data.RtveJsonParser
import es.openrtve.data.SafeHttpsClient
import es.openrtve.data.WatchHistory
import es.openrtve.domain.PlaybackResolver
import es.openrtve.domain.RtveHostPolicy
import es.openrtve.ui.withWatched
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class AppContainer(private val context: Context) {
    private val hostPolicy = RtveHostPolicy()
    /** Único cliente de red de la app: lo comparten catálogo, licencias DRM e imágenes. */
    val okHttpClient: OkHttpClient = SafeHttpsClient.buildOkHttpClient(hostPolicy)
    /**
     * Streams y licencias DRM: comparten conexiones, dispatcher y User-Agent con el
     * catálogo, pero sin la allowlist, porque `ztnr` redirige a un CDN y la licencia
     * Widevine la sirve Axinom, fuera de rtve.es. Solo HTTPS: lo impone
     * `network_security_config`.
     */
    val mediaHttpClient: OkHttpClient = okHttpClient.newBuilder().apply { networkInterceptors().clear() }.build()
    private val httpClient = SafeHttpsClient(okHttpClient, hostPolicy)
    val documentCache = RawDocumentCache(context.cacheDir.resolve("catalog"))
    /** Todo el catálogo pasa por el filtro infantil: la UI no tiene otra entrada. */
    val catalogRepository: CatalogRepository = DefaultCatalogRepository(
        httpClient = httpClient,
        parser = RtveJsonParser(),
        cache = documentCache,
    )
    val settings = AppSettings(context)
    /** Copia del catálogo del inicio: con ella la app abre sin esperar a la red. */
    /** Programas con género Infantil en RTVE (recogidos de su catálogo), que se suman a Clan. */
    val infantilSeed: List<es.openrtve.domain.CatalogItem> by lazy { loadSeed(context, "infantil.json", es.openrtve.domain.ContentKind.PROGRAM) }
    val movieSeed: List<es.openrtve.domain.CatalogItem> by lazy { loadSeed(context, "peliculas.json", es.openrtve.domain.ContentKind.VIDEO) }
    /** El PIN de borrado se pide una vez por sesión de la app. */
    @Volatile var removalUnlocked: Boolean = false
    val clanCatalogStore = ClanCatalogStore(context.filesDir.resolve("clan-catalog.json"))
    /** Series de Boing de la copia de la app (con las duraciones ya conocidas). */
    val boingCatalog: List<es.openrtve.boing.BoingSeries> by lazy {
        runCatching { context.assets.open("boing_catalogo.json").bufferedReader().use { es.openrtve.boing.Boing.parseCatalog(it.readText()) } }.getOrDefault(emptyList())
    }
    val boingApi by lazy { es.openrtve.boing.BoingApi(mediaHttpClient) }
    val boingDurations = es.openrtve.boing.BoingDurations(context.filesDir.resolve("boing-durations.json"))
    /** La lista de capítulos que se está viendo: de ella sale el siguiente al acabar uno. */
    val playQueue = es.openrtve.playback.PlayQueue()
    /** Un solo cliente de SVT para toda la app: comparte la caché de listas. */
    val plutoApi by lazy { es.openrtve.pluto.PlutoApi(mediaHttpClient) }
    /** Programas reproducidos desde el buscador (la fila bajo el campo de búsqueda). */
    /** Capítulos con estrella dentro de las series. */
    val episodeFavorites = es.openrtve.data.EpisodeFavorites(context.filesDir.resolve("episode-favorites.json"))
    val searchHistory = es.openrtve.data.SearchHistory(context.filesDir.resolve("search-history.json"))
    val svtApi by lazy { es.openrtve.svt.SvtApi(mediaHttpClient) }
    val svtProgramList = es.openrtve.svt.SvtProgramList(context.filesDir.resolve("svt-programs.json"))
    val svtStore = es.openrtve.svt.SvtStateStore(context.filesDir.resolve("svt-state.json"))
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    /** Lo que se ve se ancla y sube al principio de su lista (ver [es.openrtve.ui.withWatched]). */
    val watchHistory = WatchHistory(
        context.filesDir.resolve("watch-history.json"),
        onWatched = { item -> scope.launch { clanCatalogStore.update { it.withWatched(item, System.currentTimeMillis()) } } },
    )
    val backup = CatalogBackup(
        context.filesDir.resolve("clan-catalog.json"),
        context.filesDir.resolve("watch-history.json"),
        svtFile = context.filesDir.resolve("svt-programs.json"),
        episodeFavoritesFile = context.filesDir.resolve("episode-favorites.json"),
        exportSettings = { settings.export() },
        importSettings = { settings.import(it) },
    )
    val playbackResolver = PlaybackResolver()
    val drmTokenClient = DrmTokenClient(httpClient)
}

private fun loadSeed(context: Context, asset: String, kind: es.openrtve.domain.ContentKind): List<es.openrtve.domain.CatalogItem> = try {
    val raw = context.assets.open(asset).bufferedReader().use { it.readText() }
    kotlinx.serialization.json.Json.parseToJsonElement(raw).let { it as kotlinx.serialization.json.JsonArray }.mapNotNull { element ->
        val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        fun field(name: String) = (obj[name] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        val id = field("i") ?: return@mapNotNull null
        val title = field("t") ?: return@mapNotNull null
        es.openrtve.domain.referenceItem(id, kind, title, field("p"))
            .copy(posterUrl = field("q"))
    }
} catch (error: Exception) {
    emptyList()
}
