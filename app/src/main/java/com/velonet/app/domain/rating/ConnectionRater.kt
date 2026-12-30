package com.velonet.app.domain.rating

/** Calificación general de la conexión. */
enum class QualityLevel(val label: String) {
    EXCELLENT("Excelente"),
    VERY_GOOD("Muy buena"),
    GOOD("Buena"),
    FAIR("Regular"),
    POOR("Mala"),
}

/** Veredicto para un uso concreto (streaming, videollamadas, juegos…). */
data class ActivityVerdict(val activity: String, val verdict: String, val ok: Boolean)

data class ConnectionQuality(
    val level: QualityLevel,
    val summary: String,
    val activities: List<ActivityVerdict>,
)

/**
 * Traduce las cifras medidas a una calificación comprensible.
 * Umbrales aproximados basados en las recomendaciones habituales de los servicios:
 * 4K ≈ 25 Mbps, videollamada HD ≈ 3 Mbps de subida, juegos < 50 ms de ping y poco jitter.
 */
object ConnectionRater {

    fun rate(downMbps: Double, upMbps: Double, pingMs: Double, jitterMs: Double, lossPercent: Double): ConnectionQuality {
        val stream4k = downMbps >= 25
        val streamHd = downMbps >= 5
        val video = upMbps >= 3 && downMbps >= 3 && pingMs < 150 && lossPercent < 3
        val videoHd = upMbps >= 5 && downMbps >= 8 && pingMs < 100 && lossPercent < 2
        val gamingGood = pingMs < 40 && jitterMs < 10 && lossPercent < 1
        val gamingOk = pingMs < 80 && jitterMs < 25 && lossPercent < 3

        val activities = listOf(
            ActivityVerdict(
                "Streaming 4K",
                when { stream4k -> "Fluido"; streamHd -> "Solo HD"; downMbps >= 1.5 -> "Calidad baja"; else -> "Con cortes" },
                stream4k,
            ),
            ActivityVerdict(
                "Videollamadas HD",
                when { videoHd -> "Fluido"; video -> "Aceptable"; else -> "Con cortes" },
                videoHd,
            ),
            ActivityVerdict(
                "Juegos en línea",
                when { gamingGood -> "Bajo retraso"; gamingOk -> "Jugable"; else -> "Retraso alto" },
                gamingGood,
            ),
        )

        val level = when {
            stream4k && videoHd && gamingGood && downMbps >= 50 -> QualityLevel.EXCELLENT
            stream4k && videoHd && gamingOk -> QualityLevel.VERY_GOOD
            streamHd && video -> QualityLevel.GOOD
            downMbps >= 1.5 -> QualityLevel.FAIR
            else -> QualityLevel.POOR
        }

        val summary = when (level) {
            QualityLevel.EXCELLENT -> "Excelente para streaming 4K, videollamadas y juegos"
            QualityLevel.VERY_GOOD -> "Muy buena para streaming 4K y videollamadas"
            QualityLevel.GOOD -> "Buena para streaming HD y videollamadas"
            QualityLevel.FAIR -> "Suficiente para navegar y video en baja calidad"
            QualityLevel.POOR -> "Conexión lenta: puede costar incluso navegar"
        }
        return ConnectionQuality(level, summary, activities)
    }
}
