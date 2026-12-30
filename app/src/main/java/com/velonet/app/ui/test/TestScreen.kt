package com.velonet.app.ui.test

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.velonet.app.ui.components.LiveSeries
import com.velonet.app.ui.components.LiveLineChart
import androidx.compose.runtime.State
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velonet.app.R
import com.velonet.app.data.starlink.StarlinkStatus
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.model.TestPhase
import com.velonet.app.domain.rating.ConnectionRater
import com.velonet.app.domain.rating.QualityLevel
import com.velonet.app.domain.stats.Comparisons
import com.velonet.app.domain.stats.SpeedStats
import com.velonet.app.ui.components.InfoRow
import com.velonet.app.ui.components.LineChart
import com.velonet.app.ui.components.MetricCard
import com.velonet.app.ui.components.NumberWithUnit
import com.velonet.app.ui.components.PulseStartButton
import com.velonet.app.ui.components.SpeedGauge
import com.velonet.app.ui.components.VeloButton
import com.velonet.app.ui.components.VeloCard
import com.velonet.app.ui.quick.StartTestRequest
import com.velonet.app.ui.theme.MonoFamily
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType
import com.velonet.app.ui.util.Fmt
import com.velonet.app.ui.util.shareResult
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun TestScreen(viewModel: TestViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Sin "by": se pasa el State y solo lo leen los composables que cambian a 10 Hz.
    val live = viewModel.live.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Prueba pedida desde el acceso rápido de Android (icono de la app o panel de ajustes rápidos).
    val startRequested by StartTestRequest.pending.collectAsStateWithLifecycle()
    LaunchedEffect(startRequested) {
        if (startRequested) {
            StartTestRequest.consume()
            viewModel.onStartClicked()
        }
    }
    var showLocationRationale by remember { mutableStateOf(false) }

    // Mientras se mide, la pantalla no se atenúa ni se apaga (equivale a FLAG_KEEP_SCREEN_ON).
    // Al terminar, detener o salir de la pantalla vuelve al comportamiento normal del sistema.
    val view = LocalView.current
    val running = state.status == TestStatusUi.RUNNING
    DisposableEffect(view, running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }

    // Permiso de ubicación: solo para leer el nombre de la red WiFi. Si se rechaza, todo sigue igual.
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.refreshNetwork()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Velo.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Header(
            state = state,
            onNetworkClick = {
                if (state.network.type == ConnectionType.WIFI && state.network.wifiName == null && !state.hasLocationPermission) {
                    showLocationRationale = true
                }
            },
        )

        AnimatedContent(
            targetState = state.status,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "estado",
        ) { status ->
            when (status) {
                TestStatusUi.IDLE -> IdleContent(state, onStart = viewModel::onStartClicked)
                TestStatusUi.RUNNING -> RunningContent(state, live, viewModel.liveSeries, onStop = viewModel::stop, onDismissLimit = viewModel::dismissLimit)
                TestStatusUi.FINISHED -> state.result?.let { r ->
                    FinishedContent(
                        result = r,
                        limit = state.limit?.takeIf { state.showLimit },
                        dish = state.dish,
                        settings = state.settings,
                        onDismissLimit = viewModel::dismissLimit,
                        unit = state.settings.unit,
                        onRepeat = viewModel::onStartClicked,
                        onShare = { shareResult(context, r, state.settings.unit) },
                    )
                }
                TestStatusUi.ERROR -> ErrorContent(state.error ?: SpeedTestError.UNKNOWN, onRetry = viewModel::onStartClicked, onBack = viewModel::backToIdle)
            }
        }
    }

    if (state.showMobileWarning) {
        MobileDataDialog(
            estimateMb = SpeedStats.estimatedDataMB(50.0, state.settings.durationSeconds),
            onConfirm = viewModel::onMobileWarningConfirmed,
            onDismiss = viewModel::onMobileWarningDismissed,
        )
    }
    if (showLocationRationale) {
        AlertDialog(
            onDismissRequest = { showLocationRationale = false },
            title = { Text("Ver el nombre de tu red WiFi") },
            text = {
                Text(
                    "Android solo permite leer el nombre de la red WiFi (SSID) a las apps con permiso de ubicación. " +
                        "VeloNet no guarda ni usa tu ubicación: solo muestra el nombre de la red. " +
                        "Si lo rechazas, la app funciona igual.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLocationRationale = false
                    locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }) { Text("Permitir") }
            },
            dismissButton = { TextButton(onClick = { showLocationRationale = false }) { Text("Ahora no") } },
        )
    }
}

@Composable
private fun Header(state: TestUiState, onNetworkClick: () -> Unit) {
    val c = Velo.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("VeloNet", style = VeloType.title, color = c.text)
            val location = state.meta?.let { m -> listOfNotNull(m.colo, m.city ?: m.country).joinToString(" · ") }.orEmpty()
            Text(
                "Servidor: ${state.serverName}" + if (location.isNotBlank()) " · $location" else "",
                style = VeloType.label, color = c.textMuted, maxLines = 1,
            )
            state.meta?.ip?.let { ip ->
                Text("IP: $ip" + (state.meta.isp?.let { " · $it" } ?: ""), style = VeloType.caption, color = c.textMuted, fontFamily = MonoFamily, maxLines = 1)
            }
        }
        val icon = when (state.network.type) {
            ConnectionType.WIFI -> R.drawable.ic_wifi
            ConnectionType.MOBILE -> R.drawable.ic_cellular
            ConnectionType.ETHERNET -> R.drawable.ic_ethernet
            ConnectionType.NONE -> R.drawable.ic_wifi_off
            ConnectionType.OTHER -> R.drawable.ic_wifi
        }
        val needsPermission = state.network.type == ConnectionType.WIFI && state.network.wifiName == null && !state.hasLocationPermission
        Row(
            Modifier
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(c.surfaceAlt)
                .border(1.dp, c.border, RoundedCornerShape(999.dp))
                .clickable(enabled = needsPermission, role = Role.Button, onClickLabel = "Mostrar nombre de la red", onClick = onNetworkClick)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), null, tint = if (state.network.type == ConnectionType.NONE) c.red else c.cyan, modifier = Modifier.size(14.dp))
            Spacer(Modifier.size(6.dp))
            Text(state.network.summary + if (needsPermission) " ›" else "", fontSize = 12.sp, color = c.textSoft, maxLines = 1)
        }
    }
}

@Composable
private fun IdleContent(state: TestUiState, onStart: () -> Unit) {
    val c = Velo.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(24.dp))
        PulseStartButton(onClick = onStart)
        Text(
            "Mide descarga, subida, ping y latencia bajo carga",
            style = VeloType.label, color = c.textMuted, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        VeloCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            InfoRow("Servidor", state.serverName + (state.meta?.colo?.let { " · $it" } ?: ""))
            InfoRow("Conexión", state.network.summary)
            InfoRow("Duración", "${state.settings.durationSeconds} s por fase · ${state.settings.connections} conexiones")
            InfoRow("Consumo aprox.", "≈ ${SpeedStats.estimatedDataMB(100.0, state.settings.durationSeconds).roundToInt()} MB a 100 Mbps")
        }
    }
}

/** Indicador de fases: ✓ hecha, resaltada en curso, gris pendiente. */
@Composable
private fun PhaseIndicator(phase: TestPhase) {
    val c = Velo.colors
    val steps = listOf(TestPhase.PING to "Ping", TestPhase.DOWNLOAD to "Descarga", TestPhase.UPLOAD to "Subida")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEach { (p, label) ->
            val done = phase.ordinal > p.ordinal
            val current = phase == p || (p == TestPhase.PING && phase == TestPhase.META)
            val (bg, fg) = when {
                done -> c.uploadBg to c.green
                current -> c.downloadBg to c.cyan
                else -> c.surfaceAlt to c.textMuted
            }
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .then(if (current) Modifier.border(1.dp, c.cyan, RoundedCornerShape(10.dp)) else Modifier)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val text = when {
                    done -> "✓ $label"
                    current -> when (phase) {
                        TestPhase.META -> "Conectando…"
                        else -> phase.label.removePrefix("Midiendo ").replaceFirstChar { it.uppercase() }
                    }
                    else -> label
                }
                Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
            }
        }
    }
}

@Composable
private fun RunningContent(
    state: TestUiState,
    live: State<LiveState>,
    series: LiveSeries,
    onStop: () -> Unit,
    onDismissLimit: () -> Unit,
) {
    val c = Velo.colors
    val unit = state.settings.unit
    val isUpload = state.phase == TestPhase.UPLOAD
    val gaugeColors = if (isUpload) c.uploadColors else c.downloadColors
    val showPing = state.phase == TestPhase.PING || state.phase == TestPhase.META

    // Este bloque solo se recompone al cambiar de fase o de resultados. Las piezas que cambian
    // 10 veces por segundo leen `live.value` dentro de sus propios composables.
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PhaseIndicator(state.phase)
        Text(state.phase.label, style = VeloType.label, color = c.textMuted, modifier = Modifier.align(Alignment.CenterHorizontally))
        if (state.showLimit) state.limit?.let { LimitNote(it, onDismissLimit) }

        LiveGauge(live, gaugeColors, unit, showPing)
        Spacer(Modifier.height(18.dp))

        VeloCard(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Velocidad en tiempo real", style = VeloType.label, color = c.textMuted)
                LiveClock(live)
            }
            Spacer(Modifier.height(6.dp))
            val l = live.value
            LiveLineChart(
                series = series,
                version = l.version,
                colors = gaugeColors,
                maxX = (l.durationMs / 100).toInt(),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            )
        }

        MetricsRow(state.pingMs, state.jitterMs, state.lossPercent)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveTransferCard(
                "↓ Descarga", state.downloadMbps, live, active = state.phase == TestPhase.DOWNLOAD,
                loadedPing = state.loadedPingDownMs, unit = unit, isUpload = false, modifier = Modifier.weight(1f),
            )
            LiveTransferCard(
                "↑ Subida", state.uploadMbps, live, active = state.phase == TestPhase.UPLOAD,
                loadedPing = state.loadedPingUpMs, unit = unit, isUpload = true, modifier = Modifier.weight(1f),
            )
        }

        VeloButton(
            "Detener prueba", onClick = onStop, modifier = Modifier.fillMaxWidth(),
            background = c.dangerBg, content = c.red, border = c.dangerBorder,
        )
    }
}

@Composable
private fun LiveGauge(live: State<LiveState>, colors: List<Color>, unit: SpeedUnit, showPing: Boolean) {
    val l = live.value
    Box(contentAlignment = Alignment.BottomCenter) {
        SpeedGauge(mbps = l.gaugeMbps, colors = colors, unit = unit)
        val (num, u) = if (showPing) {
            (l.livePingMs?.roundToInt()?.toString() ?: "—") to "ms"
        } else {
            Fmt.speed(l.gaugeMbps, unit)
        }
        Box(Modifier.offset(y = 34.dp)) {
            NumberWithUnit(num, u, style = VeloType.bigNumber.copy(fontSize = 40.sp), unitSize = 14)
        }
    }
}

@Composable
private fun LiveClock(live: State<LiveState>) {
    val l = live.value
    Text(
        String.format(Locale.US, "%.1f s / %d s", l.elapsedMs / 1000.0, l.durationMs / 1000),
        style = VeloType.label, color = Velo.colors.textMuted, fontFamily = MonoFamily,
    )
}

@Composable
private fun MetricsRow(ping: Double?, jitter: Double?, loss: Double?) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricCard("Ping", ping?.let { Fmt.ms(it) } ?: "—", "ms", Modifier.weight(1f))
        MetricCard("Jitter", jitter?.let { if (it < 1) String.format(Locale.US, "%.1f", it) else it.roundToInt().toString() } ?: "—", "ms", Modifier.weight(1f))
        MetricCard("Pérdida", loss?.roundToInt()?.toString() ?: "—", "%", Modifier.weight(1f))
    }
}

@Composable
private fun LiveTransferCard(
    title: String,
    finalMbps: Double?,
    live: State<LiveState>,
    active: Boolean,
    loadedPing: Double?,
    unit: SpeedUnit,
    isUpload: Boolean,
    modifier: Modifier,
) {
    val c = Velo.colors
    val done = finalMbps != null
    // Solo la tarjeta de la fase activa lee el valor en vivo.
    val mbps = finalMbps ?: if (active) live.value.gaugeMbps else null
    val highlighted = active || done
    val bg = when {
        !highlighted -> c.surface
        isUpload -> c.uploadBg
        else -> c.downloadBg
    }
    val border = when {
        !highlighted -> c.border
        isUpload -> c.uploadBorder
        else -> c.downloadBorder
    }
    VeloCard(modifier, background = bg, border = border, shape = RoundedCornerShape(14.dp), padding = 12.dp) {
        Text(title, fontSize = 12.sp, color = if (!highlighted) c.textMuted else if (isUpload) c.greenLight else c.cyanLight)
        if (mbps == null) {
            Text("—", style = VeloType.number.copy(fontSize = 24.sp), color = c.textDisabled)
            Text("En espera", style = VeloType.caption, color = c.textMuted)
        } else {
            val (n, u) = Fmt.speed(mbps, unit)
            NumberWithUnit(n, u, style = VeloType.number.copy(fontSize = 24.sp), unitSize = 12)
            Text(
                "Ping en carga: " + (loadedPing?.let { "${it.roundToInt()} ms" } ?: "…"),
                style = VeloType.caption, color = c.textMuted,
            )
        }
    }
}

@Composable
fun FinishedContent(
    result: SpeedTestResult,
    unit: SpeedUnit,
    onRepeat: () -> Unit,
    onShare: () -> Unit,
    limit: ServerLimitUi? = null,
    onDismissLimit: () -> Unit = {},
    dish: StarlinkStatus? = null,
    settings: AppSettings = AppSettings(),
) {
    val c = Velo.colors
    val quality = ConnectionRater.rate(result.downloadMbps, result.uploadMbps, result.pingMs, result.jitterMs, result.lossPercent)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Text("Prueba completada", style = VeloType.title, color = c.text)
            Text(
                listOfNotNull(Fmt.relative(result.timestamp), Fmt.networkLabel(result) + (result.wifiName?.let { " $it" } ?: ""), result.carrier)
                    .joinToString(" · "),
                style = VeloType.label, color = c.textMuted,
            )
        }
        limit?.let { LimitNote(it, onDismissLimit) }
        ResultCards(result, unit)
        PlanCard(result, settings)
        MetricsRow(result.pingMs, result.jitterMs, result.lossPercent)
        QualityCard(quality, result)
        dish?.let { DishSummary(it) }
        VeloCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            InfoRow("Servidor", result.serverName + (result.serverLocation?.let { " · $it" } ?: ""))
            InfoRow("IP pública", result.publicIp ?: "—", mono = true)
            InfoRow("Datos usados", "≈ ${Fmt.megabytes(result.bytesUsed)}")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VeloButton("Repetir", onClick = onRepeat, modifier = Modifier.weight(1f), icon = R.drawable.ic_refresh)
            VeloButton(
                "Compartir", onClick = onShare, modifier = Modifier.weight(1f),
                background = c.surfaceAlt, content = c.text, border = c.border, icon = R.drawable.ic_share,
            )
        }
    }
}

/** Compara el resultado con la velocidad contratada; no se muestra si no hay plan en Ajustes. */
@Composable
fun PlanCard(result: SpeedTestResult, settings: AppSettings) {
    val rows = listOfNotNull(
        Comparisons.planPercent(result.downloadMbps, settings.planDownMbps)?.let { Triple("Descarga", it, settings.planDownMbps) },
        Comparisons.planPercent(result.uploadMbps, settings.planUpMbps)?.let { Triple("Subida", it, settings.planUpMbps) },
    )
    if (rows.isEmpty()) return
    val c = Velo.colors
    VeloCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Text("Frente a tu plan contratado", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        rows.forEach { (label, percent, plan) ->
            val color = if (percent >= 80) c.green else if (percent >= 50) c.yellow else c.red
            InfoRow(label, "${percent.roundToInt()} % de $plan Mbps", valueColor = color)
        }
    }
}

/** Tarjetas grandes de descarga y subida con su minigráfica. Reutilizada en Detalle. */
@Composable
fun ResultCards(result: SpeedTestResult, unit: SpeedUnit) {
    val c = Velo.colors
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(false, true).forEach { isUpload ->
            val mbps = if (isUpload) result.uploadMbps else result.downloadMbps
            val (n, u) = Fmt.speed(mbps, unit)
            VeloCard(
                Modifier.weight(1f),
                background = if (isUpload) c.uploadBg else c.downloadBg,
                border = if (isUpload) c.uploadBorder else c.downloadBorder,
                shape = RoundedCornerShape(18.dp), padding = 16.dp,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(if (isUpload) R.drawable.ic_upload else R.drawable.ic_download), null,
                        tint = if (isUpload) c.greenLight else c.cyanLight, modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(if (isUpload) "Subida" else "Descarga", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (isUpload) c.greenLight else c.cyanLight)
                }
                Text(n, style = VeloType.bigNumber.copy(fontSize = 36.sp), color = c.text, modifier = Modifier.padding(top = 6.dp))
                Text(u, style = VeloType.label, color = c.textMuted)
                LineChart(
                    values = if (isUpload) result.uploadSamples else result.downloadSamples,
                    colors = if (isUpload) c.uploadColors else c.downloadColors,
                    fill = false, strokeWidthDp = 2f,
                    modifier = Modifier.fillMaxWidth().height(34.dp).padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
fun QualityCard(quality: com.velonet.app.domain.rating.ConnectionQuality, result: SpeedTestResult) {
    val c = Velo.colors
    val levelColor = when (quality.level) {
        QualityLevel.EXCELLENT, QualityLevel.VERY_GOOD -> c.green
        QualityLevel.GOOD -> c.cyan
        QualityLevel.FAIR -> c.yellow
        QualityLevel.POOR -> c.red
    }
    VeloCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Calidad de la conexión", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(levelColor.copy(alpha = 0.15f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) { Text(quality.level.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = levelColor) }
        }
        Text(quality.summary, style = VeloType.label, color = c.textMuted, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        quality.activities.forEach { a ->
            InfoRow(a.activity, a.verdict, valueColor = if (a.ok) c.green else c.yellow)
        }
        val down = result.loadedPingDownMs?.roundToInt()
        val up = result.loadedPingUpMs?.roundToInt()
        if (down != null || up != null) {
            val worst = maxOf(down ?: 0, up ?: 0)
            val bloatColor = when {
                worst - result.pingMs < 30 -> c.green
                worst - result.pingMs < 100 -> c.yellow
                else -> c.red
            }
            InfoRow("Ping en carga (bufferbloat)", "${down ?: "—"} / ${up ?: "—"} ms", valueColor = bloatColor)
        }
    }
}

@Composable
private fun ErrorContent(error: SpeedTestError, onRetry: () -> Unit, onBack: () -> Unit) {
    val c = Velo.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(40.dp))
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)).background(c.dangerBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (error == SpeedTestError.NO_INTERNET) R.drawable.ic_wifi_off else R.drawable.ic_warning),
                null, tint = c.red, modifier = Modifier.size(34.dp),
            )
        }
        Text(
            when (error) {
                SpeedTestError.NO_INTERNET -> "Sin conexión"
                SpeedTestError.TIMEOUT -> "Tiempo de espera agotado"
                SpeedTestError.SERVER_UNAVAILABLE -> "Servidor no disponible"
                SpeedTestError.RATE_LIMITED -> "Límite del servidor"
                SpeedTestError.UNKNOWN -> "Algo salió mal"
            },
            style = VeloType.title, color = c.text,
        )
        Text(error.message, style = VeloType.label.copy(fontSize = 14.sp), color = c.textMuted, textAlign = TextAlign.Center)
        VeloButton("Reintentar", onClick = onRetry, modifier = Modifier.fillMaxWidth(), icon = R.drawable.ic_refresh)
        TextButton(onClick = onBack) { Text("Volver", color = c.textMuted) }
    }
}

@Composable
private fun MobileDataDialog(estimateMb: Double, onConfirm: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val c = Velo.colors
    var dontShow by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Estás usando datos móviles") },
        text = {
            Column {
                Text(
                    "Una prueba completa puede consumir bastantes datos: unos ${estimateMb.roundToInt()} MB a 50 Mbps, " +
                        "y más si tu conexión es más rápida. ¿Quieres continuar?",
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clickable(role = Role.Checkbox) { dontShow = !dontShow },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = dontShow, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = c.cyan))
                    Spacer(Modifier.size(8.dp))
                    Text("No volver a mostrar")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(dontShow) }) { Text("Continuar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/**
 * Aviso compacto cuando el servidor limitó el tamaño de los bloques: dice cuánto falta para que
 * se levante (según su Retry-After) y se puede cerrar hasta que ese límite expire.
 */
@Composable
private fun LimitNote(limit: ServerLimitUi, onDismiss: () -> Unit) {
    val c = Velo.colors
    // Reloj que avanza cada 30 s para refrescar la cuenta atrás.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(limit.untilMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val remainingMs = limit.untilMs - now
    val chunkMb = (limit.chunkBytes / 1_000_000).coerceAtLeast(1)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.warnBg)
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_warning), null, tint = c.yellow, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (remainingMs > 0) "${limit.serverName} limita los bloques grandes · se levanta en ~${Fmt.duration(remainingMs)}"
                else "${limit.serverName} limitó los bloques grandes · ya debería haberse levantado",
                style = VeloType.caption.copy(fontWeight = FontWeight.SemiBold), color = c.text,
            )
            Text(
                "Se mide con bloques de $chunkMb MB; el resultado es válido. Para evitarlo, cambia de servidor en Ajustes.",
                style = VeloType.caption, color = c.textMuted,
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(44.dp)) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Cerrar aviso", tint = c.textMuted, modifier = Modifier.size(16.dp))
        }
    }
}

/** Estado de la antena Starlink al terminar: ayuda a explicar una prueba lenta. */
@Composable
private fun DishSummary(d: StarlinkStatus) {
    val c = Velo.colors
    val obstructed = d.currentlyObstructed || d.fractionObstructed > 0.005
    val lossy = d.popDropRate > 0.01
    VeloCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Text("Antena Starlink al terminar", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Spacer(Modifier.height(4.dp))
        InfoRow("Estado", if (d.isOnline) "Conectada" else "Sin servicio · ${d.outageCause}", valueColor = if (d.isOnline) c.green else c.red)
        InfoRow("Latencia a Starlink", d.popLatencyMs?.let { "${it.roundToInt()} ms" } ?: "—")
        InfoRow("Obstrucción", String.format(Locale.US, "%.1f %%", d.fractionObstructed * 100), valueColor = if (obstructed) c.yellow else c.textSoft)
        InfoRow("Pérdida a la red", String.format(Locale.US, "%.1f %%", d.popDropRate * 100), valueColor = if (lossy) c.yellow else c.textSoft)
        if (obstructed || lossy || !d.isOnline || d.alerts.isNotEmpty()) {
            Text(
                (listOfNotNull(
                    if (obstructed) "Hay obstrucciones: árboles o edificios pueden estar cortando la señal." else null,
                    if (lossy) "Se están perdiendo paquetes hacia Starlink." else null,
                ) + d.alerts).joinToString(" "),
                style = VeloType.caption, color = c.yellow, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
