package com.velonet.app.ui.history

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velonet.app.data.export.CsvExporter
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import javax.inject.Inject

enum class NetworkFilter(val label: String) { ALL("Todas"), WIFI("WiFi"), MOBILE("Datos móviles") }

/** Rango de fechas del filtro. [start]/[end] en milisegundos; null = sin límite. */
data class DateRange(val label: String, val start: Long?, val end: Long?) {
    companion object {
        val ALL = DateRange("Todo", null, null)
        fun lastDays(days: Int, now: Long = System.currentTimeMillis()) =
            DateRange("$days días", now - days * 86_400_000L, null)

        /**
         * Rango del selector de fechas, que devuelve la medianoche UTC de cada día elegido. Se convierte
         * a días completos en la zona [zone] del teléfono (si no, el filtro queda corrido varias horas).
         */
        fun ofDays(startUtcMs: Long, endUtcMs: Long, zone: ZoneId = ZoneId.systemDefault()): DateRange {
            val first = Instant.ofEpochMilli(startUtcMs).atZone(ZoneOffset.UTC).toLocalDate()
            val last = Instant.ofEpochMilli(endUtcMs).atZone(ZoneOffset.UTC).toLocalDate()
            fun label(d: LocalDate) = "${d.dayOfMonth}/${d.monthValue}"
            return DateRange(
                label = if (first == last) label(first) else "${label(first)} – ${label(last)}",
                start = first.atStartOfDay(zone).toInstant().toEpochMilli(),
                end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1,
            )
        }
    }
}

data class Stats(val avg: Double, val max: Double, val min: Double)

data class HistoryUiState(
    val items: List<SpeedTestResult> = emptyList(),
    val networkFilter: NetworkFilter = NetworkFilter.ALL,
    val range: DateRange = DateRange.ALL,
    val download: Stats? = null,
    val upload: Stats? = null,
    val unit: SpeedUnit = SpeedUnit.MBPS,
    val totalCount: Int = 0,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    settingsRepository: SettingsRepository,
    private val csvExporter: CsvExporter,
) : ViewModel() {

    private val networkFilter = MutableStateFlow(NetworkFilter.ALL)
    private val range = MutableStateFlow(DateRange.ALL)

    private val _exports = Channel<Uri>(Channel.BUFFERED)
    /** Uri del CSV listo para compartir (evento de una sola vez). */
    val exports: Flow<Uri> = _exports.receiveAsFlow()

    val state: StateFlow<HistoryUiState> = combine(
        historyRepository.observeTests(), networkFilter, range, settingsRepository.settings,
    ) { all, net, rng, settings ->
        val filtered = filter(all, net, rng)
        HistoryUiState(
            items = filtered,
            networkFilter = net,
            range = rng,
            download = stats(filtered.map { it.downloadMbps }),
            upload = stats(filtered.map { it.uploadMbps }),
            unit = settings.unit,
            totalCount = all.size,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUiState())

    fun setNetworkFilter(f: NetworkFilter) { networkFilter.value = f }
    fun setRange(r: DateRange) { range.value = r }

    private val _deleted = Channel<SpeedTestResult>(Channel.BUFFERED)
    /** Prueba recién borrada, para ofrecer "Deshacer". */
    val deleted: Flow<SpeedTestResult> = _deleted.receiveAsFlow()

    fun delete(result: SpeedTestResult) = viewModelScope.launch {
        historyRepository.delete(result.id)
        _deleted.send(result)
    }

    /** La recupera con un id nuevo: con el mismo, la fila reaparecería ya deslizada y se borraría otra vez. */
    fun restore(result: SpeedTestResult) = viewModelScope.launch { historyRepository.save(result.copy(id = 0)) }
    fun deleteAll() = viewModelScope.launch { historyRepository.deleteAll() }

    fun exportCsv() = viewModelScope.launch {
        val items = state.value.items
        _exports.send(csvExporter.export(items))
    }

    companion object {
        fun filter(all: List<SpeedTestResult>, net: NetworkFilter, rng: DateRange): List<SpeedTestResult> = all.filter { r ->
            val netOk = when (net) {
                NetworkFilter.ALL -> true
                NetworkFilter.WIFI -> r.connectionType == ConnectionType.WIFI
                NetworkFilter.MOBILE -> r.connectionType == ConnectionType.MOBILE
            }
            netOk && (rng.start == null || r.timestamp >= rng.start) && (rng.end == null || r.timestamp <= rng.end)
        }

        fun stats(values: List<Double>): Stats? =
            if (values.isEmpty()) null else Stats(values.average(), values.max(), values.min())
    }
}
