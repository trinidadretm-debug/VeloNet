package com.velonet.app.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.stats.SpeedStats
import com.velonet.app.ui.theme.MonoFamily
import com.velonet.app.ui.theme.Velo
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Velocímetro semicircular con escala NO lineal (0, 5, 10, 25, 50, 100, 250, 500, 1000 Mbps).
 * La aguja se anima con un resorte (spring) para moverse con suavidad entre muestras.
 */
@Composable
fun SpeedGauge(
    mbps: Double,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    unit: SpeedUnit = SpeedUnit.MBPS,
) {
    val c = Velo.colors
    // La escala usa la misma unidad que el número central (Mbps o MB/s), para que coincidan.
    val marks = SpeedStats.gaugeMarks(unit)
    val target = SpeedStats.gaugeFraction(SpeedStats.convert(mbps, unit), marks)
    val fraction by animateFloatAsState(
        targetValue = target,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow),
        label = "aguja",
    )
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = MonoFamily, fontSize = 10.sp, color = c.textMuted)
    // Las etiquetas de la escala se miden UNA vez (no en cada fotograma de la aguja).
    val labels = remember(marks, unit, labelStyle) {
        marks.map { mark ->
            measurer.measure(if (unit == SpeedUnit.MBPS && mark >= 1000) "1G" else mark.toInt().toString(), labelStyle)
        }
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(190.dp)
            .semantics { contentDescription = "Velocímetro: ${SpeedStats.format(mbps, unit).let { "${it.first} ${it.second}" }}" },
    ) {
        val stroke = 14.dp.toPx()
        val radius = minOf(size.width / 2f - stroke * 2, size.height - stroke * 2.2f)
        val center = Offset(size.width / 2f, size.height - stroke * 1.2f)
        val topLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2, radius * 2)

        // Pista de fondo
        drawArc(c.gaugeTrack, 180f, 180f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        // Arco de progreso con degradado
        if (fraction > 0.001f) {
            drawArc(
                brush = Brush.horizontalGradient(colors, startX = center.x - radius, endX = center.x + radius),
                startAngle = 180f, sweepAngle = 180f * fraction, useCenter = false,
                topLeft = topLeft, size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        // Etiquetas de la escala, dentro del arco
        marks.forEachIndexed { i, mark ->
            val angle = PI + PI * i / (marks.size - 1)
            val r = radius - stroke * 1.9f
            val p = Offset(center.x + (r * cos(angle)).toFloat(), center.y + (r * sin(angle)).toFloat())
            val layout = labels[i]
            drawText(layout, topLeft = Offset(p.x - layout.size.width / 2f, p.y - layout.size.height / 2f))
        }
        // Aguja
        val needleAngle = PI + PI * fraction
        val needleLen = radius - stroke * 3.2f
        val tip = Offset(center.x + (needleLen * cos(needleAngle)).toFloat(), center.y + (needleLen * sin(needleAngle)).toFloat())
        drawLine(c.text, center, tip, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(c.text, 7.dp.toPx(), center)
        drawCircle(c.background, 3.dp.toPx(), center)
    }
}

/**
 * Gráfica de línea dibujada con Canvas (sin librerías). [maxX] fija el ancho total para que
 * en vivo la línea avance de izquierda a derecha según el tiempo transcurrido.
 */
@Composable
fun LineChart(
    values: List<Double>,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    maxX: Int = values.size,
    fill: Boolean = true,
    strokeWidthDp: Float = 2.5f,
    description: String = "Gráfica de velocidad",
) {
    val c = Velo.colors
    Canvas(modifier.semantics { contentDescription = description }) {
        drawLine(c.border, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
        if (values.size < 2) return@Canvas
        val maxY = max(values.max(), 1.0) * 1.15
        val stepX = size.width / max(maxX - 1, values.size - 1).toFloat()
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = i * stepX
            val y = size.height - (v / maxY * size.height).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val brush = Brush.horizontalGradient(colors)
        if (fill) {
            val area = Path().apply {
                addPath(path)
                lineTo((values.size - 1) * stepX, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(colors.first().copy(alpha = 0.25f), Color.Transparent)))
        }
        drawPath(path, brush, style = Stroke(strokeWidthDp.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * Búfer de tamaño fijo para la gráfica en vivo: añadir una muestra no copia ninguna lista
 * (antes se creaba una lista nueva cada 100 ms). Lo escribe el ViewModel en el hilo principal.
 */
class LiveSeries(capacity: Int = 512) {
    private val data = FloatArray(capacity)
    var size = 0
        private set

    fun add(value: Double) {
        if (size < data.size) {
            data[size++] = value.toFloat()
        } else {
            System.arraycopy(data, 1, data, 0, data.size - 1)
            data[data.size - 1] = value.toFloat()
        }
    }

    fun clear() { size = 0 }
    operator fun get(index: Int): Float = data[index]
    fun max(): Float { var m = 0f; for (i in 0 until size) if (data[i] > m) m = data[i]; return m }
}

/**
 * Gráfica en vivo sobre [LiveSeries]. [version] cambia con cada muestra y es lo único que
 * fuerza el redibujado; el trazado (Path) se reutiliza entre fotogramas.
 */
@Composable
fun LiveLineChart(
    series: LiveSeries,
    version: Int,
    colors: List<Color>,
    maxX: Int,
    modifier: Modifier = Modifier,
) {
    val c = Velo.colors
    val line = remember { Path() }
    val area = remember { Path() }
    Canvas(modifier.semantics { contentDescription = "Velocidad en tiempo real" }) {
        @Suppress("UNUSED_EXPRESSION") version // leer la versión invalida el dibujo
        drawLine(c.border, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
        val n = series.size
        if (n < 2) return@Canvas
        val maxY = max(series.max(), 1f) * 1.15f
        val stepX = size.width / max(maxX - 1, n - 1).toFloat()
        line.reset()
        for (i in 0 until n) {
            val x = i * stepX
            val y = size.height - series[i] / maxY * size.height
            if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        area.reset()
        area.addPath(line)
        area.lineTo((n - 1) * stepX, size.height)
        area.lineTo(0f, size.height)
        area.close()
        drawPath(area, Brush.verticalGradient(listOf(colors.first().copy(alpha = 0.25f), Color.Transparent)))
        drawPath(line, Brush.horizontalGradient(colors), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Serie para la gráfica de evolución del historial. */
data class ChartSeries(val values: List<Double>, val color: Color)

/** Varias series sobre la misma escala, con líneas guía y etiquetas del eje X. */
@Composable
fun MultiLineChart(
    series: List<ChartSeries>,
    xLabels: List<String>,
    modifier: Modifier = Modifier,
) {
    val c = Velo.colors
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = c.textMuted, fontWeight = FontWeight.Normal)
    Box(modifier) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .semantics { contentDescription = "Evolución de descarga y subida" },
        ) {
            val labelH = 16.dp.toPx()
            val chartH = size.height - labelH
            for (i in 0..2) {
                val y = chartH * (0.1f + 0.4f * i)
                drawLine(c.border, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            val maxY = max(series.flatMap { it.values }.maxOrNull() ?: 1.0, 1.0) * 1.15
            val n = series.maxOfOrNull { it.values.size } ?: 0
            val pad = 8.dp.toPx()
            val stepX = if (n > 1) (size.width - pad * 2) / (n - 1) else 0f
            series.forEach { s ->
                if (s.values.isEmpty()) return@forEach
                val path = Path()
                s.values.forEachIndexed { i, v ->
                    val x = pad + i * stepX
                    val y = chartH - (v / maxY * chartH).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    if (s.values.size == 1) drawCircle(s.color, 4.dp.toPx(), Offset(x, y))
                }
                drawPath(path, s.color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            // Etiquetas del eje X (máximo 7 para que no se encimen)
            if (xLabels.isNotEmpty() && n > 0) {
                val every = max(1, (xLabels.size + 6) / 7)
                xLabels.forEachIndexed { i, label ->
                    if (i % every != 0 && i != xLabels.lastIndex) return@forEachIndexed
                    val layout = measurer.measure(label, labelStyle)
                    val x = (pad + i * stepX - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
                    drawText(layout, topLeft = Offset(x, size.height - layout.size.height))
                }
            }
        }
    }
}
