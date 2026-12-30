package com.velonet.app.data.repository

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.velonet.app.domain.model.ConnectionType
import com.velonet.app.domain.model.NetworkInfo
import com.velonet.app.domain.repository.NetworkInfoRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lee el tipo de conexión con ConnectivityManager. El nombre WiFi solo se obtiene con permiso
 * de ubicación y la generación móvil (4G/5G) solo con READ_PHONE_STATE; sin ellos la app
 * sigue funcionando con la información básica.
 */
@Singleton
class NetworkInfoRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : NetworkInfoRepository {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val telephony = context.getSystemService(TelephonyManager::class.java)

    override val networkInfo: Flow<NetworkInfo> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(current()) }
            override fun onLost(network: Network) { trySend(current()) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(current()) }
        }
        trySend(current())
        connectivity.registerDefaultNetworkCallback(callback)
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.conflate().distinctUntilChanged()

    override fun current(): NetworkInfo {
        val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkInfo(ConnectionType.NONE)
        }
        val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                NetworkInfo(ConnectionType.WIFI, wifiName = readSsid(), isMetered = metered)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                NetworkInfo(ConnectionType.ETHERNET, isMetered = metered)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                NetworkInfo(
                    ConnectionType.MOBILE,
                    mobileGeneration = readGeneration(),
                    carrier = telephony?.networkOperatorName?.takeIf { it.isNotBlank() },
                    isMetered = true,
                )
            else -> NetworkInfo(ConnectionType.OTHER, isMetered = metered)
        }
    }

    @Suppress("DEPRECATION") // allNetworks: basta con una consulta puntual
    override fun isBlockedBySystem(): Boolean {
        if (context.getSystemService(PowerManager::class.java)?.isDeviceIdleMode == true) return true
        // activeNetwork es null si no hay red O si está bloqueada para esta app: se distingue
        // mirando si el sistema tiene alguna red con internet comprobado.
        return connectivity.activeNetwork == null && connectivity.allNetworks.any { n ->
            connectivity.getNetworkCapabilities(n)?.let {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
        }
    }

    override fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun hasPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun readSsid(): String? {
        if (!hasLocationPermission()) return null
        return runCatching {
            val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            val ssid = wifi.connectionInfo?.ssid?.trim('"')
            ssid?.takeIf { it.isNotBlank() && it != WifiManager.UNKNOWN_SSID.trim('<', '>') && it != "<unknown ssid>" }
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // códigos CDMA/EVDO antiguos, aún presentes en algunas redes
    private fun readGeneration(): String? {
        if (!hasPhoneStatePermission() || telephony == null) return null
        return runCatching {
            when (telephony.dataNetworkType) {
                TelephonyManager.NETWORK_TYPE_NR -> "5G"
                TelephonyManager.NETWORK_TYPE_LTE, TelephonyManager.NETWORK_TYPE_IWLAN -> "4G"
                TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
                TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
                TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_EVDO_0,
                TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B,
                TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
                TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS,
                TelephonyManager.NETWORK_TYPE_CDMA, TelephonyManager.NETWORK_TYPE_1xRTT,
                TelephonyManager.NETWORK_TYPE_GSM -> "2G"
                else -> null
            }
        }.getOrNull()
    }
}
