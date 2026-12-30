package com.velonet.app.data.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.velonet.app.MainActivity
import com.velonet.app.R
import com.velonet.app.data.measurement.ResultFactory
import com.velonet.app.data.measurement.SpeedTestEngine
import com.velonet.app.data.measurement.SpeedTestEvent
import com.velonet.app.data.repository.HistoryCleaner
import com.velonet.app.data.server.ServerProvider
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestException
import com.velonet.app.domain.model.TestConfig
import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.NetworkInfoRepository
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.domain.stats.SpeedStats
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Prueba automática periódica (modo ligero). No exige red como restricción a propósito:
 * si se ejecuta sin conexión registra la caída como "Sin conexión".
 */
@HiltWorker
class MonitorWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val engine: SpeedTestEngine,
    private val serverProvider: ServerProvider,
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    private val networkInfoRepository: NetworkInfoRepository,
    private val notifier: AlertNotifier,
    private val probe: InternetProbe,
    private val cleaner: HistoryCleaner,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = settingsRepository.settings.first()
        // "Probar ahora" funciona aunque el monitoreo periódico esté apagado.
        val forced = inputData.getBoolean(KEY_FORCED, false)
        if (!settings.monitorEnabled && !forced) return Result.success()

        cleaner.clean()

        // Android le quitó la red a la app (reposo, ahorro de batería o de datos): no es una caída.
        if (networkInfoRepository.isBlockedBySystem()) return Result.success()

        var network = networkInfoRepository.current()
        if (network.type == ConnectionType.NONE) {
            // Puede ser un cambio de red momentáneo: se confirma antes de registrar la caída.
            val online = probe.hasInternet()
            network = networkInfoRepository.current()
            if (!online || network.type == ConnectionType.NONE) {
                if (!online && !networkInfoRepository.isBlockedBySystem()) {
                    historyRepository.save(ResultFactory.outage(network, SpeedTestError.NO_INTERNET.message))
                }
                return Result.success()
            }
        }
        // "Solo en WiFi": con datos móviles no se gasta nada, simplemente se omite.
        if (settings.monitorWifiOnly && network.type == ConnectionType.MOBILE) return Result.success()

        val server = serverProvider.serverFor(settings)
        return try {
            val completed = engine.run(server, TestConfig.light())
                .filterIsInstance<SpeedTestEvent.Completed>()
                .last()
            val result = ResultFactory.fromCompleted(completed, network, server.name, isAutomatic = true)
            historyRepository.save(result)
            if (settings.alertEnabled && result.downloadMbps < settings.alertThresholdMbps) {
                notifier.notifySlow(result.downloadMbps, settings.alertThresholdMbps)
            }
            Result.success()
        } catch (e: SpeedTestException) {
            // Que falle el servidor de medición no significa que no haya internet: se comprueba aparte.
            val online = e.error == SpeedTestError.RATE_LIMITED || probe.hasInternet()
            val now = networkInfoRepository.current()
            if (online) {
                historyRepository.save(ResultFactory.serverError(now, e.error.message))
            } else if (!networkInfoRepository.isBlockedBySystem()) {
                historyRepository.save(ResultFactory.outage(now, SpeedTestError.NO_INTERNET.message))
            }
            Result.success()
        }
    }

    companion object {
        const val KEY_FORCED = "forced"
    }
}

/** Programa o cancela el trabajo periódico según los Ajustes. */
@Singleton
class MonitorScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun apply(settings: AppSettings) {
        val wm = WorkManager.getInstance(context)
        if (!settings.monitorEnabled) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<MonitorWorker>(
            settings.monitorIntervalMinutes.toLong().coerceAtLeast(15), TimeUnit.MINUTES,
        ).addTag(WORK_NAME).build()
        // UPDATE conserva el horario si solo cambia la configuración.
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Próxima ejecución programada (null si el monitor está apagado). */
    fun nextRun(): Flow<Long?> = WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkFlow(WORK_NAME)
        .map { infos -> infos.firstOrNull { !it.state.isFinished }?.nextScheduleTimeMillis?.takeIf { it < Long.MAX_VALUE } }

    /** Lanza una prueba automática ahora mismo (útil para comprobar el monitor). */
    fun runNow() {
        WorkManager.getInstance(context).enqueueUniqueWork(
            NOW_WORK_NAME, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<MonitorWorker>().setInputData(workDataOf(MonitorWorker.KEY_FORCED to true)).build(),
        )
    }

    /** true mientras la prueba de [runNow] está pendiente o en curso. */
    fun runningNow(): Flow<Boolean> = WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkFlow(NOW_WORK_NAME)
        .map { infos -> infos.any { !it.state.isFinished } }

    companion object {
        const val WORK_NAME = "velonet_monitor"
        private const val NOW_WORK_NAME = "$WORK_NAME-now"
    }
}

/** Notificación cuando la velocidad cae por debajo del umbral configurado. */
@Singleton
class AlertNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Alertas de velocidad", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Avisos del monitor automático cuando la velocidad baja del umbral"
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun notifySlow(mbps: Double, threshold: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val intent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_monitor)
            .setContentTitle("Velocidad baja detectada")
            .setContentText("Descarga de ${SpeedStats.formatNumber(mbps)} Mbps, por debajo de $threshold Mbps")
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        const val CHANNEL_ID = "speed_alerts"
        const val NOTIFICATION_ID = 1001
    }
}
