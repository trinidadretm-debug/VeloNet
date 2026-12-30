package com.velonet.app.ui.test

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velonet.app.data.measurement.ResultFactory
import com.velonet.app.data.measurement.SpeedTestEngine
import com.velonet.app.data.measurement.SpeedTestEvent
import com.velonet.app.data.server.ServerProvider
import com.velonet.app.data.starlink.StarlinkClient
import com.velonet.app.data.starlink.StarlinkStatus
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.NetworkInfo
import com.velonet.app.domain.model.ServerMeta
import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestException
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.TestConfig
import com.velonet.app.domain.model.TestPhase
import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.NetworkInfoRepository
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.ui.components.LiveSeries
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class TestStatusUi { IDLE, RUNNING, FINISHED, ERROR }

data class TestUiState(
    val status: TestStatusUi = TestStatusUi.IDLE,
    val phase: TestPhase = TestPhase.IDLE,
    val settings: AppSettings = AppSettings(),
    val network: NetworkInfo = NetworkInfo(com.velonet.app.domain.model.ConnectionType.OTHER),
    val meta: ServerMeta? = null,
    val serverName: String = "Cloudflare",
    /** Valor que muestra el velocímetro ahora mismo. */
    val pingMs: Double? = null,
    val jitterMs: Double? = null,
    val lossPercent: Double? = null,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val loadedPingDownMs: Double? = null,
    val loadedPingUpMs: Double? = null,
    val result: SpeedTestResult? = null,
    val error: SpeedTestError? = null,
    val showMobileWarning: Boolean = false,
    val hasLocationPermission: Boolean = false,
    /** Límite de bloques que impuso el servidor en esta prueba (null = ninguno). */
    val limit: ServerLimitUi? = null,
    /** El usuario cerró el aviso: no se vuelve a mostrar mientras dure ese mismo límite. */
    val limitDismissedUntil: Long = 0,
    /** Estado de la antena Starlink justo al terminar la prueba (null si no hay antena). */
    val dish: StarlinkStatus? = null,
) {
    val showLimit: Boolean get() = limit != null && limit.untilMs > limitDismissedUntil
}

/**
 * Estado de alta frecuencia (10 veces por segundo). Va en un flujo aparte para que solo se
 * recompongan la aguja, la cifra, el reloj y la gráfica, no la pantalla entera.
 */
data class LiveState(
    val gaugeMbps: Double = 0.0,
    val elapsedMs: Long = 0,
    val durationMs: Long = 12_000,
    val livePingMs: Double? = null,
    /** Cambia con cada muestra añadida a [TestViewModel.liveSeries]. */
    val version: Int = 0,
)

data class ServerLimitUi(val serverName: String, val chunkBytes: Long, val untilMs: Long)

@HiltViewModel
class TestViewModel @Inject constructor(
    private val engine: SpeedTestEngine,
    private val serverProvider: ServerProvider,
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    private val networkInfoRepository: NetworkInfoRepository,
    private val starlinkClient: StarlinkClient,
) : ViewModel() {

    private val _state = MutableStateFlow(TestUiState())
    val state: StateFlow<TestUiState> = _state.asStateFlow()

    private val _live = MutableStateFlow(LiveState())
    val live: StateFlow<LiveState> = _live.asStateFlow()

    /** Muestras de la gráfica en vivo (búfer fijo, sin copias). */
    val liveSeries = LiveSeries()

    private var job: Job? = null

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s ->
                _state.update { it.copy(settings = s, serverName = serverProvider.serverFor(s).name) }
            }
        }
        viewModelScope.launch {
            networkInfoRepository.networkInfo.collect { n -> _state.update { it.copy(network = n) } }
        }
        refreshNetwork()
    }

    /** Tras conceder permisos, vuelve a leer la red (para mostrar el nombre WiFi). */
    fun refreshNetwork() {
        _state.update {
            it.copy(network = networkInfoRepository.current(), hasLocationPermission = networkInfoRepository.hasLocationPermission())
        }
    }

    fun onStartClicked() {
        if (job?.isActive == true) return
        val s = _state.value
        val network = networkInfoRepository.current()
        if (network.type == ConnectionType.NONE) {
            _state.update { it.copy(status = TestStatusUi.ERROR, error = SpeedTestError.NO_INTERNET, network = network) }
            return
        }
        if (network.type == ConnectionType.MOBILE && s.settings.warnMobileData) {
            _state.update { it.copy(showMobileWarning = true) }
            return
        }
        start()
    }

    fun onMobileWarningConfirmed(dontShowAgain: Boolean) {
        _state.update { it.copy(showMobileWarning = false) }
        if (dontShowAgain) viewModelScope.launch { settingsRepository.setWarnMobileData(false) }
        start()
    }

    /** Cierra el aviso del límite hasta que ese límite expire. */
    fun dismissLimit() = _state.update { s -> s.copy(limitDismissedUntil = s.limit?.untilMs ?: 0) }

    fun onMobileWarningDismissed() = _state.update { it.copy(showMobileWarning = false) }

    /** "Detener": cancela el job; el motor cierra todas las conexiones en sus bloques finally. */
    fun stop() {
        job?.cancel()
        job = null
        _state.update { reset(it).copy(status = TestStatusUi.IDLE) }
    }

    fun backToIdle() = _state.update { reset(it).copy(status = TestStatusUi.IDLE) }

    private fun resetLive(durationMs: Long = _live.value.durationMs) {
        liveSeries.clear()
        _live.value = LiveState(durationMs = durationMs, version = _live.value.version + 1)
    }

    private fun reset(s: TestUiState) = s.also { resetLive() }.copy(
        phase = TestPhase.IDLE, pingMs = null, jitterMs = null, lossPercent = null,
        downloadMbps = null, uploadMbps = null, loadedPingDownMs = null, loadedPingUpMs = null,
        result = null, error = null, limit = null, dish = null,
    )

    private fun start() {
        job?.cancel()
        job = viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            val server = serverProvider.serverFor(settings)
            val network = networkInfoRepository.current()
            val config = TestConfig(connections = settings.connections, durationSeconds = settings.durationSeconds)
            resetLive(settings.durationSeconds * 1000L)
            _state.update {
                reset(it).copy(
                    status = TestStatusUi.RUNNING, phase = TestPhase.META, network = network,
                    serverName = server.name,
                )
            }
            try {
                engine.run(server, config).collect { event -> onEvent(event, network, server.name) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpeedTestException) {
                _state.update { it.copy(status = TestStatusUi.ERROR, error = e.error) }
            } catch (e: Exception) {
                _state.update { it.copy(status = TestStatusUi.ERROR, error = SpeedTestError.UNKNOWN) }
            }
        }
    }

    /** Reduce cada evento del motor al estado de la UI. */
    private suspend fun onEvent(event: SpeedTestEvent, network: NetworkInfo, serverName: String) {
        when (event) {
            is SpeedTestEvent.PhaseChanged -> {
                if (event.phase == TestPhase.DOWNLOAD || event.phase == TestPhase.UPLOAD) liveSeries.clear()
                _live.update {
                    it.copy(
                        gaugeMbps = if (event.phase == TestPhase.UPLOAD) 0.0 else it.gaugeMbps,
                        elapsedMs = 0, version = it.version + 1,
                    )
                }
                _state.update { it.copy(phase = event.phase) }
            }
            is SpeedTestEvent.MetaLoaded -> _state.update { it.copy(meta = event.meta, serverName = event.meta.serverName) }
            is SpeedTestEvent.PingSample -> _live.update { it.copy(livePingMs = event.ms) }
            is SpeedTestEvent.PingDone -> _state.update {
                it.copy(pingMs = event.result.pingMs, jitterMs = event.result.jitterMs, lossPercent = event.result.lossPercent)
            }
            is SpeedTestEvent.SpeedSample -> {
                liveSeries.add(event.mbps)
                _live.update {
                    it.copy(gaugeMbps = event.mbps, elapsedMs = event.elapsedMs, durationMs = event.durationMs, version = it.version + 1)
                }
            }
            is SpeedTestEvent.LoadedPing -> _state.update {
                if (event.phase == TestPhase.DOWNLOAD) it.copy(loadedPingDownMs = event.ms) else it.copy(loadedPingUpMs = event.ms)
            }
            is SpeedTestEvent.TransferDone -> _state.update {
                _live.update { l -> l.copy(gaugeMbps = event.result.mbps) }
                val limit = event.result.limitedChunkBytes?.let { cap ->
                    ServerLimitUi(it.serverName, cap, event.result.limitedUntilMs ?: (System.currentTimeMillis() + 600_000))
                } ?: it.limit
                if (event.phase == TestPhase.DOWNLOAD) {
                    it.copy(downloadMbps = event.result.mbps, loadedPingDownMs = event.result.loadedPingMs, limit = limit)
                } else {
                    it.copy(uploadMbps = event.result.mbps, loadedPingUpMs = event.result.loadedPingMs, limit = limit)
                }
            }
            is SpeedTestEvent.Completed -> {
                val result = ResultFactory.fromCompleted(event, network, serverName, isAutomatic = false)
                val id = historyRepository.save(result)
                _state.update { it.copy(status = TestStatusUi.FINISHED, phase = TestPhase.DONE, result = result.copy(id = id)) }
                // Si hay una antena Starlink en la red, se guarda su estado para explicar el resultado.
                viewModelScope.launch {
                    starlinkClient.status()?.let { d -> _state.update { it.copy(dish = d) } }
                }
            }
        }
    }
}
