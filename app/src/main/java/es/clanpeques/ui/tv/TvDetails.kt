package es.clanpeques.ui.tv

import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Star
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import es.clanpeques.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import es.clanpeques.domain.CatalogItem
import es.clanpeques.ui.metaLine

@Composable
internal fun TvEpisodeCard(
    item: CatalogItem,
    onClick: () -> Unit,
    modifier: Modifier,
    progress: Float? = null,
    badge: String? = null,
    episodic: Boolean = true,
    favorite: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    Column(modifier) {
        TvFocusSurface(onClick = onClick, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f), onLongClick = onLongClick) {
            TvArtwork(item.imageUrl, Modifier.fillMaxSize())
            if (favorite) {
                androidx.compose.foundation.layout.Box(Modifier.align(Alignment.TopEnd).padding(5.dp), contentAlignment = Alignment.Center) {
                    // La misma estrella que en Series: amarilla con contorno negro.
                    androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.Filled.Star, contentDescription = null, tint = androidx.compose.ui.graphics.Color.Black, modifier = Modifier.size(25.dp))
                    androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.Filled.Star, contentDescription = null, tint = TvFocusColor, modifier = Modifier.size(22.dp))
                }
            }
            progress?.let { TvProgressStrip(it, Modifier.align(Alignment.BottomCenter)) }
        }
        Spacer(Modifier.height(TvCardCaptionGap))
        badge?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        item.metaLine(context, episodic)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}


/**
 * Tras marcar o quitar un favorito el capítulo cambia de sitio (sube arriba); el cursor se queda en el hueco donde
 * estaba, que ocupa ahora el siguiente capítulo, en vez de perderse.
 */
internal class FavoriteRefocus {
    var index by androidx.compose.runtime.mutableIntStateOf(-1)
    var tick by androidx.compose.runtime.mutableIntStateOf(0)
}

@Composable
internal fun Modifier.favoriteRefocus(position: Int, refocus: FavoriteRefocus): Modifier {
    val requester = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    var has by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(refocus.tick) {
        if (refocus.tick > 0 && refocus.index == position) {
            // Al cerrarse el menú el sistema puede devolver el cursor al capítulo que se movió: se insiste un segundo.
            repeat(20) {
                androidx.compose.runtime.withFrameNanos { }
                if (!has) runCatching { requester.requestFocus() }
                kotlinx.coroutines.delay(50)
            }
        }
    }
    return this.onFocusChanged { has = it.hasFocus }.focusRequester(requester)
}

/** Menú de la pulsación larga sobre un capítulo: añadirlo a favoritos (estrella, sale el primero) o quitarlo. */
@Composable
internal fun EpisodeFavoriteMenu(store: es.clanpeques.data.EpisodeFavorites, item: CatalogItem?, onDismiss: () -> Unit) {
    item ?: return
    val favorites by store.ids.collectAsStateWithLifecycle()
    TvItemMenu(
        title = item.title,
        options = listOf(
            (if (item.id in favorites) stringResource(R.string.episode_favorite_remove) else stringResource(R.string.episode_favorite_add)) to
                { store.toggle(item.id, item) },
        ),
        onDismiss = onDismiss,
    )
}
