package com.velonet.app.domain.stats

import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestResult
import java.time.Instant
import java.time.ZoneId

/** Promedios de un grupo de pruebas (una red, un servidor o una franja del día). */
data class GroupStats(val label: String, val count: Int, val downMbps: Double, val upMbps: Double, val pingMs: Double)

object Comparisons {
    val HOUR_BANDS = listOf("Madrugada (0–6 h)", "Mañana (6–12 h)", "Tarde (12–18 h)", "Noche (18–24 h)")

    fun byNetwork(results: List<SpeedTestResult>): List<GroupStats> = group(results) { r ->
        val detail = if (r.connectionType == ConnectionType.WIFI) r.wifiName else r.carrier.takeIf { r.connectionType == ConnectionType.MOBILE }
        r.connectionType.label + (detail?.let { " · $it" } ?: "")
    }.sortedByDescending { it.downMbps }

    fun byServer(results: List<SpeedTestResult>): List<GroupStats> = group(results) { it.serverName }.sortedByDescending { it.downMbps }

    /** Por franja horaria local, en orden cronológico; solo las franjas con pruebas. */
    fun byHour(results: List<SpeedTestResult>, zone: ZoneId = ZoneId.systemDefault()): List<GroupStats> =
        group(results) { HOUR_BANDS[Instant.ofEpochMilli(it.timestamp).atZone(zone).hour / 6] }
            .sortedBy { HOUR_BANDS.indexOf(it.label) }

    private fun group(results: List<SpeedTestResult>, key: (SpeedTestResult) -> String): List<GroupStats> =
        results.groupBy(key).map { (label, list) ->
            GroupStats(label, list.size, list.map { it.downloadMbps }.average(), list.map { it.uploadMbps }.average(), list.map { it.pingMs }.average())
        }

    /** Porcentaje de la velocidad contratada que se midió; null si no hay plan configurado. */
    fun planPercent(mbps: Double, planMbps: Int): Double? = if (planMbps <= 0) null else mbps * 100.0 / planMbps
}
