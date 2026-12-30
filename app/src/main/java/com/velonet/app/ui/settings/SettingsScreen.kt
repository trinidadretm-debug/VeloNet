package com.velonet.app.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.velonet.app.data.repository.HistoryCleaner
import com.velonet.app.data.server.LibreSpeedEntry
import com.velonet.app.data.server.LibreSpeedServer
import com.velonet.app.data.server.ServerCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.model.ServerType
import com.velonet.app.domain.model.SpeedUnit
import com.velonet.app.domain.model.ThemeMode
import com.velonet.app.domain.repository.NetworkInfoRepository
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.domain.stats.SpeedStats
import com.velonet.app.ui.components.InfoRow
import com.velonet.app.ui.components.SectionLabel
import com.velonet.app.ui.components.SegmentedControl
import com.velonet.app.ui.components.ToggleRow
import com.velonet.app.ui.components.VeloCard
import com.velonet.app.ui.theme.MonoFamily
import com.velonet.app.ui.theme.Velo
import com.velonet.app.ui.theme.VeloType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository,
    private val networkInfo: NetworkInfoRepository,
    private val catalog: ServerCatalog,
    private val cleaner: HistoryCleaner,
) : ViewModel() {
    private val _publicServers = MutableStateFlow<List<LibreSpeedEntry>>(emptyList())
    val publicServers: StateFlow<List<LibreSpeedEntry>> = _publicServers
    private val _loadingServers = MutableStateFlow(false)
    val loadingServers: StateFlow<Boolean> = _loadingServers

    fun loadPublicServers(force: Boolean = false) {
        if (_loadingServers.value || (_publicServers.value.isNotEmpty() && !force)) return
        viewModelScope.launch {
            _loadingServers.value = true
            _publicServers.value = catalog.libreSpeedServers(forceRefresh = force)
            _loadingServers.value = false
        }
    }

    fun setPublicId(id: Int) = viewModelScope.launch { repo.setLibreSpeedPublicId(id) }

    val settings: StateFlow<AppSettings> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    fun hasPhonePermission() = networkInfo.hasPhoneStatePermission()
    fun hasLocationPermission() = networkInfo.hasLocationPermission()

    fun setUnit(u: SpeedUnit) = viewModelScope.launch { repo.setUnit(u) }
    fun setDuration(s: Int) = viewModelScope.launch { repo.setDuration(s) }
    fun setConnections(n: Int) = viewModelScope.launch { repo.setConnections(n) }
    fun setServer(t: ServerType) = viewModelScope.launch { repo.setServerType(t) }
    fun acceptMlab() = viewModelScope.launch {
        repo.setMlabConsent(true)
        repo.setServerType(ServerType.MLAB)
    }
    fun setPlan(down: Int, up: Int) = viewModelScope.launch { repo.setPlan(down, up) }
    fun setRetention(days: Int) = viewModelScope.launch {
        repo.setRetentionDays(days)
        cleaner.clean()
    }
    fun setLibreUrl(url: String) = viewModelScope.launch { repo.setLibreSpeedUrl(url) }
    fun setTheme(m: ThemeMode) = viewModelScope.launch { repo.setThemeMode(m) }
    fun setWarnMobile(v: Boolean) = viewModelScope.launch { repo.setWarnMobileData(v) }
}

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val c = Velo.colors
    var confirmRetention by remember { mutableStateOf<Int?>(null) }
    var askMlabConsent by remember { mutableStateOf(false) }
    var phoneGranted by remember { mutableStateOf(viewModel.hasPhonePermission()) }
    var locationGranted by remember { mutableStateOf(viewModel.hasLocationPermission()) }
    val phoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { phoneGranted = it }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationGranted = viewModel.hasLocationPermission()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Ajustes", style = VeloType.title, color = c.text)

        SectionLabel("Medición")
        VeloCard(Modifier.fillMaxWidth()) {
            Label("Unidad")
            SegmentedControl(SpeedUnit.entries, s.unit, { it.label }, viewModel::setUnit)
            Spacer(Modifier.height(12.dp))
            Label("Duración de cada fase")
            SegmentedControl(AppSettings.DURATIONS, s.durationSeconds, { "$it s" }, viewModel::setDuration)
            Spacer(Modifier.height(12.dp))

            // El slider guarda solo al soltar, para no escribir en DataStore en cada pixel.
            var connections by remember(s.connections) { mutableFloatStateOf(s.connections.toFloat()) }
            Row {
                Label("Conexiones en paralelo", Modifier.weight(1f))
                Text("${connections.roundToInt()}", fontFamily = MonoFamily, fontWeight = FontWeight.Bold, color = c.text)
            }
            Slider(
                value = connections,
                onValueChange = { connections = it },
                onValueChangeFinished = { viewModel.setConnections(connections.roundToInt()) },
                valueRange = AppSettings.MIN_CONNECTIONS.toFloat()..AppSettings.MAX_CONNECTIONS.toFloat(),
                steps = AppSettings.MAX_CONNECTIONS - AppSettings.MIN_CONNECTIONS - 1,
                colors = SliderDefaults.colors(thumbColor = c.cyan, activeTrackColor = c.cyan, inactiveTrackColor = c.surfaceAlt),
            )
            Text("Más conexiones aprovechan mejor enlaces rápidos (fibra, 5G).", style = VeloType.caption, color = c.textMuted)
        }

        SectionLabel("Consumo de datos aproximado por prueba")
        VeloCard(Modifier.fillMaxWidth()) {
            listOf(10.0, 50.0, 100.0, 500.0).forEach { speed ->
                InfoRow(
                    "Con ${speed.roundToInt()} Mbps",
                    "≈ ${SpeedStats.estimatedDataMB(speed, s.durationSeconds).roundToInt()} MB",
                    mono = true,
                )
            }
            Text(
                "Descarga + subida durante ${s.durationSeconds} s cada una. El monitor automático usa un modo ligero (≈ 50 MB máx.).",
                style = VeloType.caption, color = c.textMuted, modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(6.dp))
            ToggleRow(
                "Avisar antes de probar con datos móviles", s.warnMobileData, viewModel::setWarnMobile,
                subtitle = "Muestra el consumo estimado antes de empezar",
            )
        }

        SectionLabel("Servidor de medición")
        VeloCard(Modifier.fillMaxWidth(), padding = 6.dp) {
            ServerType.entries.forEach { type ->
                ServerOption(type, selected = s.serverType == type, onClick = {
                    if (type == ServerType.MLAB && !s.mlabConsent) askMlabConsent = true else viewModel.setServer(type)
                })
            }
        }
        when (s.serverType) {
            ServerType.LIBRESPEED_PUBLIC -> {
                val servers by viewModel.publicServers.collectAsStateWithLifecycle()
                val loading by viewModel.loadingServers.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { viewModel.loadPublicServers() }
                var showPicker by remember { mutableStateOf(false) }
                val current = servers.firstOrNull { it.id == s.libreSpeedPublicId }
                VeloCard(Modifier.fillMaxWidth(), onClick = { showPicker = true }) {
                    Text("Servidor LibreSpeed", style = VeloType.label, color = c.textMuted)
                    Text(
                        current?.name ?: if (s.libreSpeedPublicId == 0) "Automático (el de menor ping)" else "Servidor #${s.libreSpeedPublicId}",
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                    )
                    Text(
                        when {
                            loading -> "Cargando lista…"
                            servers.isEmpty() -> "No se pudo cargar la lista (sin conexión). Toca para reintentar."
                            else -> "${servers.size} servidores disponibles · toca para cambiar"
                        },
                        style = VeloType.caption, color = c.cyan,
                    )
                }
                if (showPicker) {
                    if (servers.isEmpty()) {
                        viewModel.loadPublicServers(force = true)
                        showPicker = false
                    } else {
                        PublicServerDialog(
                            servers = servers,
                            selectedId = s.libreSpeedPublicId,
                            onSelect = { viewModel.setPublicId(it); showPicker = false },
                            onDismiss = { showPicker = false },
                        )
                    }
                }
            }
            ServerType.LIBRESPEED -> VeloCard(Modifier.fillMaxWidth()) {
                var url by remember { mutableStateOf(s.libreSpeedUrl) }
                var edited by remember { mutableStateOf(false) }
                LaunchedEffect(s.libreSpeedUrl) { if (!edited) url = s.libreSpeedUrl }
                val valid = LibreSpeedServer.isValidUrl(url)
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        edited = true
                        // Si deja de ser válida se borra la guardada: así se usa Cloudflare, como dice el aviso.
                        viewModel.setLibreUrl(if (LibreSpeedServer.isValidUrl(it)) it else "")
                    },
                    label = { Text("URL de tu servidor LibreSpeed") },
                    placeholder = { Text("https://speed.midominio.com") },
                    singleLine = true,
                    isError = url.isNotBlank() && !valid,
                    supportingText = {
                        Text(if (url.isNotBlank() && !valid) "URL no válida: debe empezar por https:// (Android bloquea http://)" else "Se usarán /backend/garbage.php, empty.php y getIP.php")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.cyan, unfocusedBorderColor = c.border),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) Text("Mientras no haya una URL válida se usa Cloudflare.", style = VeloType.caption, color = c.yellow)
            }
            ServerType.MLAB -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!s.mlabConsent) {
                  Text("Falta tu permiso para usar M-Lab. Mientras tanto se usa Cloudflare.", style = VeloType.caption, color = c.yellow)
                  TextButton(onClick = { askMlabConsent = true }) { Text("Revisar y aceptar", color = c.cyan) }
                }
                Text(
                  "Measurement Lab es el servicio abierto detrás de la prueba de velocidad de Google. Sigue su metodología: " +
                      "una sola conexión y 10 s por fase, así que puede marcar menos que Cloudflare en conexiones muy rápidas o lejanas. " +
                      "M-Lab publica los resultados, incluida tu IP pública.",
                  style = VeloType.caption, color = c.textMuted,
                )
            }
            ServerType.CLOUDFLARE -> Unit
        }

        SectionLabel("Tu plan contratado")
        VeloCard(Modifier.fillMaxWidth()) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlanField("Descarga (Mbps)", s.planDownMbps, Modifier.weight(1f)) { viewModel.setPlan(it, s.planUpMbps) }
                PlanField("Subida (Mbps)", s.planUpMbps, Modifier.weight(1f)) { viewModel.setPlan(s.planDownMbps, it) }
            }
            Text(
                "Opcional. Cada resultado y el informe PDF mostrarán qué porcentaje de tu plan recibes.",
                style = VeloType.caption, color = c.textMuted, modifier = Modifier.padding(top = 6.dp),
            )
        }

        SectionLabel("Conservar el historial")
        VeloCard(Modifier.fillMaxWidth()) {
            SegmentedControl(
                AppSettings.RETENTION_DAYS, s.retentionDays,
                { if (it == 0) "Siempre" else if (it == 365) "1 año" else "$it días" },
                { days -> if (days == 0) viewModel.setRetention(0) else if (days != s.retentionDays) confirmRetention = days },
            )
        }

        SectionLabel("Apariencia")
        VeloCard(Modifier.fillMaxWidth()) {
            SegmentedControl(ThemeMode.entries, s.themeMode, { it.label }, viewModel::setTheme)
        }

        SectionLabel("Permisos opcionales")
        VeloCard(Modifier.fillMaxWidth()) {
            PermissionRow(
                "Nombre de la red WiFi", "Requiere ubicación (Android no da el SSID sin ella). No se guarda tu ubicación.",
                locationGranted,
            ) { locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
            PermissionRow(
                "Tipo de red móvil (4G/5G)", "Requiere estado del teléfono. Sin él se muestra \"Datos móviles\".",
                phoneGranted,
            ) { phoneLauncher.launch(Manifest.permission.READ_PHONE_STATE) }
        }

        Text("VeloNet 1.1 · Mediciones con ${s.serverType.label}", style = VeloType.caption, color = c.textMuted, modifier = Modifier.padding(top = 8.dp))
    }

    confirmRetention?.let { days ->
        AlertDialog(
            onDismissRequest = { confirmRetention = null },
            title = { Text("¿Borrar las pruebas antiguas?") },
            text = { Text("Se borrarán ahora, y de forma automática en adelante, las pruebas con más de $days días. No se pueden recuperar.") },
            confirmButton = { TextButton(onClick = { viewModel.setRetention(days); confirmRetention = null }) { Text("Borrar", color = c.red) } },
            dismissButton = { TextButton(onClick = { confirmRetention = null }) { Text("Cancelar") } },
        )
    }

    if (askMlabConsent) {
        MlabConsentDialog(
            onAccept = { viewModel.acceptMlab(); askMlabConsent = false },
            onDismiss = { askMlabConsent = false },
        )
    }
}

/** Campo numérico de Mbps; vacío equivale a 0 (sin configurar). */
@Composable
private fun PlanField(label: String, value: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    var edited by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    LaunchedEffect(value) { if (!edited) text = if (value == 0) "" else value.toString() }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            text = v.filter { it.isDigit() }.take(5)
            edited = true
            onChange(text.toIntOrNull() ?: 0)
        },
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Velo.colors.cyan, unfocusedBorderColor = Velo.colors.border),
        modifier = modifier,
    )
}

/** M-Lab pide consentimiento informado antes de medir, porque publica los resultados con la IP. */
@Composable
private fun MlabConsentDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    val c = Velo.colors
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tus resultados serán públicos") },
        text = {
            Column {
                Text(
                    "Measurement Lab guarda y publica los resultados de cada prueba para investigación, incluidos tu " +
                        "dirección IP pública, la fecha y la hora. También los de las pruebas del monitor automático.",
                )
                TextButton(onClick = { runCatching { uriHandler.openUri("https://www.measurementlab.net/privacy/") } }) {
                    Text("Leer la política de privacidad", color = c.cyan)
                }
            }
        },
        confirmButton = { TextButton(onClick = onAccept) { Text("Acepto") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, style = VeloType.label, color = Velo.colors.textMuted, modifier = modifier.padding(bottom = 6.dp))
}

@Composable
private fun PermissionRow(title: String, description: String, granted: Boolean, onRequest: () -> Unit) {
    val c = Velo.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = c.text)
            Text(description, style = VeloType.caption, color = c.textMuted)
        }
        if (granted) Text("Concedido", fontSize = 12.sp, color = c.green, modifier = Modifier.padding(top = 2.dp))
        else TextButton(onClick = onRequest) { Text("Permitir", color = c.cyan) }
    }
}

@Composable
private fun ServerOption(type: ServerType, selected: Boolean, onClick: () -> Unit) {
    val c = Velo.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.downloadBg else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = c.cyan, unselectedColor = c.textMuted))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(type.label, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = c.text)
            Text(type.description, style = VeloType.caption, color = c.textMuted)
        }
    }
}

@Composable
private fun PublicServerDialog(
    servers: List<LibreSpeedEntry>,
    selectedId: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Velo.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Servidor LibreSpeed") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    PickerRow("Automático", "Elige el de menor ping al iniciar", selectedId == 0) { onSelect(0) }
                }
                items(servers, key = { it.id }) { e ->
                    PickerRow(e.name, e.sponsor?.let { "Patrocina: $it" }, selectedId == e.id) { onSelect(e.id) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar", color = c.cyan) } },
    )
}

@Composable
private fun PickerRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    val c = Velo.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = c.cyan))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontSize = 14.sp, color = c.text)
            if (subtitle != null) Text(subtitle, style = VeloType.caption, color = c.textMuted)
        }
    }
}
