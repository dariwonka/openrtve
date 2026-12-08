package es.openrtve.playback

import es.openrtve.AppContainer
import es.openrtve.boing.Boing
import es.openrtve.domain.CatalogItem
import es.openrtve.domain.EpisodeOrder
import es.openrtve.domain.episodeOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Los capítulos de una serie del catálogo, en el orden en que los enseña su pantalla. Vacío si no se pueden pedir. */
suspend fun loadSeriesChapters(container: AppContainer, series: CatalogItem): List<CatalogItem> = withContext(Dispatchers.IO) {
    if (Boing.isBoing(series.id)) {
        val guid = series.id.removePrefix(Boing.PREFIX)
        val episodes = container.boingApi.chapters(guid) ?: container.boingCatalog.firstOrNull { it.guid == guid }?.episodes.orEmpty()
        with(Boing) { episodes.ordered().map { it.asItem(series.id, series.title) } }
    } else if (series.id.startsWith(es.openrtve.pluto.Pluto.PREFIX)) {
        container.plutoApi.episodes(series.id.removePrefix(es.openrtve.pluto.Pluto.PREFIX)).orEmpty()
            .map { with(es.openrtve.pluto.Pluto) { it.asItem(series.title).copy(programId = series.id) } }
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
suspend fun resolveStream(container: AppContainer, item: CatalogItem): es.openrtve.domain.PlaybackDecision.Ready? = withContext(Dispatchers.IO) {
    when {
        Boing.isBoing(item.id) -> item.playbackId?.let { container.boingApi.video(it) }?.let { Boing.pickStream(it, item.title) }
            ?.copy(historyKey = item.id)
        item.id.startsWith(es.openrtve.pluto.Pluto.PREFIX) -> container.plutoApi.decision(item.id.removePrefix(es.openrtve.pluto.Pluto.PREFIX), item.title)
        item.id.startsWith("svt:") -> runCatching {
            es.openrtve.svt.SvtStreamResolver(container.mediaHttpClient).resolve(item.id.removePrefix("svt:"), item.title)
        }.getOrNull()?.copy(historyKey = item.id)
        else -> container.playbackResolver.resolve(item) as? es.openrtve.domain.PlaybackDecision.Ready
    }
}
