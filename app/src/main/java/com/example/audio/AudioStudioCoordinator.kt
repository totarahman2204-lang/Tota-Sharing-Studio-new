package com.example.audio

import android.content.Context
import android.net.Uri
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

  val audioEngine = P2pAudioEngine()
  val hubBroker =
    AudioHubBroker(
      audioEngine = audioEngine,
      getHostDeviceName = { repository.currentConfig.value.deviceName },
    )
  val videoMuxer = RemoteAudioVideoMuxer(appContext, audioEngine)

  private val _state = MutableStateFlow(AudioStudioState())
  val state: StateFlow<AudioStudioState> = _state.asStateFlow()

  private var peerClient: P2pAudioClient? = null
  private var peerSelfId: String? = null

  init {
    audioEngine.setLevelCallbacks(
      onMic = { lvl -> _state.update { it.copy(micLevel = lvl) } },
      onIncoming = { lvl -> _state.update { it.copy(incomingLevel = lvl) } },
    )

    hubBroker.setOnHostMicRevokedListener {
      audioEngine.stopLocalMic()
      _state.update { it.copy(isLocalMicOn = false, statusMessage = "Mic dialihkan ke perangkat lain") }
    }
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
    peerClient?.disconnect()

    _state.update {
      it.copy(
        mode = AudioConnectionMode.PEER_CLIENT,
        peerTargetHost = hostAndPort,
        isPeerConnected = false,
        statusMessage = "Menghubungkan ke $hostAndPort...",
      )
    }

    val client =
      P2pAudioClient(
        audioEngine = audioEngine,
        onConnectedChanged = { isConn, err ->
          _state.update {
            it.copy(
              isPeerConnected = isConn,
              isLocalMicOn = if (!isConn) false else it.isLocalMicOn,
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
            it.copy(isLocalMicOn = false, statusMessage = "Mic diambil alih perangkat lain")
          }
        },
      )
    peerClient = client
    client.connect(hostAndPort, repository.currentConfig.value.deviceName)
  }

  fun switchToHostMode() {
    stopLocalMic()
    peerClient?.disconnect()
    peerClient = null
    peerSelfId = null
    _state.update {
      it.copy(
        mode = AudioConnectionMode.HUB_HOST,
        isPeerConnected = false,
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
        _state.update { it.copy(isLocalMicOn = true, statusMessage = "Mikrofon aktif (Peer)") }
      } else {
        client.releaseMic()
      }
      return started
    } else {
      hubBroker.claimMicForHost()
      val started =
        audioEngine.startLocalMic { pcm -> hubBroker.publishPcmFrame(AudioHubBroker.HOST_ID, pcm) }
      if (started) {
        _state.update { it.copy(isLocalMicOn = true, statusMessage = "Mikrofon aktif (Host)") }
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
    _state.update { it.copy(isLocalMicOn = false) }
  }

  fun toggleSpeakerMonitor() {
    val next = !_state.value.isSpeakerMonitorOn
    if (next) {
      audioEngine.startSpeakerOutput()
    } else {
      audioEngine.stopSpeakerOutput()
    }
    _state.update { it.copy(isSpeakerMonitorOn = next) }
  }

  fun setMicGain(gain: Float) {
    val clamped = gain.coerceIn(0.5f, 3.0f)
    audioEngine.micGain = clamped
    _state.update { it.copy(micGain = clamped) }
  }

  fun setSpeakerGain(gain: Float) {
    val clamped = gain.coerceIn(0.5f, 3.0f)
    audioEngine.speakerGain = clamped
    _state.update { it.copy(speakerGain = clamped) }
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
