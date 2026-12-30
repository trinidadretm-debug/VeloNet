package com.velonet.app.data.repository

import com.velonet.app.data.local.TestResultDao
import com.velonet.app.data.local.toDomain
import com.velonet.app.data.local.toEntity
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.repository.HistoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HistoryRepositoryImpl @Inject constructor(
    private val dao: TestResultDao,
) : HistoryRepository {
    override fun observeTests(): Flow<List<SpeedTestResult>> = 
        dao.observeOk().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeAutomatic(since: Long): Flow<List<SpeedTestResult>> =
        dao.observeAutomatic(since).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeById(id: Long): Flow<SpeedTestResult?> = dao.observeById(id).map { it?.toDomain() }

    override suspend fun save(result: SpeedTestResult): Long = dao.insert(result.toEntity())

    override suspend fun delete(id: Long) = dao.delete(id)

    override suspend fun deleteAll() = dao.deleteAll()

    override suspend fun deleteOlderThan(timestamp: Long): Int = dao.deleteOlderThan(timestamp)

    override suspend fun getAllTests(): List<SpeedTestResult> = dao.getOk().map { it.toDomain() }
}
