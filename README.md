# VeloNet — Medidor de velocidad de internet para Android

App nativa (Kotlin + Jetpack Compose) que mide **descarga, subida, ping, jitter, pérdida y latencia bajo carga (bufferbloat)** usando los servidores públicos de Cloudflare, guarda un historial y puede vigilar tu conexión en segundo plano.

Para medir sin buscar la app: mantén pulsado su icono → **Medir velocidad**, o añade el botón **Medir velocidad** al panel de ajustes rápidos.

| Pestaña | Qué hace |
|---|---|
| **Prueba** | Botón INICIAR con pulso, velocímetro con escala no lineal, gráfica en vivo, tarjetas por fase, calificación final, compartir |
| **Historial** | Lista (Room), filtros por red y fechas, gráfica de evolución, promedio / máximo / mínimo, deslizar para borrar (con Deshacer), exportar CSV, comparar por red, servidor y hora, e informe PDF de 30 días para tu proveedor |
| **Monitor** | Pruebas automáticas (WorkManager) cada 30 min / 1 h / 3 h / 6 h, "solo WiFi", línea de tiempo de 24 h, registro de caídas, aviso por umbral, consumo mensual estimado |
| **Ajustes** | Mbps o MB/s, duración (8/12/20 s), conexiones (1–16), servidor Cloudflare o LibreSpeed, plan contratado, conservación del historial, tema, aviso de datos móviles, consumo estimado |

---

## 1. Cómo compilar

**Requisitos**
- Android Studio (Narwhal o posterior) **o** solo la línea de comandos con el Android SDK instalado (plataforma 36).
- **JDK 17 o 21** para Gradle. El proyecto usa Gradle 8.14.3 + AGP 8.13.2, que **no corren sobre Java 25**.
  - En Android Studio: *Settings → Build Tools → Gradle → Gradle JDK* → elige un JDK 17/21 (p. ej. el que Android Studio descarga en `~/.jdks`).

**Desde Android Studio:** *File → Open* → carpeta del proyecto → espera la sincronización → ▶ Run.

**Desde la terminal (PowerShell):**

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\corretto-21.0.13"
```

```powershell
.\gradlew.bat assembleDebug
```

El APK queda en `app\build\outputs\apk\debug\app-debug.apk`.

**Pruebas unitarias** (motor de medición contra un servidor simulado, estadística, caídas, comparativas, informe, CSV):

```powershell
.\gradlew.bat test
```

### Versión release (la rápida, recomendada para el teléfono)

```powershell
.\gradlew.bat assembleRelease
```

Genera `app\build\outputs\apk\release\app-release.apk` (~2 MB, optimizado con R8). Es **mucho más fluido** que el APK de depuración. Si existe un `keystore.properties` en la raíz se firma con tu clave (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`); si no, con la clave de depuración, válido para instalar en tus equipos pero no para Google Play. El archivo de claves no se sube a git: **guarda una copia de `keystore.properties` y del `.jks`**, porque sin ellos no podrás publicar actualizaciones. Un APK firmado con otra clave no se instala encima del anterior; hay que desinstalarlo, y eso borra el historial.

## 2. Instalar el APK en el teléfono

**Opción A — con cable (ADB)**
1. En el teléfono: *Ajustes → Acerca del teléfono* → toca 7 veces "Número de compilación" para activar las opciones de desarrollador.
2. *Opciones de desarrollador → Depuración USB* → activar. Conecta el cable y acepta la huella del PC.
3. Instala:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

**Opción B — sin cable:** copia `app-debug.apk` al teléfono (Drive, WhatsApp, USB…), ábrelo y permite "Instalar apps desconocidas" para la app desde la que lo abres.

**Opción C:** con el teléfono conectado, ▶ Run en Android Studio instala y abre la app.

## 3. Cómo funciona el algoritmo de medición

Todo el código está en `app/src/main/java/com/velonet/app/data/measurement/SpeedTestEngine.kt` (comentado en español) y la estadística pura en `domain/stats/SpeedStats.kt`.

### Cliente HTTP dedicado
OkHttp sin caché, HTTP/2 activado, timeouts amplios, **sin reintentos automáticos** (duplicarían bytes) y con `Accept-Encoding: identity` para que el gzip transparente no infle los bytes contados.
Con HTTP/2, varias peticiones al mismo host se multiplexan en **una** conexión TCP; por eso **cada conexión paralela usa su propio pool**, garantizando N conexiones TCP reales.

### Fases
0. **Metadatos:** IP pública, centro de datos (colo) y país desde `/cdn-cgi/trace` (y `/meta` si el servidor lo permite).
1. **Ping y jitter** — 20 peticiones vacías (`__down?bytes=0`) **secuenciales** por la misma conexión.
   - Se descarta la primera (DNS + TCP + handshake TLS).
   - **Ping = mediana**; **jitter = media de |pᵢ − pᵢ₋₁|**; **pérdida = fallidas o con timeout (3 s) / total**.
   - Si el servidor envía `Server-Timing: cfRequestDuration`, se resta ese tiempo de procesamiento.
2. **Descarga** — 6 conexiones (configurable 1–16) durante 12 s (8/12/20). Cada conexión pide bloques crecientes **100 KB → 1 MB → 10 MB → 25 MB** en bucle; el stream se lee en buffers de **64 KB** y se suma a un **contador atómico** compartido.
   - Un muestreador lee el contador **cada 100 ms** usando el tiempo real transcurrido (`System.nanoTime`).
   - **Resultado final:** se descartan las muestras de los primeros **2 s** (slow start de TCP) y se promedia el resto **quitando el 10 % más alto y el 10 % más bajo** (media recortada).
   - Al gauge y a la gráfica llega una media móvil de ~0,8 s para que la aguja no tiemble (no afecta al cálculo final).
3. **Subida** — mismo esquema con `POST /__up`. Los datos se generan **una sola vez** (1 MB aleatorio, para que nada los comprima) y se reutilizan. Un `RequestBody` propio (`CountingRequestBody`) cuenta los bytes **realmente escritos en el sink** en bloques de 64 KB.
4. **Latencia bajo carga** — durante descarga y subida, otra conexión hace un ping cada **500 ms**; se informa la mediana como "ping en descarga" y "ping en subida". La diferencia con el ping en reposo indica el bufferbloat.
5. **Detener** — cancela la corrutina y llama `Call.cancel()` sobre todas las peticiones registradas (`CallTracker`), así los sockets se cierran al instante aunque estén bloqueados leyendo.

**La UI no afecta a la medición:** todo corre en `Dispatchers.IO`, los trabajadores no tocan la UI y esta solo recibe una muestra agregada cada 100 ms.

**Consumo aproximado:** `velocidad / 8 × duración × 2 fases`. Ejemplo: 100 Mbps y 12 s ≈ 300 MB. El monitor automático usa un **modo ligero** (6 s, 4 conexiones, tope de 25 MB por fase ≈ 50 MB por prueba). Si el tope llega antes de los 1,5 s de calentamiento (enlaces de más de ~130 Mbps), se mide la segunda mitad de la fase; en enlaces muy rápidos el resultado es orientativo.

### Monitor y caídas
`MonitorWorker` (WorkManager, Hilt) no exige red como restricción a propósito: si se ejecuta sin conexión, guarda un evento **"Sin conexión"**. Antes de registrarlo se confirma con dos servicios independientes (y se repite a los 10 s): si solo falló el servidor de medición, o si Android le bloqueó la red a la app, no cuenta como caída. Las fallas consecutivas se agrupan en periodos de caída que terminan con la siguiente prueba exitosa (`domain/monitor/OutageCalculator.kt`). Con "solo WiFi", si el teléfono está en datos móviles la ejecución simplemente se omite.

## 4. Servidores disponibles (Ajustes → Servidor de medición)

| Servidor | Cómo mide | Notas |
|---|---|---|
| **Cloudflare** (predeterminado) | HTTP por bloques, varias conexiones TCP × 2 streams | Si Cloudflare limita los bloques grandes por hacer muchas pruebas seguidas (HTTP 429), la app sigue midiendo con bloques más pequeños y lo avisa |
| **Google · M-Lab** | NDT7 por WebSocket (Measurement Lab, el servicio que usa la prueba de velocidad de Google) | **Publica los resultados con tu IP**, por eso la app pide tu permiso antes de usarlo. Sigue su metodología: **1 conexión y 10 s**. En enlaces con mucha latencia o pérdida (p. ej. Starlink) la **subida** puede salir bastante más baja que con varias conexiones |
| **LibreSpeed público** | HTTP por bloques contra la lista de librespeed.org | "Automático" hace 3 pings a cada servidor y elige el de menor latencia; también puedes elegir uno de la lista |
| **LibreSpeed propio** | HTTP por bloques contra tu URL | Ver la sección siguiente |

Fast.com (Netflix) y Speedtest de Ookla **no** tienen API pública, por eso no están.

El velocímetro usa la **misma unidad que el número** (Mbps: 0–1G; MB/s: 0–200). Para comparar con Speedtest, deja la unidad en **Mbps**.

### Configurar un servidor LibreSpeed propio

La capa de servidor está detrás de la interfaz `SpeedTestServer` (`data/server/`). `CloudflareServer` es la predeterminada y `LibreSpeedServer` ya está implementada con los endpoints estándar del backend de LibreSpeed:

| Uso | Endpoint |
|---|---|
| Descarga | `GET  {URL}/backend/garbage.php?ckSize=N` (N bloques de 1 MiB) |
| Ping | `GET  {URL}/backend/empty.php` |
| Subida | `POST {URL}/backend/empty.php` |
| IP / ISP | `GET  {URL}/backend/getIP.php?isp=true` |

**Pasos (Docker, lo más simple):**

```powershell
docker run -d --name librespeed -p 8080:8080 -e MODE=standalone ghcr.io/librespeed/speedtest:latest
```

1. Publícalo con **HTTPS** (detrás de Caddy, Nginx o un túnel de Cloudflare). La app solo acepta URLs `https://`, porque Android bloquea HTTP sin cifrar.
2. Comprueba en el navegador que `https://tu-dominio/backend/empty.php` responde (vacío, código 200).
3. En la app: **Ajustes → Servidor → LibreSpeed** y escribe la URL raíz, p. ej. `https://speed.midominio.com`. Mientras la URL no sea válida se sigue usando Cloudflare.

Si tu instalación usa otras rutas (p. ej. el backend en Go `speedtest-go`, que sirve `/backend/garbage`, sin `.php`), ajusta las rutas en `LibreSpeedServer.kt`. Para agregar cualquier otro backend basta con implementar `SpeedTestServer` y devolverlo desde `ServerProvider`; el motor no cambia.

## Panel de la antena Starlink

En **Monitor → Antena Starlink** la app lee el estado de tu antena directamente en la red local
(`http://192.168.100.1:9201`, la misma interfaz gRPC-Web que usa la app oficial) y lo muestra en vivo cada segundo:

- Estado (conectada, obstruida o sin servicio, con la causa), tiempo encendida y país.
- Latencia y pérdida de paquetes hacia la red de Starlink, y porcentaje del cielo obstruido.
- Tráfico en uso ahora mismo (bajada y subida), con gráficas de los últimos 2 minutos.
- Alertas de la antena (temperatura, mástil, Ethernet lenta…), satélites GPS, velocidad Ethernet, orientación, hardware y software.

Al terminar cada prueba, si hay una antena en la red, el resultado incluye **"Antena Starlink al terminar"**
con obstrucción y pérdida en ese momento, para saber si una prueba lenta coincidió con un problema de la antena.

Notas:
- Solo funciona conectado a la red de Starlink (router Starlink, o tu router en modo bypass si puede llegar a 192.168.100.1).
- La interfaz **no es oficial**: Starlink puede cambiarla. El lector de protobuf (`data/starlink/Starlink.kt`) solo usa campos comprobados contra una antena real.
- Es la única excepción a HTTPS de la app (`res/xml/network_security_config.xml` permite HTTP solo para 192.168.100.1).
- Starlink no publica servidores de prueba de velocidad, por eso no aparece como servidor de medición.

## 5. Permisos

| Permiso | Para qué | Si se rechaza |
|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Medir y detectar el tipo de red | — (obligatorios) |
| `ACCESS_FINE_LOCATION` | Solo leer el nombre de la red WiFi (Android lo exige) | Se muestra "WiFi" sin nombre |
| `READ_PHONE_STATE` | Saber si es 4G / 5G | Se muestra "Datos móviles" |
| `POST_NOTIFICATIONS` (Android 13+) | Avisos del monitor por velocidad baja | No hay avisos |

Ubicación y estado del teléfono se piden en tiempo de ejecución, explicando el motivo (chip de red en la pantalla Prueba, o en Ajustes → Permisos opcionales).

## 6. Estructura

```
app/src/main/java/com/velonet/app/
├─ di/            Módulos de Hilt (OkHttp de medición, Room, DataStore, repositorios)
├─ domain/        Modelos, estadística pura, calificación, caídas, interfaces de repositorio
├─ data/          Servidores (Cloudflare/LibreSpeed), motor de medición, Room, DataStore,
│                 info de red, WorkManager, exportación CSV
└─ ui/            Tema, componentes Canvas (gauge, gráficas), pantallas y ViewModels
```

**Stack:** Kotlin 2.2 · Compose (BOM 2025.10) + Material 3 · Hilt 2.57 · OkHttp 4.12 · Coroutines/Flow · Room 2.8 · DataStore · WorkManager · minSdk 26 · compile/targetSdk 36 · Gradle Kotlin DSL + version catalog (`gradle/libs.versions.toml`).
