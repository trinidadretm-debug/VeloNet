package com.velonet.app.data.measurement

import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestException
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

/**
 * Registra las llamadas HTTP en curso para poder cancelarlas todas de golpe.
 * Las lecturas bloqueantes de OkHttp no reaccionan a la cancelación de corrutinas,
 * así que "Detener" debe cerrar los sockets explícitamente con [Call.cancel].
 */
class CallTracker {
    private val calls = ConcurrentHashMap.newKeySet<Call>()

    fun track(call: Call): Call = call.also { calls += it }
    fun untrack(call: Call) { calls -= call }

    fun cancelAll() {
        calls.forEach { it.cancel() }
        calls.clear()
    }
}

/**
 * Error HTTP con su código, para distinguir un servidor caído (5xx) de otros fallos.
 * [retryAfterSeconds]: cabecera Retry-After de un 429, si el servidor la envía.
 */
class HttpStatusException(val code: Int, val retryAfterSeconds: Long? = null) : IOException("HTTP $code")

/**
 * Cuerpo de subida que cuenta los bytes REALMENTE escritos en el sink (socket),
 * en bloques de 64 KB, en lugar de suponer que todo el bloque se envió.
 * [payload] es un arreglo aleatorio pequeño (1 MB) generado una sola vez: un cuerpo de [length]
 * bytes (hasta 25 MB) lo recorre en bucle, así no hace falta tener 25 MB en memoria.
 *
 * @param shouldStop si devuelve true se aborta la escritura (fin del tiempo o "Detener").
 */
class CountingRequestBody(
    private val payload: ByteArray,
    private val length: Int,
    private val counter: AtomicLong,
    private val shouldStop: () -> Boolean,
) : RequestBody() {

    override fun contentType(): MediaType = OCTET

    override fun contentLength(): Long = length.toLong()

    /** Un solo intento: si OkHttp reintentara, contaríamos dos veces los mismos bytes. */
    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        var offset = 0
        while (offset < length) {
            if (shouldStop()) throw IOException("Fin de la fase de subida")
            val start = offset % payload.size
            val n = minOf(CHUNK, length - offset, payload.size - start)
            sink.write(payload, start, n)
            // Al escribir en un BufferedSink, okio vacía los segmentos completos al socket,
            // así que contar aquí refleja lo que ya salió hacia la red.
            counter.addAndGet(n.toLong())
            offset += n
        }
        sink.flush()
    }

    companion object {
        const val CHUNK = 64 * 1024
        private val OCTET = "application/octet-stream".toMediaType()
    }
}

/** Traduce excepciones de red a errores con mensaje en español. */
object ErrorMapper {
    fun map(t: Throwable): SpeedTestException = when (t) {
        is SpeedTestException -> t
        is UnknownHostException, is NoRouteToHostException -> SpeedTestException(SpeedTestError.NO_INTERNET, t)
        is SocketTimeoutException -> SpeedTestException(SpeedTestError.TIMEOUT, t)
        is InterruptedIOException ->
            if (t.message?.contains("timeout", ignoreCase = true) == true) SpeedTestException(SpeedTestError.TIMEOUT, t)
            else SpeedTestException(SpeedTestError.UNKNOWN, t)
        is HttpStatusException, is ConnectException, is SSLException -> SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE, t)
        is IOException -> SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE, t)
        else -> SpeedTestException(SpeedTestError.UNKNOWN, t)
    }
}
