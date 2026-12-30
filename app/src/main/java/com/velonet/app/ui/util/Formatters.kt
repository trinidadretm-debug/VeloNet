package com.velonet.app.ui.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.rating.ConnectionRater
import com.velonet.app.domain.stats.SpeedStats
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val ES = Locale.forLanguageTag("es")

object Fmt {
    /** "3:41 p. m." */
    fun time(ts: Long): String = SimpleDateFormat("h:mm a", ES).format(Date(ts))

    /** "Hoy, 3:41 p. m." / "Ayer, 9:02 p. m." / "12 nov, 8:15 a. m." */
    fun relative(ts: Long, now: Long = System.currentTimeMillis()): String {
        val day = Calendar.getInstance().apply { timeInMillis = ts }
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val sameYear = day.get(Calendar.YEAR) == today.get(Calendar.YEAR)
        val diffDays = today.get(Calendar.DAY_OF_YEAR) - day.get(Calendar.DAY_OF_YEAR)
        return when {
            sameYear && diffDays == 0 -> "Hoy, ${time(ts)}"
            sameYear && diffDays == 1 -> "Ayer, ${time(ts)}"
            sameYear -> SimpleDateFormat("d MMM, h:mm a", ES).format(Date(ts))
            else -> SimpleDateFormat("d MMM yyyy, h:mm a", ES).format(Date(ts))
        }
    }

    fun date(ts: Long): String = SimpleDateFormat("d MMM yyyy", ES).format(Date(ts))

    fun dayInitial(ts: Long): String = SimpleDateFormat("EEEEE", ES).format(Date(ts)).uppercase(ES)

    fun shortDate(ts: Long): String = SimpleDateFormat("d/M", ES).format(Date(ts))

    /** Duración legible: "45 min", "2 h", "1 h 20 min". */
    fun duration(ms: Long): String {
        val minutes = (ms / 60_000.0).roundToInt().coerceAtLeast(1)
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "$m min"
            m == 0 -> "$h h"
            else -> "$h h $m min"
        }
    }

    fun ms(value: Double): String = if (value <= 0) "—" else value.roundToInt().toString()

    fun megabytes(bytes: Long): String {
        val mb = bytes / 1_000_000.0
        return if (mb >= 1000) String.format(Locale.US, "%.2f GB", mb / 1000) else String.format(Locale.US, "%.0f MB", mb)
    }

    fun speed(mbps: Double, unit: SpeedUnit): Pair<String, String> = SpeedStats.format(mbps, unit)

    fun speedText(mbps: Double, unit: SpeedUnit): String = speed(mbps, unit).let { "${it.first} ${it.second}" }

    fun networkLabel(r: SpeedTestResult): String = when (r.connectionType) {
        ConnectionType.WIFI -> "WiFi"
        ConnectionType.MOBILE -> "Datos" + (r.mobileGeneration?.let { " $it" } ?: " móviles")
        else -> r.connectionType.label
    }
}

/** Abre la hoja de compartir de Android con un resumen de texto. */
fun shareResult(context: Context, r: SpeedTestResult, unit: SpeedUnit) {
    val quality = ConnectionRater.rate(r.downloadMbps, r.uploadMbps, r.pingMs, r.jitterMs, r.lossPercent)
    val text = buildString {
        appendLine("Mi prueba de velocidad con VeloNet (${Fmt.relative(r.timestamp)})")
        appendLine("↓ Descarga: ${Fmt.speedText(r.downloadMbps, unit)}")
        appendLine("↑ Subida: ${Fmt.speedText(r.uploadMbps, unit)}")
        appendLine("Ping: ${Fmt.ms(r.pingMs)} ms · Jitter: ${Fmt.ms(r.jitterMs)} ms · Pérdida: ${r.lossPercent.roundToInt()} %")
        appendLine("Red: ${Fmt.networkLabel(r)}${r.carrier?.let { " · $it" } ?: ""}")
        append("Calidad: ${quality.level.label}. ${quality.summary}.")
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "Compartir resultado"))
}

fun shareCsv(context: Context, uri: Uri) = shareFile(context, uri, "text/csv", "Historial de VeloNet", "Exportar historial")

fun sharePdf(context: Context, uri: Uri) = shareFile(context, uri, "application/pdf", "Informe de conexión de VeloNet", "Compartir informe")

private fun shareFile(context: Context, uri: Uri, mime: String, subject: String, chooser: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, subject)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, chooser))
}
