package com.velonet.app.data.export

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.velonet.app.domain.model.SpeedTestResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Genera un CSV del historial en la caché y devuelve un Uri compartible (FileProvider). */
@Singleton
class CsvExporter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun export(results: List<SpeedTestResult>): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val file = File(dir, "velonet_historial_$stamp.csv")
        file.writeText(toCsv(results), Charsets.UTF_8)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    companion object {
        private const val HEADER =
            "fecha,descarga_mbps,subida_mbps,ping_ms,jitter_ms,perdida_pct,ping_descarga_ms,ping_subida_ms," +
                "tipo_red,red_wifi,operador,servidor,ubicacion_servidor,ip_publica,datos_mb,automatica"

        fun toCsv(results: List<SpeedTestResult>): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val sb = StringBuilder("\uFEFF").append(HEADER).append('\n') // BOM para que Excel lea los acentos
            for (r in results) {
                sb.append(
                    listOf(
                        fmt.format(Date(r.timestamp)),
                        "%.2f".format(Locale.US, r.downloadMbps),
                        "%.2f".format(Locale.US, r.uploadMbps),
                        "%.1f".format(Locale.US, r.pingMs),
                        "%.1f".format(Locale.US, r.jitterMs),
                        "%.1f".format(Locale.US, r.lossPercent),
                        r.loadedPingDownMs?.let { "%.1f".format(Locale.US, it) }.orEmpty(),
                        r.loadedPingUpMs?.let { "%.1f".format(Locale.US, it) }.orEmpty(),
                        r.connectionType.label,
                        r.wifiName.orEmpty(),
                        r.carrier.orEmpty(),
                        r.serverName,
                        r.serverLocation.orEmpty(),
                        r.publicIp.orEmpty(),
                        "%.1f".format(Locale.US, r.bytesUsed / 1_000_000.0),
                        if (r.isAutomatic) "si" else "no",
                    ).joinToString(",") { escape(it) }
                ).append('\n')
            }
            return sb.toString()
        }

        private fun escape(value: String): String =
            if (value.any { it == ',' || it == '"' || it == '\n' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
