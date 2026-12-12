package es.clanpeques.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import es.clanpeques.AppContainer
import es.clanpeques.boing.Boing
import es.clanpeques.svt.SvtBarn.asItem
import es.clanpeques.boing.Boing.asItem
import es.clanpeques.boing.Boing.asMovie
import es.clanpeques.domain.ContentKind
import es.clanpeques.ui.ClanCatalogViewModel
import es.clanpeques.ui.ClanSection
import es.clanpeques.ui.Destination
import es.clanpeques.ui.DestinationHost
import es.clanpeques.ui.GlobalDestination
import es.clanpeques.ui.NavigationViewModel
import es.clanpeques.ui.ProvideClock
import es.clanpeques.ui.Tab
import es.clanpeques.ui.rememberCatalogActions
import es.clanpeques.ui.text
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Raíz de la app: una barra superior fija (Series, Películas y Ajustes)
 * y, debajo, la pantalla actual. No hay menú lateral. Atrás lo maneja el mando.
 */
@Composable
fun TvApp(container: AppContainer) {
    val repository = container.catalogRepository
    val navigation: NavigationViewModel = viewModel()
    val nav by navigation.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = rememberCatalogActions(container, navigation)
    // Un solo catálogo para toda la sesión: volver al inicio no lo descarga otra vez.
    val catalogViewModel: ClanCatalogViewModel = viewModel(
        key = "clan-catalog",
        factory = viewModelFactory { initializer { ClanCatalogViewModel(
            repository, container.clanCatalogStore, container.infantilSeed, container.movieSeed,
            extraSeries = container.boingCatalog.filter { !Boing.isMovieContainer(it.guid) }.map { it.asItem() },
            extraMovies = container.boingCatalog.filter { Boing.isMovieContainer(it.guid) }.flatMap { s -> s.episodes.map { it.asMovie() } },
            extraNotSeries = Boing.MOVIE_CONTAINERS.map { Boing.PREFIX + it }.toSet(),
            discoverExtra = { known -> discoverBoing(container, known) },
            fetchExtra = { fetchPluto(container) },
            durationOf = { item ->
                if (!Boing.isBoing(item.id)) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    item.playbackId?.let { container.boingApi.video(it) }?.let(Boing::parseVideoInfo)?.first?.takeIf { it > 0 }?.let { it * 1000L }
                }
            },
            syncFreshMs = es.clanpeques.ui.SYNC_FRESH_MS,
        ) } },
    )
    val catalog by catalogViewModel.uiState.collectAsStateWithLifecycle()
    var section by rememberSaveable { mutableStateOf(ClanSection.SERIES) }
    // Programa de SVT elegido en el buscador, pendiente de abrirse en su pantalla.
    var svtOpenRequest by remember { mutableStateOf<String?>(null) }
    var svtListVersion by remember { mutableIntStateOf(0) }
    val svtPrograms by produceSvtPrograms(context, container, svtListVersion)
    // Al abrir la app se renueva la lista de programas de SVT (como mucho cada 6 horas) para que el buscador la tenga al día.
    LaunchedEffect(Unit) {
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            val list = container.svtProgramList
            if (System.currentTimeMillis() - list.savedAt < es.clanpeques.ui.SYNC_FRESH_MS) return@withContext
            val fresh = runCatching { container.svtApi.programs() }.getOrNull().orEmpty()
            if (fresh.isNotEmpty()) list.write(fresh)
        }
        svtListVersion++
    }
    // El desplazamiento de cada lista y la serie abierta sobreviven a entrar en una serie y volver.
    val seriesGrid = rememberLazyGridState()
    val moviesGrid = rememberLazyGridState()
    var lastOpened by rememberSaveable { mutableStateOf<String?>(null) }
    // Lo que ya sale suelto en Películas (o se ha eliminado) no se repite dentro de su serie.
    val outsideSeries = remember(catalog.catalog.movies, catalog.removed) {
        catalog.catalog.movies.mapTo(HashSet()) { it.id } + catalog.removed.map { it.id }
    }

    // El reproductor puede eliminar un título; al volver se refleja.
    val lifecycle = (context as? androidx.activity.ComponentActivity)?.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle?.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { catalogViewModel.syncFromStore() }
    }

    // Al volver de Ajustes al buscador, el cursor queda en la lupa de arriba, sin entrar en el buscador.
    var focusSearchTick by remember { mutableIntStateOf(0) }
    BackHandler(enabled = nav.canGoBack) {
        val fromSettings = nav.current == GlobalDestination.Settings && nav.tab == Tab.SEARCH
        navigation.pop()
        if (fromSettings) {
            TabPreview.active = true
            focusSearchTick++
        }
    }
    var searchFocusId by remember { mutableStateOf<String?>(null) }

    val message = nav.message?.text(context)
    val pending = nav.message
    if (pending != null) {
        LaunchedEffect(pending) {
            delay(MESSAGE_VISIBLE_MS)
            navigation.dismissMessage(pending)
        }
    }

    val destination = nav.current
    // Elegir una lista o Inicio vuelve a la raíz desde cualquier pantalla.
    // Cada vez que se pulsa Series, Películas o SVT Barn el cursor va al primer contenido.
    var focusFirstTick by remember { mutableIntStateOf(0) }
    val showSection: (ClanSection) -> Unit = { chosen ->
        focusFirstTick++
        lastOpened = null
        val atRoot = destination == null && nav.tab == Tab.HOME
        val changed = section != chosen
        section = chosen
        if (changed) lastOpened = null
        if (!atRoot || !changed) {
            navigation.selectTab(Tab.HOME)
            // Si al volver a Inicio quedaba una serie abierta, se cierra: el botón lleva a la lista.
            if (navigation.state.value.current != null) navigation.selectTab(Tab.HOME)
        }
    }
    // En el buscador, Atrás cierra primero el teclado (lo hace el sistema); el siguiente lleva a Series, con el cursor en el primer contenido.
    BackHandler(enabled = destination == null && nav.tab == Tab.SEARCH) { showSection(ClanSection.SERIES) }
    // Pasar el cursor por un botón de arriba muestra su contenido sin mover el cursor al contenido.
    val previewSection: (ClanSection) -> Unit = preview@{ chosen ->
        // Al abrir una serie, el cursor de la tarjeta pulsada puede caer un instante en el botón de
        // arriba; eso no es "pasar por encima" y no debe cerrar la serie recién abierta.
        if (destination is Destination.Program) return@preview
        // En el buscador, el cursor que cae un instante en la barra al abrir el campo no cambia de lista.
        if (destination == null && nav.tab == Tab.SEARCH && SearchFocusGuard.active()) return@preview
        val atRoot = destination == null && nav.tab == Tab.HOME
        if (!(atRoot && section == chosen)) {
            TabPreview.active = true
            lastOpened = null
            section = chosen
            navigation.selectTab(Tab.HOME)
            if (navigation.state.value.current != null) navigation.selectTab(Tab.HOME)
        }
    }
    // Lo que se abre desde el buscador: si de ahí se acaba reproduciendo algo, el programa entra en el historial del buscador.
    var searchOrigin by remember { mutableStateOf<es.clanpeques.domain.CatalogItem?>(null) }
    LaunchedEffect(destination) { if (destination == null) searchOrigin = null }
    val currentDestination = androidx.compose.runtime.rememberUpdatedState(destination)
    androidx.compose.runtime.DisposableEffect(container) {
        es.clanpeques.playback.PlayerActivity.onLaunch = {
            searchOrigin?.let { origin ->
                container.searchHistory.add(origin)
                // Un vídeo que se reproduce directo desde los resultados no deja pantalla abierta: no se vuelve a contar.
                if (currentDestination.value == null) searchOrigin = null
            }
        }
        onDispose { es.clanpeques.playback.PlayerActivity.onLaunch = null }
    }
    // Al volver al buscador desde otra pestaña, el campo está vacío; desde un programa abierto en él, conserva lo buscado.
    var clearSearch by remember { mutableStateOf(false) }
    val arriveAtSearch = {
        if (!(nav.tab == Tab.SEARCH && (destination == null || destination is Destination.Program))) { clearSearch = true; searchFocusId = null }
    }
    Box(Modifier.fillMaxSize()) {
    androidx.compose.runtime.CompositionLocalProvider(LocalBrokenIds provides catalog.brokenIds) {
    ProvideClock {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            TvTopBar(
                section = section.takeIf { destination == null && nav.tab == Tab.HOME },
                onSection = showSection,
                onSearch = { arriveAtSearch(); navigation.selectTab(Tab.SEARCH) },
                onSettings = { if (destination != GlobalDestination.Settings) actions.openSettings() },
                onSvt = {
                    focusFirstTick++
                    if (destination != GlobalDestination.Svt) actions.openSvt()
                },
                svtSelected = destination == GlobalDestination.Svt,
                searchSelected = destination == null && nav.tab == Tab.SEARCH,
                settingsSelected = destination == GlobalDestination.Settings,
                onSectionFocus = previewSection,
                focusSearchTick = focusSearchTick,
                onSearchFocus = {
                    if (destination !is Destination.Program && !(destination == null && nav.tab == Tab.SEARCH)) {
                        TabPreview.active = true
                        arriveAtSearch()
                        navigation.selectTab(Tab.SEARCH)
                    }
                },
                onSvtFocus = { if (destination != GlobalDestination.Svt && destination !is Destination.Program && !(destination == null && nav.tab == Tab.SEARCH && SearchFocusGuard.active())) { TabPreview.active = true; actions.openSvt() } },
            )
            Box(Modifier.fillMaxWidth().weight(1f)) {
                DestinationHost(nav, navigation) { current ->
                    ProvideScreenInitialFocus { when (current) {
                        is Destination.Program -> if (es.clanpeques.ui.TitleFolders.isFolder(current.item.id)) TvFolderScreen(container, current.item, catalog.folders[current.item.id].orEmpty(), onPlay = actions.playItem) else if (Boing.isBoing(current.item.id)) TvBoingScreen(container, current.item, onMessage = actions.showMessage) else if (current.item.id.startsWith(es.clanpeques.pluto.Pluto.PREFIX)) TvPlutoScreen(container, current.item, onMessage = actions.showMessage) else TvProgramScreen(
                            repository = repository,
                            history = container.watchHistory,
                            program = current.item,
                            onPlay = actions.playItem,
                            hiddenIds = outsideSeries,
                            onQueue = container.playQueue::set,
                            episodeFavorites = container.episodeFavorites,
                        )
                        GlobalDestination.Settings -> TvSettingsScreen(container, onMessage = actions.showMessage, removed = catalog.removed, onRestore = catalogViewModel::restore, onBackupRestored = catalogViewModel::reloadFromStore)
                        GlobalDestination.Svt -> TvSvtScreen(container, onMessage = actions.showMessage, focusFirstTick = focusFirstTick, openRequest = svtOpenRequest, onOpenHandled = { svtOpenRequest = null })
                        // Dos raíces: el buscador y los títulos de Clan. Una serie abre su página; un vídeo se reproduce.
                        null -> if (nav.tab == Tab.SEARCH) TvSearchScreen(
                            container = container,
                            repository = repository,
                            onOpenItem = { item ->
                                searchOrigin = item
                                searchFocusId = item.id
                                when {
                                    item.id.startsWith("svt:") -> { svtOpenRequest = item.id.removePrefix("svt:"); actions.openSvt() }
                                    item.kind == ContentKind.VIDEO -> actions.play(item)
                                    else -> actions.openItem(item)
                                }
                            },
                            localTitles = catalog.catalog.series + catalog.catalog.movies + catalog.folders.values.flatten(),
                            svtTitles = svtPrograms.map { it.asItem() },
                            knownIds = catalog.knownIds,
                            pinnedIds = catalog.pinnedIds,
                            onAdd = catalogViewModel::add,
                            onTogglePin = catalogViewModel::togglePin,
                            onRemove = catalogViewModel::remove,
                            isRemovalUnlocked = { container.removalUnlocked },
                            onUnlockRemoval = { container.removalUnlocked = true },
                            reselectRequest = nav.rootRequests.getValue(Tab.SEARCH),
                            clearPending = clearSearch,
                            focusId = searchFocusId,
                            onCleared = { clearSearch = false },
                        ) else TvCatalogScreen(
                            state = catalog,
                            section = section,
                            onOpen = { item ->
                                lastOpened = item.id
                                if (item.kind == ContentKind.VIDEO) actions.play(item) else actions.openItem(item)
                            },
                            gridState = when (section) {
                                ClanSection.SERIES -> seriesGrid
                                ClanSection.MOVIES -> moviesGrid
                            },
                            onTogglePin = catalogViewModel::togglePin,
                            onRemove = catalogViewModel::remove,
                            isRemovalUnlocked = { container.removalUnlocked },
                            onUnlockRemoval = { container.removalUnlocked = true },
                            focusId = lastOpened,
                            onRetry = catalogViewModel::retry,
                            reselectRequest = nav.rootRequests.getValue(Tab.HOME),
                            focusFirstTick = focusFirstTick,
                        )
                    } }
                }
                if (message != null) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = TvVerticalMargin)
                            .background(MaterialTheme.colorScheme.primary, TvCardShape)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
    // Pantalla de inicio solo hasta que hay catálogo: con copia guardada, nada más leerla.
    androidx.compose.animation.AnimatedVisibility(
        visible = !catalog.ready,
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(SPLASH_FADE_MS)),
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(es.clanpeques.R.drawable.splash),
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
    // Atenuador: encima de todo, también de la pantalla de inicio.
    val appSettings by container.settings.settings.collectAsStateWithLifecycle()
    es.clanpeques.ui.DimOverlay(appSettings.dimLevel)
    }
    }
}

/** Lo infantil de Pluto TV (series y películas), tal como está ahora en su catálogo; vacío si no responde. */
private suspend fun fetchPluto(container: AppContainer): List<es.clanpeques.domain.CatalogItem> =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        container.plutoApi.kids().orEmpty().map { with(es.clanpeques.pluto.Pluto) { it.asItem() } }
    }

/** Series de Boing que no se conocían: solo las que tienen algún capítulo (no juegos ni extras). */
private suspend fun discoverBoing(container: AppContainer, known: Set<String>): List<es.clanpeques.domain.CatalogItem> =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val api = container.boingApi
        val programs = api.programs() ?: return@withContext emptyList()
        val shows = programs.filter { !Boing.isMovieContainer(it.guid) && Boing.PREFIX + it.guid !in known }.mapNotNull { series ->
            series.takeIf { api.chapters(it.guid).orEmpty().isNotEmpty() }?.asItem()
        }
        // El cine de Boing: cada vídeo nuevo que aparezca va directo a Películas (con su duración).
        val films = programs.filter { Boing.isMovieContainer(it.guid) }.flatMap { api.chapters(it.guid).orEmpty() }
            .filter { Boing.PREFIX + it.guid !in known }
            .map { e ->
                val info = api.video(e.slug)?.let(Boing::parseVideoInfo)
                (if (info != null) e.copy(seconds = info.first) else e).asMovie()
            }
        shows + films
    }

private const val MESSAGE_VISIBLE_MS = 4_000L
private const val SPLASH_FADE_MS = 150
