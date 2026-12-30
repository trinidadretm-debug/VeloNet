package com.velonet.app

import com.velonet.app.data.measurement.SpeedTestEngine
import com.velonet.app.data.measurement.SpeedTestEvent
import com.velonet.app.data.server.LibreSpeedServer
import com.velonet.app.data.worker.InternetProbe
import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestException
import com.velonet.app.domain.model.TestConfig
import kotlinx.coroutines.debug.junit4.CoroutinesTimeout
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Pruebas del motor y del detector de internet contra un servidor HTTP simulado en local. */
class EngineTest {
    /** Si una corrutina se queda esperando, falla y muestra cuál en vez de colgar la compilación. */
    @get:Rule val timeout = CoroutinesTimeout.seconds(20)

    private val web = MockWebServer()
    private val client = OkHttpClient()
    private val engine = SpeedTestEngine(client)
    private val config = TestConfig(connections = 2, durationSeconds = 1, pingCount = 4, chunkSizes = listOf(100_000L), warmupSeconds = 0.2)

    @Before fun start() {
        web.bodyLimit = 0 // descarta lo subido: en local son gigabytes y agotaría la memoria
        web.start()
    }
    @After fun stop() = web.shutdown()

    private fun serve(handler: (RecordedRequest) -> MockResponse) {
        web.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = handler(request) }
    }

    private fun healthy(r: RecordedRequest): MockResponse =
        if (r.path!!.contains("garbage")) MockResponse().setBody(Buffer().write(ByteArray(1 shl 20))) else MockResponse()

    private fun run(c: TestConfig = config) = runBlocking {
        engine.run(LibreSpeedServer("Simulado", web.url("/").toString()), c).filterIsInstance<SpeedTestEvent.Completed>().last()
    }

    private fun errorOf(block: () -> Unit): SpeedTestError {
        try { block() } catch (e: SpeedTestException) { return e.error }
        fail("Se esperaba un error"); error("")
    }

    @Test fun `una prueba completa mide las tres fases`() {
        serve(::healthy)
        val r = run()
        assertTrue(r.ping.pingMs > 0)
        assertEquals(0.0, r.ping.lossPercent, 0.0)
        assertTrue(r.download.mbps > 0 && r.upload.mbps > 0)
        assertEquals(r.download.bytes + r.upload.bytes, r.bytesUsed)
    }

    @Test fun `el tope de datos corta la fase antes de tiempo`() {
        serve(::healthy)
        val cap = 5_000_000L
        val t0 = System.nanoTime()
        val r = run(config.copy(durationSeconds = 20, maxBytesPerPhase = cap))
        assertTrue("tardó demasiado", (System.nanoTime() - t0) / 1e9 < 15)
        // Cada stream puede pasarse como mucho en un buffer de 64 KB.
        val slack = 4L * SpeedTestEngine.READ_BUFFER
        assertTrue(r.download.bytes in cap..cap + slack)
        assertTrue(r.upload.bytes in cap..cap + slack)
        assertTrue(r.download.mbps > 0 && r.upload.mbps > 0)
    }

    @Test fun `un servidor caído da error y no un resultado`() {
        serve { MockResponse().setResponseCode(503) }
        assertEquals(SpeedTestError.SERVER_UNAVAILABLE, errorOf { run() })
    }

    @Test fun `una descarga atascada no se guarda como 0 Mbps`() {
        // Cada respuesta entrega 1 KB y se queda parada más de lo que dura la fase.
        serve { r ->
            if (r.path!!.contains("garbage")) MockResponse().setBody(Buffer().write(ByteArray(1 shl 20))).throttleBody(1024, 3, TimeUnit.SECONDS)
            else MockResponse()
        }
        assertEquals(SpeedTestError.SERVER_UNAVAILABLE, errorOf { run(config.copy(durationSeconds = 2, warmupSeconds = 1.0)) })
    }

    @Test fun `un límite de peticiones se informa como tal`() {
        serve { if (it.path!!.contains("garbage")) MockResponse().setResponseCode(429).setHeader("Retry-After", "60") else MockResponse() }
        assertEquals(SpeedTestError.RATE_LIMITED, errorOf { run() })
    }

    // --- Detector de internet del monitor ---
    private fun probe() = InternetProbe(client).apply { urls = listOf(web.url("/a").toString(), web.url("/b").toString()) }

    @Test fun `basta con que responda un servicio`() {
        serve { MockResponse().setResponseCode(if (it.path == "/b") 204 else 500) }
        runTest { assertTrue(probe().hasInternet()) }
    }

    @Test fun `un portal cautivo no cuenta como internet y se reintenta`() {
        val hits = AtomicInteger()
        serve { hits.incrementAndGet(); MockResponse().setBody("<html>Inicia sesión</html>") }
        runTest { assertFalse(probe().hasInternet()) }
        assertEquals(4, hits.get())
    }
}
