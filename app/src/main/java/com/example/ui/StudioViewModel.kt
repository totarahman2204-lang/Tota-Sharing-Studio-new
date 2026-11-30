package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioStudioCoordinator
import com.example.data.StudioRepository
import com.example.model.AudioStudioState
import com.example.model.ClipMessage
import com.example.model.DeviceConnectionStatus
import com.example.model.MountedFolder
import com.example.model.ServerConfig
import com.example.model.ServerRuntimeState
import com.example.model.SharedQuickFile
import com.example.model.TransferRecord
import com.example.network.DeviceConnectionController
import com.example.network.NetworkUtils
import com.example.service.SharingForegroundService
import com.example.storage.LocalFileGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

class StudioViewModel(application: Application) : AndroidViewModel(application) {

  private val appContext = application.applicationContext
  private val repository = StudioRepository.get(appContext)
  private val fileGateway = LocalFileGateway(appContext, repository)
  private val audioCoordinator = AudioStudioCoordinator.get(appContext)
  val connectionController = DeviceConnectionController.get(appContext)

  val config: StateFlow<ServerConfig> = repository.currentConfig
  val runtimeState: StateFlow<ServerRuntimeState> = repository.runtimeState
  val connectionStatus: StateFlow<DeviceConnectionStatus> = connectionController.connectionStatus
  val mountedFolders: StateFlow<List<MountedFolder>> = repository.mountedFolders
  val quickFiles: StateFlow<List<SharedQuickFile>> = repository.quickFiles
  val transfers: StateFlow<List<TransferRecord>> = repository.transfers
  val clips: StateFlow<List<ClipMessage>> = repository.clips
  val audioState: StateFlow<AudioStudioState> = audioCoordinator.state
  val remoteCameraBitmap: StateFlow<Bitmap?> = audioCoordinator.remoteCameraBitmap

  private val _awaitingConnectionForServer = MutableStateFlow(false)
  val awaitingConnectionForServer: StateFlow<Boolean> = _awaitingConnectionForServer.asStateFlow()

  private val _showConnectionSetupDialog = MutableStateFlow(false)
  val showConnectionSetupDialog: StateFlow<Boolean> = _showConnectionSetupDialog.asStateFlow()

  private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
  val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

  private var networkCallback: ConnectivityManager.NetworkCallback? = null

  init {
    viewModelScope.launch(Dispatchers.IO) {
      repository.hydrateInitialState()
      refreshNetworkEndpoints()
    }
    viewModelScope.launch {
      repository.incomingClipEvents.collect { clip ->
        _toastEvents.tryEmit("Teks dari ${clip.sender} otomatis disalin")
      }
    }
    registerNetworkListener()
  }

  fun toggleServer() {
    if (runtimeState.value.isRunning) {
      _awaitingConnectionForServer.value = false
      _showConnectionSetupDialog.value = false
      if (audioState.value.isLocalMicOn) audioCoordinator.stopLocalMic()
      SharingForegroundService.stop(appContext)
      return
    }

    viewModelScope.launch(Dispatchers.IO) {
      val endpoints = NetworkUtils.discoverLocalEndpoints()
      val status = connectionController.refreshStatus()
      repository.updateRuntimeState { it.copy(endpoints = endpoints) }

      if (status.hasActiveLocalConnection(endpoints)) {
        _awaitingConnectionForServer.value = false
        _showConnectionSetupDialog.value = false
        SharingForegroundService.start(appContext, config.value.port)
      } else {
        // Wi-Fi and Hotspot are both off/disconnected — prompt user to enable connection first
        _awaitingConnectionForServer.value = true
        _showConnectionSetupDialog.value = true
      }
    }
  }

  fun openConnectionSetupDialog() {
    refreshNetworkEndpoints()
    _showConnectionSetupDialog.value = true
  }

  fun dismissConnectionSetupDialog() {
    _showConnectionSetupDialog.value = false
    if (!runtimeState.value.isRunning) {
      _awaitingConnectionForServer.value = false
    }
  }

  fun startServerIfStopped(includeMic: Boolean = false) {
    if (!runtimeState.value.isRunning) {
      SharingForegroundService.start(appContext, config.value.port, includeMic = includeMic)
    }
  }

  fun refreshNetworkEndpoints() {
    viewModelScope.launch(Dispatchers.IO) {
      val endpoints = NetworkUtils.discoverLocalEndpoints()
      val status = connectionController.refreshStatus()
      repository.updateRuntimeState { it.copy(endpoints = endpoints) }

      if (_awaitingConnectionForServer.value && status.hasActiveLocalConnection(endpoints)) {
        _awaitingConnectionForServer.value = false
        _showConnectionSetupDialog.value = false
        if (!runtimeState.value.isRunning) {
          SharingForegroundService.start(appContext, config.value.port)
        }
      }
    }
  }

  fun onWifiEnableTriggered(openIntent: (Intent) -> Unit) {
    _awaitingConnectionForServer.value = true
    when (connectionController.requestEnableWifi()) {
      DeviceConnectionController.WifiEnableResult.ENABLED_DIRECTLY -> {
        _toastEvents.tryEmit("Menyalakan Wi-Fi...")
        pollEndpointsAfterToggle()
      }
      DeviceConnectionController.WifiEnableResult.OPEN_SYSTEM_PANEL -> {
        try {
          openIntent(connectionController.buildWifiPanelIntent())
        } catch (_: Exception) {
          _toastEvents.tryEmit("Buka Pengaturan Wi-Fi untuk menyalakan Wi-Fi")
        }
      }
    }
  }

  fun onHotspotPermissionResult(granted: Boolean, openSettingsFallback: (Intent) -> Unit) {
    if (!granted) {
      _toastEvents.tryEmit("Izin dibutuhkan untuk menyalakan Hotspot, membuka Pengaturan Hotspot...")
      try {
        openSettingsFallback(connectionController.buildHotspotSettingsIntent())
      } catch (_: Exception) {
      }
      return
    }
    _awaitingConnectionForServer.value = true
    connectionController.startLocalOnlyHotspot(
      onStarted = {
        _toastEvents.tryEmit("Hotspot aktif! Menyiapkan alamat lokal...")
        pollEndpointsAfterToggle()
      },
      onFallbackToSystemSettings = { reason ->
        _toastEvents.tryEmit(reason)
        try {
          openSettingsFallback(connectionController.buildHotspotSettingsIntent())
        } catch (_: Exception) {
        }
      },
    )
  }

  fun openSystemHotspotSettings(openIntent: (Intent) -> Unit) {
    _awaitingConnectionForServer.value = true
    try {
      openIntent(connectionController.buildHotspotSettingsIntent())
    } catch (_: Exception) {
      _toastEvents.tryEmit("Buka Pengaturan Hotspot perangkat Anda")
    }
  }

  fun stopLocalHotspot() {
    connectionController.stopLocalOnlyHotspot()
    refreshNetworkEndpoints()
    _toastEvents.tryEmit("Hotspot dimatikan")
  }

  private fun pollEndpointsAfterToggle() {
    viewModelScope.launch(Dispatchers.IO) {
      repeat(10) {
        delay(500L)
        val endpoints = NetworkUtils.discoverLocalEndpoints()
        val status = connectionController.refreshStatus()
        repository.updateRuntimeState { it.copy(endpoints = endpoints) }
        if (status.hasActiveLocalConnection(endpoints)) {
          if (_awaitingConnectionForServer.value) {
            _awaitingConnectionForServer.value = false
            _showConnectionSetupDialog.value = false
            if (!runtimeState.value.isRunning) {
              SharingForegroundService.start(appContext, config.value.port)
            }
          }
          return@launch
        }
      }
    }
  }

  fun updatePort(port: Int) {
    viewModelScope.launch(Dispatchers.IO) {
      repository.updatePort(port)
      if (runtimeState.value.isRunning) {
        SharingForegroundService.stop(appContext)
        SharingForegroundService.start(appContext, port)
      }
      _toastEvents.tryEmit("Port: $port")
    }
  }

  fun setPinEnabled(enabled: Boolean) {
    viewModelScope.launch(Dispatchers.IO) { repository.setPinEnabled(enabled) }
  }

  fun regeneratePin() {
    val newPin = Random.nextInt(1000, 9999).toString()
    viewModelScope.launch(Dispatchers.IO) { repository.setPinCode(newPin) }
  }

  fun setUploadDestination(folderId: String) {
    viewModelScope.launch(Dispatchers.IO) {
      repository.setUploadDestinationFolderId(folderId)
      val label =
        if (folderId == "downloads") "Download (Default)"
        else mountedFolders.value.firstOrNull { it.id == folderId }?.displayName ?: folderId
      _toastEvents.tryEmit("Lokasi simpan: $label")
    }
  }

  fun setCustomSaveFolder(treeUri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      val mounted = fileGateway.registerMountedFolder(treeUri)
      if (mounted == null) {
        _toastEvents.tryEmit("Izin folder simpan ditolak")
      } else if (!mounted.canWrite) {
        _toastEvents.tryEmit("Folder \"${mounted.displayName}\" tidak bisa ditulis")
      } else {
        repository.addMountedFolder(mounted)
        repository.setUploadDestinationFolderId(mounted.id)
        _toastEvents.tryEmit("Lokasi simpan diatur ke: ${mounted.displayName}")
      }
    }
  }

  fun mountFolder(treeUri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      val mounted = fileGateway.registerMountedFolder(treeUri)
      if (mounted != null) {
        repository.addMountedFolder(mounted)
        _toastEvents.tryEmit("Folder \"${mounted.displayName}\" aktif")
      } else {
        _toastEvents.tryEmit("Izin folder ditolak")
      }
    }
  }

  fun unmountFolder(folderId: String) {
    viewModelScope.launch(Dispatchers.IO) {
      repository.removeMountedFolder(folderId)
      _toastEvents.tryEmit("Folder dilepas")
    }
  }

  fun addQuickFilesFromUris(uris: List<Uri>) {
    if (uris.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
      val files = fileGateway.extractQuickFiles(uris)
      if (files.isNotEmpty()) {
        repository.addQuickFiles(files)
        _toastEvents.tryEmit("${files.size} file siap dibagikan")
      }
    }
  }

  fun removeQuickFile(id: String) = repository.removeQuickFile(id)
  fun clearQuickFiles() = repository.clearQuickFiles()

  fun sendClipFromPhone(text: String) {
    if (text.isBlank()) return
    repository.addClip(text, config.value.deviceName)
    _toastEvents.tryEmit("Clip dikirim")
  }

  fun clearClips() = repository.clearClips()
  fun clearCompletedTransfers() = repository.clearCompletedTransfers()

  // --- Real-Time P2P Audio Controls ---
  fun toggleLocalMic() {
    if (!audioState.value.isLocalMicOn) {
      if (runtimeState.value.isRunning) {
        SharingForegroundService.elevateForMicrophone(appContext)
      } else {
        startServerIfStopped(includeMic = true)
      }
    }
    val active = audioCoordinator.toggleLocalMic()
    _toastEvents.tryEmit(if (active) "Mikrofon aktif (eksklusif)" else "Mikrofon dimatikan")
  }

  fun toggleSpeakerMonitor() {
    audioCoordinator.toggleSpeakerMonitor()
  }

  fun setMicGain(gain: Float) = audioCoordinator.setMicGain(gain)
  fun setSpeakerGain(gain: Float) = audioCoordinator.setSpeakerGain(gain)

  fun connectToAudioHub(hostAndPort: String) {
    audioCoordinator.connectAsPeer(hostAndPort)
  }

  fun switchAudioToHostMode() {
    audioCoordinator.switchToHostMode()
  }

  fun startOrBindCameraShare(lifecycleOwner: LifecycleOwner, previewView: PreviewView?) {
    audioCoordinator.bindAndStartCameraShare(lifecycleOwner, previewView)
  }

  fun flipSharedCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView?) {
    audioCoordinator.flipSharedCamera(lifecycleOwner, previewView)
  }

  fun stopCameraShare() {
    audioCoordinator.stopLocalCameraShare()
    _toastEvents.tryEmit("Berbagi kamera dihentikan")
  }

  fun startRemoteAudioTrackForVideo(): File {
    audioCoordinator.setRecordingState(true, 0L)
    return audioCoordinator.startRemoteAudioTrackForVideo()
  }

  fun updateRecordingSeconds(sec: Long) {
    audioCoordinator.setRecordingState(true, sec)
  }

  fun finalizeRemoteAudioVideo(videoFile: File) {
    audioCoordinator.setRecordingState(false, 0L)
    viewModelScope.launch(Dispatchers.IO) {
      val saved = audioCoordinator.finalizeRemoteAudioVideo(videoFile)
      if (saved != null) {
        _toastEvents.tryEmit("Video tersimpan: ${saved.second}")
      } else {
        _toastEvents.tryEmit("Gagal menyimpan rekaman video")
      }
    }
  }

  fun cancelRemoteAudioVideo(videoFile: File) {
    audioCoordinator.setRecordingState(false, 0L)
    viewModelScope.launch(Dispatchers.IO) {
      audioCoordinator.videoMuxer.stopAudioTrackCapture()?.delete()
      videoFile.delete()
    }
  }

  fun copyToClipboard(label: String, text: String) {
    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    _toastEvents.tryEmit("Disalin: $text")
  }

  fun openReceivedFile(record: TransferRecord) {
    val uriStr = record.localUriString ?: return
    try {
      val intent =
        Intent(Intent.ACTION_VIEW).apply {
          setDataAndType(Uri.parse(uriStr), record.mimeType)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      appContext.startActivity(
        Intent.createChooser(intent, record.fileName).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      )
    } catch (_: Exception) {
      _toastEvents.tryEmit("Tidak ada app untuk ${record.fileName}")
    }
  }

  fun shareTextUrl(url: String) {
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    appContext.startActivity(
      Intent.createChooser(intent, "Bagikan URL").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    )
  }

  private fun registerNetworkListener() {
    try {
      val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
      val request =
        NetworkRequest.Builder()
          .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
          .build()
      val cb =
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            refreshNetworkEndpoints()
          }

          override fun onLost(network: Network) {
            refreshNetworkEndpoints()
          }

          override fun onLinkPropertiesChanged(
            network: Network,
            linkProperties: android.net.LinkProperties,
          ) {
            refreshNetworkEndpoints()
          }
        }
      cm.registerNetworkCallback(request, cb)
      networkCallback = cb
    } catch (_: Exception) {
    }
  }

  override fun onCleared() {
    super.onCleared()
    try {
      val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
      networkCallback?.let { cm.unregisterNetworkCallback(it) }
    } catch (_: Exception) {
    }
  }
}
