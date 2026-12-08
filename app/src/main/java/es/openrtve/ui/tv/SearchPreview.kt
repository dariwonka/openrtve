package es.openrtve.ui.tv

import android.content.Context
import androidx.annotation.OptIn
import android.media.MediaDrm
import android.view.LayoutInflater
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import es.openrtve.AppContainer
import es.openrtve.R
import es.openrtve.data.SafeHttpsClient
import es.openrtve.domain.CatalogItem
import es.openrtve.domain.ContentKind
import es.openrtve.playback.loadSeriesChapters
import es.openrtve.playback.resolveStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Vista previa muda de la miniatura del buscador sobre la que está el cursor: un solo reproductor que
 * se reutiliza. Una serie enseña su primer capítulo; una película o un vídeo, su comienzo.
 */
@Stable
@OptIn(UnstableApi::class)
internal class SearchPreview(context: Context, private val container: AppContainer, private val scope: CoroutineScope) {
    /** Clave de la miniatura que tiene (o va a tener) vídeo. */
    var key by mutableStateOf<String?>(null)
        private set

    /** Ya se ha pintado el primer fotograma: hasta entonces se ve la carátula. */
    var rendered by mutableStateOf(false)
        private set

    private var job: Job? = null

    val player: ExoPlayer = run {
        val http = OkHttpDataSource.Factory(container.mediaHttpClient).setUserAgent(SafeHttpsClient.USER_AGENT)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http))
            .setDrmSessionManagerProvider(DefaultDrmSessionManagerProvider().apply { setDrmHttpDataSourceFactory(http) })
        ExoPlayer.Builder(context).setMediaSourceFactory(sources).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            // La miniatura es pequeña: calidad baja para que arranque cuanto antes.
            trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(854, 480).build()
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() { rendered = true }
            })
        }
    }

    /** Pasa a previsualizar [item] (o a parar con `null`) al instante; el vídeo llega en cuanto se resuelve. */
    fun show(item: CatalogItem?) {
        val next = item?.let { "${it.kind}-${it.id}" }
        if (next == key) return
        job?.cancel()
        player.stop()
        player.clearMediaItems()
        rendered = false
        key = next
        if (item == null) return
        job = scope.launch {
            val decision = withContext(Dispatchers.IO) {
                val target = if (item.kind == ContentKind.PROGRAM && item.playbackId == null && !item.id.startsWith("svt:")) {
                    loadSeriesChapters(container, item).firstOrNull()
                } else if (item.id.startsWith("svt:") && item.kind == ContentKind.PROGRAM) {
                    svtFirstEpisode(item)
                } else {
                    item
                }
                target?.let { resolveStream(container, it) }
            } ?: return@launch
            val widevine = runCatching { MediaDrm.isCryptoSchemeSupported(C.WIDEVINE_UUID) }.getOrDefault(false)
            val tokenUrl = decision.drm?.tokenUrl
            val builder = MediaItem.Builder().setMimeType(decision.mimeType)
            when {
                tokenUrl == null -> builder.setUri(decision.uri)
                widevine -> {
                    val license = withContext(Dispatchers.IO) { runCatching { container.drmTokenClient.widevineLicenseUrl(tokenUrl) }.getOrNull() } ?: return@launch
                    builder.setUri(decision.uri).setDrmConfiguration(MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID).setLicenseUri(license).build())
                }
                decision.fallbackUri != null -> builder.setUri(decision.fallbackUri)
                else -> return@launch
            }
            player.setMediaItem(builder.build())
            player.prepare()
            player.play()
        }
    }

    /** Un programa de SVT: su primer episodio, para el que hace falta su `slug`. */
    private fun svtFirstEpisode(program: CatalogItem): CatalogItem? {
        val slug = container.svtProgramList.read().firstOrNull { "svt:${it.id}" == program.id }?.slug ?: return null
        val episode = container.svtApi.episodes(slug)?.firstOrNull() ?: return null
        return with(es.openrtve.svt.SvtBarn) { episode.asItem() }
    }

    fun release() {
        job?.cancel()
        player.release()
    }
}

/** La vista previa de los capítulos de un contenido abierto desde el buscador; `null` en el resto de pantallas. */
internal val LocalSearchPreview = androidx.compose.runtime.staticCompositionLocalOf<SearchPreview?> { null }

@OptIn(UnstableApi::class)
@Composable
internal fun rememberSearchPreview(container: AppContainer): SearchPreview {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preview = remember(container) { SearchPreview(context, container, scope) }
    DisposableEffect(preview) { onDispose { preview.release() } }
    // Al salir a otra pantalla (el reproductor, por ejemplo) la vista previa se para.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(preview, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event -> if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) preview.show(null) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return preview
}

/** El vídeo encima de la carátula de [itemKey], solo si es la miniatura con vista previa. */
@OptIn(UnstableApi::class)
@Composable
internal fun SearchPreviewVideo(preview: SearchPreview, itemKey: String, modifier: Modifier = Modifier) {
    // Montado en cuanto el cursor llega: el reproductor ya pinta el primer fotograma, transparente hasta entonces.
    if (preview.key != itemKey) return
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            (LayoutInflater.from(ctx).inflate(R.layout.search_preview, null) as PlayerView).apply { player = preview.player }
        },
        update = { it.player = preview.player },
        onRelease = { it.player = null },
    )
}
