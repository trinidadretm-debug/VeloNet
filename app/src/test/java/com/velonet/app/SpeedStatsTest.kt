package com.velonet.app

import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.stats.SpeedStats
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedStatsTest {

    private val eps = 1e-9

    // --- Mediana ---
    @Test fun `mediana de lista vacía es cero`() = assertEquals(0.0, SpeedStats.median(emptyList()), eps)
    @Test fun `mediana con número impar de elementos`() = assertEquals(20.0, SpeedStats.median(listOf(30.0, 10.0, 20.0)), eps)
    @Test fun `mediana con número par promedia los centrales`() =
        assertEquals(15.0, SpeedStats.median(listOf(40.0, 10.0, 20.0, 5.0)), eps)
    @Test fun `mediana ignora un pico aislado`() =
        assertEquals(18.0, SpeedStats.median(listOf(17.0, 18.0, 18.0, 19.0, 400.0)), eps)

    // --- Subida confirmada por el servidor ---
    @Test fun `subida confirmada suma los flujos e ignora el calentamiento`() {
        val spans = listOf(
            SpeedStats.UploadSpan(0, 0, 1000, 50_000_000),        // calentamiento: se ignora
            SpeedStats.UploadSpan(0, 2000, 3000, 1_250_000),      // 10 Mbps
            SpeedStats.UploadSpan(0, 3000, 4000, 1_250_000),
            SpeedStats.UploadSpan(1, 2000, 4000, 2_500_000),      // 10 Mbps
        )
        assertEquals(20.0, SpeedStats.confirmedUploadMbps(spans, warmupMs = 2000, streams = 2)!!, 1e-6)
    }
    @Test fun `flujo sin peticiones completas se estima con la media`() {
        val spans = listOf(SpeedStats.UploadSpan(0, 2000, 3000, 1_250_000), SpeedStats.UploadSpan(1, 2000, 3000, 1_250_000))
        assertEquals(30.0, SpeedStats.confirmedUploadMbps(spans, 2000, streams = 3)!!, 1e-6)
    }
    @Test fun `sin datos confirmados suficientes devuelve null`() {
        val spans = listOf(SpeedStats.UploadSpan(0, 2000, 3000, 1_250_000))
        assertEquals(null, SpeedStats.confirmedUploadMbps(spans, 2000, streams = 4))
    }
    @Test fun `velocidad informada por el servidor usa el tramo tras el calentamiento`() {
        // 0 → 1 s: 5 MB (arranque); 2 s → 10 s: 10 MB más = 10 Mbps
        val points = listOf(1_000_000L to 5_000_000L, 2_000_000L to 7_500_000L, 10_000_000L to 17_500_000L)
        assertEquals(10.0, SpeedStats.serverReportedMbps(points, warmupUs = 2_000_000)!!, 1e-6)
    }

    // --- Jitter ---
    @Test fun `jitter es la media de diferencias absolutas consecutivas`() {
        // |12-10| + |9-12| + |15-9| = 2 + 3 + 6 = 11 → 11 / 3
        assertEquals(11.0 / 3.0, SpeedStats.jitter(listOf(10.0, 12.0, 9.0, 15.0)), eps)
    }
    @Test fun `jitter con una muestra es cero`() = assertEquals(0.0, SpeedStats.jitter(listOf(20.0)), eps)
    @Test fun `jitter de pings constantes es cero`() = assertEquals(0.0, SpeedStats.jitter(List(10) { 18.0 }), eps)

    // --- Pérdida ---
    @Test fun `pérdida porcentual`() {
        assertEquals(10.0, SpeedStats.lossPercent(2, 20), eps)
        assertEquals(0.0, SpeedStats.lossPercent(0, 0), eps)
    }

    // --- Media recortada ---
    @Test fun `media recortada elimina el 10 por ciento de cada extremo`() {
        // 10 valores: se quita 1 abajo (0) y 1 arriba (1000); quedan 10..80 → media 45
        val values = listOf(0.0, 10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 70.0, 80.0, 1000.0)
        assertEquals(45.0, SpeedStats.trimmedMean(values, 0.10), eps)
    }
    @Test fun `media recortada con pocos valores no recorta`() =
        assertEquals(20.0, SpeedStats.trimmedMean(listOf(10.0, 30.0), 0.10), eps)
    @Test fun `media recortada de lista vacía es cero`() = assertEquals(0.0, SpeedStats.trimmedMean(emptyList()), eps)

    @Test fun `velocidad final descarta el arranque`() {
        // Primeros 2 s a 5 Mbps (slow start), luego estable en 100 Mbps
        val samples = (0 until 120).map { i -> val ms = i * 100L; ms to if (ms < 2000) 5.0 else 100.0 }
        assertEquals(100.0, SpeedStats.finalSpeed(samples, warmupMs = 2000), eps)
    }
    @Test fun `velocidad final sin muestras estables usa todas`() {
        val samples = listOf(100L to 10.0, 200L to 20.0)
        assertEquals(15.0, SpeedStats.finalSpeed(samples, warmupMs = 2000), eps)
    }

    // --- Fase cortada por el tope de datos ---
    private fun ms(v: Long) = v * 1_000_000
    @Test fun `con tope temprano descarta la primera mitad`() {
        // Arranque lento 200 ms y luego 500 Mbps (6,25 MB cada 100 ms)
        val points = listOf(ms(100) to 1_000_000L, ms(200) to 3_000_000L, ms(300) to 9_250_000L, ms(400) to 15_500_000L)
        assertEquals(500.0, SpeedStats.cappedSpeed(points, ms(400) to 15_500_000L, warmupNs = ms(1500)), 1e-6)
    }
    @Test fun `con tope tardío usa el calentamiento normal`() {
        val points = (1L..40L).map { ms(it * 100) to if (it <= 15) it * 10_000 else 150_000 + (it - 15) * 1_000_000 }
        assertEquals(80.0, SpeedStats.cappedSpeed(points, points.last(), warmupNs = ms(1500)), 1e-6)
    }
    @Test fun `con tope antes de la primera muestra usa la media total`() =
        assertEquals(4000.0, SpeedStats.cappedSpeed(emptyList(), ms(50) to 25_000_000L, warmupNs = ms(1500)), 1e-6)

    // --- Conversión de unidades ---
    @Test fun `bytes a Mbps`() {
        // 12.5 MB en 1 s = 100 Mbps
        assertEquals(100.0, SpeedStats.bytesToMbps(12_500_000, 1_000_000_000), eps)
        // 1.25 MB en 100 ms = 100 Mbps
        assertEquals(100.0, SpeedStats.bytesToMbps(1_250_000, 100_000_000), eps)
        assertEquals(0.0, SpeedStats.bytesToMbps(1000, 0), eps)
    }
    @Test fun `Mbps a MB por segundo`() {
        assertEquals(12.5, SpeedStats.mbpsToMBps(100.0), eps)
        assertEquals(12.5, SpeedStats.convert(100.0, SpeedUnit.MBYTES), eps)
        assertEquals(100.0, SpeedStats.convert(100.0, SpeedUnit.MBPS), eps)
    }
    @Test fun `formato cambia a Gbps por encima de 1000`() {
        assertEquals("1.25" to "Gbps", SpeedStats.format(1250.0, SpeedUnit.MBPS))
        assertEquals("87.4" to "Mbps", SpeedStats.format(87.4, SpeedUnit.MBPS))
        assertEquals("512" to "Mbps", SpeedStats.format(512.0, SpeedUnit.MBPS))
        assertEquals("8.75" to "MB/s", SpeedStats.format(70.0, SpeedUnit.MBYTES))
    }

    // --- Escala no lineal del velocímetro ---
    @Test fun `escala del gauge`() {
        assertEquals(0f, SpeedStats.gaugeFraction(0.0), 1e-6f)
        assertEquals(0.5f, SpeedStats.gaugeFraction(50.0), 1e-6f)    // 50 está en la marca central
        assertEquals(1f, SpeedStats.gaugeFraction(1000.0), 1e-6f)
        assertEquals(1f, SpeedStats.gaugeFraction(5000.0), 1e-6f)
        assertEquals(0.0625f, SpeedStats.gaugeFraction(2.5), 1e-6f) // mitad del primer tramo (1/8 / 2)
    }

    @Test fun `escala en MB por segundo coincide con el número`() {
        val marks = SpeedStats.gaugeMarks(SpeedUnit.MBYTES)
        // 37.5 MB/s (300 Mbps) cae entre las marcas 25 y 50 MB/s, no en "250"
        val f = SpeedStats.gaugeFraction(37.5, marks)
        assertEquals((5 + 0.5) / 8.0, f.toDouble(), 1e-6)
        assertEquals(10.0, marks[4], 0.0)
    }

    @Test fun `estimación de datos`() = assertEquals(300.0, SpeedStats.estimatedDataMB(100.0, 12), eps)
}
