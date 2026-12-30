package com.velonet.app.data.starlink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Estado de la antena Starlink, leído de su API local (no oficial) en 192.168.100.1.
 * Los valores de tráfico son el uso ACTUAL de la antena, no una prueba de velocidad.
 */
data class StarlinkStatus(
    val hardwareVersion: String?,
    val softwareVersion: String?,
    val countryCode: String?,
    val uptimeSeconds: Long,
    /** Latencia de la antena al punto de presencia (PoP) de Starlink. */
    val popLatencyMs: Double?,
    /** Fracción (0..1) de pings al PoP que se perdieron. */
    val popDropRate: Double,
    val downlinkBps: Double,
    val uplinkBps: Double,
    /** Fracción (0..1) del cielo útil que está obstruida. */
    val fractionObstructed: Double,
    val currentlyObstructed: Boolean,
    val gpsSats: Int?,
    val ethSpeedMbps: Int?,
    val snrAboveNoiseFloor: Boolean,
    val azimuthDeg: Double?,
    val elevationDeg: Double?,
    /** Alertas activas, ya traducidas. */
    val alerts: List<String>,
    /** Causa de la caída en curso, si la antena está sin servicio. */
    val outageCause: String?,
) {
    val isOnline: Boolean get() = outageCause == null
}

/**
 * Lector mínimo de protobuf (sin librerías): solo lo necesario para la respuesta de la antena.
 * Los números de campo coinciden con los protos de la antena documentados por la comunidad
 * (proyecto starlink-grpc-tools) y se comprobaron contra una antena real (rev4, software 2026.11).
 */
object StarlinkProto {

    /** Request { get_status (campo 1004) = {} } → etiqueta (1004 << 3 | 2) en varint + longitud 0. */
    val GET_STATUS_REQUEST = byteArrayOf(0xE2.toByte(), 0x3E, 0x00)

    /** Marco gRPC-Web: 1 byte de indicador (0 = datos) + 4 bytes de longitud big-endian + mensaje. */
    fun frame(message: ByteArray): ByteArray {
        val n = message.size
        return byteArrayOf(0, (n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + message
    }

    /** Extrae el primer marco de datos de una respuesta gRPC-Web; null si no hay o el estado es error. */
    fun unframe(body: ByteArray): ByteArray? {
        var i = 0
        var data: ByteArray? = null
        while (i + 5 <= body.size) {
            val flag = body[i].toInt() and 0xFF
            val len = ((body[i + 1].toInt() and 0xFF) shl 24) or ((body[i + 2].toInt() and 0xFF) shl 16) or
                ((body[i + 3].toInt() and 0xFF) shl 8) or (body[i + 4].toInt() and 0xFF)
            val start = i + 5
            if (start + len > body.size) break
            val payload = body.copyOfRange(start, start + len)
            if (flag and 0x80 == 0) {
                if (data == null) data = payload
            } else {
                // Marco de "trailers": "grpc-status: 0" significa éxito.
                val trailers = payload.decodeToString()
                val status = Regex("grpc-status:\\s*(\\d+)").find(trailers)?.groupValues?.get(1)
                if (status != null && status != "0") return null
            }
            i = start + len
        }
        return data
    }

    /** Un campo leído: número, tipo de cable y valor en crudo. */
    private class Field(val number: Int, val wireType: Int, val varint: Long = 0, val bytes: ByteArray? = null, val fixed32: Int = 0)

    private fun readVarint(b: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var i = start
        while (i < b.size) {
            val c = b[i++].toInt() and 0xFF
            result = result or ((c and 0x7F).toLong() shl shift)
            if (c and 0x80 == 0) return result to i
            shift += 7
            if (shift > 63) break
        }
        throw IllegalArgumentException("varint truncado")
    }

    private fun fields(b: ByteArray): List<Field> {
        val out = ArrayList<Field>()
        var i = 0
        while (i < b.size) {
            val (key, afterKey) = readVarint(b, i)
            i = afterKey
            val number = (key ushr 3).toInt()
            when (val wt = (key and 7).toInt()) {
                0 -> { val (v, n) = readVarint(b, i); i = n; out += Field(number, wt, varint = v) }
                1 -> { i += 8; out += Field(number, wt) }
                2 -> {
                    val (len, n) = readVarint(b, i)
                    val end = n + len.toInt()
                    require(end <= b.size) { "campo truncado" }
                    out += Field(number, wt, bytes = b.copyOfRange(n, end))
                    i = end
                }
                5 -> {
                    require(i + 4 <= b.size) { "fixed32 truncado" }
                    val v = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
                        ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
                    i += 4
                    out += Field(number, wt, fixed32 = v)
                }
                else -> throw IllegalArgumentException("tipo de cable $wt no soportado")
            }
        }
        return out
    }

    private fun List<Field>.msg(n: Int): List<Field>? = firstOrNull { it.number == n && it.wireType == 2 }?.bytes?.let { fields(it) }
    private fun List<Field>.str(n: Int): String? = firstOrNull { it.number == n && it.wireType == 2 }?.bytes?.decodeToString()?.ifBlank { null }
    private fun List<Field>.long(n: Int): Long? = firstOrNull { it.number == n && it.wireType == 0 }?.varint
    private fun List<Field>.bool(n: Int): Boolean = (long(n) ?: 0L) != 0L
    private fun List<Field>.float(n: Int): Double? =
        firstOrNull { it.number == n && it.wireType == 5 }?.let { java.lang.Float.intBitsToFloat(it.fixed32).toDouble() }?.takeUnless { it.isNaN() }

    /** Response { dish_get_status (campo 2004) } → [StarlinkStatus]; null si la respuesta no es de una antena. */
    fun parseStatusResponse(message: ByteArray): StarlinkStatus? = runCatching {
        val status = fields(message).msg(2004) ?: return null
        val info = status.msg(1).orEmpty()
        val state = status.msg(2).orEmpty()
        val obstruction = status.msg(1004).orEmpty()
        val gps = status.msg(1015)
        val alerts = status.msg(1005).orEmpty().filter { it.wireType == 0 && it.varint != 0L }.map { alertName(it.number) }
        val outage = status.msg(1014)
        StarlinkStatus(
            hardwareVersion = info.str(2),
            softwareVersion = info.str(3),
            countryCode = info.str(4),
            uptimeSeconds = state.long(1) ?: 0,
            popLatencyMs = status.float(1009),
            popDropRate = status.float(1003) ?: 0.0,     // proto3 omite los ceros: ausente = 0 %
            downlinkBps = status.float(1007) ?: 0.0,
            uplinkBps = status.float(1008) ?: 0.0,
            fractionObstructed = obstruction.float(1) ?: 0.0,
            currentlyObstructed = obstruction.bool(5),
            gpsSats = gps?.long(2)?.toInt(),
            ethSpeedMbps = status.long(1016)?.toInt(),
            snrAboveNoiseFloor = status.bool(1018),
            azimuthDeg = status.float(1011),
            elevationDeg = status.float(1012),
            alerts = alerts,
            outageCause = outage?.let { outageName((it.long(1) ?: 0).toInt()) },
        )
    }.getOrNull()

    fun alertName(field: Int): String = when (field) {
        1 -> "Motores atascados"
        2 -> "Apagado por temperatura"
        3 -> "Rendimiento reducido por temperatura"
        4 -> "Ubicación inesperada"
        5 -> "El mástil no está vertical"
        6 -> "Ethernet lenta (revisa el cable)"
        7 -> "En itinerancia (roaming)"
        8 -> "Actualización pendiente de instalar"
        9 -> "Derritiendo nieve (calefacción activa)"
        10 -> "Fuente de alimentación limitada por temperatura"
        else -> "Alerta de la antena #$field"
    }

    fun outageName(cause: Int): String = when (cause) {
        1 -> "Arrancando"
        2 -> "Antena guardada (stow)"
        3 -> "Apagado por temperatura"
        4 -> "Sin programación de satélites"
        5 -> "Sin satélites disponibles"
        6 -> "Obstruida"
        7 -> "Sin enlace de bajada"
        8 -> "Sin respuesta de la red"
        9 -> "Motores en movimiento"
        10 -> "Prueba de cable"
        11 -> "En reposo (ahorro de energía)"
        else -> "Sin servicio"
    }
}

/** Cliente de la API local de la antena (gRPC-Web en el puerto 9201, sin cifrar, solo en la LAN). */
@Singleton
class StarlinkClient @Inject constructor() {

    private val http = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** Estado actual de la antena, o null si no hay una antena Starlink alcanzable. */
    suspend fun status(): StarlinkStatus? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(URL)
                .header("X-Grpc-Web", "1")
                .post(StarlinkProto.frame(StarlinkProto.GET_STATUS_REQUEST).toRequestBody(GRPC_WEB))
                .build()
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val message = StarlinkProto.unframe(resp.body?.bytes() ?: return@use null) ?: return@use null
                StarlinkProto.parseStatusResponse(message)
            }
        }.getOrNull()
    }

    /** Sondeo periódico mientras alguien lo observe. */
    fun poll(intervalMs: Long): Flow<StarlinkStatus?> = flow {
        while (true) {
            emit(status())
            delay(intervalMs)
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        const val URL = "http://192.168.100.1:9201/SpaceX.API.Device.Device/Handle"
        private val GRPC_WEB = "application/grpc-web+proto".toMediaType()
    }
}
