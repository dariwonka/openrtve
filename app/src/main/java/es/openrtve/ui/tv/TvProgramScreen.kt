package es.openrtve.ui.tv

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import es.openrtve.data.favoritesFirst
import es.openrtve.R
import es.openrtve.data.CatalogRepository
import es.openrtve.data.WatchHistory
import es.openrtve.domain.CatalogItem
import es.openrtve.ui.EPISODE_MIN_MS
import es.openrtve.ui.rememberProgramScreen
import es.openrtve.ui.text
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * Página de una serie: su título y, debajo, todos sus vídeos completos en una
 * cuadrícula que baja hasta el final (las páginas siguientes se piden solas al
 * acercarse). Sin sinopsis, temporadas, extras ni similares: cada tarjeta lleva
 * sus datos y se reproduce al pulsarla.
 */
@Composable
fun TvProgramScreen(
    repository: CatalogRepository,
    history: WatchHistory,
    program: CatalogItem,
    onPlay: (CatalogItem) -> Unit,
    /** Vídeos que no se enseñan aquí: los que ya salen sueltos en Películas y los eliminados. */
    hiddenIds: Set<String> = emptySet(),
    /** Se avisa con la lista que se ve, en su orden, justo antes de reproducir: de ella sale el siguiente capítulo. */
    onQueue: (List<CatalogItem>) -> Unit = {},
    /** Capítulos con estrella: salen los primeros. */
    episodeFavorites: es.openrtve.data.EpisodeFavorites? = null,
) {
    val screen = rememberProgramScreen(repository, history, program)
    val viewModel = screen.viewModel
    val state = screen.state
    val episodes = state.episodes
    // Los vídeos de menos de 4 minutos (avances, cortes) no se enseñan.
    val favorites by (episodeFavorites?.ids ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>()) }).collectAsStateWithLifecycle()
    val favoriteRefocus = remember { FavoriteRefocus() }
    var favoriteMenu by remember { mutableStateOf<CatalogItem?>(null) }
    val shown = remember(episodes.items, hiddenIds, favorites) {
        episodes.items.filter { it.id !in hiddenIds && it.durationMs?.let { ms -> ms >= EPISODE_MIN_MS } != false }
            .favoritesFirst(favorites) { it.id }
    }
    if (episodeFavorites != null) EpisodeFavoriteMenu(episodeFavorites, favoriteMenu) { favoriteMenu = null; favoriteRefocus.tick++ }
    val error = episodes.error
    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    val gridNav = rememberGridNav(gridState)
    PlayedScroll(shown.map { it.id }, gridState)
    // El último capítulo visto de esta serie: si aún no está entre los cargados, se van pidiendo páginas hasta llegar a él.
    val wanted = remember(program.id) {
        history.entries.value.filter { it.item.programId == program.id }.maxByOrNull { it.updatedAtMillis }?.item?.id
    }
    val wantedLoaded = wanted != null && episodes.items.any { it.id == wanted }
    val chasing = wanted != null && !wantedLoaded && (episodes.hasMore || episodes.isLoading || episodes.isLoadingMore) && error == null && episodes.page < MAX_CHASE_PAGES
    LaunchedEffect(chasing, episodes.page, episodes.isLoading, episodes.isLoadingMore) {
        if (chasing && !episodes.isLoading && !episodes.isLoadingMore) viewModel.loadMore()
    }
    val resume = rememberResumeTarget(shown.map { it.id }, history, gridState, wait = chasing)

    // Dos filas antes del final ya se pide la página siguiente; un fallo espera a su reintento.
    LaunchedEffect(gridState, episodes.page, episodes.hasMore, error) {
        if (!episodes.hasMore || error != null) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }
            .distinctUntilChanged()
            .filter { (last, total) -> total > 0 && last >= total - 1 - 2 * TvGridColumns }
            .collect { viewModel.loadMore() }
    }

    Column(Modifier.fillMaxSize()) {
        TvScreenTitle(state.title)
        when {
            shown.isNotEmpty() -> ProvideTvCenteredScroll {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(TvGridColumns),
                    contentPadding = PaddingValues(start = TvHorizontalMargin, end = TvHorizontalMargin, top = TvFocusScaleRoom, bottom = TvVerticalMargin),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(shown, key = { _, it -> it.id }, contentType = { _, _ -> "video" }) { index, item ->
                        val entry = screen.entriesById[item.id]
                        TvEpisodeCard(
                            item = item,
                            onClick = { onQueue(shown); onPlay(item) },
                            modifier = (if (if (resume != null) item.id == resume else (index == 0 && !chasing)) Modifier.initialFocus() else Modifier).gridFocus(index, shown.size, gridNav).playedFocus(item.id).favoriteRefocus(index, favoriteRefocus),
                            progress = entry?.takeIf { it.inProgress }?.progress,
                            badge = if (entry?.finished == true) stringResource(R.string.episode_watched) else null,
                            favorite = item.id in favorites,
                            onLongClick = if (episodeFavorites != null) ({ favoriteRefocus.index = index; favoriteMenu = item }) else null,
                        )
                    }
                    if (episodes.hasMore || error != null) {
                        item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                            TvInlineMessage(
                                message = error?.text(context) ?: stringResource(R.string.state_loading),
                                onRetry = if (error != null) ({ viewModel.retry() }) else null,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            error != null -> TvCenterMessage(error.text(context)) { viewModel.retry() }
            episodes.isLoading || episodes.hasMore -> TvCenterMessage(stringResource(R.string.state_loading))
            else -> TvCenterMessage(stringResource(R.string.program_empty))
        }
    }
}


/** Tope de páginas que se piden solas buscando el último capítulo visto. */
private const val MAX_CHASE_PAGES = 60
