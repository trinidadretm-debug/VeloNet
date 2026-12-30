package com.velonet.app.data.export

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.velonet.app.domain.report.ReportData
import com.velonet.app.domain.stats.SpeedStats
import com.velonet.app.ui.util.Fmt
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** Dibuja el informe en un PDF tamaño A4 dentro de la caché y devuelve un Uri compartible. */
@Singleton
class PdfReport @Inject constructor(@ApplicationContext private val context: Context) {

    suspend fun export(data: ReportData): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "velonet_informe_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.pdf")
        val doc = PdfDocument()
        try {
            Writer(doc).apply { write(data) }.finish()
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /** Escribe líneas de arriba abajo y abre una página nueva cuando no caben más. */
    private class Writer(private val doc: PdfDocument) {
        private var number = 0
        private var page: PdfDocument.Page? = null
        private var y = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        private fun canvas(height: Float) = (page?.takeIf { y + height <= PAGE_H - MARGIN } ?: newPage()).canvas

        private fun newPage(): PdfDocument.Page {
            finish()
            y = MARGIN
            return doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, ++number).create()).also { page = it }
        }

        fun finish() { page?.let(doc::finishPage); page = null }

        private fun line(columns: List<Pair<Float, String>>, size: Float = 10f, bold: Boolean = false, color: Int = Color.BLACK) {
            val height = size * 1.55f
            val canvas = canvas(height)
            paint.textSize = size
            paint.color = color
            paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            y += height
            columns.forEachIndexed { i, (x, text) ->
                // Cada texto se recorta a su columna para que no pise la siguiente.
                val limit = (columns.getOrNull(i + 1)?.first ?: (PAGE_W - MARGIN)) - x - 4f
                canvas.drawText(text, 0, paint.breakText(text, true, limit, null), x, y, paint)
            }
        }

        private fun text(value: String, size: Float = 10f, bold: Boolean = false, color: Int = Color.BLACK) =
            line(listOf(MARGIN to value), size, bold, color)

        private fun section(title: String) { y += 10f; text(title, 13f, bold = true) }

        private fun num(v: Double) = SpeedStats.formatNumber(v)

        fun write(d: ReportData) {
            text("Informe de conexión a internet", 20f, bold = true)
            text("Del ${Fmt.date(d.from)} al ${Fmt.date(d.to)} · generado con VeloNet", color = Color.DKGRAY)

            section("Resumen")
            if (d.planDownMbps > 0) {
                text("Plan contratado: ${d.planDownMbps} Mbps de descarga" + if (d.planUpMbps > 0) " y ${d.planUpMbps} Mbps de subida" else "")
            }
            text("Pruebas realizadas: ${d.tests.size}")
            if (d.tests.isNotEmpty()) {
                stats("Descarga", d.tests.map { it.downloadMbps }, d.planDownMbps)
                stats("Subida", d.tests.map { it.uploadMbps }, d.planUpMbps)
                text("Ping medio: ${d.tests.map { it.pingMs }.average().roundToInt()} ms")
            }
            d.belowPlan?.let {
                text("Pruebas por debajo del ${ReportData.PLAN_TOLERANCE_PERCENT} % de la descarga contratada: $it de ${d.tests.size}", bold = it > 0)
            }
            d.uptimePercent?.let { text("Pruebas automáticas con conexión: ${String.format(Locale.US, "%.1f", it)} %") }

            section("Velocidad por franja horaria")
            if (d.byHour.isEmpty()) text("Sin pruebas en el periodo.", color = Color.DKGRAY)
            d.byHour.forEach { g ->
                line(listOf(MARGIN to g.label, 200f to "${num(g.downMbps)} Mbps bajada", 330f to "${num(g.upMbps)} Mbps subida", 470f to if (g.count == 1) "1 prueba" else "${g.count} pruebas"))
            }

            section("Caídas registradas (${d.outages.size})")
            if (d.outages.isEmpty()) text("Ninguna.", color = Color.DKGRAY)
            d.outages.forEach { o ->
                line(listOf(MARGIN to dateTime(o.start), 200f to (o.end?.let { "hasta ${dateTime(it)}" } ?: "en curso"), 400f to "≈ ${Fmt.duration(o.durationMs(d.to))}"))
            }

            section("Detalle de las pruebas")
            line(COLUMNS.zip(listOf("Fecha", "Bajada", "Subida", "Ping", "Red", "Servidor")), 9f, bold = true)
            d.tests.forEach { r ->
                line(
                    COLUMNS.zip(
                        listOf(dateTime(r.timestamp), num(r.downloadMbps), num(r.uploadMbps), "${r.pingMs.roundToInt()} ms", Fmt.networkLabel(r), r.serverName),
                    ), 9f,
                )
            }

            y += 10f
            text("Velocidades en Mbps, medidas desde un teléfono: por WiFi o datos móviles pueden ser menores que por cable.", 8f, color = Color.DKGRAY)
            text("Las horas de las caídas son aproximadas: dependen de la frecuencia de las pruebas automáticas.", 8f, color = Color.DKGRAY)
        }

        private fun stats(name: String, values: List<Double>, plan: Int) {
            val avg = values.average()
            val percent = if (plan > 0) " (${(avg * 100 / plan).roundToInt()} % de lo contratado)" else ""
            text("$name: media ${num(avg)} Mbps$percent · mínima ${num(values.min())} · máxima ${num(values.max())}")
        }

        private fun dateTime(ts: Long) = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(ts))
    }

    private companion object {
        const val PAGE_W = 595
        const val PAGE_H = 842
        const val MARGIN = 40f
        val COLUMNS = listOf(MARGIN, 145f, 205f, 265f, 320f, 420f)
    }
}
