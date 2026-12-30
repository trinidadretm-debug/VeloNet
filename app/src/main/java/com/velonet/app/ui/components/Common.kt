package com.velonet.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velonet.app.ui.theme.MonoFamily
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType

/** Tarjeta base: superficie con borde fino, como en la maqueta. */
@Composable
fun VeloCard(
    modifier: Modifier = Modifier,
    background: Color = Velo.colors.surface,
    border: Color = Velo.colors.border,
    shape: Shape = RoundedCornerShape(16.dp),
    padding: Dp = 14.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .clip(shape)
            .background(background)
            .border(1.dp, border, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

/** Número grande en monoespaciada con su unidad en pequeño. */
@Composable
fun NumberWithUnit(
    value: String,
    unit: String,
    style: TextStyle = VeloType.number,
    color: Color = Velo.colors.text,
    unitSize: Int = 11,
) {
    val muted = Velo.colors.textMuted
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = color)) { append(value) }
            if (unit.isNotEmpty()) withStyle(SpanStyle(fontSize = unitSize.sp, color = muted, fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal)) { append(" $unit") }
        },
        style = style,
        maxLines = 1,
    )
}

/** Tarjeta pequeña de métrica (Ping, Jitter, Pérdida…). */
@Composable
fun MetricCard(label: String, value: String, unit: String, modifier: Modifier = Modifier, highlight: Boolean = false) {
    val c = Velo.colors
    val bg by animateColorAsState(if (highlight) c.downloadBg else c.surface, label = "metricBg")
    VeloCard(modifier, background = bg, shape = RoundedCornerShape(14.dp), padding = 10.dp) {
        Text(label, style = VeloType.caption, color = c.textMuted)
        NumberWithUnit(value, unit, style = VeloType.number.copy(fontSize = 20.sp), color = if (value == "—") c.textDisabled else c.text)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier,
        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp),
        color = Velo.colors.textMuted,
    )
}

/** Píldora de filtro / chip seleccionable (≥ 44 dp de alto táctil efectivo). */
@Composable
fun FilterPill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Velo.colors
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(if (selected) c.cyan else c.surfaceAlt)
            .then(if (selected) Modifier else Modifier.border(1.dp, c.border, shape))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) c.onAccent else c.textSoft,
            maxLines = 1,
        )
    }
}

/** Control segmentado (Frecuencia, duración, unidad…). */
@Composable
fun <T> SegmentedControl(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Velo.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.background)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            val isSel = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isSel) c.surfaceAlt else Color.Transparent)
                    .then(if (isSel) Modifier.border(1.dp, c.border, RoundedCornerShape(9.dp)) else Modifier)
                    .clickable(role = Role.RadioButton) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    fontSize = 13.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSel) c.text else c.textMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Fila con título, subtítulo opcional y un interruptor. Toda la fila es pulsable. */
@Composable
fun ToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, subtitle: String? = null) {
    val c = Velo.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = c.text)
            if (subtitle != null) Text(subtitle, style = VeloType.label, color = c.textMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = c.cyan, checkedThumbColor = c.onAccent,
                uncheckedTrackColor = c.surfaceAlt, uncheckedThumbColor = c.textMuted, uncheckedBorderColor = c.border,
            ),
        )
    }
}

/** Ícono cuadrado con fondo de color (lista de pruebas y caídas). */
@Composable
fun IconBadge(@DrawableRes icon: Int, tint: Color, background: Color, size: Dp = 36.dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(size / 2))
    }
}

/** Botón principal relleno o contorneado, 48 dp de alto. */
@Composable
fun VeloButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = Velo.colors.cyan,
    content: Color = Velo.colors.onAccent,
    border: Color? = null,
    @DrawableRes icon: Int? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(background)
            .then(if (border != null) Modifier.border(BorderStroke(1.dp, border), shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Box(Modifier.size(8.dp))
        }
        Text(text, color = content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Botón circular grande "INICIAR" con anillos de pulso animados. */
@Composable
fun PulseStartButton(onClick: () -> Unit, modifier: Modifier = Modifier, diameter: Dp = 200.dp) {
    val c = Velo.colors
    val transition = rememberInfiniteTransition(label = "pulso")
    val pulse by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "anillo",
    )
    val breathe by transition.animateFloat(
        initialValue = 1f, targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "respirar",
    )
    val cyan = c.cyan
    val violet = c.violet
    Box(
        modifier
            .size(diameter * 1.45f)
            .drawBehind {
                // Dos anillos que se expanden y se desvanecen
                for (k in 0..1) {
                    val p = (pulse + k * 0.5f) % 1f
                    val baseR = diameter.toPx() / 2f
                    drawCircle(cyan.copy(alpha = (1f - p) * 0.35f), radius = baseR + p * baseR * 0.42f, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(diameter)
                .scale(breathe)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(cyan, violet)))
                .clickable(role = Role.Button, onClickLabel = "Iniciar prueba", onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(diameter - 10.dp)
                    .clip(CircleShape)
                    .background(c.background),
                contentAlignment = Alignment.Center,
            ) {
                Text("INICIAR", fontFamily = MonoFamily, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = c.text, letterSpacing = 2.sp)
            }
        }
    }
}

/** Fila etiqueta / valor alineados a los extremos. */
@Composable
fun InfoRow(label: String, value: String, valueColor: Color = Velo.colors.textSoft, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp, color = Velo.colors.textMuted)
        Text(value, fontSize = 13.sp, color = valueColor, fontFamily = if (mono) MonoFamily else FontFamily.Default)
    }
}

@Composable
fun RowScope.Spacer1() = Box(Modifier.weight(1f))
