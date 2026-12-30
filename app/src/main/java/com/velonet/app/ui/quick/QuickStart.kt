package com.velonet.app.ui.quick

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.velonet.app.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Petición de iniciar una prueba llegada desde fuera de la app; la atiende la pantalla Prueba. */
object StartTestRequest {
    const val ACTION = "com.velonet.app.action.START_TEST"
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending

    fun handle(intent: Intent?) { if (intent?.action == ACTION) _pending.value = true }
    fun consume() { _pending.value = false }

    fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(ACTION)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}

/** Botón del panel de ajustes rápidos: abre VeloNet y empieza una prueba. */
class SpeedTestTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // la variante con Intent solo se usa antes de Android 14
    @Suppress("DEPRECATION")
    override fun onClick() {
        val intent = StartTestRequest.intent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
