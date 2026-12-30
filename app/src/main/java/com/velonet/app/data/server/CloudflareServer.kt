package com.velonet.app.data.server

import com.velonet.app.domain.model.ServerMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import org.json.JSONObject

/**
 * Servidor público de Cloudflare (speed.cloudflare.com): gratuito y sin clave.
 * - GET  /__down?bytes=N  → N bytes
 * - POST /__up            → descarta el cuerpo
 * - GET  /meta            → JSON con IP, ISP, ciudad y colo (puede rechazar clientes no navegador)
 * - GET  /cdn-cgi/trace   → ip, colo (centro de datos) y loc (país)
 */
class CloudflareServer : SpeedTestServer {
    override val name = "Cloudflare"

    private val base = "https://speed.cloudflare.com"

    override fun pingRequest(): Request = downloadRequest(0)

    override fun downloadRequest(bytes: Long): Request =
        Request.Builder().url("$base/__down?bytes=$bytes").get().build()

    override fun uploadRequest(body: RequestBody): Request =
        Request.Builder().url("$base/__up").post(body).build()

    /**
     * Si el servidor informa "Server-Timing: cfRequestDuration;dur=X" restamos ese tiempo de
     * procesamiento al ping. Otras métricas (cfSpeedEdge, cfSpeedWorker, cfL4…) NO son tiempo de
     * servidor puro, así que se ignoran para no falsear la latencia.
     */
    override fun serverProcessingMs(response: Response): Double? {
        val header = response.headers("Server-Timing").joinToString(",")
        val match = Regex("cfRequestDuration;dur=([0-9.]+)").find(header) ?: return null
        return match.groupValues[1].toDoubleOrNull()
    }

    /**
     * Metadatos en cascada:
     * 1. /meta (JSON completo con ISP y ciudad), si responde a clientes no navegador.
     * 2. /cdn-cgi/trace (texto clave=valor con ip, colo y loc), siempre público.
     * 3. Cabecera cf-meta-ip de /__down.
     */
    override suspend fun fetchMeta(client: OkHttpClient): ServerMeta? = withContext(Dispatchers.IO) {
        fromMetaJson(client) ?: fromTrace(client) ?: fromHeaders(client)
    }

    private fun fromMetaJson(client: OkHttpClient): ServerMeta? = runCatching {
        client.newCall(Request.Builder().url("$base/meta").build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val json = JSONObject(resp.body?.string().orEmpty())
            val ip = json.optString("clientIp").ifBlank { null } ?: return@use null
            ServerMeta(
                serverName = name,
                ip = ip,
                isp = json.optString("asOrganization").ifBlank { null },
                city = json.optString("city").ifBlank { null },
                country = json.optString("country").ifBlank { null },
                colo = json.optString("colo").ifBlank { null },
            )
        }
    }.getOrNull()

    private fun fromTrace(client: OkHttpClient): ServerMeta? = runCatching {
        client.newCall(Request.Builder().url("$base/cdn-cgi/trace").build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val map = parseTrace(resp.body?.string().orEmpty())
            if (map["ip"] == null) return@use null
            ServerMeta(serverName = name, ip = map["ip"], colo = map["colo"], country = map["loc"])
        }
    }.getOrNull()

    private fun fromHeaders(client: OkHttpClient): ServerMeta? = runCatching {
        client.newCall(downloadRequest(0)).execute().use { resp ->
            ServerMeta(
                serverName = name,
                ip = resp.header("cf-meta-ip"),
                city = resp.header("cf-meta-city"),
                country = resp.header("cf-meta-country"),
                colo = resp.header("cf-meta-colo"),
            )
        }
    }.getOrNull()

    companion object {
        /** Convierte el texto clave=valor de /cdn-cgi/trace (una línea por clave) en un mapa. */
        fun parseTrace(text: String): Map<String, String> = text.lineSequence()
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }
            .filter { it.second.isNotEmpty() }
            .toMap()
    }
}
