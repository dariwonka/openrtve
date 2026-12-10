package es.openrtve.ui.tv

import es.openrtve.ui.currentNowMillis
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.size
import es.openrtve.ui.SyncActivity
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import es.openrtve.R
import es.openrtve.domain.CatalogItem
import es.openrtve.domain.RowLayout
import es.openrtve.ui.ClanCatalogUiState
import es.openrtve.ui.ClanSection
import es.openrtve.ui.durationLabel
import es.openrtve.ui.RootReselectionEffect
import es.openrtve.ui.text

/** Columnas de todas las cuadrículas de la app: títulos y vídeos. */
internal const val TvGridColumns = 4

/**
 * Barra superior, la única navegación de la app: a la izquierda, Series (que es
 * también el inicio) y Películas; a la derecha, Buscar y Ajustes. Está en todas las pantallas.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun TvTopBar(
    /** Lista que se está viendo; `null` fuera del inicio (una serie, Ajustes). */
    section: ClanSection?,
    onSection: (ClanSection) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onSvt: () -> Unit = {},
    svtSelected: Boolean = false,
    searchSelected: Boolean = false,
    settingsSelected: Boolean = false,
    /** Pasar el cursor por encima ya muestra el contenido (sin pulsar). */
    onSectionFocus: (ClanSection) -> Unit = {},
    onSvtFocus: () -> Unit = {},
    /** El cursor llega a la lupa: se abre el buscador con el teclado, sin pulsar. */
    onSearchFocus: () -> Unit = {},
    /** Cada incremento lleva el cursor a la lupa (al volver de Ajustes al buscador). */
    focusSearchTick: Int = 0,
) {
    val seriesButton = remember { FocusRequester() }
    val moviesButton = remember { FocusRequester() }
    val svtButton = remember { FocusRequester() }
    val searchButton = remember { FocusRequester() }
    val gearButton = remember { FocusRequester() }
    LaunchedEffect(focusSearchTick) {
        if (focusSearchTick > 0) {
            withFrameNanos { }
            runCatching { searchButton.requestFocus() }
        }
    }
    // Al volver a la barra desde el contenido, el cursor va al botón del contenido que se está viendo.
    val current by rememberUpdatedState(Triple(section, svtSelected, 0))
    val onSearchScreen by rememberUpdatedState(searchSelected)
    val onSettingsScreen by rememberUpdatedState(settingsSelected)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = TvHorizontalMargin, end = TvHorizontalMargin, top = TvVerticalMargin, bottom = 8.dp)
            .focusProperties {
                enter = {
                    when {
                        onSearchScreen -> searchButton
                        onSettingsScreen -> gearButton
                        current.first == ClanSection.SERIES -> seriesButton
                        current.first == ClanSection.MOVIES -> moviesButton
                        current.second -> svtButton
                        else -> FocusRequester.Default
                    }
                }
            }
            .focusGroup()
            // El contenido que cambia al pasar por un botón activa TabPreview (en TvApp); al bajar, se apaga.
            // Que el foco caiga solo en la barra (al abrir o cerrar una serie) no lo activa.
            .onFocusChanged { if (!it.hasFocus) TabPreview.active = false },
    ) {
        // Los tres, iguales (blancos): el contenido cambia al pasar el cursor; pulsar además baja al primer título.
        TvChoiceButton(stringResource(R.string.catalog_series), section == ClanSection.SERIES, Modifier.focusRequester(seriesButton), onFocused = { onSectionFocus(ClanSection.SERIES) }, whiteWhenSelected = true) {
            TabPreview.active = false
            onSection(ClanSection.SERIES)
        }
        TvChoiceButton(stringResource(R.string.catalog_movies), section == ClanSection.MOVIES, Modifier.focusRequester(moviesButton), onFocused = { onSectionFocus(ClanSection.MOVIES) }, whiteWhenSelected = true) {
            TabPreview.active = false
            onSection(ClanSection.MOVIES)
        }
        TvChoiceButton("SVT Barn", svtSelected, Modifier.focusRequester(svtButton), onFocused = onSvtFocus, whiteWhenSelected = true) {
            TabPreview.active = false
            onSvt()
        }
        Spacer(Modifier.weight(1f))
        SyncIndicator()
        // Con el cursor en el engranaje la lupa deja de verse seleccionada, aunque el buscador siga en pantalla.
        var gearFocused by remember { mutableStateOf(false) }
        // La lupa, como los otros tres botones: blanca con el icono negro cuando es la pantalla actual.
        IconButton(
            onClick = { TabPreview.active = false; onSearch() },
            modifier = Modifier.focusRequester(searchButton).onFocusChanged { if (it.isFocused) onSearchFocus() },
            colors = if (searchSelected && !gearFocused) androidx.tv.material3.IconButtonDefaults.colors(
                containerColor = Color.White,
                contentColor = Color.Black,
                focusedContainerColor = Color.White,
                focusedContentColor = Color.Black,
                pressedContainerColor = Color.White,
                pressedContentColor = Color.Black,
            ) else androidx.tv.material3.IconButtonDefaults.colors(),
        ) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.tab_search)) }
        IconButton(onClick = { TabPreview.active = false; onSettings() }, modifier = Modifier.focusRequester(gearButton).onFocusChanged { gearFocused = it.isFocused }) { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title)) }
        TvClock()
    }
}

/** Hora actual a la derecha del todo de la barra, en todas las pantallas. Solo se ve: no recibe el cursor. */
@Composable
private fun TvClock() {
    val now = currentNowMillis()
    Text(
        text = remember(now / 60_000L) { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(now) },
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(start = 4.dp),
    )
}

/**
 * Rueda de carga junto a la lupa mientras se piden novedades o listas a los servidores. Solo se ve:
 * no recibe el cursor ni pulsaciones. Espera un instante para no parpadear con peticiones rápidas.
 */
@Composable
private fun SyncIndicator() {
    val busy by SyncActivity.busy.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(busy > 0) {
        if (busy > 0) {
            delay(SYNC_INDICATOR_DELAY_MS)
            visible = true
        } else {
            visible = false
        }
    }
    if (visible) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
    }
}

private const val SYNC_INDICATOR_DELAY_MS = 400L

/**
 * En una cuadrícula, la derecha en la última columna pasa a la primera tarjeta de
 * la fila siguiente y la izquierda en la primera columna, a la última de la fila
 * anterior: la lista se recorre de corrido, como un texto.
 */
@Composable
internal fun Modifier.wrapRowFocus(index: Int, count: Int, columns: Int = TvGridColumns): Modifier {
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        when {
            event.type != KeyEventType.KeyDown -> false
            event.key == Key.DirectionRight && index % columns == columns - 1 && index < count - 1 ->
                focusManager.moveFocus(FocusDirection.Next)
            event.key == Key.DirectionLeft && index % columns == 0 && index > 0 ->
                focusManager.moveFocus(FocusDirection.Previous)
            else -> false
        }
    }
}

/** Inicio: todos los títulos de la lista elegida, en orden alfabético y en cuadrícula. */
@Composable
internal fun TvCatalogScreen(
    state: ClanCatalogUiState,
    section: ClanSection,
    onOpen: (CatalogItem) -> Unit,
    onRetry: () -> Unit,
    gridState: LazyGridState,
    focusId: String?,
    onTogglePin: (CatalogItem) -> Unit,
    onRemove: (CatalogItem) -> Unit,
    isRemovalUnlocked: () -> Boolean,
    onUnlockRemoval: () -> Unit,
    reselectRequest: Int = 0,
    focusFirstTick: Int = 0,
) {
    val titles = state.catalog.titles(section)
    val error = state.error
    when {
        titles.isNotEmpty() -> key(section) {
            TvTitleGrid(
                titles = titles,
                pinnedIds = state.pinnedIds,
                onOpen = onOpen,
                onTogglePin = onTogglePin,
                onRemove = onRemove,
                isRemovalUnlocked = isRemovalUnlocked,
                onUnlockRemoval = onUnlockRemoval,
                gridState = gridState,
                focusId = focusId,
                reselectRequest = reselectRequest,
                focusFirstTick = focusFirstTick,
                showDuration = section == ClanSection.MOVIES,
            )
        }
        state.isLoading -> TvCenterMessage(stringResource(R.string.state_loading))
        error != null -> TvCenterMessage(error.text(LocalContext.current), onRetry)
        else -> TvCenterMessage(stringResource(R.string.catalog_empty), onRetry)
    }
}

@Composable
private fun TvTitleGrid(
    titles: List<CatalogItem>,
    pinnedIds: Set<String>,
    onOpen: (CatalogItem) -> Unit,
    onTogglePin: (CatalogItem) -> Unit,
    onRemove: (CatalogItem) -> Unit,
    isRemovalUnlocked: () -> Boolean,
    onUnlockRemoval: () -> Unit,
    gridState: LazyGridState,
    focusId: String?,
    reselectRequest: Int,
    focusFirstTick: Int = 0,
    /** En Películas, la duración bajo el título, como en los capítulos de una serie. */
    showDuration: Boolean = false,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pinFor by remember { mutableStateOf<CatalogItem?>(null) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    // El título con el cursor se recuerda por su id, no por su posición: si la lista se reordena
    // (lo que acabas de ver sube al primer puesto) el cursor sigue siendo ese título y "Atrás" lo sabe.
    var focusedId by remember { mutableStateOf<String?>(null) }
    var menuItem by remember { mutableStateOf<CatalogItem?>(null) }
    // Al volver de una serie, el foco es de la serie que se abrió; si no, del primer título.
    // Los anclados ya vienen delante en la lista.
    val shown = titles
    val latest by rememberUpdatedState(titles)
    fun focusedIndexNow(): Int = latest.indexOfFirst { it.id == focusedId }
    var refocusIndex by remember { mutableIntStateOf(-1) }
    var refocusId by remember { mutableStateOf<String?>(null) }
    val refocus = remember { FocusRequester() }
    val target = shown.indexOfFirst { it.id == focusId }.coerceAtLeast(0)
    // Al eliminar, el cursor se queda donde estaba: ahí queda ahora el siguiente título.
    val removeAndRefocus: (CatalogItem) -> Unit = { item ->
        val index = latest.indexOfFirst { it.id == item.id }
        onRemove(item)
        scope.launch {
            withFrameNanos { }
            withFrameNanos { }
            if (latest.isNotEmpty() && index >= 0) refocusIndex = index.coerceAtMost(latest.size - 1)
        }
    }
    // Al anclar o desanclar, el cursor se queda en la misma posición de la lista, no en el título.
    val pinAndFollow: (CatalogItem) -> Unit = { item ->
        val before = latest.indexOfFirst { it.id == item.id }
        // El título se mueve a su nuevo sitio y el cursor lo seguiría arrastrando la pantalla: se
        // deja la lista como estaba y el cursor en la misma posición.
        val firstVisible = gridState.firstVisibleItemIndex
        val firstOffset = gridState.firstVisibleItemScrollOffset
        onTogglePin(item)
        scope.launch {
            withFrameNanos { }
            withFrameNanos { }
            gridState.scrollToItem(firstVisible, firstOffset)
            if (latest.isNotEmpty() && before >= 0) refocusIndex = before.coerceAtMost(latest.size - 1)
        }
    }
    // Repetir Inicio vuelve al principio de la lista.
    RootReselectionEffect(reselectRequest) { gridState.scrollToItem(0) }
    // Elegir Series o Películas deja el cursor en el primer título de la lista.
    var handledTick by remember { mutableIntStateOf(focusFirstTick) }
    LaunchedEffect(focusFirstTick) {
        if (focusFirstTick == handledTick) return@LaunchedEffect
        handledTick = focusFirstTick
        gridState.scrollToItem(0)
        focusUntil(first) { focusedIndexNow() == 0 }
    }
    // Atrás desde cualquier título (o desde los botones de arriba) lleva al primero; desde el primero sale de la app.
    BackHandler(enabled = shown.isNotEmpty() && focusedIndexNow() != 0 && menuItem == null && pinFor == null) {
        scope.launch {
            gridState.scrollToItem(0)
            focusUntil(first) { focusedIndexNow() == 0 }
        }
    }
    ProvideTvCenteredScroll {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(TvGridColumns),
            contentPadding = PaddingValues(start = TvHorizontalMargin, end = TvHorizontalMargin, top = TvFocusScaleRoom, bottom = TvVerticalMargin),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(shown, key = { _, it -> it.id }, contentType = { _, _ -> "title" }) { index, item ->
                if (index == refocusIndex || item.id == refocusId) {
                    LaunchedEffect(item.id, index) {
                        withFrameNanos { }
                        runCatching { refocus.requestFocus() }
                        refocusIndex = -1
                        refocusId = null
                    }
                }
                val start = when {
                    index == target -> Modifier.initialFocus(requester = if (index == 0) first else null)
                    index == 0 -> Modifier.focusRequester(first)
                    else -> Modifier
                }
                TvItemCard(
                    item, RowLayout.LANDSCAPE, { onOpen(item) },
                    start
                        .then(if (index == refocusIndex || item.id == refocusId) Modifier.focusRequester(refocus) else Modifier)
                        .onFocusChanged { if (it.hasFocus) focusedId = item.id else if (focusedId == item.id) focusedId = null }
                        .wrapRowFocus(index, shown.size),
                    onLongClick = { menuItem = item },
                    favorite = item.id in pinnedIds,
                    meta = if (showDuration) item.durationLabel(context) else null,
                )
            }
        }
    }
    menuItem?.let { item ->
        TvItemMenu(
            title = item.title,
            options = listOf(
                stringResource(if (item.id in pinnedIds) R.string.menu_unpin else R.string.menu_pin) to { pinAndFollow(item) },
                stringResource(R.string.menu_remove) to { if (isRemovalUnlocked()) removeAndRefocus(item) else pinFor = item },
            ),
            onDismiss = { menuItem = null },
        )
    }
    pinFor?.let { item ->
        es.openrtve.ui.PinDialog(
            name = item.title,
            unlocked = false,
            onConfirm = {
                onUnlockRemoval()
                pinFor = null
                removeAndRefocus(item)
            },
            onDismiss = { pinFor = null },
        )
    }
}

/** Menú de pulsación larga con las opciones que se le den. */
@Composable
internal fun TvItemMenu(
    title: String,
    options: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
) {
    val firstOption = remember { FocusRequester() }
    // La pulsación larga que abre el menú sigue apretada: su "soltar" no debe elegir la primera opción.
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { firstOption.requestFocus() }
        kotlinx.coroutines.delay(MENU_ARM_FALLBACK_MS)
        armed = true
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .onPreviewKeyEvent { event ->
                    val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                    if (!armed && select) {
                        if (event.type == KeyEventType.KeyUp) armed = true
                        true
                    } else {
                        false
                    }
                }
                .width(380.dp)
                .background(MaterialTheme.colorScheme.surface, TvCardShape)
                .padding(24.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            options.forEachIndexed { index, (label, action) ->
                Button(
                    onClick = { action(); onDismiss() },
                    modifier = Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(firstOption) else Modifier),
                ) { Text(label) }
            }
        }
    }
}

/** Si no llega el "soltar" (se soltó antes de abrirse el menú), el menú se activa pasado este tiempo. */
private const val MENU_ARM_FALLBACK_MS = 1_200L
