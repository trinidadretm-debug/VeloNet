package com.velonet.app.domain.monitor

import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.TestStatus

/** Periodo sin servicio deducido de pruebas automáticas consecutivas fallidas. */
data class OutagePeriod(
    val start: Long,
    /** Momento de la siguiente prueba exitosa; null si la caída continúa. */
    val end: Long?,
) {
    fun durationMs(now: Long): Long = (end ?: now) - start
}

/** Estado de una celda horaria en la línea de tiempo de 24 h. */
enum class HourState { NO_DATA, OK, SLOW, OFFLINE }

object OutageCalculator {

    /**
     * Agrupa pruebas "Sin conexión" consecutivas en periodos de caída.
     * Una caída empieza con la primera prueba fallida y termina con la siguiente exitosa.
     */
    fun outages(results: List<SpeedTestResult>): List<OutagePeriod> {
        val sorted = results.sortedBy { it.timestamp }
        val periods = mutableListOf<OutagePeriod>()
        var start: Long? = null
        for (r in sorted) {
            when (r.status) {
                TestStatus.NO_CONNECTION -> if (start == null) start = r.timestamp
                TestStatus.OK -> if (start != null) {
                    periods += OutagePeriod(start, r.timestamp)
                    start = null
                }
                TestStatus.ERROR -> Unit
            }
        }
        if (start != null) periods += OutagePeriod(start, null)
        return periods.sortedByDescending { it.start }
    }

    /**
     * Estado de cada una de las últimas [hours] horas (índice 0 = la más antigua).
     * Prioridad dentro de una hora: sin conexión > lenta > normal.
     */
    fun hourlyTimeline(results: List<SpeedTestResult>, now: Long, thresholdMbps: Double, hours: Int = 24): List<HourState> {
        val hourMs = 3_600_000L
        val start = now - hours * hourMs
        val cells = MutableList(hours) { HourState.NO_DATA }
        for (r in results) {
            if (r.timestamp < start || r.timestamp > now) continue
            val idx = ((r.timestamp - start) / hourMs).toInt().coerceIn(0, hours - 1)
            val state = when {
                r.status == TestStatus.NO_CONNECTION -> HourState.OFFLINE
                r.status == TestStatus.OK && r.downloadMbps < thresholdMbps -> HourState.SLOW
                r.status == TestStatus.OK -> HourState.OK
                else -> continue
            }
            if (state.ordinal > cells[idx].ordinal) cells[idx] = state
        }
        return cells
    }

    /** Porcentaje de pruebas automáticas con conexión en el periodo. */
    fun uptimePercent(results: List<SpeedTestResult>): Double? {
        val relevant = results.filter { it.status != TestStatus.ERROR }
        if (relevant.isEmpty()) return null
        return relevant.count { it.status == TestStatus.OK } * 100.0 / relevant.size
    }
}
