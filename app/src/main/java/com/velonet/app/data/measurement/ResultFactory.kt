package com.velonet.app.data.measurement

import com.velonet.app.domain.model.NetworkInfo
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.TestStatus

/** Construye el registro del historial a partir del evento final del motor. */
object ResultFactory {
    fun fromCompleted(
        completed: SpeedTestEvent.Completed,
        network: NetworkInfo,
        serverName: String,
        isAutomatic: Boolean,
        timestamp: Long = System.currentTimeMillis(),
    ) = SpeedTestResult(
        timestamp = timestamp,
        status = TestStatus.OK,
        downloadMbps = completed.download.mbps,
        uploadMbps = completed.upload.mbps,
        pingMs = completed.ping.pingMs,
        jitterMs = completed.ping.jitterMs,
        lossPercent = completed.ping.lossPercent,
        loadedPingDownMs = completed.download.loadedPingMs,
        loadedPingUpMs = completed.upload.loadedPingMs,
        connectionType = network.type,
        wifiName = network.wifiName,
        carrier = network.carrier ?: completed.meta?.isp,
        mobileGeneration = network.mobileGeneration,
        serverName = completed.meta?.serverName ?: serverName,
        serverLocation = completed.meta?.locationLabel,
        publicIp = completed.meta?.ip,
        isp = completed.meta?.isp,
        bytesUsed = completed.bytesUsed,
        isAutomatic = isAutomatic,
        downloadSamples = completed.download.samples,
        uploadSamples = completed.upload.samples,
    )

    /** Registro de caída: la prueba automática no pudo conectarse. */
    fun outage(network: NetworkInfo, message: String, timestamp: Long = System.currentTimeMillis()) = SpeedTestResult(
        timestamp = timestamp,
        status = TestStatus.NO_CONNECTION,
        connectionType = network.type,
        wifiName = network.wifiName,
        carrier = network.carrier,
        isAutomatic = true,
        errorMessage = message,
    )

    /** La prueba automática falló pero SÍ había internet: no cuenta como caída. */
    fun serverError(network: NetworkInfo, message: String) = outage(network, message).copy(status = TestStatus.ERROR)
}
