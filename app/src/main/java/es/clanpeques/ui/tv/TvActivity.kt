package es.clanpeques.ui.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import es.clanpeques.ClanPequesApplication
import es.clanpeques.ui.theme.ClanPequesTvTheme

class TvActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val container = (application as ClanPequesApplication).container
        setContent {
            ClanPequesTvTheme {
                // Cualquier pulsación del mando avisa de que el usuario ya mueve el cursor (ver playedFocus).
                androidx.compose.foundation.layout.Box(
                    Modifier.onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) PlayedFocus.keys++; false },
                ) { TvApp(container) }
            }
        }
    }
}
