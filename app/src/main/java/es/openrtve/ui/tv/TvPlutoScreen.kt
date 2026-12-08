package es.openrtve.ui.tv

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.openrtve.AppContainer
import es.openrtve.R
import es.openrtve.domain.CatalogItem
import es.openrtve.domain.RowLayout
import es.openrtve.pluto.Pluto
import es.openrtve.pluto.Pluto.asItem
import es.openrtve.pluto.PlutoEpisode
import es.openrtve.pluto.PlutoTitle
import es.openrtve.playback.PlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lo infantil que Pluto TV (gratis, con anuncios) tiene bajo demanda: las series abren sus capítulos,
 * las películas se reproducen. Sin cuenta; la API de Pluto no es oficial, así que si no responde
 * se avisa y ya.
 */
@Composable
fun TvPlutoScreen(container: AppContainer, onMessage: (String) -> Unit, focusFirstTick: Int = 0) {
    val context = LocalContext.current
    val api = container.plutoApi
    val scope = rememberCoroutineScope()
    var titles by remember { mutableStateOf<List<PlutoTitle>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val list = withContext(Dispatchers.IO) { api.kids() }
        titles = list.orEmpty()
        failed = list == null
    }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    // Pulsar Pluto TV estando dentro de una serie vuelve a la lista.
    var handledTick by remember { mutableIntStateOf(focusFirstTick) }
    LaunchedEffect(focusFirstTick) {
        if (focusFirstTick == handledTick) return@LaunchedEffect
        handledTick = focusFirstTick
        openId = null
    }
    val open = titles?.firstOrNull { it.id == openId }
    BackHandler(enabled = open != null) { openId = null }
    val loadedEpisodes = remember { mutableStateMapOf<String, List<PlutoEpisode>>() }
    LaunchedEffect(open?.id) {
        val series = open?.takeIf { it.isSeries } ?: return@LaunchedEffect
        loadedEpisodes[series.id] = withContext(Dispatchers.IO) { api.episodes(series.id) }.orEmpty()
    }
    val history by container.watchHistory.entries.collectAsStateWithLifecycle()
    val byId = remember(history) { history.associateBy { it.item.id } }

    fun play(item: CatalogItem, queue: List<CatalogItem>) {
        scope.launch {
            val decision = withContext(Dispatchers.IO) { container.plutoApi.decision(item.id.removePrefix(Pluto.PREFIX), item.title) }
            if (decision == null) {
                onMessage("No se pudo cargar este vídeo de Pluto TV")
            } else {
                container.playQueue.set(queue)
                container.watchHistory.register(item)
                context.startActivity(PlayerActivity.intent(context, decision, false, listOfNotNull(item.id, item.programId)))
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        open?.let { TvScreenTitle(it.title) }
        when {
            titles == null -> TvCenterMessage(stringResource(R.string.state_loading))
            titles.orEmpty().isEmpty() -> TvCenterMessage(if (failed) "Pluto TV no responde ahora" else "Pluto TV no tiene contenido infantil ahora")
            open == null -> {
                val list = titles.orEmpty()
                val gridState = rememberLazyGridState()
                ProvideTvCenteredScroll {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(TvGridColumns),
                        contentPadding = PaddingValues(start = TvHorizontalMargin, end = TvHorizontalMargin, top = TvFocusScaleRoom, bottom = TvVerticalMargin),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(list, key = { _, it -> it.id }) { index, title ->
                            val item = title.asItem()
                            TvItemCard(
                                item, RowLayout.LANDSCAPE,
                                { if (title.isSeries) openId = title.id else play(item, listOf(item)) },
                                (if (index == 0) Modifier.initialFocus() else Modifier).wrapRowFocus(index, list.size),
                            )
                        }
                    }
                }
            }
            else -> {
                val episodes = loadedEpisodes[open.id]
                val items = remember(episodes) { episodes.orEmpty().map { it.asItem(open.title).copy(programId = Pluto.PREFIX + open.id) } }
                when {
                    items.isNotEmpty() -> {
                        val gridState = rememberLazyGridState()
                        ProvideTvCenteredScroll {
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
                                        onClick = { play(item, items) },
                                        modifier = (if (index == 0) Modifier.initialFocus() else Modifier).wrapRowFocus(index, items.size),
                                        progress = entry?.takeIf { it.inProgress }?.progress,
                                        badge = if (entry?.finished == true) stringResource(R.string.episode_watched) else null,
                                    )
                                }
                            }
                        }
                    }
                    episodes != null -> TvCenterMessage("Ahora no hay capítulos disponibles")
                    else -> TvCenterMessage(stringResource(R.string.state_loading))
                }
            }
        }
    }
}
