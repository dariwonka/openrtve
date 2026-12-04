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
    } else {
        val order = runCatching { container.catalogRepository.loadProgram(series.id).value.episodeOrder() }
            .getOrDefault(EpisodeOrder.NEWEST_FIRST)
        runCatching { container.catalogRepository.loadProgramVideos(series.id, order = order).value.items }
            .getOrDefault(emptyList())
    }
}
