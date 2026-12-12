package es.openrtve.ui.tv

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.openrtve.data.favoritesFirst
import es.openrtve.AppContainer
import es.openrtve.R
import es.openrtve.domain.CatalogItem
import es.openrtve.domain.ContentKind
import es.openrtve.playback.loadAllChapters
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.Normalizer

/**
 * Una carpeta de Series (Hot Wheels, Monster High, Lunnis): directamente los vídeos de todos los títulos que
 * la forman, sin más carpetas. Los capítulos se piden a cada plataforma al abrir y van saliendo según llegan.
 */
@Composable
fun TvFolderScreen(
    container: AppContainer,
    folder: CatalogItem,
    members: List<CatalogItem>,
    onPlay: (CatalogItem) -> Unit,
) {
    var videos by remember(folder.id) { mutableStateOf<List<CatalogItem>?>(null) }
    LaunchedEffect(folder.id, members) {
        val permits = Semaphore(FOLDER_PARALLEL)
        val loaded = coroutineScope {
            members.map { member ->
                async {
                    permits.withPermit {
                        if (member.kind == ContentKind.VIDEO) listOf(member)
                        else runCatching { loadAllChapters(container, member) }.getOrDefault(emptyList()).map { it.namedWithin(member) }
                    }
                }
            }.awaitAll()
        }
        videos = loaded.flatten().distinctBy { it.id }
    }
    val history by container.watchHistory.entries.collectAsStateWithLifecycle()
    val byId = remember(history) { history.associateBy { it.item.id } }
    val favorites by container.episodeFavorites.ids.collectAsStateWithLifecycle()
    val favoriteRefocus = remember { FavoriteRefocus() }
    var favoriteMenu by remember { mutableStateOf<CatalogItem?>(null) }
    EpisodeFavoriteMenu(container.episodeFavorites, favoriteMenu) { favoriteMenu = null; favoriteRefocus.tick++ }
    val shown = remember(videos, favorites) { videos?.favoritesFirst(favorites) { it.id } }
    val gridState = rememberLazyGridState()
    val gridNav = rememberGridNav(gridState)
    PlayedScroll(shown.orEmpty().map { it.id }, gridState)
    val resume = rememberResumeTarget(shown.orEmpty().map { it.id }, container.watchHistory, gridState)

    Column(Modifier.fillMaxSize()) {
        TvScreenTitle(folder.title)
        when {
            shown == null -> TvCenterMessage(stringResource(R.string.state_loading))
            shown.isEmpty() -> TvCenterMessage("Ahora no hay vídeos disponibles")
            else -> ProvideTvCenteredScroll {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(TvGridColumns),
                    contentPadding = PaddingValues(start = TvHorizontalMargin, end = TvHorizontalMargin, top = TvFocusScaleRoom, bottom = TvVerticalMargin),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(shown, key = { _, it -> it.id }) { index, item ->
                        val entry = byId[item.id]
                        TvEpisodeCard(
                            item = item,
                            onClick = { container.playQueue.set(shown); onPlay(item) },
                            modifier = (if (if (resume != null) item.id == resume else index == 0) Modifier.initialFocus() else Modifier).gridFocus(index, shown.size, gridNav).playedFocus(item.id).favoriteRefocus(index, favoriteRefocus),
                            progress = entry?.takeIf { it.inProgress }?.progress,
                            badge = if (entry?.finished == true) stringResource(R.string.episode_watched) else null,
                            favorite = item.id in favorites,
                            onLongClick = { favoriteRefocus.index = index; favoriteMenu = item },
                        )
                    }
                }
            }
        }
    }
}

/** Dentro de la carpeta se mezclan series: el capítulo lleva el nombre de la suya salvo que el título ya lo diga. */
private fun CatalogItem.namedWithin(series: CatalogItem): CatalogItem {
    val own = title.plain()
    val name = series.title
    return if (name.plain() in own) this else copy(title = "$name: $title")
}

private fun String.plain() = Normalizer.normalize(lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

private const val FOLDER_PARALLEL = 4
