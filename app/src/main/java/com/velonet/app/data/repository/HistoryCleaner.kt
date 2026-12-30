package com.velonet.app.data.repository

import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Borra las pruebas más antiguas que el plazo elegido en Ajustes (por defecto no borra nada). */
@Singleton
class HistoryCleaner @Inject constructor(
    private val settings: SettingsRepository,
    private val history: HistoryRepository,
) {
    suspend fun clean(now: Long = System.currentTimeMillis()): Int {
        val days = settings.settings.first().retentionDays
        return if (days <= 0) 0 else history.deleteOlderThan(now - days * 86_400_000L)
    }
}
