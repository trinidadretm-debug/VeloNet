package com.velonet.app.data.worker

import com.velonet.app.di.SpeedTestClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Comprueba si hay internet con servicios ajenos al servidor de medición, para no registrar
 * como caída un fallo que es solo de ese servidor.
 */
@Singleton
class InternetProbe @Inject constructor(@SpeedTestClient private val client: OkHttpClient) {

    /** true si algún servicio responde; si ninguno lo hace, repite una vez tras [RETRY_DELAY_MS]. */
    suspend fun hasInternet(): Boolean {
        if (probeAll()) return true
        delay(RETRY_DELAY_MS)
        return probeAll()
    }

    private suspend fun probeAll(): Boolean = withContext(Dispatchers.IO) {
        val quick = client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
        urls.any { url ->
            // Solo un 204 exacto: un portal cautivo respondería con su propia página.
            runCatching { quick.newCall(Request.Builder().url(url).build()).execute().use { it.code == 204 } }.getOrDefault(false)
        }
    }

    /** Servicios consultados; las pruebas los sustituyen por un servidor simulado. */
    internal var urls = listOf("https://www.gstatic.com/generate_204", "https://cp.cloudflare.com/generate_204")

    private companion object {
        const val RETRY_DELAY_MS = 10_000L
    }
}
