package com.velonet.app.domain.stats

import com.velonet.app.domain.model.SpeedUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Funciones puras de estadística usadas por el motor de medición.
 * No dependen de Android para poder probarlas con JUnit.
 */
object SpeedStats {

    /** Mediana de una lista. Devuelve 0.0 si está vacía. */
    fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
    }

    /**
     * Jitter = promedio de las diferencias absolutas entre pings consecutivos.
     * Con menos de dos muestras no hay variación medible: 0.0.
     */
    fun jitter(pings: List<Double>): Double {
        if (pings.size < 2) return 0.0
        var sum = 0.0
        for (i in 1 until pings.size) sum += abs(pings[i] - pings[i - 1])
        return sum / (pings.size - 1)
    }

    /** Porcentaje de pérdida: peticiones fallidas sobre el total enviado. */
    fun lossPercent(failed: Int, total: Int): Double =
        if (total <= 0) 0.0 else failed * 100.0 / total

    /**
     * Media recortada: ordena las muestras, elimina [trimFraction] por arriba y por abajo
     * (10 % por defecto) y promedia el resto. Así un pico o un bache aislado no
     * distorsiona el resultado final.
     */
    fun trimmedMean(values: List<Double>, trimFraction: Double = 0.10): Double {
        if (values.isEmpty()) return 0.0
        require(trimFraction in 0.0..<0.5) { "trimFraction debe estar en [0, 0.5)" }
        val sorted = values.sorted()
        val cut = floor(sorted.size * trimFraction).toInt()
        val kept = sorted.subList(cut, sorted.size - cut)
        return if (kept.isEmpty()) sorted.average() else kept.average()
    }

    /**
     * Velocidad final de una fase de transferencia: descarta las muestras tomadas durante
     * los primeros [warmupMs] (slow start de TCP) y aplica la media recortada.
     * Si la prueba fue tan corta que no quedan muestras, usa todas.
     *
     * @param samples pares (milisegundos desde el inicio, Mbps instantáneos)
     */
    fun finalSpeed(samples: List<Pair<Long, Double>>, warmupMs: Long, trimFraction: Double = 0.10): Double {
        val steady = samples.filter { it.first >= warmupMs }.map { it.second }
        val pool = steady.ifEmpty { samples.map { it.second } }
        return trimmedMean(pool, trimFraction)
    }

    /**
     * Velocidad de una fase cortada por el tope de datos (modo ligero). En conexiones rápidas el tope
     * llega antes de que acabe el calentamiento normal, así que se descarta como mucho la primera
     * mitad de la fase y se mide bytes / tiempo hasta el instante exacto [end] en que se alcanzó.
     *
     * @param points pares (ns desde el inicio, bytes acumulados), en orden.
     */
    fun cappedSpeed(points: List<Pair<Long, Long>>, end: Pair<Long, Long>, warmupNs: Long): Double {
        val from = minOf(warmupNs, end.first / 2)
        val base = points.firstOrNull { it.first >= from && end.first - it.first >= MIN_CAPPED_WINDOW_NS } ?: (0L to 0L)
        return bytesToMbps(end.second - base.second, end.first - base.first)
    }

    private const val MIN_CAPPED_WINDOW_NS = 50_000_000L

    /**
     * Una petición de subida que el servidor CONFIRMÓ: respondió después de recibir el cuerpo entero.
     * Tiempos en ms desde el inicio de la fase; [stream] identifica el flujo que la hizo.
     */
    data class UploadSpan(val stream: Int, val startMs: Long, val endMs: Long, val bytes: Long)

    /**
     * Velocidad de subida a partir de lo que el servidor confirmó, no de lo escrito en el socket
     * (que incluye lo que aún espera en el búfer de envío del sistema, de hasta varios MB por conexión).
     *
     * Por cada flujo: bytes de sus peticiones que empezaron tras [warmupMs] / tiempo desde el inicio
     * de la primera hasta el fin de la última (incluye las esperas entre peticiones). La suma de los
     * flujos es la velocidad total; los flujos sin ninguna petición completa se estiman con la media
     * de los demás. Devuelve null si menos de la mitad de los flujos completó alguna (muy lento):
     * entonces no hay datos confirmados suficientes.
     */
    fun confirmedUploadMbps(spans: List<UploadSpan>, warmupMs: Long, streams: Int): Double? {
        val perStream = spans.filter { it.startMs >= warmupMs }
            .groupBy { it.stream }
            .mapNotNull { (_, list) ->
                val spanMs = list.maxOf { it.endMs } - list.minOf { it.startMs }
                if (spanMs <= 0) null else list.sumOf { it.bytes } * 8.0 / 1000.0 / spanMs
            }
        if (perStream.isEmpty() || perStream.size * 2 < streams) return null
        return perStream.sum() * streams / perStream.size
    }

    /**
     * Velocidad según las medidas que envía el propio servidor (NDT7: bytes recibidos y µs
     * transcurridos). Usa el tramo entre la primera medida tras [warmupUs] y la última; si no hay
     * tramo, la media desde el inicio de la última medida. null sin medidas.
     *
     * @param points pares (µs transcurridos, bytes recibidos por el servidor), en orden.
     */
    fun serverReportedMbps(points: List<Pair<Long, Long>>, warmupUs: Long): Double? {
        val last = points.lastOrNull() ?: return null
        val first = points.firstOrNull { it.first >= warmupUs }
        if (first != null && last.first > first.first) {
            return (last.second - first.second) * 8.0 / (last.first - first.first)
        }
        return if (last.first > 0) last.second * 8.0 / last.first else null
    }

    /** Convierte bytes transferidos en un intervalo a megabits por segundo. */
    fun bytesToMbps(bytes: Long, nanos: Long): Double {
        if (nanos <= 0) return 0.0
        val seconds = nanos / 1_000_000_000.0
        return bytes * 8.0 / 1_000_000.0 / seconds
    }

    /** Mbps → MB/s (megabytes por segundo). */
    fun mbpsToMBps(mbps: Double): Double = mbps / 8.0

    /** Convierte a la unidad elegida por el usuario. */
    fun convert(mbps: Double, unit: SpeedUnit): Double = when (unit) {
        SpeedUnit.MBPS -> mbps
        SpeedUnit.MBYTES -> mbpsToMBps(mbps)
    }

    /**
     * Formatea una velocidad con su unidad. En Mbps, por encima de 1000 se muestra en Gbps.
     * Devuelve el par (número, unidad) para poder dibujarlos con estilos distintos.
     */
    fun format(mbps: Double, unit: SpeedUnit): Pair<String, String> = when (unit) {
        SpeedUnit.MBPS ->
            if (mbps >= 1000.0) String.format(Locale.US, "%.2f", mbps / 1000.0) to "Gbps"
            else formatNumber(mbps) to "Mbps"
        SpeedUnit.MBYTES -> formatNumber(mbpsToMBps(mbps)) to "MB/s"
    }

    /** Número con decimales adaptados a su magnitud: 0.85, 8.4, 87.4, 512. */
    fun formatNumber(value: Double): String = when {
        value < 10 -> String.format(Locale.US, "%.2f", value)
        value < 100 -> String.format(Locale.US, "%.1f", value)
        else -> String.format(Locale.US, "%.0f", value)
    }

    /** Marcas de la escala no lineal del velocímetro (Mbps). */
    val GAUGE_MARKS = listOf(0.0, 5.0, 10.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1000.0)

    /** Marcas equivalentes en MB/s (aprox. Mbps / 8, redondeadas a números legibles). */
    val GAUGE_MARKS_MBYTES = listOf(0.0, 1.0, 2.0, 5.0, 10.0, 25.0, 50.0, 100.0, 200.0)

    /** La escala del velocímetro va en la MISMA unidad que el número grande. */
    fun gaugeMarks(unit: SpeedUnit): List<Double> =
        if (unit == SpeedUnit.MBYTES) GAUGE_MARKS_MBYTES else GAUGE_MARKS

    /**
     * Posición (0..1) de una velocidad en la escala no lineal del velocímetro.
     * Cada tramo entre dos marcas ocupa la misma fracción del arco y dentro del tramo
     * se interpola linealmente.
     */
    fun gaugeFraction(mbps: Double): Float = gaugeFraction(mbps, GAUGE_MARKS)

    /** Igual que [gaugeFraction] pero con [value] ya expresado en la unidad de [marks]. */
    fun gaugeFraction(value: Double, marks: List<Double>): Float {
        val mbps = value
        if (mbps <= 0.0) return 0f
        if (mbps >= marks.last()) return 1f
        val segments = marks.size - 1
        for (i in 0 until segments) {
            val lo = marks[i]
            val hi = marks[i + 1]
            if (mbps <= hi) {
                val local = (mbps - lo) / (hi - lo)
                return ((i + local) / segments).toFloat()
            }
        }
        return 1f
    }

    /** Consumo máximo del monitor en 30 días: dos fases de hasta 25 MB cada [intervalMinutes]. */
    fun monitorMonthlyMaxBytes(intervalMinutes: Int): Long = 30L * 24 * 60 / intervalMinutes * 2 * 25_000_000L

    /** Megabytes aproximados que consume una prueba de [seconds] por fase a [mbps]. */
    fun estimatedDataMB(mbps: Double, seconds: Int, phases: Int = 2): Double =
        mbps / 8.0 * seconds * phases
}
