package com.velonet.app.data.server

import com.velonet.app.domain.model.ServerMeta
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

/**
 * Abstracción del servidor de medición. El motor ([com.velonet.app.data.measurement.SpeedTestEngine])
 * solo conoce esta interfaz, así que agregar otro backend no toca la lógica de medición.
 *
 * Hay dos formas de transferir datos:
 * - HTTP por bloques (Cloudflare, LibreSpeed): [downloadRequest] / [uploadRequest].
 * - WebSocket (M-Lab NDT7, el servicio que usa la prueba de Google): [webSocketRequest] ≠ null.
 */
interface SpeedTestServer {
    val name: String

    /**
     * Resuelve el servidor concreto antes de medir (buscar el más cercano, pedir un token…).
     * Devuelve el servidor listo para usar; por defecto, él mismo.
     */
    suspend fun prepare(client: OkHttpClient): SpeedTestServer = this

    /** Petición mínima para medir latencia (cualquier respuesta < 500 cuenta como ida y vuelta). */
    fun pingRequest(): Request

    /** Petición que devuelve aproximadamente [bytes] bytes (modo HTTP). */
    fun downloadRequest(bytes: Long): Request

    /** Petición que envía [body] al servidor (modo HTTP). */
    fun uploadRequest(body: RequestBody): Request

    /** Si no es null, la fase se mide por WebSocket con esta petición (modo NDT7). */
    fun webSocketRequest(download: Boolean): Request? = null

    /** Máximo de conexiones en paralelo que admite el servidor (null = las de Ajustes). */
    val maxConnections: Int? get() = null

    /** Duración máxima de cada fase que admite el servidor (null = la de Ajustes). */
    val maxDurationSeconds: Int? get() = null

    /**
     * Tiempo que el servidor dice haber tardado en procesar la petición (cabecera Server-Timing),
     * para restarlo del ping. null si el servidor no lo informa.
     */
    fun serverProcessingMs(response: Response): Double? = null

    /** IP pública, ISP y ubicación del servidor. Nunca lanza: devuelve null si falla. */
    suspend fun fetchMeta(client: OkHttpClient): ServerMeta?
}
