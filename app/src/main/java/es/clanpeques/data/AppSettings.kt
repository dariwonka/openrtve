package es.clanpeques.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class Settings(
    /** Al salir del reproductor con un vídeo en marcha, seguir en una ventana flotante. */
    /** Altura máxima de vídeo (0 = automática). 576 equivale al ahorro de datos de la app oficial. */
    val maxVideoHeight: Int = 0,
    /** Activar subtítulos en español cuando existan. */
    val subtitlesByDefault: Boolean = false,
    /** Encadenar el siguiente episodio al terminar. */
    /** Atenuador de pantalla: 0 = sin filtro, hasta [MAX_DIM_LEVEL] = casi negro. Vale para toda la app. */
    val dimLevel: Int = 0,
)

const val MAX_DIM_LEVEL = 10

/**
 * Preferencias del usuario en `SharedPreferences`, expuestas como `StateFlow`.
 * Son unos pocos valores simples: DataStore no aporta nada todavía.
 */
class AppSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(read())
    val settings: StateFlow<Settings> = mutableSettings.asStateFlow()

    val current: Settings get() = mutableSettings.value

    fun update(transform: (Settings) -> Settings) {
        val updated = transform(current)
        prefs.edit {
            putInt(KEY_MAX_HEIGHT, updated.maxVideoHeight)
            putBoolean(KEY_SUBTITLES, updated.subtitlesByDefault)
            putInt(KEY_DIM, updated.dimLevel.coerceIn(0, MAX_DIM_LEVEL))
        }
        mutableSettings.update { updated }
    }

    /** Los ajustes como JSON, para la copia de seguridad. */
    fun export(): String = kotlinx.serialization.json.buildJsonObject {
        put("maxVideoHeight", kotlinx.serialization.json.JsonPrimitive(current.maxVideoHeight))
        put("subtitlesByDefault", kotlinx.serialization.json.JsonPrimitive(current.subtitlesByDefault))
        put("dimLevel", kotlinx.serialization.json.JsonPrimitive(current.dimLevel))
    }.toString()

    /** Aplica unos ajustes de la copia de seguridad; lo que falte se queda como está. */
    fun import(raw: String) {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject ?: return
        fun prim(key: String) = (root[key] as? kotlinx.serialization.json.JsonPrimitive)
        update {
            it.copy(
                maxVideoHeight = prim("maxVideoHeight")?.content?.toIntOrNull()?.takeIf { h -> h >= 0 } ?: it.maxVideoHeight,
                subtitlesByDefault = prim("subtitlesByDefault")?.content?.toBooleanStrictOrNull() ?: it.subtitlesByDefault,
                dimLevel = prim("dimLevel")?.content?.toIntOrNull()?.coerceIn(0, MAX_DIM_LEVEL) ?: it.dimLevel,
            )
        }
    }

    private fun read() = Settings(
        maxVideoHeight = prefs.getInt(KEY_MAX_HEIGHT, 0),
        subtitlesByDefault = prefs.getBoolean(KEY_SUBTITLES, false),
        dimLevel = prefs.getInt(KEY_DIM, 0).coerceIn(0, MAX_DIM_LEVEL),
    )

    private companion object {
        const val PREFS_NAME = "clanpeques_settings"
        const val KEY_MAX_HEIGHT = "max_video_height"
        const val KEY_DIM = "dim_level"
        const val KEY_SUBTITLES = "subtitles_by_default"
    }
}
