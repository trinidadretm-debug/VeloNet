package com.velonet.app.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.TestStatus
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/** Fila del historial. Las muestras de las gráficas se guardan como texto compacto. */
@Entity(tableName = "test_results", indices = [Index("timestamp")])
data class TestResultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val status: String,
    val downloadMbps: Double,
    val uploadMbps: Double,
    val pingMs: Double,
    val jitterMs: Double,
    val lossPercent: Double,
    val loadedPingDownMs: Double?,
    val loadedPingUpMs: Double?,
    val connectionType: String,
    val wifiName: String?,
    val carrier: String?,
    val mobileGeneration: String?,
    val serverName: String,
    val serverLocation: String?,
    val publicIp: String?,
    val isp: String?,
    val bytesUsed: Long,
    val isAutomatic: Boolean,
    val downloadSamples: String,
    val uploadSamples: String,
    val errorMessage: String?,
)

/** Codifica listas de Mbps como "12.3,45.6,…" (una prueba de 20 s ≈ 200 valores). */
object SampleCodec {
    fun encode(values: List<Double>): String =
        values.joinToString(",") { String.format(Locale.US, "%.2f", it) }

    fun decode(text: String): List<Double> =
        if (text.isBlank()) emptyList() else text.split(',').mapNotNull { it.trim().toDoubleOrNull() }
}

fun TestResultEntity.toDomain() = SpeedTestResult(
    id = id,
    timestamp = timestamp,
    status = runCatching { TestStatus.valueOf(status) }.getOrDefault(TestStatus.ERROR),
    downloadMbps = downloadMbps,
    uploadMbps = uploadMbps,
    pingMs = pingMs,
    jitterMs = jitterMs,
    lossPercent = lossPercent,
    loadedPingDownMs = loadedPingDownMs,
    loadedPingUpMs = loadedPingUpMs,
    connectionType = runCatching { ConnectionType.valueOf(connectionType) }.getOrDefault(ConnectionType.OTHER),
    wifiName = wifiName,
    carrier = carrier,
    mobileGeneration = mobileGeneration,
    serverName = serverName,
    serverLocation = serverLocation,
    publicIp = publicIp,
    isp = isp,
    bytesUsed = bytesUsed,
    isAutomatic = isAutomatic,
    downloadSamples = SampleCodec.decode(downloadSamples),
    uploadSamples = SampleCodec.decode(uploadSamples),
    errorMessage = errorMessage,
)

fun SpeedTestResult.toEntity() = TestResultEntity(
    id = id,
    timestamp = timestamp,
    status = status.name,
    downloadMbps = downloadMbps,
    uploadMbps = uploadMbps,
    pingMs = pingMs,
    jitterMs = jitterMs,
    lossPercent = lossPercent,
    loadedPingDownMs = loadedPingDownMs,
    loadedPingUpMs = loadedPingUpMs,
    connectionType = connectionType.name,
    wifiName = wifiName,
    carrier = carrier,
    mobileGeneration = mobileGeneration,
    serverName = serverName,
    serverLocation = serverLocation,
    publicIp = publicIp,
    isp = isp,
    bytesUsed = bytesUsed,
    isAutomatic = isAutomatic,
    downloadSamples = SampleCodec.encode(downloadSamples),
    uploadSamples = SampleCodec.encode(uploadSamples),
    errorMessage = errorMessage,
)

@Dao
interface TestResultDao {
    @Query("SELECT * FROM test_results WHERE status = 'OK' ORDER BY timestamp DESC")
    fun observeOk(): Flow<List<TestResultEntity>>

    @Query("SELECT * FROM test_results WHERE status = 'OK' ORDER BY timestamp DESC")
    suspend fun getOk(): List<TestResultEntity>

    @Query("SELECT * FROM test_results WHERE isAutomatic = 1 AND timestamp >= :since ORDER BY timestamp DESC")
    fun observeAutomatic(since: Long): Flow<List<TestResultEntity>>

    @Query("SELECT * FROM test_results WHERE id = :id")
    fun observeById(id: Long): Flow<TestResultEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TestResultEntity): Long

    @Query("DELETE FROM test_results WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM test_results WHERE timestamp < :timestamp")
    suspend fun deleteOlderThan(timestamp: Long): Int

    @Query("DELETE FROM test_results")
    suspend fun deleteAll()
}

@Database(entities = [TestResultEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun testResultDao(): TestResultDao
}
