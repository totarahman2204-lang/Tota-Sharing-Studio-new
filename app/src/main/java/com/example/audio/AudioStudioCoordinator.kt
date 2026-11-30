package com.example.audio

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.example.camera.CameraHubBroker
import com.example.camera.P2pCameraClient
import com.example.camera.PhoneCameraStreamer
import com.example.data.StudioRepository
import com.example.model.AudioConnectionMode
import com.example.model.AudioPeerInfo
import com.example.model.AudioStudioState
import com.example.model.SharedQuickFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

class AudioStudioCoordinator(
  private val appContext: Context,
  private val repository: StudioRepository,
) {

  val audioEngine = P2pAudioEngine(appContext)
  val hubBroker =
    AudioHubBroker(
      audioEngine = audioEngine,
      getHostDeviceName = { repository.currentConfig.value.deviceName },
    )
  val cameraBroker =
    CameraHubBroker(
      getHostDeviceName = { repository.currentConfig.value.deviceName },
    )
  val cameraStreamer = PhoneCameraStreamer(appContext)
  val videoMuxer = RemoteAudioVideoMuxer(appContext, audioEngine)

  private val _state = MutableStateFlow(AudioStudioState())
  val state: StateFlow<AudioStudioState> = _state.asStateFlow()

  val remoteCameraBitmap: StateFlow<Bitmap?> = cameraBroker.remotePreviewBitmap

  private var peerClient: P2pAudioClient? = null
  private var peerCameraClient: P2pCameraClient? = null
  private var peerSelfId: String? = null

  init {
    audioEngine.setLevelCallbacks(
      onMic = { lvl -> _state.update { it.copy(micLevel = lvl) } },
      onIncoming = { lvl -> _state.update { it.copy(incomingLevel = lvl) } },
    )

    hubBroker.setOnHostMicRevokedListener {
      audioEngine.stopLocalMic()
      _state.update {
        it.copy(
          isLocalMicOn = false,
          isAntiStoringGuardActive = false,
          statusMessage = "Mic dialihkan ke perangkat lain",
        )
      }
    }

    cameraBroker.setListeners(
      onHostRevoked = {
        cameraStreamer.stop()
        _state.update {
          it.copy(
            isLocalCameraSharing = false,
            statusMessage = "Sumber kamera beralih ke perangkat lain",
          )
        }
      },
      onStateChanged = { ownerId, ownerName ->
        if (_state.value.mode == AudioConnectionMode.HUB_HOST) {
          _state.update {
            it.copy(
              activeCameraOwnerId = ownerId,
              activeCameraOwnerName = ownerName,
              isLocalCameraSharing = (ownerId == CameraHubBroker.HOST_CAMERA_ID && it.isLocalCameraSharing),
            )
          }
        }
      },
    )
  }

  fun syncHubPeersSnapshot(peers: List<AudioPeerInfo>, activeMicId: String?, activeMicName: String?) {
    if (_state.value.mode == AudioConnectionMode.HUB_HOST) {
      _state.update {
        it.copy(
          peers = peers,
          activeMicOwnerId = activeMicId,
          activeMicOwnerName = activeMicName,
          isLocalMicOn = activeMicId == AudioHubBroker.HOST_ID && it.isLocalMicOn,
        )
      }
    }
  }

  fun connectAsPeer(hostAndPort: String) {
    stopLocalMic()
    stopLocalCameraShare()
    peerClient?.disconnect()
    peerCameraClient?.disconnect()

    _state.update {
      it.copy(
        mode = AudioConnectionMode.PEER_CLIENT,
        peerTargetHost = hostAndPort,
        isPeerConnected = false,
        statusMessage = "Menghubungkan ke $hostAndPort...",
      )
    }

    val camClient =
      P2pCameraClient(
        onRemoteFrame = { jpeg ->
          if (!_state.value.isLocalCameraSharing) {
            cameraBroker.updateRemotePreviewFromPeerClient(jpeg)
          }
        },
        onCameraState = { activeId, activeName ->
          _state.update {
            it.copy(
              activeCameraOwnerId = activeId,
              activeCameraOwnerName = activeName,
            )
          }
          if (activeName == null) {
            cameraBroker.updateRemotePreviewFromPeerClient(null)
          }
        },
        onCameraRevoked = {
          cameraStreamer.stop()
          _state.update {
            it.copy(
              isLocalCameraSharing = false,
              statusMessage = "Kamera diambil alih perangkat lain",
            )
          }
        },
      )
    peerCameraClient = camClient
    camClient.connect(hostAndPort, repository.currentConfig.value.deviceName)

    val client =
      P2pAudioClient(
        audioEngine = audioEngine,
        onConnectedChanged = { isConn, err ->
          _state.update {
            it.copy(
              isPeerConnected = isConn,
              isLocalMicOn = if (!isConn) false else it.isLocalMicOn,
              isAntiStoringGuardActive = if (!isConn) false else (it.isLocalMicOn && it.isSpeakerMonitorOn),
              peers = if (!isConn) emptyList() else it.peers,
              activeMicOwnerId = if (!isConn) null else it.activeMicOwnerId,
              activeMicOwnerName = if (!isConn) null else it.activeMicOwnerName,
              statusMessage = err ?: if (isConn) "Terhubung ke Hub" else null,
            )
          }
          if (!isConn) audioEngine.stopLocalMic()
        },
        onRoomState = { selfId, activeMicId, activeMicName, peers ->
          peerSelfId = selfId
          _state.update {
            it.copy(
              peers = peers,
              activeMicOwnerId = activeMicId,
              activeMicOwnerName = activeMicName,
              isLocalMicOn = (selfId != null && activeMicId == selfId && it.isLocalMicOn),
            )
          }
        },
        onMicRevoked = {
          audioEngine.stopLocalMic()
          _state.update {
            it.copy(
              isLocalMicOn = false,
              isAntiStoringGuardActive = false,
              statusMessage = "Mic diambil alih perangkat lain",
            )
          }
        },
      )
    peerClient = client
    client.connect(hostAndPort, repository.currentConfig.value.deviceName)
  }

  fun switchToHostMode() {
    stopLocalMic()
    stopLocalCameraShare()
    peerClient?.disconnect()
    peerClient = null
    peerCameraClient?.disconnect()
    peerCameraClient = null
    cameraBroker.updateRemotePreviewFromPeerClient(null)
    peerSelfId = null
    _state.update {
      it.copy(
        mode = AudioConnectionMode.HUB_HOST,
        isPeerConnected = false,
        activeCameraOwnerId = cameraBroker.activeCameraOwnerId,
        activeCameraOwnerName = cameraBroker.activeCameraOwnerName,
        statusMessage = null,
      )
    }
    hubBroker.refreshAndBroadcastState()
  }

  fun toggleLocalMic(): Boolean {
    return if (_state.value.isLocalMicOn) {
      stopLocalMic()
      false
    } else {
      startLocalMic()
    }
  }

  fun startLocalMic(): Boolean {
    val currentMode = _state.value.mode
    if (currentMode == AudioConnectionMode.PEER_CLIENT) {
      val client = peerClient ?: return false
      if (!_state.value.isPeerConnected) return false
      client.claimMic()
      val started = audioEngine.startLocalMic { pcm -> client.sendPcmFrame(pcm) }
      if (started) {
        _state.update {
          it.copy(
            isLocalMicOn = true,
            isAntiStoringGuardActive = it.isSpeakerMonitorOn,
            statusMessage = "Mikrofon aktif • Zero-Noise DSP",
          )
        }
      } else {
        client.releaseMic()
      }
      return started
    } else {
      hubBroker.claimMicForHost()
      val started =
        audioEngine.startLocalMic { pcm -> hubBroker.publishPcmFrame(AudioHubBroker.HOST_ID, pcm) }
      if (started) {
        _state.update {
          it.copy(
            isLocalMicOn = true,
            isAntiStoringGuardActive = it.isSpeakerMonitorOn,
            statusMessage = "Mikrofon aktif • Zero-Noise DSP",
          )
        }
      } else {
        hubBroker.releaseMicForHost()
      }
      return started
    }
  }

  fun stopLocalMic() {
    audioEngine.stopLocalMic()
    if (_state.value.mode == AudioConnectionMode.PEER_CLIENT) {
      peerClient?.releaseMic()
    } else {
      hubBroker.releaseMicForHost()
    }
    _state.update { it.copy(isLocalMicOn = false, isAntiStoringGuardActive = false) }
  }

  fun toggleSpeakerMonitor() {
    val next = !_state.value.isSpeakerMonitorOn
    if (next) {
      audioEngine.startSpeakerOutput()
    } else {
      audioEngine.stopSpeakerOutput()
    }
    _state.update {
      it.copy(
        isSpeakerMonitorOn = next,
        isAntiStoringGuardActive = next && it.isLocalMicOn,
      )
    }
  }

  fun setMicGain(gain: Float) {
    val clamped = gain.coerceIn(0.3f, 1.8f)
    audioEngine.micGain = clamped
    _state.update { it.copy(micGain = clamped) }
  }

  fun setSpeakerGain(gain: Float) {
    val clamped = gain.coerceIn(0.2f, 1.6f)
    audioEngine.speakerGain = clamped
    _state.update { it.copy(speakerGain = clamped) }
  }

  fun bindAndStartCameraShare(
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView?,
    useFront: Boolean = _state.value.useFrontCamera,
  ) {
    val mode = _state.value.mode
    if (mode == AudioConnectionMode.PEER_CLIENT) {
      val camClient = peerCameraClient ?: return
      camClient.claimCamera()
      cameraBroker.updateRemotePreviewFromPeerClient(null)
      _state.update {
        it.copy(
          isLocalCameraSharing = true,
          useFrontCamera = useFront,
          statusMessage = "Kamera HP dibagikan ke Hub & OBS",
        )
      }
      cameraStreamer.bindAndStream(
        lifecycleOwner = lifecycleOwner,
        previewView = previewView,
        useFrontCamera = useFront,
        onJpegFrame = { jpeg -> camClient.sendJpegFrame(jpeg) },
        onError = { err ->
          stopLocalCameraShare()
          _state.update { it.copy(statusMessage = err) }
        },
      )
    } else {
      cameraBroker.claimCameraForHost()
      _state.update {
        it.copy(
          isLocalCameraSharing = true,
          useFrontCamera = useFront,
          statusMessage = "Kamera HP live di Web & OBS Studio",
        )
      }
      cameraStreamer.bindAndStream(
        lifecycleOwner = lifecycleOwner,
        previewView = previewView,
        useFrontCamera = useFront,
        onJpegFrame = { jpeg -> cameraBroker.publishJpegFrame(CameraHubBroker.HOST_CAMERA_ID, jpeg) },
        onError = { err ->
          stopLocalCameraShare()
          _state.update { it.copy(statusMessage = err) }
        },
      )
    }
  }

  fun flipSharedCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView?) {
    val nextFront = !_state.value.useFrontCamera
    _state.update { it.copy(useFrontCamera = nextFront) }
    if (_state.value.isLocalCameraSharing) {
      bindAndStartCameraShare(lifecycleOwner, previewView, nextFront)
    }
  }

  fun stopLocalCameraShare() {
    cameraStreamer.stop()
    if (_state.value.mode == AudioConnectionMode.PEER_CLIENT) {
      peerCameraClient?.releaseCamera()
    } else {
      cameraBroker.releaseCameraForHost()
    }
    _state.update { it.copy(isLocalCameraSharing = false) }
  }

  fun setRecordingState(recording: Boolean, durationSec: Long = 0L) {
    _state.update { it.copy(isRecordingVideo = recording, recordingSeconds = durationSec) }
  }

  fun startRemoteAudioTrackForVideo(): File = videoMuxer.startAudioTrackCapture(appContext.cacheDir)

  fun finalizeRemoteAudioVideo(videoFile: File): Pair<Uri, String>? {
    val audioFile = videoMuxer.stopAudioTrackCapture()
    val saved = videoMuxer.muxAndSaveToGallery(videoFile, audioFile)
    if (saved != null) {
      val (uri, name) = saved
      repository.addQuickFiles(
        listOf(
          SharedQuickFile(
            id = UUID.randomUUID().toString().take(12),
            uriString = uri.toString(),
            displayName = name,
            mimeType = "video/mp4",
            sizeBytes = -1L,
            addedAt = System.currentTimeMillis(),
          )
        )
      )
    }
    return saved
  }

  companion object {
    @Volatile private var instance: AudioStudioCoordinator? = null

    fun get(context: Context): AudioStudioCoordinator {
      return instance
        ?: synchronized(this) {
          instance
            ?: AudioStudioCoordinator(
                context.applicationContext,
                StudioRepository.get(context.applicationContext),
              )
              .also { instance = it }
        }
    }
  }
}
