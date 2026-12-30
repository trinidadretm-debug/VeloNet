package com.velonet.app.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velonet.app.R
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.stats.SpeedStats
import com.velonet.app.ui.components.ChartSeries
import com.velonet.app.ui.components.FilterPill
import com.velonet.app.ui.components.IconBadge
import com.velonet.app.ui.components.MultiLineChart
import com.velonet.app.ui.components.SectionLabel
import com.velonet.app.ui.components.VeloCard
import com.velonet.app.ui.theme.MonoFamily
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType
import com.velonet.app.ui.util.Fmt
import com.velonet.app.ui.util.shareCsv
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onOpenDetail: (Long) -> Unit, onOpenCompare: () -> Unit, viewModel: HistoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val c = Velo.colors
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var showRangePicker by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.exports.collect { uri -> shareCsv(context, uri) }
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.deleted.collectLatest { result ->
            val answer = snackbar.showSnackbar("Prueba borrada", actionLabel = "Deshacer", duration = SnackbarDuration.Long)
            if (answer == SnackbarResult.ActionPerformed) viewModel.restore(result)
        }
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize().background(c.background),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Historial", style = VeloType.title, color = c.text, modifier = Modifier.weight(1f))
                SquareIconButton(R.drawable.ic_compare, "Comparar e informe", enabled = true, onClick = onOpenCompare)
                Spacer(Modifier.width(8.dp))
                SquareIconButton(R.drawable.ic_delete, "Borrar todo", enabled = state.totalCount > 0) { confirmDeleteAll = true }
                Spacer(Modifier.width(8.dp))
                SquareIconButton(R.drawable.ic_export, "Exportar a CSV", enabled = state.items.isNotEmpty()) { viewModel.exportCsv() }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NetworkFilter.entries.forEach { f ->
                    FilterPill(f.label, state.networkFilter == f, onClick = { viewModel.setNetworkFilter(f) })
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val presets = listOf(DateRange.ALL, DateRange.lastDays(7), DateRange.lastDays(30))
                presets.forEach { r ->
                    FilterPill(r.label, state.range.label == r.label, onClick = { viewModel.setRange(r) })
                }
                val custom = state.range.label !in presets.map { it.label }
                FilterPill(if (custom) state.range.label else "Elegir fechas…", custom, onClick = { showRangePicker = true })
            }
        }

        if (state.items.isEmpty()) {
            item { EmptyHistory(hasAny = state.totalCount > 0) }
        } else {
            item { EvolutionCard(state.items, state.unit) }
            item { StatsRow(state) }
            item { SectionLabel("Pruebas (${state.items.size})", Modifier.padding(top = 4.dp)) }
            items(state.items, key = { it.id }) { r ->
                SwipeToDeleteRow(onDelete = { viewModel.delete(r) }) {
                    HistoryRow(r, state.unit, onClick = { onOpenDetail(r.id) })
                }
            }
            item { Text("Desliza una prueba hacia la izquierda para borrarla", style = VeloType.caption, color = c.textMuted) }
        }
    }

    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text("¿Borrar todo el historial?") },
            text = { Text("Se eliminarán las ${state.totalCount} pruebas guardadas y el registro de caídas. Esta acción no se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteAll(); confirmDeleteAll = false }) { Text("Borrar todo", color = c.red) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancelar") } },
        )
    }

    if (showRangePicker) {
        val pickerState = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { showRangePicker = false },
            confirmButton = {
                TextButton(
                    enabled = pickerState.selectedStartDateMillis != null,
                    onClick = {
                        val start = pickerState.selectedStartDateMillis!!
                        viewModel.setRange(DateRange.ofDays(start, pickerState.selectedEndDateMillis ?: start))
                        showRangePicker = false
                    },
                ) { Text("Aplicar") }
            },
            dismissButton = { TextButton(onClick = { showRangePicker = false }) { Text("Cancelar") } },
        ) {
            DateRangePicker(state = pickerState, modifier = Modifier.height(480.dp), title = { Text("Rango de fechas", Modifier.padding(16.dp)) })
        }
    }
}

@Composable
private fun SquareIconButton(icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Velo.colors
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.surfaceAlt)
            .border(1.dp, c.border, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = description, tint = if (enabled) c.textSoft else c.textDisabled, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun EvolutionCard(items: List<SpeedTestResult>, unit: SpeedUnit) {
    val c = Velo.colors
    // Cronológico y como máximo las últimas 30 pruebas para que la gráfica sea legible.
    val chrono = items.sortedBy { it.timestamp }.takeLast(30)
    VeloCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Evolución", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f))
            Legend("Descarga", c.cyan)
            Spacer(Modifier.width(12.dp))
            Legend("Subida", c.green)
        }
        MultiLineChart(
            series = listOf(
                ChartSeries(chrono.map { SpeedStats.convert(it.downloadMbps, unit) }, c.cyan),
                ChartSeries(chrono.map { SpeedStats.convert(it.uploadMbps, unit) }, c.green),
            ),
            xLabels = chrono.map { Fmt.shortDate(it.timestamp) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Legend(text: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 10.dp, height = 3.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(4.dp))
        Text(text, style = VeloType.caption, color = Velo.colors.textMuted)
    }
}

@Composable
private fun StatsRow(state: HistoryUiState) {
    val c = Velo.colors
    val down = state.download ?: return
    val up = state.upload ?: return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Promedio" to (down.avg to up.avg), "Máximo" to (down.max to up.max), "Mínimo" to (down.min to up.min)).forEach { (label, pair) ->
            VeloCard(Modifier.weight(1f), shape = RoundedCornerShape(14.dp), padding = 10.dp) {
                Text(label, style = VeloType.caption, color = c.textMuted)
                val (d, du) = Fmt.speed(pair.first, state.unit)
                val (u, _) = Fmt.speed(pair.second, state.unit)
                Text(d, style = VeloType.smallNumber, color = c.text)
                Text("$du ↓", style = VeloType.caption, color = c.textMuted)
                Text("$u ↑", style = VeloType.caption.copy(fontFamily = MonoFamily), color = c.green)
            }
        }
    }
}

@Composable
private fun HistoryRow(r: SpeedTestResult, unit: SpeedUnit, onClick: () -> Unit) {
    val c = Velo.colors
    VeloCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), padding = 12.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (r.connectionType == ConnectionType.MOBILE) IconBadge(R.drawable.ic_cellular, c.yellow, c.warnBg)
            else IconBadge(R.drawable.ic_wifi, c.cyan, c.downloadBg)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(Fmt.relative(r.timestamp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(
                    listOfNotNull(Fmt.networkLabel(r), r.carrier, "${r.pingMs.roundToInt()} ms", if (r.isAutomatic) "auto" else null).joinToString(" · "),
                    style = VeloType.caption, color = c.textMuted, maxLines = 1,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("↓ ${Fmt.speed(r.downloadMbps, unit).first}", fontFamily = MonoFamily, fontSize = 13.sp, color = c.cyan)
                Text("↑ ${Fmt.speed(r.uploadMbps, unit).first}", fontFamily = MonoFamily, fontSize = 13.sp, color = c.green)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDeleteRow(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val c = Velo.colors
    val dismissState = rememberSwipeToDismissBoxState()
    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) onDelete()
    }
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(c.dangerBg).padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Borrar", color = c.red, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(6.dp))
                    Icon(painterResource(R.drawable.ic_delete), null, tint = c.red, modifier = Modifier.size(18.dp))
                }
            }
        },
    ) { content() }
}

@Composable
private fun EmptyHistory(hasAny: Boolean) {
    val c = Velo.colors
    VeloCard(Modifier.fillMaxWidth().padding(top = 24.dp), padding = 24.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_nav_history), null, tint = c.textMuted, modifier = Modifier.size(36.dp))
            Spacer(Modifier.height(10.dp))
            Text(if (hasAny) "Ninguna prueba coincide con el filtro" else "Aún no hay pruebas guardadas", color = c.text, fontWeight = FontWeight.SemiBold)
            Text(
                if (hasAny) "Prueba con otro tipo de red o rango de fechas." else "Haz tu primera prueba en la pestaña Prueba.",
                style = VeloType.label, color = c.textMuted,
            )
        }
    }
}
