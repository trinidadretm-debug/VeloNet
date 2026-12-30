package com.velonet.app.data.measurement

import com.velonet.app.data.server.SpeedTestServer
import com.velonet.app.di.SpeedTestClient
import com.velonet.app.domain.model.PingResult
import com.velonet.app.domain.model.ServerMeta
import com.velonet.app.domain.model.SpeedTestError
import com.velonet.app.domain.model.SpeedTestException
import com.velonet.app.domain.model.TestConfig
import com.velonet.app.domain.model.TestPhase
import com.velonet.app.domain.model.TransferResult
import com.velonet.app.domain.stats.SpeedStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import com.velonet.app.data.server.Ndt7Server
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import okhttp3.ConnectionPool
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.ConcurrentHashMap
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/** Eventos que emite el motor mientras mide. La UI los reduce a su estado. */
sealed interface SpeedTestEvent {
    data class PhaseChanged(val phase: TestPhase) : SpeedTestEvent
    data class MetaLoaded(val meta: ServerMeta) : SpeedTestEvent
    data class PingSample(val ms: Double, val index: Int, val total: Int) : SpeedTestEvent
    data class PingDone(val result: PingResult) : SpeedTestEvent
    /** Velocidad suavizada cada 100 ms. */
    data class SpeedSample(val phase: TestPhase, val mbps: Double, val elapsedMs: Long, val durationMs: Long) : SpeedTestEvent
    data class LoadedPing(val phase: TestPhase, val ms: Double) : SpeedTestEvent
    data class TransferDone(val phase: TestPhase, val result: TransferResult) : SpeedTestEvent
    data class Completed(
        val ping: PingResult,
        val download: TransferResult,
        val upload: TransferResult,
        val meta: ServerMeta?,
        val bytesUsed: Long,
    ) : SpeedTestEvent
}

/**
 * Motor de medición. Toda la E/S corre en [Dispatchers.IO]; la UI solo recibe muestras
 * agregadas cada 100 ms, de modo que dibujar no afecta a la medición.
 */
@Singleton
class SpeedTestEngine @Inject constructor(
    @SpeedTestClient private val baseClient: OkHttpClient,
) {
    /**
     * Datos aleatorios para la subida: se generan UNA vez y se reutilizan en cada petición
     * (aleatorios para que ningún proxy pueda comprimirlos).
     */
    private val uploadPayload: ByteArray by lazy { Random.nextBytes(UPLOAD_PAYLOAD_BYTES) }

    /**
     * Límites de tamaño de bloque que impuso cada servidor (clave "servidor:fase") → (tope, hasta cuándo).
     * Así la siguiente prueba arranca directamente con el tamaño permitido en vez de chocar otra vez
     * con el 429, y el aviso puede decir cuánto falta para que se levante.
     */
    private val knownLimits = ConcurrentHashMap<String, Pair<Long, Long>>()

    /**
     * Cliente con su propio pool de conexiones. Con HTTP/2, varias peticiones al mismo host
     * se multiplexan en UNA sola conexión TCP; para medir con N conexiones TCP reales en paralelo,
     * cada trabajador usa su propio pool.
     */
    private fun isolatedClient(callTimeoutMs: Long = 0): OkHttpClient =
        baseClient.newBuilder()
            .connectionPool(ConnectionPool(2, 30, TimeUnit.SECONDS))
            .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
            .build()

    fun run(requested: SpeedTestServer, config: TestConfig): Flow<SpeedTestEvent> = channelFlow {
        try {
            val bytesUsed = AtomicLong(0)
            // Pre-generar los datos de subida mientras se mide ping/descarga.
            launch(Dispatchers.Default) { uploadPayload.size }

            send(SpeedTestEvent.PhaseChanged(TestPhase.META))
            // Resolver el servidor concreto: el más cercano de M-Lab (con su token), el LibreSpeed
            // público de menor ping, etc. Cloudflare y LibreSpeed propio se devuelven tal cual.
            val server = requested.prepare(isolatedClient(callTimeoutMs = 10_000))
            val meta = server.fetchMeta(isolatedClient(callTimeoutMs = 5_000)) ?: ServerMeta(serverName = server.name)
            send(SpeedTestEvent.MetaLoaded(meta))

            send(SpeedTestEvent.PhaseChanged(TestPhase.PING))
            val ping = measurePing(server, config.pingCount)
            send(SpeedTestEvent.PingDone(ping))

            send(SpeedTestEvent.PhaseChanged(TestPhase.DOWNLOAD))
            val download = measureTransfer(server, config, TestPhase.DOWNLOAD)
            bytesUsed.addAndGet(download.bytes)
            send(SpeedTestEvent.TransferDone(TestPhase.DOWNLOAD, download))

            send(SpeedTestEvent.PhaseChanged(TestPhase.UPLOAD))
            val upload = measureTransfer(server, config, TestPhase.UPLOAD)
            bytesUsed.addAndGet(upload.bytes)
            send(SpeedTestEvent.TransferDone(TestPhase.UPLOAD, upload))

            send(SpeedTestEvent.PhaseChanged(TestPhase.DONE))
            send(SpeedTestEvent.Completed(ping, download, upload, meta, bytesUsed.get()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw ErrorMapper.map(e)
        }
    }.flowOn(Dispatchers.IO) // las llamadas bloqueantes nunca tocan el hilo principal

    // ---------------------------------------------------------------------------------------
    // 1. PING Y JITTER
    // ---------------------------------------------------------------------------------------

    /**
     * [count] peticiones vacías SECUENCIALES por la misma conexión.
     * - La primera se descarta: incluye DNS + TCP + handshake TLS.
     * - Ping = mediana (robusta ante picos), jitter = media de |pᵢ − pᵢ₋₁|.
     * - Pérdida = peticiones fallidas o con timeout sobre el total.
     */
    private suspend fun ProducerScope<SpeedTestEvent>.measurePing(server: SpeedTestServer, count: Int): PingResult = coroutineScope {
        val client = isolatedClient(callTimeoutMs = PING_TIMEOUT_MS)
        val tracker = CallTracker()
        // Si el usuario pulsa "Detener", este vigilante cierra la petición en curso al instante.
        val watcher = launch { try { awaitCancellation() } finally { tracker.cancelAll() } }
        val samples = mutableListOf<Double>()
        var failed = 0
        var lastError: Throwable? = null
        try {
            for (i in 0 until count) {
                ensureActive()
                val result = runCatching { timedRequest(client, server.pingRequest(), server, tracker) }
                val ms = result.getOrNull()
                if (ms == null) {
                    failed++
                    lastError = result.exceptionOrNull()
                    // Si la primera petición ni siquiera resuelve el nombre, no hay internet: no insistir.
                    if (i == 0 && lastError is java.net.UnknownHostException) throw ErrorMapper.map(lastError)
                } else if (i > 0) {
                    samples += ms
                    send(SpeedTestEvent.PingSample(ms, i, count))
                }
            }
        } finally {
            watcher.cancel()
            tracker.cancelAll()
            client.connectionPool.evictAll()
        }
        if (samples.isEmpty()) {
            throw lastError?.let { ErrorMapper.map(it) } ?: SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE)
        }
        PingResult(
            pingMs = SpeedStats.median(samples),
            jitterMs = SpeedStats.jitter(samples),
            lossPercent = SpeedStats.lossPercent(failed, count),
            samplesMs = samples.toList(),
        )
    }

    /**
     * Mide el tiempo hasta recibir las cabeceras de respuesta y le resta el tiempo de
     * procesamiento que informa el servidor (Server-Timing), si lo hay.
     */
    private fun timedRequest(client: OkHttpClient, request: Request, server: SpeedTestServer, tracker: CallTracker): Double {
        val call = tracker.track(client.newCall(request))
        try {
            val t0 = System.nanoTime()
            call.execute().use { response ->
                val t1 = System.nanoTime()
                // Un 429 (límite de peticiones) o un 4xx también es un viaje completo de ida y
                // vuelta: sirve para medir latencia. Solo los 5xx indican un servidor caído.
                if (response.code >= 500) throw HttpStatusException(response.code)
                response.body?.bytes()
                val processing = server.serverProcessingMs(response) ?: 0.0
                return ((t1 - t0) / 1_000_000.0 - processing).coerceAtLeast(0.1)
            }
        } finally {
            tracker.untrack(call)
        }
    }

    // ---------------------------------------------------------------------------------------
    // 2 y 3. DESCARGA / SUBIDA  +  4. LATENCIA BAJO CARGA
    // ---------------------------------------------------------------------------------------

    /**
     * Abre [TestConfig.connections] conexiones en paralelo durante [TestConfig.durationSeconds].
     * Cada conexión pide/envía bloques de tamaño creciente (100 KB → 1 MB → 10 MB → 25 MB) en bucle;
     * si el servidor rechaza un tamaño (429/403/413) se sigue con el anterior hasta agotar el tiempo.
     * Todas suman en un contador atómico compartido; un muestreador lo lee cada 100 ms.
     * En paralelo, otra conexión hace un ping cada 500 ms (bufferbloat).
     */
    private suspend fun ProducerScope<SpeedTestEvent>.measureTransfer(
        server: SpeedTestServer,
        config: TestConfig,
        phase: TestPhase,
    ): TransferResult = coroutineScope {
        val counter = AtomicLong(0)
        val stop = AtomicBoolean(false)
        val tracker = CallTracker()
        val lastError = AtomicReference<Throwable?>(null)
        val clients = Collections.synchronizedList(mutableListOf<OkHttpClient>())
        // Tamaño máximo de bloque que el servidor acepta en esta prueba. Cloudflare limita por IP
        // las peticiones grandes (429 con Retry-After de ~1 h, 403 por encima de ~100 MB):
        // en ese caso se baja de tamaño en lugar de abortar la fase.
        val limitKey = "${server.name}:$phase"
        val remembered = knownLimits[limitKey]?.takeIf { it.second > System.currentTimeMillis() }
        if (remembered == null) knownLimits.remove(limitKey)
        val sizeCap = AtomicLong(remembered?.first ?: Long.MAX_VALUE)
        val rateLimited = AtomicBoolean(remembered != null)
        val limitUntil = AtomicLong(remembered?.second ?: 0L)

        // Algunos servidores fijan su propia metodología (NDT7: 10 s y una conexión).
        val seconds = minOf(config.durationSeconds, server.maxDurationSeconds ?: Int.MAX_VALUE)
        val connections = minOf(config.connections.coerceIn(1, 16), server.maxConnections ?: 16)
        val durationNs = seconds * 1_000_000_000L
        val start = System.nanoTime()
        val deadline = start + durationNs
        val maxBytes = config.maxBytesPerPhase

        // Condición de parada común: tiempo cumplido, "Detener", tope de datos o fase estancada.
        // Instante (ns desde el inicio) y bytes en que se alcanzó el tope de datos; null si no se alcanzó.
        val capHit = AtomicReference<Pair<Long, Long>?>(null)
        val shouldStop: () -> Boolean = {
            val now = System.nanoTime()
            if (stop.get() || now >= deadline) {
                true
            } else {
                val bytes = counter.get()
                if (maxBytes != null && bytes >= maxBytes) capHit.compareAndSet(null, (now - start) to bytes)
                capHit.get() != null
            }
        }

        // Subidas que el servidor confirmó (respondió tras recibir todo el cuerpo). El contador
        // [counter] suma lo escrito en el socket, que en Android incluye lo que espera en el búfer
        // de envío del sistema (varios MB por conexión): sirve para la aguja en vivo, pero el
        // resultado final se calcula con estas confirmaciones.
        val uploadSpans = Collections.synchronizedList(mutableListOf<SpeedStats.UploadSpan>())

        /**
         * Bucle de un stream: pide bloques respetando [sizeCap], con reintentos con espera.
         * - Descarga: tamaños crecientes de [TestConfig.chunkSizes].
         * - Subida: tamaño adaptativo para que cada petición dure ~[UPLOAD_TARGET_MS] y se complete
         *   varias veces durante la fase (con bloques fijos de 10–25 MB y 12 flujos, en conexiones
         *   normales ninguna terminaba y no había nada confirmado por el servidor).
         */
        suspend fun streamLoop(client: OkHttpClient, streamId: Int) {
            val buffer = ByteArray(READ_BUFFER) // buffer de 64 KB reutilizado
            val sizes = config.chunkSizes
            var sizeIndex = 0
            var uploadSize = MIN_UPLOAD_CHUNK
            var backoffMs = 200L
            while (currentCoroutineContext().isActive && !shouldStop()) {
                while (sizeIndex > 0 && sizes[sizeIndex] > sizeCap.get()) sizeIndex--
                val size = if (phase == TestPhase.DOWNLOAD) sizes[sizeIndex] else uploadSize.coerceAtMost(sizeCap.get())
                try {
                    if (phase == TestPhase.DOWNLOAD) {
                        downloadChunk(client, server, size, buffer, counter, tracker, shouldStop)
                        if (sizeIndex < sizes.lastIndex && sizes[sizeIndex + 1] <= sizeCap.get()) sizeIndex++
                    } else {
                        val t0 = System.nanoTime()
                        uploadChunk(client, server, size, counter, tracker, shouldStop)
                        val t1 = System.nanoTime()
                        uploadSpans += SpeedStats.UploadSpan(streamId, (t0 - start) / 1_000_000, (t1 - start) / 1_000_000, size)
                        // Siguiente tamaño según la velocidad real de esta petición (como mucho ×4).
                        val bytesPerMs = size / ((t1 - t0) / 1_000_000.0).coerceAtLeast(1.0)
                        uploadSize = (bytesPerMs * UPLOAD_TARGET_MS).toLong()
                            .coerceIn(MIN_UPLOAD_CHUNK, minOf(size * 4, MAX_UPLOAD_CHUNK.toLong()))
                    }
                    backoffMs = 200L
                } catch (e: HttpStatusException) {
                    if (shouldStop() || !currentCoroutineContext().isActive) break
                    lastError.set(e)
                    if (e.code == 429 || e.code == 403 || e.code == 413) {
                        rateLimited.set(true)
                        val waitMs = (e.retryAfterSeconds ?: DEFAULT_LIMIT_SECONDS) * 1000
                        limitUntil.accumulateAndGet(System.currentTimeMillis() + waitMs) { a, b -> maxOf(a, b) }
                        if (phase == TestPhase.UPLOAD && size > MIN_UPLOAD_CHUNK) {
                            // Este tamaño está bloqueado: todos los streams bajan a la mitad y se reintenta ya.
                            val allowed = (size / 2).coerceAtLeast(MIN_UPLOAD_CHUNK)
                            sizeCap.updateAndGet { minOf(it, allowed) }
                            uploadSize = allowed
                            continue
                        }
                        if (phase == TestPhase.DOWNLOAD && sizeIndex > 0) {
                            // Este tamaño está bloqueado: todos los streams bajan al anterior y se reintenta ya.
                            val allowed = sizes[sizeIndex - 1]
                            sizeCap.updateAndGet { minOf(it, allowed) }
                            continue
                        }
                    }
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(2_000L)
                } catch (e: IOException) {
                    if (shouldStop() || !currentCoroutineContext().isActive) break
                    lastError.set(e)
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(2_000L)
                }
            }
        }

        // --- Trabajadores: N conexiones TCP, cada una con 2 streams HTTP/2 simultáneos. ---
        // El segundo stream tapa el hueco de ida y vuelta entre un bloque y el siguiente,
        // que con bloques pequeños (p. ej. si el servidor limita a 1 MB) restaría velocidad.
        val sockets = ConcurrentHashMap.newKeySet<WebSocket>()
        // NDT7: medidas (µs, bytes recibidos) que el servidor envía durante la subida.
        val serverMeasurements = Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
        val wsRequest = server.webSocketRequest(download = phase == TestPhase.DOWNLOAD)
        val workers = if (wsRequest != null) {
            // Modo WebSocket (NDT7): una sesión por conexión; el servidor cierra al terminar.
            List(connections) {
                val client = isolatedClient().also { clients += it }
                launch(Dispatchers.IO) {
                    try {
                        webSocketTransfer(client, wsRequest, phase == TestPhase.DOWNLOAD, counter, sockets, serverMeasurements, shouldStop)
                    } catch (e: HttpStatusException) {
                        lastError.set(e)
                        if (e.code == 429) rateLimited.set(true)
                    } catch (e: IOException) {
                        if (!shouldStop()) lastError.set(e)
                    }
                }
            }
        } else {
            List(connections) { c ->
                val client = isolatedClient().also { clients += it }
                List(STREAMS_PER_CONNECTION) { s -> launch(Dispatchers.IO) { streamLoop(client, c * STREAMS_PER_CONNECTION + s) } }
            }.flatten()
        }

        // --- Ping bajo carga, cada 500 ms en una conexión aparte ---
        val loadedPings = Collections.synchronizedList(mutableListOf<Double>())
        val pinger = launch(Dispatchers.IO) {
            val client = isolatedClient(callTimeoutMs = PING_TIMEOUT_MS).also { clients += it }
            delay(300)
            while (isActive && !shouldStop()) {
                val ms = runCatching { timedRequest(client, server.pingRequest(), server, tracker) }.getOrNull()
                if (ms != null) {
                    loadedPings += ms
                    send(SpeedTestEvent.LoadedPing(phase, SpeedStats.median(loadedPings.toList())))
                }
                delay(LOADED_PING_INTERVAL_MS)
            }
        }

        // --- Muestreador: cada 100 ms calcula la velocidad del intervalo ---
        val raw = ArrayList<Pair<Long, Double>>()   // (ms desde el inicio, Mbps del intervalo)
        val cumulative = ArrayList<Pair<Long, Long>>() // (ns desde el inicio, bytes acumulados)
        val smoothed = ArrayList<Double>()          // media móvil para gauge y gráfica
        val window = ArrayDeque<Double>()
        var lastTime = start
        var lastBytes = 0L
        var lastProgressNs = start
        var stalled = false
        try {
            while (!shouldStop()) {
                if (wsRequest != null && workers.all { it.isCompleted }) break
                delay(SAMPLE_INTERVAL_MS)
                val now = System.nanoTime()
                val bytes = counter.get()
                // Se usa el tiempo real transcurrido, no los 100 ms nominales de delay().
                val instant = SpeedStats.bytesToMbps(bytes - lastBytes, now - lastTime)
                val elapsedMs = (now - start) / 1_000_000
                raw += elapsedMs to instant
                cumulative += (now - start) to bytes
                if (bytes > lastBytes) lastProgressNs = now
                lastTime = now
                lastBytes = bytes
                // Sin un solo byte durante STALL_NS: el servidor no deja pasar nada, se corta la fase.
                if (now - lastProgressNs > STALL_NS) {
                    stalled = true
                    break
                }

                window.addLast(instant)
                if (window.size > SMOOTHING_WINDOW) window.removeFirst()
                val display = window.average()
                smoothed += display
                send(SpeedTestEvent.SpeedSample(phase, display, elapsedMs.coerceAtMost(durationNs / 1_000_000), durationNs / 1_000_000))
            }
        } finally {
            // Liberar todo de inmediato: cerrar sockets y desbloquear lecturas/escrituras.
            stop.set(true)
            tracker.cancelAll()
            sockets.forEach { it.cancel() }
            workers.forEach { it.cancel() }
            pinger.cancel()
        }
        workers.forEach { it.join() }
        pinger.join()
        clients.forEach { it.connectionPool.evictAll() }

        val total = counter.get()
        if (total == 0L || stalled) {
            if (rateLimited.get()) throw SpeedTestException(SpeedTestError.RATE_LIMITED)
            throw lastError.get()?.let { ErrorMapper.map(it) } ?: SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE)
        }

        // Resultado final: sin los primeros segundos (slow start) y sin el 10 % extremo.
        // En la subida manda lo que confirmó el servidor (NDT7: sus propias medidas; HTTP: peticiones
        // completadas); lo escrito en el socket solo se usa si no hay confirmaciones suficientes.
        // Si el tope de datos cortó la fase, el calentamiento se acorta para no medir solo el arranque.
        val capped = capHit.get()
        val fullWarmupMs = (config.warmupSeconds * 1000).toLong()
        val warmupMs = if (capped != null) minOf(fullWarmupMs, capped.first / 2_000_000) else fullWarmupMs
        val sampled = if (capped != null) SpeedStats.cappedSpeed(cumulative, capped, fullWarmupMs * 1_000_000)
        else SpeedStats.finalSpeed(raw, warmupMs = warmupMs)
        val confirmed = when {
            phase != TestPhase.UPLOAD -> null
            wsRequest != null -> SpeedStats.serverReportedMbps(serverMeasurements.toList(), warmupUs = warmupMs * 1000)
            else -> SpeedStats.confirmedUploadMbps(uploadSpans.toList(), warmupMs, streams = connections * STREAMS_PER_CONNECTION)
        }
        val mbps = confirmed?.takeIf { it > 0 && it.isFinite() } ?: sampled
        // Llegaron unos pocos bytes y se atascó: no es una velocidad de 0, es una medición fallida.
        if (mbps <= 0) throw SpeedTestException(SpeedTestError.SERVER_UNAVAILABLE, lastError.get())
        TransferResult(
            mbps = mbps,
            samples = smoothed.toList(),
            bytes = total,
            loadedPingMs = loadedPings.toList().takeIf { it.isNotEmpty() }?.let { SpeedStats.median(it) },
            limitedChunkBytes = sizeCap.get().takeIf { rateLimited.get() && it != Long.MAX_VALUE }?.also { cap ->
                knownLimits[limitKey] = cap to limitUntil.get()
            },
            limitedUntilMs = limitUntil.get().takeIf { rateLimited.get() && it > 0 },
        )
    }

    /**
     * Transferencia NDT7 por WebSocket.
     * - Descarga: el servidor envía mensajes binarios (y JSON con medidas); se cuentan todos.
     * - Subida: se envían mensajes binarios que empiezan en 8 KiB y se duplican cuando ya se envió
     *   16 veces su tamaño (máx. 16 MiB). Se cuenta lo que SALIÓ de la cola de OkHttp
     *   (encolado − queueSize), no lo encolado, para no inflar la velocidad.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun webSocketTransfer(
        client: OkHttpClient,
        request: Request,
        download: Boolean,
        counter: AtomicLong,
        sockets: MutableSet<WebSocket>,
        serverMeasurements: MutableList<Pair<Long, Long>>,
        shouldStop: () -> Boolean,
    ) {
        val finished = CompletableDeferred<Throwable?>()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (download) counter.addAndGet(bytes.size.toLong())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (download) {
                    counter.addAndGet(text.length.toLong())
                } else {
                    // En la subida el servidor informa lo que REALMENTE recibió (es lo que usa Google).
                    parseNdt7Measurement(text)?.let { serverMeasurements += it }
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                finished.complete(null)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { finished.complete(null) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                finished.complete(if (code != null && code != 101) HttpStatusException(code) else t)
            }
        })
        sockets += ws
        try {
            if (download) {
                while (!finished.isCompleted && !shouldStop()) delay(50)
            } else {
                var size = Ndt7Server.MIN_MESSAGE
                var message = ByteString.of(*uploadPayload.copyOf(size))
                var enqueued = 0L
                var reported = 0L
                while (!finished.isCompleted && !shouldStop()) {
                    // Mantener la cola corta: así lo contado se parece a lo que ya está en la red.
                    if (ws.queueSize() < 2L * size) {
                        if (!ws.send(message)) break
                        enqueued += size
                        // Tope: el tamaño del payload (1 MB), suficiente para saturar la conexión.
                        val next = Ndt7Server.nextMessageSize(size, enqueued).coerceAtMost(uploadPayload.size)
                        if (next != size) {
                            size = next
                            message = ByteString.of(*uploadPayload.copyOf(size))
                        }
                    } else {
                        delay(2)
                    }
                    val sent = enqueued - ws.queueSize()
                    if (sent > reported) {
                        counter.addAndGet(sent - reported)
                        reported = sent
                    }
                }
                ws.close(1000, null)
            }
        } finally {
            if (shouldStop() || !finished.isCompleted) ws.cancel()
            sockets -= ws
        }
        val error = if (finished.isCompleted) finished.getCompleted() else null
        if (error != null && !shouldStop()) {
            throw error as? IOException ?: IOException(error)
        }
    }

    /** Descarga un bloque leyendo el stream en buffers de 64 KB y sumando al contador. */
    private fun downloadChunk(
        client: OkHttpClient,
        server: SpeedTestServer,
        size: Long,
        buffer: ByteArray,
        counter: AtomicLong,
        tracker: CallTracker,
        shouldStop: () -> Boolean,
    ) {
        val call = tracker.track(client.newCall(server.downloadRequest(size)))
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code, response.header("Retry-After")?.toLongOrNull())
                val input = response.body?.byteStream() ?: return
                while (!shouldStop()) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    counter.addAndGet(read.toLong())
                }
            }
        } finally {
            tracker.untrack(call)
        }
    }

    /** Sube un bloque del arreglo aleatorio compartido; [CountingRequestBody] cuenta lo enviado. */
    private fun uploadChunk(
        client: OkHttpClient,
        server: SpeedTestServer,
        size: Long,
        counter: AtomicLong,
        tracker: CallTracker,
        shouldStop: () -> Boolean,
    ) {
        val length = size.coerceAtMost(MAX_UPLOAD_CHUNK.toLong()).toInt() // el cuerpo recorre el payload en bucle
        val body = CountingRequestBody(uploadPayload, length, counter, shouldStop)
        val call = tracker.track(client.newCall(server.uploadRequest(body)))
        try {
            call.execute().use { response ->
                // Solo un 2xx confirma que el servidor recibió el cuerpo completo.
                if (!response.isSuccessful) {
                    throw HttpStatusException(response.code, response.header("Retry-After")?.toLongOrNull())
                }
            }
        } finally {
            tracker.untrack(call)
        }
    }

    companion object {
        /**
         * Medida NDT7 del servidor → (µs transcurridos, bytes recibidos). Prefiere TCPInfo
         * (bytes recibidos por TCP) y si no viene, AppInfo (bytes leídos por la aplicación).
         */
        fun parseNdt7Measurement(text: String): Pair<Long, Long>? = runCatching {
            val json = org.json.JSONObject(text)
            json.optJSONObject("TCPInfo")?.let { tcp ->
                val us = tcp.optLong("ElapsedTime", 0)
                val bytes = tcp.optLong("BytesReceived", 0)
                if (us > 0 && bytes > 0) return@runCatching us to bytes
            }
            val app = json.optJSONObject("AppInfo") ?: return@runCatching null
            val us = app.optLong("ElapsedTime", 0)
            val bytes = app.optLong("NumBytes", 0)
            if (us > 0 && bytes > 0) us to bytes else null
        }.getOrNull()

        const val READ_BUFFER = 64 * 1024
        const val MAX_UPLOAD_CHUNK = 25_000_000
        /** Subida: primer bloque y mínimo (64 KB); el tamaño se adapta para durar ~1 s. */
        const val MIN_UPLOAD_CHUNK = 64_000L
        const val UPLOAD_TARGET_MS = 1_000L
        /** Datos aleatorios en memoria para la subida: 1 MiB reutilizado (antes 25 MB). */
        const val UPLOAD_PAYLOAD_BYTES = 1 shl 20
        const val SAMPLE_INTERVAL_MS = 100L
        const val LOADED_PING_INTERVAL_MS = 500L
        const val PING_TIMEOUT_MS = 3_000L
        /** 8 muestras × 100 ms ≈ 0,8 s de media móvil para que la aguja no tiemble. */
        const val SMOOTHING_WINDOW = 8
        const val STREAMS_PER_CONNECTION = 2
        /** Si el servidor no dice cuánto dura el límite, se recuerda 10 minutos. */
        const val DEFAULT_LIMIT_SECONDS = 600L
        /** Si en 8 s no llega ni un byte, la fase se da por fallida. */
        const val STALL_NS = 8_000_000_000L
    }
}
