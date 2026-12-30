package com.velonet.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.velonet.app.R
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.domain.rating.ConnectionRater
import com.velonet.app.ui.components.InfoRow
import com.velonet.app.ui.components.LineChart
import com.velonet.app.ui.components.VeloButton
import com.velonet.app.ui.components.VeloCard
import com.velonet.app.ui.test.PlanCard
import com.velonet.app.ui.test.QualityCard
import com.velonet.app.ui.test.ResultCards
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType
import com.velonet.app.ui.util.Fmt
import com.velonet.app.ui.util.shareResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt

data class DetailUiState(val result: SpeedTestResult? = null, val settings: AppSettings = AppSettings(), val loaded: Boolean = false)

@HiltViewModel
class DetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val historyRepository: HistoryRepository,
    settingsRepository: SettingsRepository,
) : ViewModel() {
    private val id: Long = savedStateHandle.get<Long>("id") ?: 0L

    val state: StateFlow<DetailUiState> = combine(historyRepository.observeById(id), settingsRepository.settings) { r, s ->
        DetailUiState(r, s, loaded = true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    fun delete(onDone: () -> Unit) = viewModelScope.launch {
        historyRepository.delete(id)
        onDone()
    }
}

@Composable
fun DetailScreen(onBack: () -> Unit, viewModel: DetailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val c = Velo.colors
    val context = LocalContext.current
    val unit = state.settings.unit
    var confirmDelete by remember { mutableStateOf(false) }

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
            Text("Detalle de la prueba", style = VeloType.title.copy(fontSize = 20.sp), color = c.text)
        }

        val r = state.result
        if (r == null) {
            if (state.loaded) Text("Esta prueba ya no existe.", color = c.textMuted)
            return@Column
        }

        Text(
            Fmt.relative(r.timestamp) + if (r.isAutomatic) " · prueba automática" else "",
            style = VeloType.label, color = c.textMuted,
        )
        ResultCards(r, unit)
        PlanCard(r, state.settings)

        VeloCard(Modifier.fillMaxWidth()) {
            Text("Descarga (en el tiempo)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Spacer(Modifier.height(8.dp))
            LineChart(r.downloadSamples, c.downloadColors, Modifier.fillMaxWidth().height(90.dp), description = "Gráfica de descarga")
            Spacer(Modifier.height(14.dp))
            Text("Subida (en el tiempo)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Spacer(Modifier.height(8.dp))
            LineChart(r.uploadSamples, c.uploadColors, Modifier.fillMaxWidth().height(90.dp), description = "Gráfica de subida")
        }

        QualityCard(ConnectionRater.rate(r.downloadMbps, r.uploadMbps, r.pingMs, r.jitterMs, r.lossPercent), r)

        VeloCard(Modifier.fillMaxWidth()) {
            InfoRow("Descarga", Fmt.speedText(r.downloadMbps, unit), mono = true)
            InfoRow("Subida", Fmt.speedText(r.uploadMbps, unit), mono = true)
            InfoRow("Ping", "${String.format(Locale.US, "%.1f", r.pingMs)} ms", mono = true)
            InfoRow("Jitter", "${String.format(Locale.US, "%.1f", r.jitterMs)} ms", mono = true)
            InfoRow("Pérdida de paquetes", "${String.format(Locale.US, "%.1f", r.lossPercent)} %", mono = true)
            InfoRow("Ping en descarga", r.loadedPingDownMs?.let { "${it.roundToInt()} ms" } ?: "—", mono = true)
            InfoRow("Ping en subida", r.loadedPingUpMs?.let { "${it.roundToInt()} ms" } ?: "—", mono = true)
            InfoRow("Red", Fmt.networkLabel(r) + (r.wifiName?.let { " · $it" } ?: ""))
            InfoRow("Operador / ISP", r.carrier ?: r.isp ?: "—")
            InfoRow("Servidor", r.serverName + (r.serverLocation?.let { " · $it" } ?: ""))
            InfoRow("IP pública", r.publicIp ?: "—", mono = true)
            InfoRow("Datos usados", "≈ ${Fmt.megabytes(r.bytesUsed)}")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VeloButton("Compartir", onClick = { shareResult(context, r, unit) }, modifier = Modifier.weight(1f), icon = R.drawable.ic_share)
            VeloButton(
                "Borrar", onClick = { confirmDelete = true }, modifier = Modifier.weight(1f),
                background = c.dangerBg, content = c.red, border = c.dangerBorder, icon = R.drawable.ic_delete,
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Borrar esta prueba?") },
            text = { Text("Esta acción no se puede deshacer.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete(onBack) }) { Text("Borrar", color = c.red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}
