package es.clanpeques.svt

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * La última lista de programas de SVT Barn que dio el servidor (solo nombres y portadas), guardada
 * en un fichero. Sirve al buscador sin red y se renueva al abrir la app y al entrar en SVT Barn.
 */
class SvtProgramList(private val file: File) {
    /** Cuándo se guardó por última vez; 0 si nunca. */
    val savedAt: Long get() = file.lastModified()

    fun read(): List<SvtProgram> = runCatching {
        if (!file.exists()) return emptyList()
        parse(file.readText())
    }.getOrDefault(emptyList())

    fun write(programs: List<SvtProgram>) {
        if (programs.isEmpty()) return
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(serialize(programs))
            if (!tmp.renameTo(file)) tmp.delete()
        }
    }

    companion object {
        fun serialize(programs: List<SvtProgram>): String = buildJsonArray {
            programs.forEach { p ->
                add(buildJsonObject { put("i", p.id); put("t", p.title); put("s", p.slug); put("q", p.image) })
            }
        }.toString()

        fun parse(raw: String): List<SvtProgram> = runCatching {
            Json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                SvtProgram(
                    id = obj["i"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    title = obj["t"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    slug = obj["s"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    image = obj["q"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }
        }.getOrDefault(emptyList())
    }
}
