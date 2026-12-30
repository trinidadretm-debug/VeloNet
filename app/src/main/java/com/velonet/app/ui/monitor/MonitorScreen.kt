package com.velonet.app.ui.monitor

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.velonet.app.R
import com.velonet.app.data.starlink.StarlinkClient
import com.velonet.app.data.starlink.StarlinkStatus
import com.velonet.app.data.worker.MonitorScheduler
import com.velonet.app.ui.starlink.StarlinkCard
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.TestStatus
import com.velonet.app.domain.monitor.HourState
import com.velonet.app.domain.monitor.OutageCalculator
import com.velonet.app.domain.monitor.OutagePeriod
import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.NetworkInfoRepository
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.domain.stats.SpeedStats
import com.velonet.app.ui.components.IconBadge
import com.velonet.app.ui.components.SectionLabel
import com.velonet.app.ui.components.SegmentedControl
import com.velonet.app.ui.components.ToggleRow
import com.velonet.app.ui.components.VeloButton
import com.velonet.app.ui.components.VeloCard
import com.velonet.app.ui.theme.MonoFamily
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType
import com.velonet.app.ui.util.Fmt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

data class MonitorUiState(
    val settings: AppSettings = AppSettings(),
    val nextRun: Long? = null,
    val timeline: List<HourState> = List(24) { HourState.NO_DATA },
    val uptime: Double? = null,
    val outages: List<OutagePeriod> = emptyList(),
    val slowTests: List<SpeedTestResult> = emptyList(),
    val lastAuto: SpeedTestResult? = null,
    /** Bytes que gastaron las pruebas automáticas de los últimos 7 días. */
    val bytesLastWeek: Long = 0,
    val starlink: StarlinkStatus? = null,
)

@HiltViewModel
class MonitorViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    historyRepository: HistoryRepository,
    private val scheduler: MonitorScheduler,
    starlinkClient: StarlinkClient,
    private val networkInfo: NetworkInfoRepository,
) : ViewModel() {

    private val since = System.currentTimeMillis() - 7 * 86_400_000L

    val state: StateFlow<MonitorUiState> = combine(
        settingsRepository.settings, historyRepository.observeAutomatic(since), scheduler.nextRun(),
        starlinkClient.poll(5_000), // antena Starlink (si existe), cada 5 s mientras se ve Monitor
    ) { settings, auto, next, dish ->
        val now = System.currentTimeMillis()
        val last24 = auto.filter { it.timestamp >= now - 86_400_000L }
        MonitorUiState(
            settings = settings,
            nextRun = next,
            timeline = OutageCalculator.hourlyTimeline(auto, now, settings.alertThresholdMbps.toDouble()),
            uptime = OutageCalculator.uptimePercent(last24),
            outages = OutageCalculator.outages(
                auto, now, OutageCalculator.maxGapMs(settings.monitorIntervalMinutes), monitoring = settings.monitorEnabled,
            ),
            slowTests = auto.filter { it.status == TestStatus.OK && it.downloadMbps < settings.alertThresholdMbps }.take(5),
            lastAuto = auto.firstOrNull(),
            bytesLastWeek = auto.sumOf { it.bytesUsed },
            starlink = dish,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonitorUiState())

    /** Aplica un cambio de ajustes y reprograma WorkManager con la configuración nueva. */
    private fun change(block: suspend SettingsRepository.() -> Unit) = viewModelScope.launch {
        settingsRepository.block()
        scheduler.apply(settingsRepository.settings.first())
    }

    fun setEnabled(v: Boolean) = change { setMonitorEnabled(v) }
    fun setInterval(min: Int) = change { setMonitorInterval(min) }
    fun setWifiOnly(v: Boolean) = change { setMonitorWifiOnly(v) }
    fun setAlertEnabled(v: Boolean) = change { setAlertEnabled(v) }
    fun setThreshold(mbps: Int) = change { setAlertThreshold(mbps) }

    val runningNow: StateFlow<Boolean> = scheduler.runningNow().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _notice = MutableStateFlow<String?>(null)
    /** Motivo por el que "Probar ahora" no puede ejecutarse (null = ninguno). */
    val notice: StateFlow<String?> = _notice

    fun runNow() = viewModelScope.launch {
        val blocked = settingsRepository.settings.first().monitorWifiOnly && networkInfo.current().type == ConnectionType.MOBILE
        _notice.value = if (blocked) "Estás usando datos móviles y \"Solo con WiFi\" está activo. Desactívalo o conéctate a una red WiFi." else null
        if (!blocked) scheduler.runNow()
    }
}

@Composable
fun MonitorScreen(onOpenStarlink: () -> Unit = {}, viewModel: MonitorViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val runningNow by viewModel.runningNow.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val c = Velo.colors
    val s = state.settings
    var editThreshold by remember { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.setAlertEnabled(granted)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text("Monitor automático", style = VeloType.title, color = c.text)
            Text("Pruebas en segundo plano y registro de caídas", style = VeloType.label, color = c.textMuted)
        }

        StarlinkCard(state.starlink, onOpen = onOpenStarlink)

        VeloCard(Modifier.fillMaxWidth()) {
            ToggleRow(
                "Monitoreo activo", s.monitorEnabled, viewModel::setEnabled,
                subtitle = when {
                    !s.monitorEnabled -> "Apagado"
                    state.nextRun != null -> "Próxima prueba en " + Fmt.duration((state.nextRun!! - System.currentTimeMillis()).coerceAtLeast(60_000))
                    else -> "Programado"
                },
            )
            Spacer(Modifier.height(10.dp))
            Text("Frecuencia", style = VeloType.label, color = c.textMuted, modifier = Modifier.padding(bottom = 6.dp))
            SegmentedControl(
                options = AppSettings.MONITOR_INTERVALS, selected = s.monitorIntervalMinutes,
                label = { if (it < 60) "$it min" else "${it / 60} h" }, onSelect = viewModel::setInterval,
            )
            Spacer(Modifier.height(6.dp))
            ToggleRow("Solo con WiFi", s.monitorWifiOnly, viewModel::setWifiOnly, subtitle = "No gasta datos móviles")
            ToggleRow(
                "Avisar si baja de ${s.alertThresholdMbps} Mbps", s.alertEnabled,
                onCheckedChange = { on ->
                    if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else viewModel.setAlertEnabled(on)
                },
                subtitle = "Notificación al teléfono",
            )
            TextButton(onClick = { editThreshold = true }) { Text("Cambiar umbral (${s.alertThresholdMbps} Mbps)", color = c.cyan) }
            Text(
                "Modo ligero: máximo ≈ 50 MB por prueba, es decir, hasta ${Fmt.megabytes(SpeedStats.monitorMonthlyMaxBytes(s.monitorIntervalMinutes))} " +
                    "al mes con esta frecuencia. Gastado en los últimos 7 días: ${Fmt.megabytes(state.bytesLastWeek)}.",
                style = VeloType.caption, color = c.textMuted,
            )
            if (!s.monitorWifiOnly) {
                Text("También puede gastar tus datos móviles.", style = VeloType.caption, color = c.yellow)
            }
        }

        VeloCard(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Últimas 24 horas", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f))
                state.uptime?.let { up ->
                    Text("${up.roundToInt()} % en línea", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (up >= 95) c.green else c.yellow)
                }
            }
            Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                state.timeline.forEach { h ->
                    val color = when (h) {
                        HourState.OK -> c.green
                        HourState.SLOW -> c.yellow
                        HourState.OFFLINE -> c.red
                        HourState.NO_DATA -> c.border
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(color))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("−24 h", "−18 h", "−12 h", "−6 h", "Ahora").forEach { Text(it, fontSize = 10.sp, color = c.textMuted) }
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LegendDot("Normal", c.green); LegendDot("Lenta", c.yellow); LegendDot("Sin conexión", c.red); LegendDot("Sin datos", c.border)
            }
        }

        SectionLabel("Caídas registradas")
        if (state.outages.isEmpty() && state.slowTests.isEmpty()) {
            Text(
                if (s.monitorEnabled) "Sin caídas en los últimos 7 días." else "Activa el monitoreo para registrar caídas.",
                style = VeloType.label, color = c.textMuted,
            )
        }
        state.outages.forEach { o -> OutageRow(o) }
        state.slowTests.forEach { r ->
            VeloCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), padding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(R.drawable.ic_warning, c.yellow, c.warnBg)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Velocidad baja · ${SpeedStats.formatNumber(r.downloadMbps)} Mbps", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                        Text(Fmt.relative(r.timestamp), style = VeloType.caption, color = c.textMuted)
                    }
                }
            }
        }

        VeloButton(
            if (runningNow) "Probando…" else "Probar ahora (modo ligero)",
            onClick = { if (!runningNow) viewModel.runNow() }, modifier = Modifier.fillMaxWidth(),
            background = c.surfaceAlt, content = c.text, border = c.border, icon = R.drawable.ic_refresh,
        )
        notice?.let { Text(it, style = VeloType.caption, color = c.yellow) }
        state.lastAuto?.let {
            Text(
                "Última prueba automática: ${Fmt.relative(it.timestamp)}" +
                    when (it.status) {
                        TestStatus.OK -> " · ↓ ${SpeedStats.formatNumber(it.downloadMbps)} Mbps"
                        TestStatus.NO_CONNECTION -> " · sin conexión"
                        TestStatus.ERROR -> " · había internet, pero falló el servidor de medición"
                    },
                style = VeloType.caption, color = c.textMuted,
            )
        }
    }

    if (editThreshold) {
        var text by remember { mutableStateOf(s.alertThresholdMbps.toString()) }
        AlertDialog(
            onDismissRequest = { editThreshold = false },
            title = { Text("Umbral de aviso") },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { v -> text = v.filter { it.isDigit() }.take(5) },
                    label = { Text("Mbps de descarga") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    text.toIntOrNull()?.takeIf { it > 0 }?.let(viewModel::setThreshold)
                    editThreshold = false
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { editThreshold = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun LegendDot(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(5.dp))
        Text(text, fontSize = 11.sp, color = Velo.colors.textMuted)
    }
}

@Composable
private fun OutageRow(o: OutagePeriod) {
    val c = Velo.colors
    val now = System.currentTimeMillis()
    VeloCard(Modifier.fillMaxWidth(), background = c.dangerBg, border = c.dangerBorder, shape = RoundedCornerShape(14.dp), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(R.drawable.ic_wifi_off, c.red, c.red.copy(alpha = 0.12f))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (o.end == null) "Sin conexión (en curso)" else "Sin conexión", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(
                    Fmt.relative(o.start) + " – " + (o.end?.let { Fmt.time(it) } ?: "ahora"),
                    style = VeloType.caption, color = c.textMuted,
                )
            }
            Text(Fmt.duration(o.durationMs(now)), fontFamily = MonoFamily, fontSize = 13.sp, color = c.red)
        }
    }
}
