package com.velonet.app.ui.compare

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.velonet.app.R
import com.velonet.app.data.export.PdfReport
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.report.ReportData
import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.domain.stats.Comparisons
import com.velonet.app.domain.stats.GroupStats
import com.velonet.app.ui.components.SectionLabel
import com.velonet.app.ui.components.VeloButton
import com.velonet.app.ui.components.VeloCard
import com.velonet.app.ui.theme.MonoFamily
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType
import com.velonet.app.ui.util.Fmt
import com.velonet.app.ui.util.sharePdf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

data class CompareUiState(
    val loaded: Boolean = false,
    val unit: SpeedUnit = SpeedUnit.MBPS,
    val networks: List<GroupStats> = emptyList(),
    val servers: List<GroupStats> = emptyList(),
    val hours: List<GroupStats> = emptyList(),
)

@HiltViewModel
class CompareViewModel @Inject constructor(
    private val history: HistoryRepository,
    private val settings: SettingsRepository,
    private val pdf: PdfReport,
) : ViewModel() {

    val state: StateFlow<CompareUiState> = combine(history.observeTests(), settings.settings) { tests, s ->
        CompareUiState(true, s.unit, Comparisons.byNetwork(tests), Comparisons.byServer(tests), Comparisons.byHour(tests))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CompareUiState())

    private val _reports = Channel<Uri>(Channel.BUFFERED)
    val reports: Flow<Uri> = _reports.receiveAsFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun createReport() = viewModelScope.launch {
        _message.value = null
        val now = System.currentTimeMillis()
        val from = now - REPORT_DAYS * 86_400_000L
        val data = ReportData.build(history.getAllTests(), history.observeAutomatic(from).first(), settings.settings.first(), from, now)
        if (data.tests.isEmpty() && data.outages.isEmpty()) {
            _message.value = "No hay pruebas de los últimos $REPORT_DAYS días para el informe."
            return@launch
        }
        try {
            _reports.send(pdf.export(data))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _message.value = "No se pudo crear el informe. Comprueba que haya espacio libre."
        }
    }

    companion object { const val REPORT_DAYS = 30 }
}

@Composable
fun CompareScreen(onBack: () -> Unit, viewModel: CompareViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val c = Velo.colors
    LaunchedEffect(Unit) { viewModel.reports.collect { sharePdf(context, it) } }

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
            Text("Comparar", style = VeloType.title.copy(fontSize = 20.sp), color = c.text)
        }

        if (state.loaded && state.networks.isEmpty()) {
            Text("Haz algunas pruebas para poder comparar redes, servidores y horas.", style = VeloType.label, color = c.textMuted)
        }
        GroupCard("Por red", state.networks, state.unit)
        GroupCard("Por servidor", state.servers, state.unit)
        GroupCard("Por hora del día", state.hours, state.unit)

        SectionLabel("Informe para tu proveedor")
        Text(
            "PDF de los últimos ${CompareViewModel.REPORT_DAYS} días con velocidades, caídas y comparación con tu plan " +
                "(configúralo en Ajustes). No incluye tu IP ni el nombre de tu WiFi.",
            style = VeloType.label, color = c.textMuted,
        )
        VeloButton("Crear informe PDF", onClick = { viewModel.createReport() }, modifier = Modifier.fillMaxWidth(), icon = R.drawable.ic_export)
        message?.let { Text(it, style = VeloType.caption, color = c.yellow) }
    }
}

@Composable
private fun GroupCard(title: String, groups: List<GroupStats>, unit: SpeedUnit) {
    if (groups.isEmpty()) return
    val c = Velo.colors
    SectionLabel(title)
    VeloCard(Modifier.fillMaxWidth()) {
        groups.forEach { g ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(g.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(
                        (if (g.count == 1) "1 prueba" else "${g.count} pruebas") + " · ${g.pingMs.roundToInt()} ms",
                        style = VeloType.caption, color = c.textMuted,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("↓ ${Fmt.speedText(g.downMbps, unit)}", fontFamily = MonoFamily, fontSize = 13.sp, color = c.cyan)
                    Text("↑ ${Fmt.speedText(g.upMbps, unit)}", fontFamily = MonoFamily, fontSize = 13.sp, color = c.green)
                }
            }
        }
    }
}
