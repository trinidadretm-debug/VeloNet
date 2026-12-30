package com.velonet.app.domain.model

/** Fases de una prueba de velocidad, en el orden en que se ejecutan. */
enum class TestPhase(val label: String) {
    IDLE("Listo"),
    META("Conectando con el servidor…"),
    PING("Midiendo ping…"),
    DOWNLOAD("Descargando…"),
    UPLOAD("Subiendo…"),
    DONE("Prueba completada"),
}

/** Tipo de conexión activa del teléfono. */
enum class ConnectionType(val label: String) {
    WIFI("WiFi"),
    MOBILE("Datos móviles"),
    ETHERNET("Ethernet"),
    OTHER("Otra"),
    NONE("Sin conexión"),
}

/** Información de la red local del dispositivo (no del servidor). */
data class NetworkInfo(
    val type: ConnectionType,
    /** Nombre de la red WiFi; null si no hay permiso de ubicación o no es WiFi. */
    val wifiName: String? = null,
    /** Generación de la red móvil: "4G", "5G"… null si se desconoce. */
    val mobileGeneration: String? = null,
    /** Operador móvil (p. ej. "Claro"). */
    val carrier: String? = null,
    val isMetered: Boolean = false,
) {
    /** Texto corto para el encabezado: "WiFi · Casa_5G", "Datos 4G · Claro". */
    val summary: String
        get() = when (type) {
            ConnectionType.WIFI -> if (wifiName != null) "WiFi · $wifiName" else "WiFi"
            ConnectionType.MOBILE -> buildString {
                append("Datos")
                append(if (mobileGeneration != null) " $mobileGeneration" else " móviles")
                if (!carrier.isNullOrBlank()) append(" · ").append(carrier)
            }
            else -> type.label
        }
}

/** Metadatos que devuelve el servidor de medición. */
data class ServerMeta(
    val serverName: String,
    val ip: String? = null,
    val isp: String? = null,
    val city: String? = null,
    val country: String? = null,
    /** Código del centro de datos (colo de Cloudflare, p. ej. "MIA"). */
    val colo: String? = null,
) {
    val locationLabel: String
        get() = listOfNotNull(colo, city ?: country).joinToString(" · ").ifBlank { "—" }
}

/** Resultado de la fase de ping. */
data class PingResult(
    val pingMs: Double,
    val jitterMs: Double,
    val lossPercent: Double,
    val samplesMs: List<Double>,
)

/** Resultado de una fase de transferencia (descarga o subida). */
data class TransferResult(
    val mbps: Double,
    /** Muestras suavizadas (Mbps) cada 100 ms, para las gráficas. */
    val samples: List<Double>,
    val bytes: Long,
    /** Mediana del ping medido durante la carga (bufferbloat). */
    val loadedPingMs: Double?,
    /** Si el servidor limitó los bloques grandes, el tamaño máximo que aceptó (bytes). */
    val limitedChunkBytes: Long? = null,
    /** Hasta cuándo dura ese límite según el servidor (Retry-After), en milisegundos. */
    val limitedUntilMs: Long? = null,
)

enum class TestStatus { OK, NO_CONNECTION, ERROR }

/** Una prueba completa tal como se guarda en el historial. */
data class SpeedTestResult(
    val id: Long = 0,
    val timestamp: Long,
    val status: TestStatus = TestStatus.OK,
    val downloadMbps: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val pingMs: Double = 0.0,
    val jitterMs: Double = 0.0,
    val lossPercent: Double = 0.0,
    val loadedPingDownMs: Double? = null,
    val loadedPingUpMs: Double? = null,
    val connectionType: ConnectionType = ConnectionType.OTHER,
    val wifiName: String? = null,
    val carrier: String? = null,
    val mobileGeneration: String? = null,
    val serverName: String = "",
    val serverLocation: String? = null,
    val publicIp: String? = null,
    val isp: String? = null,
    val bytesUsed: Long = 0,
    val isAutomatic: Boolean = false,
    val downloadSamples: List<Double> = emptyList(),
    val uploadSamples: List<Double> = emptyList(),
    val errorMessage: String? = null,
)

/** Configuración de una ejecución del motor de medición. */
data class TestConfig(
    val connections: Int = 6,
    val durationSeconds: Int = 12,
    val pingCount: Int = 20,
    /** Tamaños de bloque crecientes que pide cada conexión. */
    val chunkSizes: List<Long> = listOf(100_000L, 1_000_000L, 10_000_000L, 25_000_000L),
    /** Tope de bytes por fase (null = sin tope). Se usa en la prueba ligera del monitor. */
    val maxBytesPerPhase: Long? = null,
    /** Segundos iniciales que se descartan del cálculo final (arranque lento de TCP). */
    val warmupSeconds: Double = 2.0,
) {
    companion object {
        /** Prueba ligera para el monitor automático: corta y con tope de datos. */
        fun light() = TestConfig(
            connections = 4,
            durationSeconds = 6,
            pingCount = 10,
            chunkSizes = listOf(100_000L, 1_000_000L, 5_000_000L),
            maxBytesPerPhase = 25_000_000L,
            warmupSeconds = 1.5,
        )
    }
}

/** Errores de medición con mensajes en español. */
enum class SpeedTestError(val message: String) {
    NO_INTERNET("No hay conexión a internet. Revisa tu WiFi o tus datos móviles."),
    TIMEOUT("El servidor tardó demasiado en responder. Inténtalo de nuevo."),
    SERVER_UNAVAILABLE("El servidor de medición no está disponible en este momento."),
    RATE_LIMITED("El servidor limitó temporalmente las pruebas desde tu conexión por hacer muchas seguidas. Espera un rato (puede ser hasta una hora) o elige otro servidor en Ajustes."),
    UNKNOWN("Ocurrió un error inesperado durante la prueba."),
}

class SpeedTestException(val error: SpeedTestError, cause: Throwable? = null) :
    Exception(error.message, cause)

enum class SpeedUnit(val label: String) { MBPS("Mbps"), MBYTES("MB/s") }

enum class ThemeMode(val label: String) { DARK("Oscuro"), LIGHT("Claro"), SYSTEM("Del sistema") }

/** Servidores de medición disponibles (el nombre del enum se guarda en DataStore: no renombrar). */
enum class ServerType(val label: String, val description: String) {
    CLOUDFLARE("Cloudflare", "speed.cloudflare.com · red global, varias conexiones"),
    MLAB("Google · M-Lab", "NDT7 de Measurement Lab, el servicio de la prueba de Google · 1 conexión, 10 s"),
    LIBRESPEED_PUBLIC("LibreSpeed público", "Servidores voluntarios de librespeed.org · automático o a elegir"),
    LIBRESPEED("LibreSpeed propio", "Tu propio servidor LibreSpeed (URL)"),
}

/** Preferencias del usuario (persistidas en DataStore). */
data class AppSettings(
    val unit: SpeedUnit = SpeedUnit.MBPS,
    val durationSeconds: Int = 12,
    val connections: Int = 6,
    val serverType: ServerType = ServerType.CLOUDFLARE,
    val libreSpeedUrl: String = "",
    /** Servidor elegido de la lista pública de LibreSpeed (0 = automático, el de menor ping). */
    val libreSpeedPublicId: Int = 0,
    /** El usuario aceptó que M-Lab publique sus resultados, incluida su IP. */
    val mlabConsent: Boolean = false,
    /** Velocidad contratada con el proveedor, en Mbps (0 = sin configurar). */
    val planDownMbps: Int = 0,
    val planUpMbps: Int = 0,
    /** Días que se conserva el historial (0 = para siempre). */
    val retentionDays: Int = 0,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val warnMobileData: Boolean = true,
    val monitorEnabled: Boolean = false,
    val monitorIntervalMinutes: Int = 60,
    val monitorWifiOnly: Boolean = true,
    val alertEnabled: Boolean = false,
    val alertThresholdMbps: Int = 20,
) {
    companion object {
        val DURATIONS = listOf(8, 12, 20)
        val MONITOR_INTERVALS = listOf(30, 60, 180, 360)
        val RETENTION_DAYS = listOf(0, 30, 90, 365)
        const val MIN_CONNECTIONS = 1
        const val MAX_CONNECTIONS = 16
    }
}
