package es.clanpeques.ui

import android.content.Context
import es.clanpeques.R
import es.clanpeques.domain.BlockReason
import es.clanpeques.domain.CatalogItem
import es.clanpeques.domain.LiveInfo
import es.clanpeques.domain.canHaveNextEpisode
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

fun LoadError.text(context: Context): String = when (this) {
    LoadError.Offline -> context.getString(R.string.error_offline)
    LoadError.Timeout -> context.getString(R.string.error_timeout)
    is LoadError.Http -> context.getString(R.string.error_http, statusCode)
    LoadError.Unknown -> context.getString(R.string.error_unknown)
}

fun BlockReason.text(context: Context): String = when (this) {
    BlockReason.GEO_RESTRICTED -> context.getString(R.string.blocked_geo)
    BlockReason.LOGIN_REQUIRED -> context.getString(R.string.blocked_login)
    BlockReason.SUBSCRIPTION_REQUIRED -> context.getString(R.string.blocked_paid)
    BlockReason.NO_SOURCE -> context.getString(R.string.blocked_no_source)
    BlockReason.NOT_STARTED_YET -> context.getString(R.string.blocked_not_started)
}

/** "Hoy · 16:10" o "Mañana · 16:10" o "15/09 · 16:10", según el reloj. */
fun LiveInfo.scheduleLabel(context: Context, nowMillis: Long): String? {
    val start = startsAtMillis ?: return null
    val formats = ScheduleFormats.current()
    val startDay = formats.day.format(start).toInt()
    val today = formats.day.format(nowMillis).toInt()
    val tomorrow = formats.day.format(nowMillis + 24L * 60 * 60 * 1_000).toInt()
    val day = when (startDay) {
        today -> context.getString(R.string.schedule_today)
        tomorrow -> context.getString(R.string.schedule_tomorrow)
        else -> formats.date.format(start)
    }
    return "$day · ${formats.time.format(start)}"
}

/**
 * Formateadores del horario, uno por hilo (`SimpleDateFormat` no es thread-safe)
 * y renovados si cambian idioma o zona: cada tarjeta de directo los usa en cada
 * tick del reloj y no merece la pena construirlos cada vez.
 */
private class ScheduleFormats(val locale: Locale, val zone: TimeZone) {
    val time = SimpleDateFormat("HH:mm", locale).apply { timeZone = zone }
    val day = SimpleDateFormat("yyyyMMdd", Locale.ROOT).apply { timeZone = zone }
    val date = SimpleDateFormat("dd/MM", locale).apply { timeZone = zone }

    companion object {
        private val perThread = ThreadLocal<ScheduleFormats>()

        fun current(): ScheduleFormats {
            val locale = Locale.getDefault()
            val zone = TimeZone.getDefault()
            val cached = perThread.get()
            if (cached != null && cached.locale == locale && cached.zone == zone) return cached
            return ScheduleFormats(locale, zone).also(perThread::set)
        }
    }
}

fun UiMessage.text(context: Context): String = when (this) {
    is UiMessage.Error -> error.text(context)
    is UiMessage.Blocked -> reason.text(context)
    is UiMessage.Text -> text
    is UiMessage.StartsAt -> context.getString(R.string.blocked_starts_at, schedule)
}

/**
 * "Temporada 1 · E3 · 12/09/2026 · 52 min", omitiendo lo que falte. El número de
 * episodio no se repite si el título ya lo dice ("Episodio 512").
 */
fun CatalogItem.metaLine(context: Context, episodic: Boolean = canHaveNextEpisode): String? = listOfNotNull(
    seasonTitle.takeIf { episodic },
    episode?.takeIf { episodic }?.takeUnless { Regex("\\b$it\\b").containsMatchIn(title) }?.let { context.getString(R.string.meta_episode, it) },
    publicationDate?.feedDateToDisplay(),
    durationMs?.let { minutesLabel(context, it) },
).takeIf { it.isNotEmpty() }?.joinToString(" · ")

/** Duración como en los episodios ("92 min"); `null` si no se conoce. */
fun CatalogItem.durationLabel(context: Context): String? = durationMs?.let { minutesLabel(context, it) }

/** "52 min"; a partir de 60 minutos con horas ("1h 20min"). Redondea y no enseña nada por debajo del medio minuto. */
private fun minutesLabel(context: Context, durationMs: Long): String? {
    val total = ((durationMs + 30_000L) / 60_000L).toInt()
    if (total <= 0) return null
    val hours = total / 60
    val minutes = total % 60
    return when {
        hours == 0 -> context.getString(R.string.meta_minutes, total)
        minutes == 0 -> context.getString(R.string.meta_hours, hours)
        else -> context.getString(R.string.meta_hours_minutes, hours, minutes)
    }
}

/** Fecha del feed (`dd-MM-yyyy HH:mm:ss`) como `dd/MM/yyyy`. */
fun String.feedDateToDisplay(): String = take(10).replace('-', '/')

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1L shl 10 -> "%d KB".format(bytes / 1024)
    else -> "$bytes B"
}
