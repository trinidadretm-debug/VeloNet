package com.velonet.app.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.ServerType
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.model.ThemeMode
import com.velonet.app.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    private object Keys {
        val UNIT = stringPreferencesKey("unit")
        val DURATION = intPreferencesKey("duration")
        val CONNECTIONS = intPreferencesKey("connections")
        val SERVER = stringPreferencesKey("server")
        val LIBRE_URL = stringPreferencesKey("librespeed_url")
        val LIBRE_PUBLIC_ID = intPreferencesKey("librespeed_public_id")
        val MLAB_CONSENT = booleanPreferencesKey("mlab_consent")
        val PLAN_DOWN = intPreferencesKey("plan_down")
        val PLAN_UP = intPreferencesKey("plan_up")
        val RETENTION = intPreferencesKey("retention_days")
        val THEME = stringPreferencesKey("theme")
        val WARN_MOBILE = booleanPreferencesKey("warn_mobile")
        val MONITOR = booleanPreferencesKey("monitor_enabled")
        val MONITOR_INTERVAL = intPreferencesKey("monitor_interval")
        val MONITOR_WIFI = booleanPreferencesKey("monitor_wifi_only")
        val ALERT = booleanPreferencesKey("alert_enabled")
        val ALERT_THRESHOLD = intPreferencesKey("alert_threshold")
    }

    private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
        this?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default

    override val settings: Flow<AppSettings> = dataStore.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { p ->
            val d = AppSettings()
            AppSettings(
                unit = p[Keys.UNIT].toEnum(d.unit),
                durationSeconds = p[Keys.DURATION] ?: d.durationSeconds,
                connections = p[Keys.CONNECTIONS] ?: d.connections,
                serverType = p[Keys.SERVER].toEnum(d.serverType),
                libreSpeedUrl = p[Keys.LIBRE_URL] ?: d.libreSpeedUrl,
                libreSpeedPublicId = p[Keys.LIBRE_PUBLIC_ID] ?: d.libreSpeedPublicId,
                mlabConsent = p[Keys.MLAB_CONSENT] ?: d.mlabConsent,
                planDownMbps = p[Keys.PLAN_DOWN] ?: d.planDownMbps,
                planUpMbps = p[Keys.PLAN_UP] ?: d.planUpMbps,
                retentionDays = p[Keys.RETENTION] ?: d.retentionDays,
                themeMode = p[Keys.THEME].toEnum(d.themeMode),
                warnMobileData = p[Keys.WARN_MOBILE] ?: d.warnMobileData,
                monitorEnabled = p[Keys.MONITOR] ?: d.monitorEnabled,
                monitorIntervalMinutes = p[Keys.MONITOR_INTERVAL] ?: d.monitorIntervalMinutes,
                monitorWifiOnly = p[Keys.MONITOR_WIFI] ?: d.monitorWifiOnly,
                alertEnabled = p[Keys.ALERT] ?: d.alertEnabled,
                alertThresholdMbps = p[Keys.ALERT_THRESHOLD] ?: d.alertThresholdMbps,
            )
        }

    override suspend fun setUnit(unit: SpeedUnit) { dataStore.edit { it[Keys.UNIT] = unit.name } }
    override suspend fun setDuration(seconds: Int) { dataStore.edit { it[Keys.DURATION] = seconds } }
    override suspend fun setConnections(count: Int) {
        dataStore.edit { it[Keys.CONNECTIONS] = count.coerceIn(AppSettings.MIN_CONNECTIONS, AppSettings.MAX_CONNECTIONS) }
    }
    override suspend fun setServerType(type: ServerType) { dataStore.edit { it[Keys.SERVER] = type.name } }
    override suspend fun setLibreSpeedUrl(url: String) { dataStore.edit { it[Keys.LIBRE_URL] = url.trim() } }
    override suspend fun setLibreSpeedPublicId(id: Int) { dataStore.edit { it[Keys.LIBRE_PUBLIC_ID] = id } }
    override suspend fun setMlabConsent(accepted: Boolean) { dataStore.edit { it[Keys.MLAB_CONSENT] = accepted } }
    override suspend fun setPlan(downMbps: Int, upMbps: Int) {
        dataStore.edit {
            it[Keys.PLAN_DOWN] = downMbps.coerceIn(0, 100_000)
            it[Keys.PLAN_UP] = upMbps.coerceIn(0, 100_000)
        }
    }
    override suspend fun setRetentionDays(days: Int) { dataStore.edit { it[Keys.RETENTION] = days.coerceAtLeast(0) } }
    override suspend fun setThemeMode(mode: ThemeMode) { dataStore.edit { it[Keys.THEME] = mode.name } }
    override suspend fun setWarnMobileData(warn: Boolean) { dataStore.edit { it[Keys.WARN_MOBILE] = warn } }
    override suspend fun setMonitorEnabled(enabled: Boolean) { dataStore.edit { it[Keys.MONITOR] = enabled } }
    override suspend fun setMonitorInterval(minutes: Int) { dataStore.edit { it[Keys.MONITOR_INTERVAL] = minutes } }
    override suspend fun setMonitorWifiOnly(wifiOnly: Boolean) { dataStore.edit { it[Keys.MONITOR_WIFI] = wifiOnly } }
    override suspend fun setAlertEnabled(enabled: Boolean) { dataStore.edit { it[Keys.ALERT] = enabled } }
    override suspend fun setAlertThreshold(mbps: Int) { dataStore.edit { it[Keys.ALERT_THRESHOLD] = mbps.coerceIn(1, 10_000) } }
}
