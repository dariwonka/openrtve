package es.clanpeques.playback

import es.clanpeques.AppContainer
import es.clanpeques.boing.Boing
import es.clanpeques.domain.CatalogItem
import es.clanpeques.domain.EpisodeOrder
import es.clanpeques.domain.episodeOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Los capítulos de una serie del catálogo, en el orden en que los enseña su pantalla. Vacío si no se pueden pedir. */
suspend fun loadSeriesChapters(container: AppContainer, series: CatalogItem): List<CatalogItem> = withContext(Dispatchers.IO) {
    if (Boing.isBoing(series.id)) {
        val guid = series.id.removePrefix(Boing.PREFIX)
        val episodes = container.boingApi.chapters(guid) ?: container.boingCatalog.firstOrNull { it.guid == guid }?.episodes.orEmpty()
        with(Boing) { episodes.ordered().map { it.asItem(series.id, series.title) } }
    } else if (series.id.startsWith(es.clanpeques.pluto.Pluto.PREFIX)) {
        container.plutoApi.episodes(series.id.removePrefix(es.clanpeques.pluto.Pluto.PREFIX)).orEmpty()
            .map { with(es.clanpeques.pluto.Pluto) { it.asItem(series.title).copy(programId = series.id) } }
    } else {
        val order = runCatching { container.catalogRepository.loadProgram(series.id).value.episodeOrder() }
            .getOrDefault(EpisodeOrder.NEWEST_FIRST)
        runCatching { container.catalogRepository.loadProgramVideos(series.id, order = order).value.items }
            .getOrDefault(emptyList())
    }
}

/**
 * La dirección de vídeo de [item] (un vídeo, o el primer capítulo si es una serie): Boing y SVT la piden ahora
 * (caduca); RTVE se resuelve localmente. `null` si no se puede reproducir.
 */
suspend fun resolveStream(container: AppContainer, item: CatalogItem): es.clanpeques.domain.PlaybackDecision.Ready? = withContext(Dispatchers.IO) {
    when {
        Boing.isBoing(item.id) -> item.playbackId?.let { container.boingApi.video(it) }?.let { Boing.pickStream(it, item.title) }
            ?.copy(historyKey = item.id)
        item.id.startsWith(es.clanpeques.pluto.Pluto.PREFIX) -> container.plutoApi.decision(item.id.removePrefix(es.clanpeques.pluto.Pluto.PREFIX), item.title)
        item.id.startsWith("svt:") -> runCatching {
            es.clanpeques.svt.SvtStreamResolver(container.mediaHttpClient).resolve(item.id.removePrefix("svt:"), item.title)
        }.getOrNull()?.copy(historyKey = item.id)
        else -> container.playbackResolver.resolve(item) as? es.clanpeques.domain.PlaybackDecision.Ready
    }
}

/**
 * Todos los capítulos de una serie, sin tope de páginas razonable: la lista de RTVE llega por páginas y aquí se
 * piden todas (hasta 10), porque una carpeta junta los vídeos de varias series. Boing y Pluto devuelven la lista entera.
 */
suspend fun loadAllChapters(container: AppContainer, series: CatalogItem): List<CatalogItem> = withContext(Dispatchers.IO) {
    if (Boing.isBoing(series.id) || series.id.startsWith(es.clanpeques.pluto.Pluto.PREFIX)) return@withContext loadSeriesChapters(container, series)
    val order = runCatching { container.catalogRepository.loadProgram(series.id).value.episodeOrder() }.getOrDefault(EpisodeOrder.NEWEST_FIRST)
    val all = mutableListOf<CatalogItem>()
    var page = 1
    while (page <= MAX_FOLDER_PAGES) {
        val result = runCatching { container.catalogRepository.loadProgramVideos(series.id, page = page, order = order).value }.getOrNull() ?: break
        all += result.items
        if (!result.hasMore) break
        page++
    }
    all.filter { it.durationMs?.let { ms -> ms >= es.clanpeques.ui.EPISODE_MIN_MS } != false }
}

private const val MAX_FOLDER_PAGES = 10
