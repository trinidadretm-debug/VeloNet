package com.velonet.app.data.server

import com.velonet.app.data.measurement.CallTracker
import com.velonet.app.domain.model.ServerMeta
import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestException
import com.velonet.app.domain.stats.SpeedStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/**
 * Servidor LibreSpeed (https://github.com/librespeed/speedtest), propio o de la lista pública.
 * Endpoints estándar del backend (las rutas pueden variar por servidor; vienen en la lista pública):
 * - GET  garbage.php?ckSize=N → N bloques de 1 MiB
 * - GET  empty.php            → respuesta vacía (ping)
 * - POST empty.php            → descarta el cuerpo (subida)
 * - GET  getIP.php?isp=true   → IP e ISP
 */
class LibreSpeedServer(
    override val name: String,
    baseUrl: String,
    private val dlPath: String = "backend/garbage.php",
    private val ulPath: String = "backend/empty.php",
    private val pingPath: String = "backend/empty.php",
    private val ipPath: String = "backend/getIP.php",
) : SpeedTestServer {

    private val base: String = baseUrl.trim().trimEnd('/')

    private fun url(path: String, query: String): String {
        val sep = if (path.contains('?')) "&" else "?"
        return "$base/${path.trimStart('/')}$sep$query"
    }

    override fun pingRequest(): Request =
        Request.Builder().url(url(pingPath, "r=${System.nanoTime()}")).get().build()

    override fun downloadRequest(bytes: Long): Request {
        // garbage.php trabaja en bloques de 1 MiB (máximo 1024).
        val chunks = ceil(bytes / 1_048_576.0).toInt().coerceIn(1, 1024)
        return Request.Builder().url(url(dlPath, "ckSize=$chunks&r=${System.nanoTime()}")).get().build()
    }

    override fun uploadRequest(body: RequestBody): Request =
        Request.Builder().url(url(ulPath, "r=${System.nanoTime()}")).post(body).build()

    override suspend fun fetchMeta(client: OkHttpClient): ServerMeta = withContext(Dispatchers.IO) {
        val host = runCatching { base.toHttpUrl().host }.getOrNull()
        runCatching {
            client.newCall(Request.Builder().url(url(ipPath, "isp=true")).build()).execute().use { resp ->
                val json = JSONObject(resp.body?.string().orEmpty())
                // processedString: "203.0.113.5 - Mi ISP, DO (1234 km)"
                val processed = json.optString("processedString")
                val ip = processed.substringBefore(" - ").trim().ifBlank { null }
                val isp = processed.substringAfter(" - ", "").substringBefore(",").trim().ifBlank { null }
                ServerMeta(serverName = name, ip = ip, isp = isp, city = host)
            }
        }.getOrElse { ServerMeta(serverName = name, city = host) }
    }

    companion object {
        /** Valida que la URL configurada sea http(s) y parseable. */
        fun isValidUrl(url: String): Boolean =
            runCatching { url.trim().toHttpUrl() }.isSuccess &&
                (url.trim().startsWith("https://") || url.trim().startsWith("http://"))

        fun custom(url: String) = LibreSpeedServer("LibreSpeed propio", url)
    }
}

/** Una entrada de la lista pública de servidores LibreSpeed. */
data class LibreSpeedEntry(
    val id: Int,
    val name: String,
    val server: String,
    val dlURL: String,
    val ulURL: String,
    val pingURL: String,
    val getIpURL: String,
    val sponsor: String?,
) {
    fun toServer() = LibreSpeedServer(name, server, dlURL, ulURL, pingURL, getIpURL)
}

/**
 * Servidor de la lista pública de LibreSpeed: uno elegido por el usuario o, en modo automático
 * ([selectedId] = 0), el que responda con menor ping.
 */
class LibreSpeedPublicServer(
    private val catalog: ServerCatalog,
    private val selectedId: Int,
) : SpeedTestServer {
    override val name = "LibreSpeed público"

    override suspend fun prepare(client: OkHttpClient): SpeedTestServer {
        val list = catalog.libreSpeedServers()
        if (list.isEmpty()) throw SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE)
        list.firstOrNull { it.id == selectedId }?.let { return it.toServer() }
        return pickClosest(client, list) ?: throw SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE)
    }

    /** Hace 3 pings a cada servidor en paralelo (máx. 2 s) y elige la menor mediana. */
    private suspend fun pickClosest(client: OkHttpClient, list: List<LibreSpeedEntry>): SpeedTestServer? = coroutineScope {
        val fast = client.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()
        list.map { entry ->
            async(Dispatchers.IO) {
                val server = entry.toServer()
                val tracker = CallTracker()
                val times = (0 until 3).mapNotNull {
                    runCatching {
                        val call = tracker.track(fast.newCall(server.pingRequest()))
                        val t0 = System.nanoTime()
                        call.execute().use { r -> if (r.code >= 500) null else (System.nanoTime() - t0) / 1e6 }
                    }.getOrNull()
                }
                // Se descarta el primero (handshake TLS) si hay más de uno.
                val steady = if (times.size > 1) times.drop(1) else times
                server to steady.takeIf { it.isNotEmpty() }?.let { SpeedStats.median(it) }
            }
        }.awaitAll()
            .filter { it.second != null }
            .minByOrNull { it.second!! }
            ?.first
    }

    private fun unprepared(): Nothing = error("Llama a prepare() antes de medir")
    override fun pingRequest(): Request = unprepared()
    override fun downloadRequest(bytes: Long): Request = unprepared()
    override fun uploadRequest(body: RequestBody): Request = unprepared()
    override suspend fun fetchMeta(client: OkHttpClient): ServerMeta? = null
}
