package com.velonet.app.data.server

import com.velonet.app.domain.model.ServerMeta
import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONObject

/**
 * M-Lab NDT7 (Measurement Lab): el servicio abierto que usa la prueba de velocidad de Google.
 * Antes de medir hay que pedir al "locate" el servidor más cercano, que devuelve URLs WebSocket
 * con un token de acceso temporal: por eso esta clase solo sabe [prepare]; el servidor concreto
 * es [Ndt7Server].
 *
 * API: https://www.measurementlab.net/develop/ndt7/
 */
class MlabServer : SpeedTestServer {
    override val name = "Google · M-Lab"

    override suspend fun prepare(client: OkHttpClient): SpeedTestServer = withContext(Dispatchers.IO) {
        val body = try {
            client.newCall(Request.Builder().url(LOCATE_URL).build()).execute().use { resp ->
                if (resp.code == 204 || resp.code == 503) throw SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE)
                if (!resp.isSuccessful) throw com.velonet.app.data.measurement.HttpStatusException(resp.code)
                resp.body?.string().orEmpty()
            }
        } catch (e: SpeedTestException) {
            throw e
        }
        parseLocate(body) ?: throw SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE)
    }

    private fun unprepared(): Nothing = error("Llama a prepare() antes de medir con M-Lab")
    override fun pingRequest(): Request = unprepared()
    override fun downloadRequest(bytes: Long): Request = unprepared()
    override fun uploadRequest(body: RequestBody): Request = unprepared()
    override suspend fun fetchMeta(client: OkHttpClient): ServerMeta? = null

    companion object {
        const val LOCATE_URL = "https://locate.measurementlab.net/v2/nearest/ndt/ndt7"

        /** Toma el primer resultado (el más cercano) del JSON de locate v2. */
        fun parseLocate(json: String): Ndt7Server? = runCatching {
            val first = JSONObject(json).getJSONArray("results").getJSONObject(0)
            val urls = first.getJSONObject("urls")
            val location = first.optJSONObject("location")
            Ndt7Server(
                machine = first.optString("machine"),
                downloadUrl = urls.getString("wss:///ndt/v7/download"),
                uploadUrl = urls.getString("wss:///ndt/v7/upload"),
                city = location?.optString("city")?.ifBlank { null },
                country = location?.optString("country")?.ifBlank { null },
            )
        }.getOrNull()
    }
}

/** Servidor NDT7 ya localizado, con sus URLs firmadas. */
class Ndt7Server(
    val machine: String,
    private val downloadUrl: String,
    private val uploadUrl: String,
    private val city: String?,
    private val country: String?,
) : SpeedTestServer {
    override val name = "Google · M-Lab"

    /** "mlab3-mia05…" → "MIA". */
    private val site: String? = Regex("mlab\\d+-([a-z]{3})\\d+").find(machine)?.groupValues?.get(1)?.uppercase()

    // HttpUrl no acepta "wss://": se cambia el esquema a mano antes de parsear.
    private val httpsBase: String = "https://" + downloadUrl.replaceFirst(Regex("^wss?://"), "https://").toHttpUrl().host

    /**
     * Ping: un GET sin token a /ndt/v7/download responde 401 al instante. Por la conexión ya abierta
     * es un viaje de ida y vuelta limpio, igual que __down?bytes=0 en Cloudflare.
     */
    override fun pingRequest(): Request = Request.Builder().url("$httpsBase/ndt/v7/download").get().build()

    override fun downloadRequest(bytes: Long): Request = error("NDT7 mide por WebSocket")
    override fun uploadRequest(body: RequestBody): Request = error("NDT7 mide por WebSocket")

    override fun webSocketRequest(download: Boolean): Request =
        Request.Builder()
            .url(if (download) downloadUrl else uploadUrl)
            .header("Sec-WebSocket-Protocol", SUBPROTOCOL)
            .build()

    /** Metodología NDT7 (y la de Google): una sola conexión y 10 s por fase. */
    override val maxConnections: Int get() = 1
    override val maxDurationSeconds: Int get() = 10

    override suspend fun fetchMeta(client: OkHttpClient): ServerMeta =
        ServerMeta(serverName = name, city = city, country = country, colo = site)

    companion object {
        const val SUBPROTOCOL = "net.measurementlab.ndt.v7"
        /** Tamaños de mensaje de subida según la especificación NDT7: de 8 KiB a 16 MiB. */
        const val MIN_MESSAGE = 1 shl 13
        const val MAX_MESSAGE = 1 shl 24

        /** Duplica el mensaje cuando ya se envió 16 veces su tamaño (regla de escalado de NDT7). */
        fun nextMessageSize(current: Int, totalSent: Long): Int =
            if (current < MAX_MESSAGE && current.toLong() <= totalSent / 16) current * 2 else current
    }
}
