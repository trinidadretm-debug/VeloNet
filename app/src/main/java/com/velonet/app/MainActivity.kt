package com.velonet.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.velonet.app.data.repository.HistoryCleaner
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.ui.navigation.VeloNetNavHost
import com.velonet.app.ui.quick.StartTestRequest
import com.velonet.app.ui.theme.VeloNetTheme
import com.velonet.app.ui.theme.isDark
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var historyCleaner: HistoryCleaner

    /** Ajustes leídos antes de quitar la pantalla de inicio (evita el parpadeo de tema). */
    private var initialSettings: AppSettings? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // La pantalla de inicio se mantiene solo hasta leer DataStore (unos milisegundos).
        splash.setKeepOnScreenCondition { initialSettings == null }
        // Solo al abrir de verdad: al girar la pantalla no se repite la prueba pedida.
        if (savedInstanceState == null) StartTestRequest.handle(intent)
        lifecycleScope.launch { historyCleaner.clean() }
        lifecycleScope.launch { initialSettings = settingsRepository.settings.first() }

        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = initialSettings ?: AppSettings(),
            )
            // Los iconos de las barras del sistema siguen el tema de la APP, no el del teléfono.
            val dark = settings.themeMode.isDark()
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(NAV_SCRIM_LIGHT, NAV_SCRIM_DARK) { dark },
                )
            }
            VeloNetTheme(mode = settings.themeMode) {
                VeloNetNavHost()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        StartTestRequest.handle(intent)
    }

    private companion object {
        // Los mismos velos que usa enableEdgeToEdge() por defecto (navegación con 3 botones).
        val NAV_SCRIM_LIGHT = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val NAV_SCRIM_DARK = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
