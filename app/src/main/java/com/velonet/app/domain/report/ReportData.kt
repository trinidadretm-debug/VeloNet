package com.velonet.app.domain.report

import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.monitor.OutageCalculator
import com.velonet.app.domain.monitor.OutagePeriod
import com.velonet.app.domain.stats.Comparisons
import com.velonet.app.domain.stats.GroupStats

/** Contenido del informe para el proveedor, ya calculado (el PDF solo lo dibuja). */
data class ReportData(
    val from: Long,
    val to: Long,
    val tests: List<SpeedTestResult>,
    val planDownMbps: Int,
    val planUpMbps: Int,
    /** Pruebas por debajo del 80 % de la descarga contratada; null si no hay plan configurado. */
    val belowPlan: Int?,
    val uptimePercent: Double?,
    val outages: List<OutagePeriod>,
    val byHour: List<GroupStats>,
) {
    companion object {
        const val PLAN_TOLERANCE_PERCENT = 80

        /**
         * @param tests pruebas exitosas (manuales y automáticas).
         * @param automatic pruebas automáticas, incluidas las fallidas.
         */
        fun build(
            tests: List<SpeedTestResult>, automatic: List<SpeedTestResult>, settings: AppSettings, from: Long, to: Long,
        ): ReportData {
            val inRange = tests.filter { it.timestamp in from..to }.sortedByDescending { it.timestamp }
            val auto = automatic.filter { it.timestamp in from..to }
            return ReportData(
                from = from, to = to, tests = inRange,
                planDownMbps = settings.planDownMbps, planUpMbps = settings.planUpMbps,
                belowPlan = if (settings.planDownMbps <= 0) null else inRange.count {
                    Comparisons.planPercent(it.downloadMbps, settings.planDownMbps)!! < PLAN_TOLERANCE_PERCENT
                },
                uptimePercent = OutageCalculator.uptimePercent(auto),
                outages = OutageCalculator.outages(
                    auto, to, OutageCalculator.maxGapMs(settings.monitorIntervalMinutes), monitoring = settings.monitorEnabled,
                ),
                byHour = Comparisons.byHour(inRange),
            )
        }
    }
}
