package com.velonet.app.ui.starlink

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.velonet.app.R
import com.velonet.app.data.starlink.StarlinkClient
import com.velonet.app.data.starlink.StarlinkStatus
import com.velonet.app.ui.components.InfoRow
import com.velonet.app.ui.components.LiveLineChart
import com.velonet.app.ui.components.LiveSeries
import com.velonet.app.ui.components.MetricCard
import com.velonet.app.ui.components.SectionLabel
import com.velonet.app.ui.components.VeloCard
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType
import com.velonet.app.ui.util.Fmt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt

/** Estado de la pantalla: última lectura y gráficas de los últimos ~2 minutos. */
data class StarlinkUiState(
    val loading: Boolean = true,
    val status: StarlinkStatus? = null,
    val version: Int = 0,
)

@HiltViewModel
class StarlinkViewModel @Inject constructor(client: StarlinkClient) : ViewModel() {
    val latency = LiveSeries(120)
    val download = LiveSeries(120)
    val upload = LiveSeries(120)
    private var version = 0

    /** Lee la antena cada segundo solo mientras la pantalla está visible. */
    val state: StateFlow<StarlinkUiState> = client.poll(1_000).map { s ->
        if (s != null) {
            latency.add(s.popLatencyMs ?: 0.0)
            download.add(s.downlinkBps / 1e6)
            upload.add(s.uplinkBps / 1e6)
        }
        StarlinkUiState(loading = false, status = s, version = ++version)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(2_000), StarlinkUiState())
}

@Composable
fun StarlinkScreen(onBack: () -> Unit, viewModel: StarlinkViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val c = Velo.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_back), contentDescription = "Volver", tint = c.text,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onBack)
                    .padding(10.dp),
            )
            Spacer(Modifier.width(4.dp))
            Column {
                Text("Antena Starlink", style = VeloType.title.copy(fontSize = 20.sp), color = c.text)
                Text("Datos en vivo de tu antena (red local)", style = VeloType.caption, color = c.textMuted)
            }
        }

        val s = state.status
        when {
            state.loading -> Text("Buscando la antena en 192.168.100.1…", style = VeloType.label, color = c.textMuted)
            s == null -> NotReachable()
            else -> DishContent(s, viewModel, state.version)
        }

        Text(
            "Usa la interfaz local no oficial de la antena (la misma que lee la app de Starlink). " +
                "Puede dejar de funcionar si Starlink la cambia. El tráfico mostrado es el USO actual, no una prueba de velocidad.",
            style = VeloType.caption, color = c.textMuted,
        )
    }
}

@Composable
private fun DishContent(s: StarlinkStatus, vm: StarlinkViewModel, version: Int) {
    val c = Velo.colors
    val (label, color) = when {
        !s.isOnline -> "Sin servicio · ${s.outageCause}" to c.red
        s.currentlyObstructed -> "Conectada · obstruida ahora" to c.yellow
        else -> "Conectada" to c.green
    }
    VeloCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        }
        Text(
            "Encendida hace ${Fmt.duration(s.uptimeSeconds * 1000)}" + (s.countryCode?.let { " · $it" } ?: ""),
            style = VeloType.caption, color = c.textMuted, modifier = Modifier.padding(top = 2.dp),
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricCard("Latencia a Starlink", s.popLatencyMs?.roundToInt()?.toString() ?: "—", "ms", Modifier.weight(1f))
        MetricCard("Pérdida", pct(s.popDropRate), "%", Modifier.weight(1f))
        MetricCard("Obstrucción", pct(s.fractionObstructed), "%", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricCard("Bajada en uso", mbps(s.downlinkBps), "Mbps", Modifier.weight(1f))
        MetricCard("Subida en uso", mbps(s.uplinkBps), "Mbps", Modifier.weight(1f))
    }

    VeloCard(Modifier.fillMaxWidth()) {
        ChartTitle("Latencia a Starlink (últimos 2 min)", c.cyan)
        LiveLineChart(vm.latency, version, listOf(c.cyan, c.violet), maxX = 120, modifier = Modifier.fillMaxWidth().height(70.dp))
        Spacer(Modifier.height(12.dp))
        ChartTitle("Tráfico en uso · bajada", c.cyan)
        LiveLineChart(vm.download, version, c.downloadColors, maxX = 120, modifier = Modifier.fillMaxWidth().height(60.dp))
        Spacer(Modifier.height(12.dp))
        ChartTitle("Tráfico en uso · subida", c.green)
        LiveLineChart(vm.upload, version, c.uploadColors, maxX = 120, modifier = Modifier.fillMaxWidth().height(60.dp))
    }

    if (s.alerts.isNotEmpty()) {
        SectionLabel("Alertas de la antena")
        VeloCard(Modifier.fillMaxWidth(), background = c.warnBg, border = c.warnBg) {
            s.alerts.forEach { Text("• $it", fontSize = 13.sp, color = c.text) }
        }
    }

    SectionLabel("Detalles")
    VeloCard(Modifier.fillMaxWidth()) {
        InfoRow("Señal", if (s.snrAboveNoiseFloor) "Por encima del ruido" else "Débil", valueColor = if (s.snrAboveNoiseFloor) c.green else c.yellow)
        InfoRow("Satélites GPS", s.gpsSats?.toString() ?: "—")
        InfoRow("Ethernet", s.ethSpeedMbps?.let { "$it Mbps" } ?: "—", valueColor = if ((s.ethSpeedMbps ?: 1000) < 1000) c.yellow else c.textSoft)
        InfoRow(
            "Orientación",
            if (s.azimuthDeg != null && s.elevationDeg != null)
                String.format(Locale.US, "Azimut %.0f° · Elevación %.0f°", s.azimuthDeg, s.elevationDeg) else "—",
        )
        InfoRow("Hardware", s.hardwareVersion ?: "—")
        InfoRow("Software", s.softwareVersion ?: "—")
    }
}

@Composable
private fun ChartTitle(text: String, color: Color) {
    Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 10.dp, height = 3.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = VeloType.caption, color = Velo.colors.textMuted)
    }
}

@Composable
private fun NotReachable() {
    val c = Velo.colors
    VeloCard(Modifier.fillMaxWidth(), padding = 18.dp) {
        Text("No se encontró una antena Starlink", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Spacer(Modifier.height(6.dp))
        Text(
            "La antena solo responde dentro de la red de Starlink (192.168.100.1). Conéctate al WiFi del router " +
                "Starlink. Si usas tu propio router en modo bypass, asegúrate de que pueda llegar a esa dirección.",
            style = VeloType.label, color = c.textMuted,
        )
    }
}

private fun pct(fraction: Double): String {
    val p = fraction * 100
    return if (p == 0.0) "0" else if (p < 10) String.format(Locale.US, "%.1f", p) else p.roundToInt().toString()
}

private fun mbps(bps: Double): String {
    val m = bps / 1e6
    return if (m < 10) String.format(Locale.US, "%.1f", m) else m.roundToInt().toString()
}

/** Tarjeta compacta para la pestaña Monitor: muestra el estado actual y abre la pantalla completa. */
@Composable
fun StarlinkCard(status: StarlinkStatus?, onOpen: () -> Unit) {
    val c = Velo.colors
    VeloCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.downloadBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_satellite), null, tint = c.cyan, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Antena Starlink", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(
                    when {
                        status == null -> "Toca para buscar tu antena"
                        !status.isOnline -> "Sin servicio · ${status.outageCause}"
                        else -> "${status.popLatencyMs?.roundToInt() ?: "—"} ms a Starlink · " +
                            "obstrucción ${pct(status.fractionObstructed)} % · pérdida ${pct(status.popDropRate)} %"
                    },
                    style = VeloType.caption, color = if (status != null && !status.isOnline) c.red else c.textMuted,
                )
            }
            Text("›", fontSize = 22.sp, color = c.textMuted)
        }
    }
}
