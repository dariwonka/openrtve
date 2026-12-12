package es.clanpeques.ui.tv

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
import es.clanpeques.R
import es.clanpeques.data.CatalogRepository
import es.clanpeques.data.WatchHistory
import es.clanpeques.data.sortableDate
import es.clanpeques.domain.CatalogItem
import es.clanpeques.ui.EPISODE_MIN_MS
import es.clanpeques.ui.rememberProgramScreen
import es.clanpeques.ui.text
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
    episodeFavorites: es.clanpeques.data.EpisodeFavorites? = null,
) {
    val screen = rememberProgramScreen(repository, history, program)
    val viewModel = screen.viewModel
    val state = screen.state
    val episodes = state.episodes
    // Los vídeos de menos de 4 minutos (avances, cortes) no se enseñan.
    val favorites by (episodeFavorites?.ids ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>()) }).collectAsStateWithLifecycle()
    val favoriteRefocus = remember { FavoriteRefocus() }
    var favoriteMenu by remember { mutableStateOf<CatalogItem?>(null) }
    val base = remember(episodes.items, hiddenIds) {
        episodes.items.filter { it.id !in hiddenIds && it.durationMs?.let { ms -> ms >= EPISODE_MIN_MS } != false }
    }
    // Los favoritos de esta serie salen desde el primer momento (están guardados enteros), aunque la lista, que llega
    // por páginas, aún no los haya traído; los que ya llegaron se enseñan con los datos frescos.
    val favoriteEntries by (episodeFavorites?.entries ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<es.clanpeques.data.EpisodeFavorites.Entry>()) }).collectAsStateWithLifecycle()
    val shown = remember(base, favoriteEntries, hiddenIds) {
        val loaded = base.associateBy { it.id }
        val pinned = favoriteEntries.mapNotNull { entry ->
            loaded[entry.id] ?: entry.item?.takeIf { it.programId == program.id && it.id !in hiddenIds }
        }
        val pinnedIds = pinned.mapTo(HashSet()) { it.id }
        // Entre sí, los favoritos van de más nuevo a más viejo, como en la lista (no por orden de marcado).
        val pinnedByDate = pinned.sortedByDescending { it.sortableDate() ?: "" }
        pinnedByDate + base.filter { it.id !in pinnedIds }
    }
    val allIds = remember(shown) { shown.map { it.id } }
    // El orden normal, sin subir los favoritos, para saber dónde estaba un capítulo antes de marcarlo.
    val playedTarget = playedTargetId(remember(base, allIds) { base.map { it.id } + allIds.filter { id -> base.none { it.id == id } } }, favorites)
    // Un favorito antiguo (solo con id) se completa en cuanto la lista trae el capítulo.
    LaunchedEffect(base, favoriteEntries) {
        favoriteEntries.filter { it.item == null }.forEach { entry -> base.firstOrNull { it.id == entry.id }?.let { episodeFavorites?.fill(it) } }
    }
    if (episodeFavorites != null) EpisodeFavoriteMenu(episodeFavorites, favoriteMenu) { favoriteMenu = null; favoriteRefocus.tick++ }
    val error = episodes.error
    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    val gridNav = rememberGridNav(gridState)
    PlayedScroll(shown.map { it.id }, gridState, playedTarget)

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
                            modifier = (if (index == 0) Modifier.initialFocus() else Modifier).gridFocus(index, shown.size, gridNav).playedFocus(item.id, playedTarget).favoriteRefocus(index, favoriteRefocus),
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

