package es.clanpeques.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.clanpeques.data.favoritesFirst
import es.clanpeques.AppContainer
import es.clanpeques.R
import es.clanpeques.domain.CatalogItem
import es.clanpeques.pluto.Pluto
import es.clanpeques.pluto.Pluto.asItem
import es.clanpeques.pluto.PlutoEpisode
import es.clanpeques.playback.PlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Página de una serie de Pluto TV: sus capítulos en la misma cuadrícula que una serie de RTVE.
 * Los capítulos se piden a Pluto al abrir; el vídeo se resuelve al pulsar (la dirección caduca).
 */
@Composable
fun TvPlutoScreen(container: AppContainer, program: CatalogItem, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val api = container.plutoApi
    val seriesId = program.id.removePrefix(Pluto.PREFIX)
    val scope = rememberCoroutineScope()
    var episodes by remember { mutableStateOf<List<PlutoEpisode>?>(null) }
    LaunchedEffect(seriesId) { episodes = withContext(Dispatchers.IO) { api.episodes(seriesId) }.orEmpty() }
    val history by container.watchHistory.entries.collectAsStateWithLifecycle()
    val byId = remember(history) { history.associateBy { it.item.id } }
    val favorites by container.episodeFavorites.ids.collectAsStateWithLifecycle()
    val favoriteRefocus = remember { FavoriteRefocus() }
    var favoriteMenu by remember { mutableStateOf<es.clanpeques.domain.CatalogItem?>(null) }
    EpisodeFavoriteMenu(container.episodeFavorites, favoriteMenu) { favoriteMenu = null; favoriteRefocus.tick++ }
    val baseItems = remember(episodes) { episodes.orEmpty().map { it.asItem(program.title).copy(programId = program.id) } }
    val items = remember(baseItems, favorites) { baseItems.favoritesFirst(favorites) { it.id } }
    val playedTarget = playedTargetId(baseItems.map { it.id }, favorites)
    val gridState = rememberLazyGridState()
    val gridNav = rememberGridNav(gridState)
    PlayedScroll(items.map { it.id }, gridState, playedTarget)

    Column(Modifier.fillMaxSize()) {
        TvScreenTitle(program.title)
        when {
            items.isNotEmpty() -> ProvideTvCenteredScroll {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(TvGridColumns),
                    contentPadding = PaddingValues(start = TvHorizontalMargin, end = TvHorizontalMargin, top = TvFocusScaleRoom, bottom = TvVerticalMargin),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(items, key = { _, it -> it.id }) { index, item ->
                        val entry = byId[item.id]
                        TvEpisodeCard(
                            item = item,
                            onClick = {
                                scope.launch {
                                    val decision = withContext(Dispatchers.IO) { api.decision(item.id.removePrefix(Pluto.PREFIX), item.title) }
                                    if (decision == null) {
                                        onMessage("No se pudo cargar este vídeo de Pluto TV")
                                    } else {
                                        container.playQueue.set(items)
                                        container.watchHistory.register(item)
                                        context.startActivity(PlayerActivity.intent(context, decision, false, listOfNotNull(item.id, item.programId)))
                                    }
                                }
                            },
                            modifier = (if (index == 0) Modifier.initialFocus() else Modifier).gridFocus(index, items.size, gridNav).playedFocus(item.id, playedTarget).favoriteRefocus(index, favoriteRefocus),
                            progress = entry?.takeIf { it.inProgress }?.progress,
                            badge = if (entry?.finished == true) stringResource(R.string.episode_watched) else null,
                            favorite = item.id in favorites,
                            onLongClick = { favoriteRefocus.index = index; favoriteMenu = item },
                        )
                    }
                }
            }
            episodes != null -> TvCenterMessage("Ahora no hay capítulos disponibles")
            else -> TvCenterMessage(stringResource(R.string.state_loading))
        }
    }
}
