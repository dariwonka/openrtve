package es.clanpeques.playback

import es.clanpeques.ui.clearBroken
import es.clanpeques.ui.markBroken
import es.clanpeques.ui.orderedSeries
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.util.Util
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.common.Tracks
import es.clanpeques.domain.CatalogItem
import es.clanpeques.domain.canHaveNextEpisode
import androidx.media3.ui.PlayerView
import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import com.google.common.util.concurrent.ListenableFuture
import android.media.MediaDrm
import es.clanpeques.ClanPequesApplication
import es.clanpeques.R
import es.clanpeques.domain.PlaybackDecision
import es.clanpeques.ui.theme.ClanPequesTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)
    private var errorRes by mutableStateOf<Int?>(null)
    private var title by mutableStateOf("")
    private var liveState by mutableStateOf<LiveState?>(null)
    private var menu by mutableStateOf<PlayerMenu?>(null)
    /** Posición y fracción de la barra mientras el usuario arrastra. */
    /** Mientras se salta con el mando: punto al que se llega y minutos de diferencia con el de partida. */
    private var paused by mutableStateOf(false)
    internal var controlsVisible by mutableStateOf(false)
    /** Título del catálogo que se ofrece borrar cuando el vídeo ya no está en RTVE. */
    private var removeName by mutableStateOf<String?>(null)
    private var removeIds: Set<String> = emptySet()
    private var nextItem by mutableStateOf<CatalogItem?>(null)
    private var nextCountdown by mutableStateOf<Int?>(null)
    private var showNext by mutableStateOf(false)
    private var extrasJob: Job? = null
    private var request: PlaybackRequest? = null
    /** Una orden del usuario se aplica una vez; reconectar conserva pausa y posición. */
    private var pendingPlay = false
    private var extrasForUri: String? = null
    internal var playerView: PlayerView? = null
    private var liveTicker: Job? = null

    /** Estado del directo: en el borde en vivo o rezagado dentro de la ventana DVR. */
    internal data class LiveState(val atLiveEdge: Boolean)
    private var startJob: Job? = null
    /** Licencia de una petición, pedida mientras se conecta la sesión: el arranque no encadena las dos esperas. */
    private var license: Pair<PlaybackRequest, Deferred<String?>>? = null
    /** Ya se probó la variante sin DRM de la petición actual; no hay más alternativas. */
    private var usedFallback = false

    private val playerListener = object : Player.Listener {
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            title = mediaMetadata.title?.toString().orEmpty()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = refreshLiveState()

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) = refreshLiveState()

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            refreshPaused()
            // Al pausar se guarda en disco: si la tele se duerme o mata la app, no se pierde lo visto.
            if (!playWhenReady) saveProgress()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                playedThisItem = true
                midPlayRetries = 0
                skippedUnavailable.clear()
                clearBrokenMark()
            }
            refreshPaused()
            refreshLiveState()
            updateKeepScreenOn()
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (menu != null) controller?.let { menu = menuFor(it) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            refreshPaused()
            if (playbackState == Player.STATE_ENDED) {
                // Lo que acaba queda como visto aunque el siguiente tarde en llegar.
                saveProgress()
                // Si el vídeo acaba justo después de avanzar con el mando, no se pasa solo al siguiente capítulo: se
                // quedó al final por el salto (o por un stream que acaba antes de lo que dice), no porque se haya visto entero.
                val justSought = android.os.SystemClock.uptimeMillis() - lastSeekAt < AFTER_SEEK_NO_AUTONEXT_MS
                if (nextItem != null && !justSought) playNext()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val player = controller ?: return
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                // Contrato documentado: reconstruir el item y volver al borde en directo.
                player.seekToDefaultPosition()
                player.prepare()
                return
            }
            val fallback = request?.fallbackUri
            if (error.isDrmFailure() && fallback != null && !usedFallback) {
                // Igual que el cliente oficial en dispositivos sin Widevine: variante de compatibilidad.
                usedFallback = true
                play(player, request?.toMediaItem(uri = fallback, licenseUrl = null) ?: return)
                return
            }
            // Un fallo en mitad del vídeo (típico al avanzar: un trozo que no llega) se reintenta en el mismo punto
            // antes de dar el vídeo por perdido; nunca debe acabar saltando solo a otro capítulo.
            if (playedThisItem && midPlayRetries < MAX_MID_PLAY_RETRIES) {
                midPlayRetries++
                val position = player.currentPosition
                player.prepare()
                player.seekTo(position)
                player.play()
                return
            }
            errorRes = error.toMessageRes()
        }
    }

    private fun refreshPaused() {
        paused = controller?.let { !it.playWhenReady && it.playbackState == Player.STATE_READY } == true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) es.clanpeques.ui.tv.PlayedFocus.toggledInPlayer.clear()
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, hideControlsOnBack)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        request = savedInstanceState?.getBundle(SAVED_REQUEST)?.let(PlaybackRequest::from)
            ?: PlaybackRequest.from(intent)
        pendingPlay = savedInstanceState == null && request != null
        if (pendingPlay) request?.let(::licenseFor)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { controller?.let(::startRequested) }
        }
        applyPresentation()

        setContent {
            ClanPequesTheme {
              androidx.compose.foundation.layout.Box {
                PlaybackScreen(
                    controller = controller,
                    errorRes = errorRes,
                    title = title,
                    liveState = liveState,
                    onGoLive = { controller?.seekToDefaultPosition() },
                    menu = menu,
                    onOpenMenu = { controller?.let { menu = menuFor(it) } },
                    onSelectOption = { option ->
                        controller?.let { c ->
                            option.apply(c)
                            menu = menuFor(c)
                        }
                    },
                    onCloseMenu = { previewDim = null; menu = null },
                    onClearPreview = { previewDim = null },
                    paused = paused,
                    controlsVisible = controlsVisible,
                    removeName = removeName,
                    removeUnlocked = container.removalUnlocked,
                    onErrorShown = ::offerRemoval,
                    onConfirmRemoval = ::removeFromCatalog,
                    onDismissRemoval = { removeName = null },
                    nextTitle = nextItem?.takeIf { showNext }?.title,
                    nextCountdown = nextCountdown,
                    onPlayNext = ::playNext,
                    onBack = ::finish,
                    onRetry = ::retry,
                )
                // Atenuador: encima del vídeo y del panel.
                val dim by settings.settings.collectAsStateWithLifecycle()
                es.clanpeques.ui.DimOverlay(previewDim ?: dim.dimLevel)
              }
            }
        }
        connect()
    }

    /**
     * En TV el mando envía teclas a la vista con foco, que suele ser la raíz de
     * Compose: se reenvían al PlayerView para que muestre los controles y, una
     * vez visibles, el foco pasa a sus botones.
     */
    internal val hideControlsOnBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            playerView?.hideController()
        }
    }

    private var seekTarget = 0L
    private var lastOkDown = 0L
    private var lastSeekAt = 0L
    private var lastDownKey = 0L
    private var lastUpKey = 0L
    /** El vídeo actual ya llegó a sonar: un fallo posterior no lo da por no disponible. */
    private var playedThisItem = false
    private var midPlayRetries = 0
    private var seekHoldStart = 0L
    private var seekLastStep = 0L

    /**
     * Con el aviso de "Siguiente" a la vista, OK pasa al siguiente episodio. Izquierda/derecha
     * saltan un minuto por pulsación (creciendo si se mantiene la tecla) estén o no a la vista los
     * controles; arriba/abajo llevan el cursor entre el engranaje y pausa; OK pulsa el botón elegido.
     */
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val view = playerView
        // Atrás cierra el panel de ajustes de una sola pulsación.
        if (menu != null && event.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (event.action == android.view.KeyEvent.ACTION_UP) menu = null
            return true
        }
        // Gesto: dos pulsaciones de OK muy seguidas pasan al siguiente capítulo (tras el último, el primero).
        if (menu == null && nextItem != null &&
            (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == android.view.KeyEvent.KEYCODE_ENTER) &&
            event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0
        ) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastOkDown <= DOUBLE_OK_MS) {
                lastOkDown = 0L
                playNext()
                return true
            }
            lastOkDown = now
        }
        // Gestos de dos pulsaciones seguidas: abajo, el capítulo desde el principio; arriba, marcarlo como favorito.
        if (menu == null && event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP)
        ) {
            val now = android.os.SystemClock.uptimeMillis()
            val down = event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN
            if (now - (if (down) lastDownKey else lastUpKey) <= DOUBLE_OK_MS) {
                if (down) lastDownKey = 0L else lastUpKey = 0L
                if (down) restartEpisode() else toggleFavoriteEpisode()
                return true
            }
            if (down) lastDownKey = now else lastUpKey = now
        }
        // Con el aviso de "Siguiente" a la vista, OK salta al siguiente episodio, esté donde esté el foco.
        if (menu == null && showNext && nextItem != null &&
            (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == android.view.KeyEvent.KEYCODE_ENTER)
        ) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) playNext()
            return true
        }
        if (view != null && menu == null && view.useController) {
            val key = event.keyCode
            val down = event.action == android.view.KeyEvent.ACTION_DOWN
            // Izquierda y derecha siempre retroceden y adelantan, esté donde esté el cursor.
            if (key == android.view.KeyEvent.KEYCODE_DPAD_LEFT || key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) seekByKey(view, key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT, event.repeatCount)
                return true
            }
            if (view.isControllerFullyVisible) {
                // Arriba y abajo mueven el cursor entre el engranaje (arriba) y pausa (abajo), sin salirse de ahí.
                if (key == android.view.KeyEvent.KEYCODE_DPAD_UP || key == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (down) {
                        val target = if (key == android.view.KeyEvent.KEYCODE_DPAD_UP) R.id.player_settings else androidx.media3.ui.R.id.exo_play_pause
                        view.findViewById<View>(target)?.requestFocus()
                        view.showController()
                    }
                    return true
                }
                // Sin cursor en ningún botón, OK pausa y reanuda.
                if (currentFocus?.id == null && (key == android.view.KeyEvent.KEYCODE_DPAD_CENTER || key == android.view.KeyEvent.KEYCODE_ENTER)) {
                    if (down && event.repeatCount == 0) {
                        view.player?.let { if (it.isPlaying) it.pause() else it.play() }
                        view.showController()
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private val seekHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var seekPending = false
    private var seekOrigin = 0L
    private val endSeek = Runnable {
        seekPending = false
    }

    /**
     * Cada pulsación salta de verdad y al momento (la barra se mueve en vivo); mientras se
     * pulsa se enseña en grande el punto al que se llega y, tras un instante sin teclas, se oculta.
     */
    private fun seekByKey(view: PlayerView, forward: Boolean, repeat: Int) {
        val player = view.player ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (repeat == 0) {
            if (!seekPending) {
                seekOrigin = player.currentPosition
                seekTarget = seekOrigin
                seekPending = true
            }
            seekHoldStart = now
            seekLastStep = 0L
        } else if (now - seekLastStep < SEEK_REPEAT_INTERVAL_MS || now - seekHoldStart < SEEK_HOLD_DELAY_MS) {
            return
        }
        val heldSeconds = if (repeat == 0) 0L else (now - seekHoldStart) / 1000
        val step = SEEK_STEP_MS * (1 + heldSeconds).coerceAtMost(SEEK_MAX_FACTOR)
        val duration = player.duration
        var target = (seekTarget + if (forward) step else -step).coerceAtLeast(0L)
        // Con el mando no se salta nunca hasta el final del todo: ahí el vídeo acabaría y pasaría al siguiente capítulo.
        if (duration > 0) target = target.coerceAtMost((duration - SEEK_END_MARGIN_MS).coerceAtLeast(0L))
        seekTarget = target
        seekLastStep = now
        lastSeekAt = now
        player.seekTo(target)
        seekHandler.removeCallbacks(endSeek)
        seekHandler.postDelayed(endSeek, SEEK_HIDE_DELAY_MS)
        view.showController()
    }

    /** Si el vídeo ya no está en RTVE y es un título del catálogo, ofrece borrarlo ahí mismo. */
    private fun offerRemoval(error: Int?) {
        // Solo se salta un vídeo que no ha llegado a sonar: si falla en mitad, se queda el aviso y no se cambia de capítulo.
        if (playedThisItem) {
            removeName = null
            return
        }
        val unavailable = error == R.string.player_error_not_found || error == R.string.player_error_nothing || error == R.string.player_error_generic
        if (!unavailable) {
            removeName = null
            return
        }
        // Un vídeo que ya no está se salta sin avisar: pasa al siguiente de la lista (y tras el último, al primero).
        // Si ya se han probado todos y ninguno funciona, se queda el aviso de siempre.
        val failed = request?.historyKey
        val following = nextItem
        if (failed != null && following != null && following.id !in skippedUnavailable) {
            skippedUnavailable += failed
            playNext()
            return
        }
        val ids = request?.catalogIds.orEmpty().toSet()
        if (ids.isEmpty()) return
        lifecycleScope.launch {
            // Se han probado todos los capítulos y ninguno suena: la serie queda marcada en rojo y empieza la siguiente.
            if (handleSeriesExhausted(ids)) return@launch
            val saved = container.clanCatalogStore.read() ?: return@launch
            val match = (saved.series + saved.movies).firstOrNull { it.id in ids } ?: return@launch
            removeIds = setOf(match.id)
            removeName = match.title
        }
    }

    private fun removeFromCatalog() {
        val ids = removeIds
        lifecycleScope.launch {
            container.clanCatalogStore.remove(ids)
            container.removalUnlocked = true
            removeName = null
            finish()
        }
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (menu != null) return super.onKeyDown(keyCode, event)
        val view = playerView
        if (view != null && view.useController && view.dispatchKeyEvent(event)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        request?.let { outState.putBundle(SAVED_REQUEST, it.toBundle()) }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        PlaybackRequest.from(intent)?.let { incoming ->
            saveProgress()
            setIntent(intent)
            request = incoming
            pendingPlay = true
            usedFallback = false
            dropLicense()
            licenseFor(incoming)
        }
        // La notificación no trae una orden nueva: conserva el contexto de la sesión.
        applyPresentation()
        errorRes = null
        controller?.let(::startRequested)
    }

    /** Al salir de la pantalla el vídeo se pausa, y al cerrarla (atrás) se detiene. */
    override fun onStop() {
        super.onStop()
        seekHandler.removeCallbacks(endSeek)
        endSeek.run()
        saveProgress()
        startJob?.cancel()
        startJob = null
        dropLicense()
        // Al cerrar el reproductor, el cursor de la lista vuelve al contenido que se estaba viendo.
        if (isFinishing) es.clanpeques.ui.tv.PlayedFocus.returns.intValue++
        val player = controller ?: return
        when {
            isFinishing -> {
                player.stop()
                player.clearMediaItems()
            }
            else -> player.pause()
        }
    }


    /** La pantalla sigue encendida solo mientras se reproduce; en pausa, al terminar o con un error se apaga como siempre. */
    private fun updateKeepScreenOn() {
        if (controller?.isPlaying == true) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun refreshLiveState() {
        val player = controller ?: return
        liveState = if (player.isCurrentMediaItemLive) {
            LiveState(atLiveEdge = player.currentLiveOffset in 0..LIVE_EDGE_TOLERANCE_MS || player.currentLiveOffset == C.TIME_UNSET)
        } else {
            null
        }
    }

    override fun onDestroy() {
        extrasJob?.cancel()
        liveTicker?.cancel()
        startJob?.cancel()
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        super.onDestroy()
    }

    /** Reintento tras un error: reconecta con la sesión si falló la conexión; si no, vuelve a preparar el item. */
    private fun retry() {
        errorRes = null
        usedFallback = false
        val player = controller
        if (player == null) {
            controllerFuture?.let(MediaController::releaseFuture)
            connect()
            return
        }
        pendingPlay = true
        startRequested(player)
    }

    private fun connect() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { connected ->
                        connected.addListener(playerListener)
                        title = connected.mediaMetadata.title?.toString().orEmpty()
                        applyTrackPreferences(connected)
                        controller = connected
                        startRequested(connected)
                        updateKeepScreenOn()
                        liveTicker?.cancel()
                        // Solo con la pantalla visible (también en PiP): en segundo plano no hay
                        // nada que pintar y onStop ya guarda la posición.
                        liveTicker = lifecycleScope.launch {
                            repeatOnLifecycle(Lifecycle.State.STARTED) {
                                var ticks = 0
                                while (true) {
                                    delay(LIVE_TICK_MS)
                                    refreshLiveState()
                                    refreshNextState()
                                    if (++ticks % PROGRESS_SAVE_EVERY_TICKS == 0 && controller?.isPlaying == true) saveProgress(persist = false)
                                }
                            }
                        }
                    }
                    .onFailure { errorRes = R.string.player_error_connect }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    /** Reconectar conserva la sesión; una orden explícita aplica continuar o reiniciar. */
    private fun startRequested(player: MediaController) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || isFinishing) return
        val target = request ?: player.currentMediaItem?.mediaMetadata?.extras
            ?.let(PlaybackRequest::from)?.also { request = it }
        if (target == null) {
            if (player.currentMediaItem == null) errorRes = R.string.player_error_nothing
            return
        }
        if (extrasForUri != target.uri) {
            extrasForUri = target.uri
            loadExtras(target.historyKey, target.videoId)
        }
        val current = player.currentMediaItem?.mediaId
        if (current == target.uri || (target.fallbackUri != null && current == target.fallbackUri)) {
            if (pendingPlay) {
                if (target.restart || player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
                pendingPlay = false
            }
            return
        }
        startJob?.cancel()
        startJob = lifecycleScope.launch {
            if (target.drmTokenUrl != null && !isWidevineAvailable() && target.fallbackUri != null) {
                usedFallback = true
                play(player, target.toMediaItem(uri = target.fallbackUri, licenseUrl = null))
                pendingPlay = false
                return@launch
            }
            val licenseUrl = licenseFor(target)?.await()
            if (license?.first === target) license = null
            if (request === target && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isFinishing) {
                play(player, target.toMediaItem(uri = target.uri, licenseUrl = licenseUrl))
                pendingPlay = false
            }
        }
    }

    /**
     * URL de licencia de [target], si la necesita. Es temporal: se pide al recibir la
     * orden, se usa una vez y se descarta al salir, nunca se guarda.
     */
    private fun licenseFor(target: PlaybackRequest): Deferred<String?>? {
        val tokenUrl = target.drmTokenUrl ?: return null
        if (target.fallbackUri != null && !isWidevineAvailable()) return null
        license?.let { (owner, pending) -> if (owner === target) return pending }
        return lifecycleScope.async {
            try {
                runInterruptible(Dispatchers.IO) { container.drmTokenClient.widevineLicenseUrl(tokenUrl) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }.also { license = target to it }
    }

    private fun dropLicense() {
        license?.second?.cancel()
        license = null
    }

    /** El menú del reproductor, con el nivel actual del atenuador (que vale para toda la app). */
    private fun menuFor(player: Player) = buildPlayerMenu(this, player, settings.current.dimLevel, onDimPreview = { previewDim = it }) { level ->
        settings.update { it.copy(dimLevel = level) }
        previewDim = null
    }

    /** Nivel del atenuador que se está probando en el menú: se confirma al pulsar, se descarta con Atrás. */
    private var previewDim by mutableStateOf<Int?>(null)

    private val settings get() = (application as ClanPequesApplication).container.settings

    private fun applyTrackPreferences(player: MediaController) {
        val prefs = settings.current
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .apply {
                if (prefs.maxVideoHeight > 0) setMaxVideoSize(Int.MAX_VALUE, prefs.maxVideoHeight) else clearVideoSizeConstraints()
                setPreferredTextLanguages(*if (prefs.subtitlesByDefault) arrayOf("es", "spa") else emptyArray())
                // Siempre en español cuando el vídeo lo trae: muchas series llegan con la versión
                // original (`qaa`) como primera pista. Elegir otra en el panel sigue funcionando.
                setPreferredAudioLanguages("es", "spa")
                // Al empezar, la mejor calidad disponible en vez de la automática (que arranca baja).
                setForceHighestSupportedBitrate(true)
            }
            .build()
    }

    private fun play(player: MediaController, item: MediaItem) {
        errorRes = null
        playedThisItem = false
        midPlayRetries = 0
        val resumeAt = request?.takeUnless { it.restart }?.historyKey
            ?.let { history.entryFor(it)?.takeIf { entry -> entry.inProgress }?.positionMs }
            ?: 0L
        if (resumeAt > 0) player.setMediaItem(item, resumeAt) else player.setMediaItem(item)
        player.prepare()
        player.play()
    }

    private val history get() = (application as ClanPequesApplication).container.watchHistory
    private val container get() = (application as ClanPequesApplication).container

    /** Siguiente episodio: un extra que no bloquea la reproducción. */
    private fun loadExtras(historyKey: String?, videoId: String?) {
        extrasJob?.cancel()
        nextItem = null
        showNext = false
        nextCountdown = null
        // El siguiente es el que viene detrás en la lista que se estaba viendo (RTVE, Boing o SVT).
        container.playQueue.after(historyKey)?.let { nextItem = it; return }
        if (videoId == null) return
        extrasJob = lifecycleScope.launch {
            launch {
                val current = container.watchHistory.entryFor(videoId)?.item
                nextItem = try {
                    if (current?.canHaveNextEpisode == false) null else container.catalogRepository.loadNextVideo(videoId)
                        ?.takeIf { next ->
                            next.canHaveNextEpisode &&
                                (current?.programId == null || next.programId == null || current.programId == next.programId)
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private fun refreshNextState() {
        val player = controller ?: return
        val next = nextItem
        if (next == null || player.isCurrentMediaItemLive || player.duration == C.TIME_UNSET) {
            showNext = false
            return
        }
        val remaining = player.duration - player.currentPosition
        showNext = remaining in 0..NEXT_PROMPT_BEFORE_END_MS
        nextCountdown = if (showNext) (remaining / 1_000L).toInt().coerceAtLeast(0) else null
    }

    /** Los que no se han podido reproducir en esta cadena de saltos; se vacía en cuanto algo suena. */
    private val skippedUnavailable = mutableSetOf<String>()

    private fun restartEpisode() {
        val player = controller ?: return
        if (liveState != null) return
        player.seekTo(0L)
        player.play()
    }

    private fun toggleFavoriteEpisode() {
        val id = es.clanpeques.ui.tv.PlayedFocus.id
        if (id == null || id.startsWith("svt:") || liveState != null) {
            android.widget.Toast.makeText(this, R.string.episode_favorite_unavailable, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        container.episodeFavorites.toggle(id, container.watchHistory.entries.value.firstOrNull { it.item.id == id }?.item)
        // Al volver a la lista el cursor no debe ir a este capítulo (ahora arriba), sino al hueco que dejó.
        es.clanpeques.ui.tv.PlayedFocus.toggledInPlayer.let { if (!it.remove(id)) it.add(id) }
        val now = id in container.episodeFavorites.ids.value
        android.widget.Toast.makeText(this, if (now) R.string.episode_favorite_added else R.string.episode_favorite_removed, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun playNext() {
        val first = nextItem ?: return
        val player = controller ?: return
        if (startingNext) return
        startingNext = true
        lifecycleScope.launch {
            // Si el siguiente ya no está disponible se prueba el que viene detrás, sin pasar dos veces por el mismo.
            var next = first
            var decision: PlaybackDecision.Ready? = null
            try {
                while (decision == null) {
                    decision = resolveNext(next)
                    if (decision == null) {
                        skippedUnavailable += next.id
                        next = container.playQueue.after(next.id)?.takeIf { it.id !in skippedUnavailable } ?: break
                    }
                }
            } finally {
                startingNext = false
            }
            if (decision == null) {
                showNext = false
                handleSeriesExhausted(setOfNotNull(next.id, next.programId))
                return@launch
            }
            // El ticker guarda cada 10 s: sin esto, el episodio que acaba puede no quedar como visto.
            saveProgress()
            history.register(next)
            val ids = listOfNotNull(next.id, next.programId)
            request = PlaybackRequest.from(decision, restart = false, catalogIds = ids)
            setIntent(intent(this@PlayerActivity, decision, catalogIds = ids))
            pendingPlay = true
            usedFallback = false
            errorRes = null
            showNext = false
            applyPresentation()
            startRequested(player)
        }
    }

    private var startingNext = false

    /** Series que se han dado por rotas en esta cadena de saltos, para no volver a pasar por ellas. */
    private val exhaustedSeries = mutableSetOf<String>()
    private var brokenClearedFor: String? = null

    /** Algo de la serie suena: si estaba en rojo, la estrella vuelve a ser normal. */
    private fun clearBrokenMark() {
        exhaustedSeries.clear()
        val key = request?.historyKey ?: return
        if (brokenClearedFor == key) return
        brokenClearedFor = key
        val ids = request?.catalogIds.orEmpty()
        if (ids.isEmpty()) return
        lifecycleScope.launch { container.clanCatalogStore.update { it.clearBroken(ids) } }
    }

    /**
     * Ningún capítulo de la serie [seriesIds] se puede ver: sube al principio con la estrella roja y
     * empieza solo el primer capítulo de la siguiente serie de la lista. `false` si no es una serie
     * del catálogo o no hay otra a la que pasar.
     */
    private suspend fun handleSeriesExhausted(seriesIds: Set<String>): Boolean {
        val store = container.clanCatalogStore
        val stored = store.read() ?: return false
        val ordered = stored.orderedSeries()
        val index = ordered.indexOfFirst { it.id in seriesIds }
        if (index < 0) return false
        val mine = ordered[index]
        exhaustedSeries += mine.id
        store.update { it.markBroken(mine.id, System.currentTimeMillis()) }
        // La que sigue en la lista (y tras la última, la primera); se prueban hasta dar con una que tenga capítulos.
        val candidates = ordered.drop(index + 1) + ordered.take(index)
        for (series in candidates) {
            if (series.id in exhaustedSeries) continue
            val chapters = loadSeriesChapters(container, series)
            if (chapters.isEmpty()) {
                exhaustedSeries += series.id
                continue
            }
            container.playQueue.set(chapters)
            nextItem = chapters.first()
            skippedUnavailable.clear()
            playNext()
            return true
        }
        return false
    }

    /** La dirección de vídeo del siguiente: Boing y SVT la piden ahora (caduca); RTVE se resuelve localmente. */
    private suspend fun resolveNext(next: CatalogItem): PlaybackDecision.Ready? = resolveStream(container, next)

    /** Guarda la posición para "Seguir viendo"; el ticker lo llama cada segundo y onStop al salir. */
    private fun saveProgress(persist: Boolean = true) {
        val player = controller ?: return
        val target = request ?: return
        val key = target.historyKey ?: return
        val active = player.currentMediaItem?.mediaId
        if (active != target.uri && active != target.fallbackUri) return
        if (player.isCurrentMediaItemLive) return
        val duration = player.duration
        if (duration == C.TIME_UNSET || duration <= 0) return
        history.updateProgress(key, player.currentPosition, duration, persist)
    }

    private fun isWidevineAvailable(): Boolean =
        runCatching { MediaDrm.isCryptoSchemeSupported(C.WIDEVINE_UUID) }.getOrDefault(false)

    private fun PlaybackException.isDrmFailure(): Boolean =
        errorCode in PlaybackException.ERROR_CODE_DRM_UNSPECIFIED..PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED

    private fun applyPresentation() {
        // Pantalla completa inmersiva; la orientación apaisada la fija el manifiesto.
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
    }

    @StringRes
    private fun PlaybackException.toMessageRes(): Int {
        val httpStatus = (cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return when {
            isDrmFailure() -> R.string.player_error_drm
            httpStatus == 403 -> R.string.player_error_geo
            httpStatus == 404 || httpStatus == 410 -> R.string.player_error_not_found
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> R.string.player_error_offline
            else -> R.string.player_error_generic
        }
    }

    private data class PlaybackRequest(
        val uri: String,
        val mimeType: String,
        val title: String,
        val drmTokenUrl: String?,
        val fallbackUri: String?,
        val historyKey: String?,
        val restart: Boolean,
        val videoId: String?,
        /** Ids con los que el título puede estar en el catálogo (la película, o la serie del capítulo). */
        val catalogIds: List<String> = emptyList(),
    ) {

        fun toBundle(): Bundle = Bundle().apply {
            putString(EXTRA_URI, uri)
            putString(EXTRA_MIME_TYPE, mimeType)
            putString(EXTRA_TITLE, title)
            putString(EXTRA_DRM_TOKEN_URL, drmTokenUrl)
            putString(EXTRA_FALLBACK_URI, fallbackUri)
            putString(EXTRA_HISTORY_KEY, historyKey)
            putString(EXTRA_VIDEO_ID, videoId)
            putStringArrayList(EXTRA_CATALOG_IDS, ArrayList(catalogIds))
            // Reiniciar es una orden transitoria, no parte del contenido activo.
        }

        fun toMediaItem(uri: String, licenseUrl: String?): MediaItem = MediaItem.Builder()
            .setMediaId(uri)
            .setUri(uri)
            .setMimeType(mimeType)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setExtras(toBundle()).build())
            .apply {
                if (licenseUrl != null) {
                    setDrmConfiguration(
                        MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
                            .setLicenseUri(licenseUrl)
                            .build(),
                    )
                }
            }
            .build()

        companion object {
            fun from(decision: PlaybackDecision.Ready, restart: Boolean, catalogIds: List<String> = emptyList()) = PlaybackRequest(
                uri = decision.uri,
                mimeType = decision.mimeType,
                title = decision.title,
                drmTokenUrl = decision.drm?.tokenUrl,
                fallbackUri = decision.fallbackUri,
                historyKey = decision.historyKey,
                restart = restart,
                videoId = decision.videoId,
                catalogIds = catalogIds,
            )

            fun from(intent: Intent): PlaybackRequest? = intent.extras?.let(::from)

            fun from(extras: Bundle): PlaybackRequest? {
                val uri = extras.getString(EXTRA_URI)?.takeIf(String::isNotBlank) ?: return null
                val mimeType = extras.getString(EXTRA_MIME_TYPE)?.takeIf(String::isNotBlank) ?: return null
                return PlaybackRequest(
                    uri = uri,
                    mimeType = mimeType,
                    title = extras.getString(EXTRA_TITLE).orEmpty(),
                    drmTokenUrl = extras.getString(EXTRA_DRM_TOKEN_URL),
                    fallbackUri = extras.getString(EXTRA_FALLBACK_URI),
                    historyKey = extras.getString(EXTRA_HISTORY_KEY),
                    restart = extras.getBoolean(EXTRA_RESTART, false),
                    videoId = extras.getString(EXTRA_VIDEO_ID),
                    catalogIds = extras.getStringArrayList(EXTRA_CATALOG_IDS).orEmpty(),
                )
            }
        }
    }

    companion object {
        private const val MAX_MID_PLAY_RETRIES = 3
        private const val SEEK_END_MARGIN_MS = 10_000L
        private const val AFTER_SEEK_NO_AUTONEXT_MS = 5_000L
        private const val SEEK_STEP_MS = 60_000L
        private const val SEEK_MAX_FACTOR = 10L
        private const val SEEK_HOLD_DELAY_MS = 450L
        private const val SEEK_REPEAT_INTERVAL_MS = 300L
        private const val SEEK_HIDE_DELAY_MS = 900L
        private const val SAVED_REQUEST = "active-playback"
        private const val EXTRA_URI = "playback_uri"
        private const val EXTRA_MIME_TYPE = "playback_mime_type"
        private const val EXTRA_TITLE = "playback_title"
        private const val EXTRA_DRM_TOKEN_URL = "playback_drm_token_url"
        private const val EXTRA_FALLBACK_URI = "playback_fallback_uri"
        private const val EXTRA_HISTORY_KEY = "playback_history_key"
        private const val EXTRA_RESTART = "playback_restart"
        private const val EXTRA_VIDEO_ID = "playback_video_id"
        private const val EXTRA_CATALOG_IDS = "playback_catalog_ids"

        /** Aviso de que la app va a reproducir algo (todas las pantallas pasan por [intent] justo antes de lanzarlo). */
        @Volatile var onLaunch: (() -> Unit)? = null

        fun intent(context: Context, decision: PlaybackDecision.Ready, restart: Boolean = false, catalogIds: List<String> = emptyList()): Intent {
            es.clanpeques.ui.tv.PlayedFocus.id = catalogIds.firstOrNull() ?: decision.historyKey
            return Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_URI, decision.uri)
                putExtra(EXTRA_MIME_TYPE, decision.mimeType)
                putExtra(EXTRA_TITLE, decision.title)
                putExtra(EXTRA_DRM_TOKEN_URL, decision.drm?.tokenUrl)
                putExtra(EXTRA_FALLBACK_URI, decision.fallbackUri)
                putExtra(EXTRA_HISTORY_KEY, decision.historyKey)
                putExtra(EXTRA_RESTART, restart)
                putExtra(EXTRA_VIDEO_ID, decision.videoId)
                putStringArrayListExtra(EXTRA_CATALOG_IDS, ArrayList(catalogIds))
            }.also { onLaunch?.invoke() }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun PlaybackScreen(
    controller: MediaController?,
    @StringRes errorRes: Int?,
    title: String,
    liveState: PlayerActivity.LiveState?,
    onGoLive: () -> Unit,
    menu: PlayerMenu?,
    onOpenMenu: () -> Unit,
    onSelectOption: (PlayerOption) -> Unit,
    onCloseMenu: () -> Unit,
    onClearPreview: () -> Unit,
    paused: Boolean,
    controlsVisible: Boolean,
    removeName: String?,
    removeUnlocked: Boolean,
    onErrorShown: (Int?) -> Unit,
    onConfirmRemoval: () -> Unit,
    onDismissRemoval: () -> Unit,
    nextTitle: String?,
    nextCountdown: Int?,
    onPlayNext: () -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        when {
            errorRes != null -> PlaybackError(errorRes, onRetry, onBack)
            controller == null -> CircularProgressIndicator()
            else -> AndroidView(
                factory = { context ->
                    val view = LayoutInflater.from(context).inflate(R.layout.player_view, FrameLayout(context), false) as PlayerView
                    val activity = context as PlayerActivity
                    view.findViewById<ImageButton>(R.id.player_settings).setOnClickListener {
                        view.hideController()
                        onOpenMenu()
                    }
                    // Tiempo que queda: se recalcula cada vez que el tiempo transcurrido cambia.
                    val remaining = view.findViewById<TextView>(R.id.player_remaining)
                    val endsAt = view.findViewById<TextView>(R.id.player_ends_at)
                    view.findViewById<TextView>(androidx.media3.ui.R.id.exo_position).addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                        override fun afterTextChanged(s: android.text.Editable?) {
                            val player = view.player ?: return
                            val left = player.duration - player.currentPosition
                            val known = player.duration != C.TIME_UNSET && left >= 0
                            remaining.text = if (!known) "" else "-" + Util.getStringForTime(java.lang.StringBuilder(), java.util.Formatter(java.util.Locale.ROOT), left)
                            // Al ritmo de reproducción actual, lo que queda acaba a esta hora.
                            val speed = player.playbackParameters.speed.coerceAtLeast(0.1f)
                            endsAt.text = if (!known) "" else view.context.getString(R.string.player_ends_at, android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis() + (left / speed).toLong()))
                        }
                    })
                    // La barra de progreso no recibe el cursor: solo pausa y engranaje.
                    view.findViewById<View>(androidx.media3.ui.R.id.exo_progress).isFocusable = false
                    activity.playerView = view
                    view.setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { visibility ->
                            activity.hideControlsOnBack.isEnabled = visibility == View.VISIBLE
                            activity.controlsVisible = visibility == View.VISIBLE
                            if (visibility == View.VISIBLE) {
                                view.post {
                                    if (view.isControllerFullyVisible) {
                                        view.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.requestFocus()
                                    }
                                }
                            }
                        },
                    )
                    view
                },
                update = { view ->
                    view.player = controller
                    view.findViewById<TextView>(R.id.player_title).text = title
                    view.useController = menu == null
                    if (menu != null) view.hideController()
                    // Directo: sin tiempos absolutos (la ventana DVR no es una duración) y con indicador en vivo.
                    val live = view.findViewById<TextView>(R.id.player_live)
                    val isLive = liveState != null
                    val remaining = view.findViewById<TextView>(R.id.player_remaining)
                    view.findViewById<TextView>(androidx.media3.ui.R.id.exo_position).visibility = if (isLive) View.GONE else View.VISIBLE
                    remaining.visibility = if (isLive) View.GONE else View.VISIBLE
                    view.findViewById<View>(R.id.player_ends_at).visibility = if (isLive) View.GONE else View.VISIBLE
                    live.visibility = if (isLive) View.VISIBLE else View.GONE
                    if (liveState != null) {
                        live.setText(if (liveState.atLiveEdge) R.string.player_live else R.string.player_go_live)
                        live.alpha = if (liveState.atLiveEdge) 1f else 0.6f
                        live.setOnClickListener { if (!liveState.atLiveEdge) onGoLive() }
                    }
                },
                onRelease = { view ->
                    view.player = null
                    (view.context as? PlayerActivity)?.playerView = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (paused && !controlsVisible && menu == null && errorRes == null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(28.dp)
                    .background(Color.Black.copy(alpha = 0.35f), MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                repeat(2) {
                    Box(Modifier.size(width = 7.dp, height = 22.dp).background(Color.White.copy(alpha = 0.8f), RoundedCornerShape(2.dp)))
                }
            }
        }
        LaunchedEffect(errorRes) { onErrorShown(errorRes) }
        removeName?.let { name ->
            es.clanpeques.ui.PinDialog(
                name = name,
                unlocked = removeUnlocked,
                notice = stringResource(R.string.unavailable_notice),
                onConfirm = onConfirmRemoval,
                onDismiss = onDismissRemoval,
            )
        }
        if (nextTitle != null && menu == null) {
            NextEpisodeCard(nextTitle, nextCountdown, onPlayNext)
        }
        menu?.let {
            androidx.activity.compose.BackHandler(onBack = onCloseMenu)
            PlayerSettingsPanel(it, onSelectOption, onCloseMenu, onClearPreview)
        }
    }
}

/**
 * Error de reproducción con salida: los controles del reproductor no se pintan
 * aquí y, en modo inmersivo, sin botones solo quedaba el gesto de atrás.
 */
@Composable
private fun PlaybackError(@StringRes errorRes: Int, onRetry: () -> Unit, onBack: () -> Unit) {
    // En TV el mando necesita un botón con foco desde el principio.
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(errorRes) { runCatching { retryFocus.requestFocus() } }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.padding(24.dp),
    ) {
        Text(
            text = stringResource(errorRes),
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
            Button(onClick = onRetry, modifier = Modifier.focusRequester(retryFocus)) { Text(stringResource(R.string.action_retry)) }
        }
    }
}

private const val DOUBLE_OK_MS = 400L
private const val LIVE_TICK_MS = 1_000L
private const val PROGRESS_SAVE_EVERY_TICKS = 10
private const val LIVE_EDGE_TOLERANCE_MS = 20_000L
private const val NEXT_PROMPT_BEFORE_END_MS = 10_000L
