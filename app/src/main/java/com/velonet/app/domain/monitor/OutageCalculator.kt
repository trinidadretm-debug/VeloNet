package com.velonet.app.domain.monitor

import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.TestStatus

/** Periodo sin servicio deducido de pruebas automáticas consecutivas fallidas. */
data class OutagePeriod(
    val start: Long,
    /** Siguiente prueba exitosa (o último fallo, si se dejó de vigilar); null si la caída continúa. */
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
     * Si pasan más de [maxGapMs] sin pruebas, o el monitor está apagado ([monitoring] = false),
     * no se sabe qué ocurrió después: la caída termina en el último fallo registrado.
     */
    fun outages(
        results: List<SpeedTestResult>,
        now: Long = System.currentTimeMillis(),
        maxGapMs: Long = Long.MAX_VALUE,
        monitoring: Boolean = true,
    ): List<OutagePeriod> {
        val sorted = results.sortedBy { it.timestamp }
        val periods = mutableListOf<OutagePeriod>()
        var start: Long? = null
        var lastFailure = 0L
        for (r in sorted) {
            if (start != null && r.timestamp - lastFailure > maxGapMs) {
                periods += OutagePeriod(start, lastFailure)
                start = null
            }
            when (r.status) {
                TestStatus.NO_CONNECTION -> {
                    if (start == null) start = r.timestamp
                    lastFailure = r.timestamp
                }
                TestStatus.OK -> if (start != null) {
                    periods += OutagePeriod(start, r.timestamp)
                    start = null
                }
                TestStatus.ERROR -> Unit
            }
        }
        if (start != null) {
            val ongoing = monitoring && now - lastFailure <= maxGapMs
            periods += OutagePeriod(start, if (ongoing) null else lastFailure)
        }
        return periods.sortedByDescending { it.start }
    }

    /** Hueco máximo entre pruebas para dar por continua una caída (Android puede retrasarlas horas). */
    fun maxGapMs(intervalMinutes: Int): Long = maxOf(6 * 3_600_000L, 3L * intervalMinutes * 60_000L)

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
