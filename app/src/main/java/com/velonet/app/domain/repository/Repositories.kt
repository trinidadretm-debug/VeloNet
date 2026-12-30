package com.velonet.app.domain.repository

import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.NetworkInfo
import com.velonet.app.domain.model.ServerType
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow

interface HistoryRepository {
    /** Pruebas exitosas (manuales y automáticas), más recientes primero. */
    fun observeTests(): Flow<List<SpeedTestResult>>

    /** Pruebas automáticas (incluidas las fallidas) desde [since]. */
    fun observeAutomatic(since: Long): Flow<List<SpeedTestResult>>

    fun observeById(id: Long): Flow<SpeedTestResult?>
    suspend fun save(result: SpeedTestResult): Long
    suspend fun delete(id: Long)
    suspend fun deleteAll()

    /** Borra las pruebas anteriores a [timestamp] y devuelve cuántas eran. */
    suspend fun deleteOlderThan(timestamp: Long): Int
    suspend fun getAllTests(): List<SpeedTestResult>
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setUnit(unit: SpeedUnit)
    suspend fun setDuration(seconds: Int)
    suspend fun setConnections(count: Int)
    suspend fun setServerType(type: ServerType)
    suspend fun setLibreSpeedUrl(url: String)
    suspend fun setLibreSpeedPublicId(id: Int)
    suspend fun setMlabConsent(accepted: Boolean)
    suspend fun setPlan(downMbps: Int, upMbps: Int)
    suspend fun setRetentionDays(days: Int)
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setWarnMobileData(warn: Boolean)
    suspend fun setMonitorEnabled(enabled: Boolean)
    suspend fun setMonitorInterval(minutes: Int)
    suspend fun setMonitorWifiOnly(wifiOnly: Boolean)
    suspend fun setAlertEnabled(enabled: Boolean)
    suspend fun setAlertThreshold(mbps: Int)
}

interface NetworkInfoRepository {
    /** Cambios de red en vivo (WiFi ↔ datos, sin conexión…). */
    val networkInfo: Flow<NetworkInfo>
    fun current(): NetworkInfo

    /** true si hay red pero Android se la bloquea a la app (reposo, ahorro de batería o de datos). */
    fun isBlockedBySystem(): Boolean
    fun hasLocationPermission(): Boolean
    fun hasPhoneStatePermission(): Boolean
}
