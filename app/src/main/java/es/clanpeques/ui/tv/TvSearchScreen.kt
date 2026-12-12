package es.clanpeques.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import es.clanpeques.R
import es.clanpeques.data.CatalogRepository
import es.clanpeques.domain.CatalogItem
import es.clanpeques.domain.RowLayout
import es.clanpeques.ui.RootReselectionEffect
import es.clanpeques.ui.SearchUiState
import es.clanpeques.ui.asSeriesResult
import es.clanpeques.ui.catalogEntryOf
import es.clanpeques.ui.rememberSearchScreen
import es.clanpeques.ui.text

/**
 * Buscador: el campo arriba y, debajo, lo que RTVE encuentra con el perfil
 * infantil, en la misma cuadrícula que el inicio. Primero las series (abren su
 * página) y después los vídeos sueltos (se reproducen).
 */
@Composable
fun TvSearchScreen(
    container: es.clanpeques.AppContainer,
    repository: CatalogRepository,
    onOpenItem: (CatalogItem) -> Unit,
    /** Títulos de Series y Películas (RTVE y Boing) y programas de SVT: se buscan también aquí, sin red. */
    localTitles: List<CatalogItem> = emptyList(),
    svtTitles: List<CatalogItem> = emptyList(),
    knownIds: Set<String>,
    pinnedIds: Set<String>,
    onAdd: (CatalogItem) -> Unit,
    onTogglePin: (CatalogItem) -> Unit,
    onRemove: (CatalogItem) -> Unit,
    isRemovalUnlocked: () -> Boolean,
    onUnlockRemoval: () -> Unit,
    reselectRequest: Int = 0,
    /** Hay que vaciar la búsqueda anterior (se vuelve al buscador desde otra pestaña). */
    clearPending: Boolean = false,
    onCleared: () -> Unit = {},
    /** El contenido al que se entró desde aquí: al volver, el cursor está en él y no en la barra. */
    focusId: String? = null,
) {
    var menuItem by remember { mutableStateOf<CatalogItem?>(null) }
    var pinFor by remember { mutableStateOf<CatalogItem?>(null) }
    val screen = rememberSearchScreen(repository)
    val viewModel = screen.viewModel
    val state = screen.state
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val gridState = rememberLazyGridState()
    val gridNav = rememberGridNav(gridState)
    RootReselectionEffect(reselectRequest) { gridState.scrollToItem(0) }
    LaunchedEffect(clearPending) {
        if (clearPending) {
            viewModel.setQuery("")
            onCleared()
        }
    }
    val storedHistory by container.searchHistory.entries.collectAsStateWithLifecycle()
    val watched by container.watchHistory.entries.collectAsStateWithLifecycle()
    // El primero es siempre el que se vio más recientemente (aunque se viera luego por otra pestaña).
    val history = remember(storedHistory, watched) {
        val last = HashMap<String, Long>()
        watched.forEach { w ->
            listOfNotNull(w.item.programId, w.item.id).forEach { key -> if (w.updatedAtMillis > (last[key] ?: 0L)) last[key] = w.updatedAtMillis }
        }
        storedHistory.sortedByDescending { last[it.id] ?: 0L }
    }
    var historyMenu by remember { mutableStateOf<CatalogItem?>(null) }

    // Delante de los resultados están el campo de búsqueda y, si hay, la fila del historial.
    gridNav.offset = 1 + (if (history.isNotEmpty()) 1 else 0)
    val results = state.results
    val searchError = state.searchError
    // Una serie solo enseña su título; un vídeo conserva debajo el nombre de su serie.
    // Los capítulos no se listan: un capítulo suelto se enseña como su serie (Peppa Pig, no sus episodios).
    val remote = remember(results) {
        results?.let {
            it.programs.map { program -> program.copy(subtitle = null) } +
                it.videos.filter { v -> v.durationMs?.let { ms -> ms >= es.clanpeques.ui.EPISODE_MIN_MS } != false }
                    .map { v -> v.asSeriesResult().copy(subtitle = null) }
        }.orEmpty()
    }
    // Primero lo que ya está en las tres pestañas (Series, Películas, SVT Barn) y después lo que encuentra RTVE.
    val query = state.query
    val local = remember(query, localTitles, svtTitles) {
        val needle = query.searchKey()
        if (needle.length < SearchUiState.MIN_QUERY_LENGTH) emptyList()
        else {
            // Cada palabra escrita puede estar en cualquier parte del título y en cualquier orden:
            // "potter" encuentra "Harry Potter". Antes salen los que empiezan por lo escrito.
            val words = needle.split(' ').filter { it.isNotEmpty() }
            (localTitles + svtTitles)
                .filter { item -> val title = item.title.searchKey(); words.all { title.contains(it) } }
                .sortedBy { item ->
                    val title = item.title.searchKey()
                    when {
                        title.startsWith(needle) -> 0
                        title.split(' ').any { it.startsWith(words.first()) } -> 1
                        else -> 2
                    }
                }
        }
    }
    // De lo que devuelve RTVE, antes lo que pertenece a una serie o película de Clan (un capítulo de una serie
    // que ya tienes), y al final el resto del catálogo de RTVE.
    val found = remember(local, remote, knownIds) {
        val (mine, others) = remote.partition { item -> item.id in knownIds || item.programId in knownIds }
        (local + mine + others).distinctBy { it.id }
    }
    historyMenu?.let { item ->
        TvItemMenu(
            title = item.title,
            options = listOf(stringResource(R.string.search_history_remove) to { container.searchHistory.remove(item.id) }),
            onDismiss = { historyMenu = null },
        )
    }
    // Al volver de un contenido, la lista baja hasta él (una sola vez) para que reciba el cursor.
    var scrolledToFocus by remember { mutableStateOf(false) }
    val focusIndex = if (focusId == null) -1 else found.indexOfFirst { it.id == focusId }
    LaunchedEffect(focusIndex) {
        if (focusIndex >= 0 && !scrolledToFocus) {
            scrolledToFocus = true
            gridState.scrollToItemCentered(1 + (if (history.isNotEmpty()) 1 else 0) + focusIndex)
        }
    }
    SearchMenus(menuItem, pinFor, knownIds, pinnedIds, { menuItem = it }, { pinFor = it }, onAdd, onTogglePin, onRemove, isRemovalUnlocked, onUnlockRemoval)
    ProvideTvCenteredScroll {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(TvGridColumns),
            contentPadding = PaddingValues(start = TvHorizontalMargin, end = TvHorizontalMargin, top = TvFocusScaleRoom, bottom = TvVerticalMargin),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            fullWidth("field") {
                TvSearchBar(
                    query = state.query,
                    onQueryChange = viewModel::setQuery,
                    // "Buscar" en el teclado lleva a los resultados, como abajo en el mando.
                    onSearch = {
                        focusManager.moveFocus(FocusDirection.Down)
                        // Con historial, el primer "abajo" cae en esa fila: otro más lleva a los resultados.
                        if (history.isNotEmpty() && state.query.isNotBlank()) focusManager.moveFocus(FocusDirection.Down)
                    },
                    reselectRequest = reselectRequest,
                    initialFocusEnabled = focusId == null,
                )
            }
            if (history.isNotEmpty()) {
                fullWidth("history") {
                    SearchHistoryRow(history, focusId = focusId, onOpen = onOpenItem, onLongClick = { historyMenu = it })
                }
            }
            when {
                !state.isTextSearch -> Unit
                found.isEmpty() && searchError != null -> fullWidth("status") { TvInlineMessage(searchError.text(context), StatusPadding, { viewModel.retrySearch() }) }
                found.isEmpty() && results == null -> fullWidth("status") { TvInlineMessage(stringResource(R.string.state_loading), StatusPadding) }
                found.isEmpty() -> fullWidth("status") { TvInlineMessage(stringResource(R.string.search_empty), StatusPadding) }
                else -> {
                    itemsIndexed(found, key = { _, it -> "${it.kind}-${it.id}" }, contentType = { _, _ -> "title" }) { index, item ->
                        val entryId = catalogEntryOf(item)?.id
                        TvItemCard(
                            item, RowLayout.LANDSCAPE, { onOpenItem(item) },
                            Modifier.gridFocus(index, found.size, gridNav).let { if (item.id == focusId) it.initialFocus() else it },
                            onLongClick = if (entryId != null) ({ menuItem = item }) else null,
                            favorite = entryId != null && entryId in pinnedIds,
                        )
                    }
                    if (results == null && searchError == null) {
                        fullWidth("more") { TvInlineMessage(stringResource(R.string.state_loading), StatusPadding) }
                    } else if (results != null && results.hasMoreVideos) {
                        fullWidth("more") {
                            LaunchedEffect(results.videosPage) { viewModel.loadMoreVideos() }
                            TvInlineMessage(stringResource(R.string.state_loading), StatusPadding)
                        }
                    }
                }
            }
        }
    }
}

/** Lo último que se ha reproducido desde el buscador, en una sola línea de botones; mantener pulsado lo quita. */
@Composable
private fun SearchHistoryRow(items: List<CatalogItem>, focusId: String?, onOpen: (CatalogItem) -> Unit, onLongClick: (CatalogItem) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(items.size, key = { items[it].id }) { index ->
            val item = items[index]
            TvFocusSurface(
                onClick = { onOpen(item) },
                onLongClick = { onLongClick(item) },
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.height(48.dp).let { if (item.id == focusId) it.initialFocus() else it },
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 280.dp)
                        .padding(horizontal = 22.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchMenus(
    menuItem: CatalogItem?,
    pinFor: CatalogItem?,
    knownIds: Set<String>,
    pinnedIds: Set<String>,
    onMenu: (CatalogItem?) -> Unit,
    onPinFor: (CatalogItem?) -> Unit,
    onAdd: (CatalogItem) -> Unit,
    onTogglePin: (CatalogItem) -> Unit,
    onRemove: (CatalogItem) -> Unit,
    isRemovalUnlocked: () -> Boolean,
    onUnlockRemoval: () -> Unit,
) {
    menuItem?.let { item ->
        val entryId = catalogEntryOf(item)?.id
        val inList = entryId != null && entryId in knownIds
        val pinLabel = stringResource(if (entryId != null && entryId in pinnedIds) R.string.menu_unpin else R.string.menu_pin)
        val options = buildList<Pair<String, () -> Unit>> {
            add(pinLabel to { onTogglePin(item) })
            if (inList) {
                add(stringResource(R.string.menu_remove) to { if (isRemovalUnlocked()) onRemove(item) else onPinFor(item) })
            } else {
                add(stringResource(R.string.menu_add) to { onAdd(item) })
            }
        }
        TvItemMenu(title = item.title, options = options, onDismiss = { onMenu(null) })
    }
    pinFor?.let { item ->
        es.clanpeques.ui.PinDialog(
            name = item.title,
            unlocked = false,
            onConfirm = {
                onUnlockRemoval()
                onPinFor(null)
                onRemove(item)
            },
            onDismiss = { onPinFor(null) },
        )
    }
}

/**
 * Al abrir o cerrar el campo de escritura, el cursor pasa un instante por los botones de arriba. Durante
 * ese momento, pasar por ellos no cambia de pantalla; fuera de él, sí.
 */
object SearchFocusGuard {
    private var until = 0L
    fun arm() { until = System.currentTimeMillis() + 1000 }
    fun active(): Boolean = System.currentTimeMillis() < until
}

/** Texto sin mayúsculas ni tildes, para comparar lo escrito con los títulos. */
private fun String.searchKey(): String =
    java.text.Normalizer.normalize(trim().lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

private fun LazyGridScope.fullWidth(key: String, content: @Composable () -> Unit) {
    item(key = key, contentType = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** Los avisos de la búsqueda dejan aire bajo el campo. */
private val StatusPadding = Modifier.padding(vertical = 24.dp)

/**
 * Barra de búsqueda de TV, como la de Google TV: un botón enfocable que muestra lo
 * escrito y que solo al pulsarlo abre el campo y el teclado. Un campo de texto
 * enfocado sin más abría el teclado de la TV al entrar en Buscar y se quedaba
 * con todas las flechas del mando.
 */
@Composable
private fun TvSearchBar(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit, reselectRequest: Int, initialFocusEnabled: Boolean = true) {
    var editing by remember { mutableStateOf(false) }
    RootReselectionEffect(reselectRequest) { SearchFocusGuard.arm(); editing = true }
    /** Al cerrar el campo: `null` si no se ha editado aún, si no, si hay que bajar a los resultados. */
    var closedGoingDown by remember { mutableStateOf<Boolean?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    val bar = remember { FocusRequester() }
    val hint = stringResource(R.string.search_hint)
    if (!editing) {
        TvFocusSurface(
            onClick = { editing = true },
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(56.dp)
                .focusRequester(bar)
                .initialFocus(enabled = initialFocusEnabled),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = null)
                Spacer(Modifier.width(14.dp))
                Text(
                    text = query.ifEmpty { hint },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (query.isEmpty()) 0.6f else 1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        // Al terminar (Buscar en el teclado, atrás o abajo) vuelve a ser la barra.
        var fieldFocused by remember { mutableStateOf(false) }
        fun finish(moveDown: Boolean) {
            if (!editing) return
            SearchFocusGuard.arm()
            keyboard?.hide()
            closedGoingDown = moveDown
            editing = false
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { androidx.compose.material3.Text(hint) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { finish(moveDown = true) }),
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                unfocusedBorderColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.4f),
                focusedTextColor = MaterialTheme.colorScheme.onBackground,
                unfocusedTextColor = MaterialTheme.colorScheme.onBackground,
                cursorColor = MaterialTheme.colorScheme.primary,
            ),
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(56.dp)
                .focusRequester(field)
                // Se cierra al perder el foco que ya tenía (atrás, o el foco se fue a otra parte).
                .onFocusChanged {
                    if (it.isFocused) fieldFocused = true else if (fieldFocused) finish(moveDown = false)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                        finish(moveDown = true)
                        true
                    } else {
                        false
                    }
                },
        )
        LaunchedEffect(Unit) {
            field.requestFocus()
            keyboard?.show()
        }
    }
    // Al cerrar el campo el foco vuelve a la barra y, si se buscó, baja a los resultados.
    LaunchedEffect(editing) {
        val goDown = closedGoingDown ?: return@LaunchedEffect
        if (editing) return@LaunchedEffect
        withFrameNanos { }
        runCatching { bar.requestFocus() }
        if (goDown) onSearch()
        closedGoingDown = null
    }
}
