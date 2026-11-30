package com.example.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.model.DeviceConnectionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class DeviceConnectionController(private val appContext: Context) {

  private val mainHandler = Handler(Looper.getMainLooper())
  private var localHotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
  private var activeSsid: String? = null
  private var activePassphrase: String? = null

  private val _connectionStatus = MutableStateFlow(DeviceConnectionStatus())
  val connectionStatus: StateFlow<DeviceConnectionStatus> = _connectionStatus.asStateFlow()

  fun requiredHotspotPermission(): String? {
    return when {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.NEARBY_WIFI_DEVICES
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> Manifest.permission.ACCESS_FINE_LOCATION
      else -> null
    }
  }

  fun hasHotspotPermission(): Boolean {
    val perm = requiredHotspotPermission() ?: return true
    return ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
  }

  fun refreshStatus(message: String? = null): DeviceConnectionStatus {
    val endpoints = NetworkUtils.discoverLocalEndpoints()
    val snapshot =
      NetworkUtils.inspectDeviceConnection(
        context = appContext,
        endpoints = endpoints,
        isLocalOnlyHotspotActive = localHotspotReservation != null,
        localHotspotSsid = activeSsid,
        localHotspotPassphrase = activePassphrase,
        isStartingHotspot = _connectionStatus.value.isStartingHotspot,
        lastActionMessage = message ?: _connectionStatus.value.lastActionMessage,
      )
    _connectionStatus.value = snapshot
    return snapshot
  }

  @Suppress("DEPRECATION")
  fun requestEnableWifi(): WifiEnableResult {
    val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && wifiManager != null) {
      val ok =
        try {
          wifiManager.setWifiEnabled(true)
        } catch (_: Exception) {
          false
        }
      if (ok) {
        refreshStatus("Menyalakan Wi-Fi...")
        return WifiEnableResult.ENABLED_DIRECTLY
      }
    }
    return WifiEnableResult.OPEN_SYSTEM_PANEL
  }

  fun buildWifiPanelIntent(): Intent {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      Intent(Settings.Panel.ACTION_WIFI)
    } else {
      Intent(Settings.ACTION_WIFI_SETTINGS)
    }.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
  }

  fun buildHotspotSettingsIntent(): Intent {
    val tetherIntent =
      Intent().apply {
        setClassName("com.android.settings", "com.android.settings.TetherSettings")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    val pm = appContext.packageManager
    if (tetherIntent.resolveActivity(pm) != null) {
      return tetherIntent
    }
    return Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  @SuppressLint("MissingPermission")
  fun startLocalOnlyHotspot(
    onStarted: () -> Unit,
    onFallbackToSystemSettings: (reason: String) -> Unit,
  ) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
      onFallbackToSystemSettings("Hotspot otomatis membutuhkan Android 8+, membuka Pengaturan Hotspot")
      return
    }
    if (!hasHotspotPermission()) {
      onFallbackToSystemSettings("Izin perangkat sekitar/lokasi diperlukan untuk menyalakan Hotspot")
      return
    }
    if (localHotspotReservation != null) {
      refreshStatus("Hotspot aktif")
      onStarted()
      return
    }

    val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    if (wifiManager == null) {
      onFallbackToSystemSettings("Layanan Wi-Fi tidak tersedia di perangkat ini")
      return
    }

    _connectionStatus.update {
      it.copy(isStartingHotspot = true, lastActionMessage = "Menyalakan Hotspot...")
    }

    try {
      wifiManager.startLocalOnlyHotspot(
        object : WifiManager.LocalOnlyHotspotCallback() {
          override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation?) {
            if (reservation == null) {
              _connectionStatus.update { it.copy(isStartingHotspot = false) }
              onFallbackToSystemSettings("Hotspot gagal dimulai, silakan aktifkan lewat Pengaturan")
              return
            }
            localHotspotReservation = reservation
            val (ssid, pass) = extractHotspotCredentials(reservation)
            activeSsid = ssid
            activePassphrase = pass
            _connectionStatus.update {
              it.copy(
                isStartingHotspot = false,
                isLocalOnlyHotspotActive = true,
                isHotspotEnabled = true,
                localHotspotSsid = ssid,
                localHotspotPassphrase = pass,
                lastActionMessage = "Hotspot aktif",
              )
            }
            refreshStatus("Hotspot aktif")
            onStarted()
          }

          override fun onStopped() {
            localHotspotReservation = null
            activeSsid = null
            activePassphrase = null
            _connectionStatus.update {
              it.copy(
                isStartingHotspot = false,
                isLocalOnlyHotspotActive = false,
                localHotspotSsid = null,
                localHotspotPassphrase = null,
              )
            }
            refreshStatus()
          }

          override fun onFailed(reason: Int) {
            localHotspotReservation = null
            _connectionStatus.update { it.copy(isStartingHotspot = false) }
            val msg =
              when (reason) {
                ERROR_INCOMPATIBLE_MODE ->
                  "Mode Wi-Fi/Hotspot sedang dipakai sistem — aktifkan lewat Pengaturan Hotspot"
                ERROR_NO_CHANNEL -> "Channel Hotspot tidak tersedia — buka Pengaturan Hotspot"
                ERROR_TETHERING_DISALLOWED -> "Hotspot dibatasi sistem — buka Pengaturan Hotspot"
                else -> "Hotspot otomatis ditolak ($reason) — buka Pengaturan Hotspot"
              }
            refreshStatus(msg)
            onFallbackToSystemSettings(msg)
          }
        },
        mainHandler,
      )
    } catch (e: SecurityException) {
      _connectionStatus.update { it.copy(isStartingHotspot = false) }
      onFallbackToSystemSettings("Izin Hotspot belum diberikan: ${e.message}")
    } catch (e: Exception) {
      _connectionStatus.update { it.copy(isStartingHotspot = false) }
      onFallbackToSystemSettings(e.message ?: "Gagal menyalakan Hotspot otomatis")
    }
  }

  fun stopLocalOnlyHotspot() {
    try {
      localHotspotReservation?.close()
    } catch (_: Exception) {
    }
    localHotspotReservation = null
    activeSsid = null
    activePassphrase = null
    refreshStatus("Hotspot dimatikan")
  }

  @Suppress("DEPRECATION")
  private fun extractHotspotCredentials(
    reservation: WifiManager.LocalOnlyHotspotReservation
  ): Pair<String?, String?> {
    return try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val softAp = reservation.softApConfiguration
        val ssid =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            softAp?.wifiSsid?.toString()?.trim('"') ?: softAp?.ssid
          } else {
            softAp?.ssid
          }
        ssid to softAp?.passphrase
      } else {
        val cfg = reservation.wifiConfiguration
        cfg?.SSID?.trim('"') to cfg?.preSharedKey
      }
    } catch (_: Exception) {
      null to null
    }
  }

  enum class WifiEnableResult {
    ENABLED_DIRECTLY,
    OPEN_SYSTEM_PANEL,
  }

  companion object {
    @Volatile private var instance: DeviceConnectionController? = null

    fun get(context: Context): DeviceConnectionController {
      return instance
        ?: synchronized(this) {
          instance ?: DeviceConnectionController(context.applicationContext).also { instance = it }
        }
    }
  }
}
