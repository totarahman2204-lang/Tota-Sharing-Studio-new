package com.example.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.model.DeviceConnectionStatus
import com.example.model.NetworkEndpoint
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

object NetworkUtils {

  fun classifyEndpoint(interfaceName: String, ipAddress: String): Pair<Boolean, String> {
    val name = interfaceName.lowercase(Locale.ROOT)
    val isHotspot =
      name.startsWith("ap") ||
        name.startsWith("swlan") ||
        name.startsWith("softap") ||
        name.startsWith("p2p") ||
        name == "wlan1" ||
        name == "wlan2" ||
        ipAddress.startsWith("192.168.43.") ||
        ipAddress.startsWith("192.168.137.") ||
        ipAddress.startsWith("192.168.49.") ||
        (name.startsWith("wlan") && ipAddress.endsWith(".1"))

    val label =
      when {
        isHotspot -> "Hotspot"
        name.startsWith("wlan") -> "Wi-Fi"
        name.startsWith("rndis") || name.startsWith("usb") -> "USB"
        name.startsWith("eth") -> "LAN"
        else -> "Wi-Fi"
      }
    return isHotspot to label
  }

  fun discoverLocalEndpoints(): List<NetworkEndpoint> {
    val found = mutableListOf<NetworkEndpoint>()
    try {
      val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
      while (interfaces.hasMoreElements()) {
        val ni = interfaces.nextElement()
        if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
        val name = ni.name.lowercase(Locale.ROOT)
        if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet") || name.startsWith("ccmni")) {
          // Skip VPN tunnels and cellular data interfaces; we only want local Wi-Fi / Hotspot / LAN
          continue
        }
        val addrs = ni.inetAddresses
        while (addrs.hasMoreElements()) {
          val addr = addrs.nextElement()
          if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
            val ip = addr.hostAddress ?: continue
            val (isHotspot, label) = classifyEndpoint(name, ip)
            found.add(
              NetworkEndpoint(
                interfaceName = name,
                ipAddress = ip,
                label = label,
                isHotspot = isHotspot,
                isPrimary = false,
              )
            )
          }
        }
      }
    } catch (_: Exception) {
    }

    if (found.isEmpty()) return emptyList()

    val sorted =
      found.sortedWith(
        compareByDescending<NetworkEndpoint> {
            it.interfaceName.startsWith("wlan") || it.isHotspot
          }
          .thenByDescending { it.ipAddress.startsWith("192.168.") }
          .thenByDescending { it.ipAddress.startsWith("10.") }
          .thenBy { it.interfaceName }
      )
    return sorted.mapIndexed { index, ep -> ep.copy(isPrimary = index == 0) }
  }

  fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt().coerceIn(0, units.lastIndex)
    val value = bytes / 1024.0.pow(digitGroups.toDouble())
    return if (digitGroups == 0) {
      "$bytes B"
    } else {
      String.format(Locale.US, "%.2f %s", value, units[digitGroups])
    }
  }

  fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    return "${formatBytes(bytesPerSec)}/s"
  }

  fun generateQrBitmap(content: String, sizePx: Int = 512): ImageBitmap? {
    return try {
      val hints = mapOf(EncodeHintType.MARGIN to 1)
      val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
      val pixels = IntArray(sizePx * sizePx)
      for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
          pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
        }
      }
      val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
      bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
      bmp.asImageBitmap()
    } catch (_: Exception) {
      null
    }
  }

  fun inspectDeviceConnection(
    context: Context,
    endpoints: List<NetworkEndpoint> = discoverLocalEndpoints(),
    isLocalOnlyHotspotActive: Boolean = false,
    localHotspotSsid: String? = null,
    localHotspotPassphrase: String? = null,
    isStartingHotspot: Boolean = false,
    lastActionMessage: String? = null,
  ): DeviceConnectionStatus {
    val wifiManager =
      context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    val cm =
      context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    val wifiEnabled =
      try {
        wifiManager?.isWifiEnabled == true
      } catch (_: Exception) {
        false
      }

    var wifiConnected = false
    try {
      if (cm != null) {
        @Suppress("DEPRECATION")
        for (net in cm.allNetworks) {
          val caps = cm.getNetworkCapabilities(net) ?: continue
          if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            wifiConnected = true
            break
          }
        }
      }
    } catch (_: Exception) {
    }
    if (!wifiConnected && endpoints.any { !it.isHotspot && it.interfaceName.startsWith("wlan") }) {
      wifiConnected = true
    }

    var systemApEnabled = false
    try {
      if (wifiManager != null) {
        val method = wifiManager.javaClass.getDeclaredMethod("isWifiApEnabled")
        method.isAccessible = true
        systemApEnabled = (method.invoke(wifiManager) as? Boolean) == true
      }
    } catch (_: Exception) {
    }

    val hotspotEnabled =
      isLocalOnlyHotspotActive || systemApEnabled || endpoints.any { it.isHotspot }

    return DeviceConnectionStatus(
      isWifiEnabled = wifiEnabled,
      isWifiConnected = wifiConnected,
      isHotspotEnabled = hotspotEnabled,
      isLocalOnlyHotspotActive = isLocalOnlyHotspotActive,
      localHotspotSsid = localHotspotSsid,
      localHotspotPassphrase = localHotspotPassphrase,
      isStartingHotspot = isStartingHotspot,
      lastActionMessage = lastActionMessage,
    )
  }
}
