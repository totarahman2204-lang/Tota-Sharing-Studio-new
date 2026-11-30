package com.example.model

enum class TransferDirection {
  ANDROID_TO_WINDOWS,
  WINDOWS_TO_ANDROID,
}

enum class TransferStatus {
  ACTIVE,
  COMPLETED,
  FAILED,
  CANCELLED,
}

data class NetworkEndpoint(
  val interfaceName: String,
  val ipAddress: String,
  val label: String,
  val isHotspot: Boolean,
  val isPrimary: Boolean,
) {
  fun urlForPort(port: Int): String = "http://$ipAddress:$port"
}

data class DeviceConnectionStatus(
  val isWifiEnabled: Boolean = false,
  val isWifiConnected: Boolean = false,
  val isHotspotEnabled: Boolean = false,
  val isLocalOnlyHotspotActive: Boolean = false,
  val localHotspotSsid: String? = null,
  val localHotspotPassphrase: String? = null,
  val isStartingHotspot: Boolean = false,
  val lastActionMessage: String? = null,
) {
  fun hasActiveLocalConnection(endpoints: List<NetworkEndpoint>): Boolean {
    return endpoints.isNotEmpty() &&
      (isWifiConnected || isHotspotEnabled || isLocalOnlyHotspotActive || endpoints.any { !it.ipAddress.startsWith("127.") })
  }
}

data class MountedFolder(
  val id: String,
  val treeUriString: String,
  val displayName: String,
  val canWrite: Boolean,
  val addedAt: Long,
)

data class SharedQuickFile(
  val id: String,
  val uriString: String,
  val displayName: String,
  val mimeType: String,
  val sizeBytes: Long,
  val addedAt: Long,
)

data class TransferRecord(
  val id: String,
  val fileName: String,
  val relativePath: String,
  val direction: TransferDirection,
  val totalBytes: Long,
  val transferredBytes: Long,
  val speedBytesPerSec: Long,
  val status: TransferStatus,
  val mimeType: String,
  val localUriString: String? = null,
  val timestampMs: Long = System.currentTimeMillis(),
  val errorMessage: String? = null,
) {
  val progressFraction: Float
    get() =
      when {
        status == TransferStatus.COMPLETED -> 1f
        totalBytes > 0L -> (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        else -> 0f
      }
}

data class ClipMessage(
  val id: String,
  val text: String,
  val sender: String,
  val timestampMs: Long = System.currentTimeMillis(),
)

data class ServerConfig(
  val port: Int = 8080,
  val pinEnabled: Boolean = false,
  val pinCode: String = "4829",
  val deviceName: String = android.os.Build.MODEL ?: "Android Studio Device",
  val uploadDestinationFolderId: String = "downloads",
)

data class ServerRuntimeState(
  val isRunning: Boolean = false,
  val port: Int = 8080,
  val endpoints: List<NetworkEndpoint> = emptyList(),
  val activeTransfersCount: Int = 0,
  val currentSpeedBytesPerSec: Long = 0L,
  val totalBytesSent: Long = 0L,
  val totalBytesReceived: Long = 0L,
  val errorMessage: String? = null,
) {
  val primaryEndpoint: NetworkEndpoint?
    get() = endpoints.firstOrNull { it.isPrimary } ?: endpoints.firstOrNull()

  val primaryUrl: String?
    get() = primaryEndpoint?.urlForPort(port)
}
