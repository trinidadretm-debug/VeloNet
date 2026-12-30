package com.velonet.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.velonet.app.domain.model.AppSettings
import com.velonet.app.domain.repository.SettingsRepository
import com.velonet.app.ui.navigation.VeloNetNavHost
import com.velonet.app.ui.theme.VeloNetTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settingsRepository: SettingsRepository

    /** Ajustes leídos antes de quitar la pantalla de inicio (evita el parpadeo de tema). */
    private var initialSettings: AppSettings? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // La pantalla de inicio se mantiene solo hasta leer DataStore (unos milisegundos).
        splash.setKeepOnScreenCondition { initialSettings == null }
        lifecycleScope.launch { initialSettings = settingsRepository.settings.first() }

        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = initialSettings ?: AppSettings(),
            )
            VeloNetTheme(mode = settings.themeMode) {
                VeloNetNavHost()
            }
        }
    }
}
