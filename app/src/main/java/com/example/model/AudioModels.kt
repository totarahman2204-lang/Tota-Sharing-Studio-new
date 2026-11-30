package com.example.model

enum class AudioConnectionMode {
  HUB_HOST,
  PEER_CLIENT,
}

data class AudioPeerInfo(
  val id: String,
  val name: String,
  val isHost: Boolean = false,
  val isMicActive: Boolean = false,
  val connectedAtMs: Long = System.currentTimeMillis(),
)

data class AudioStudioState(
  val mode: AudioConnectionMode = AudioConnectionMode.HUB_HOST,
  val isPeerConnected: Boolean = false,
  val peerTargetHost: String = "",
  val activeMicOwnerId: String? = null,
  val activeMicOwnerName: String? = null,
  val isLocalMicOn: Boolean = false,
  val isSpeakerMonitorOn: Boolean = false,
  val micGain: Float = 1.0f,
  val speakerGain: Float = 0.9f,
  val micLevel: Float = 0f,
  val incomingLevel: Float = 0f,
  val peers: List<AudioPeerInfo> = emptyList(),
  val isRecordingVideo: Boolean = false,
  val recordingSeconds: Long = 0L,
  val isLocalCameraSharing: Boolean = false,
  val useFrontCamera: Boolean = false,
  val activeCameraOwnerId: String? = null,
  val activeCameraOwnerName: String? = null,
  val isAntiStoringGuardActive: Boolean = false,
  val statusMessage: String? = null,
)
