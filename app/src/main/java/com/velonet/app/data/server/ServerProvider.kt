package com.velonet.app.data.server

import com.velonet.app.di.SpeedTestClient
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.ServerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Elige la implementación de [SpeedTestServer] según los Ajustes. */
@Singleton
class ServerProvider @Inject constructor(
    private val catalog: ServerCatalog,
) {
    private val cloudflare = CloudflareServer()

    fun serverFor(settings: AppSettings): SpeedTestServer = when (settings.serverType) {
        ServerType.CLOUDFLARE -> cloudflare
        // M-Lab publica la IP de cada prueba: no se usa hasta que el usuario lo acepta.
        ServerType.MLAB -> if (settings.mlabConsent) MlabServer() else cloudflare
        ServerType.LIBRESPEED_PUBLIC -> LibreSpeedPublicServer(catalog, settings.libreSpeedPublicId)
        ServerType.LIBRESPEED ->
            if (LibreSpeedServer.isValidUrl(settings.libreSpeedUrl)) LibreSpeedServer.custom(settings.libreSpeedUrl) else cloudflare
    }
}

/** Descarga (y guarda en memoria) la lista pública de servidores LibreSpeed. */
@Singleton
class ServerCatalog @Inject constructor(
    @SpeedTestClient private val client: OkHttpClient,
) {
    private val mutex = Mutex()
    private var cache: List<LibreSpeedEntry>? = null
    private var cachedAt = 0L

    suspend fun libreSpeedServers(forceRefresh: Boolean = false): List<LibreSpeedEntry> = mutex.withLock {
        val fresh = cache != null && System.currentTimeMillis() - cachedAt < CACHE_MS
        if (fresh && !forceRefresh) return cache!!
        val list = withContext(Dispatchers.IO) {
            runCatching {
                client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
                    .newCall(Request.Builder().url(LIST_URL).build()).execute().use { resp ->
                        if (!resp.isSuccessful) emptyList() else parse(resp.body?.string().orEmpty())
                    }
            }.getOrDefault(emptyList())
        }
        if (list.isNotEmpty()) {
            cache = list
            cachedAt = System.currentTimeMillis()
        }
        list.ifEmpty { cache.orEmpty() }
    }

    companion object {
        const val LIST_URL = "https://librespeed.org/backend-servers/servers.php"
        private const val CACHE_MS = 6 * 60 * 60 * 1000L

        fun parse(json: String): List<LibreSpeedEntry> {
            val arr = JSONArray(json)
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val server = o.optString("server").let { if (it.startsWith("//")) "https:$it" else it }
                if (!LibreSpeedServer.isValidUrl(server)) return@mapNotNull null // sin HTTPS Android lo bloquea
                LibreSpeedEntry(
                    id = o.optInt("id"),
                    name = o.optString("name"),
                    server = server,
                    dlURL = o.optString("dlURL", "garbage.php"),
                    ulURL = o.optString("ulURL", "empty.php"),
                    pingURL = o.optString("pingURL", "empty.php"),
                    getIpURL = o.optString("getIpURL", "getIP.php"),
                    sponsor = o.optString("sponsorName").ifBlank { null },
                )
            }.filter { it.id != 0 }.sortedBy { it.name }
        }
    }
}
