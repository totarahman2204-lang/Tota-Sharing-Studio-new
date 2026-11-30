package com.example.audio

import com.example.model.AudioPeerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

interface WsPeerTransport {
  val id: String
  val deviceName: String
  val connectedAtMs: Long
  fun sendText(json: String)
  fun sendBinary(pcm: ByteArray)
  fun close()
}

class WavStreamClient(val outputStream: OutputStream) {
  val queue = ArrayBlockingQueue<ByteArray>(32)
  @Volatile var active = true
}

class AudioHubBroker(
  private val audioEngine: P2pAudioEngine,
  private val getHostDeviceName: () -> String,
) {

  private val wsPeers = ConcurrentHashMap<String, WsPeerTransport>()
  private val wavClients = CopyOnWriteArrayList<WavStreamClient>()
  private val floorLock = Any()

  @Volatile var activeMicOwnerId: String? = null
    private set

  @Volatile var activeMicOwnerName: String? = null
    private set

  @Volatile private var onHostMicRevoked: (() -> Unit)? = null

  private val _peersState = MutableStateFlow<List<AudioPeerInfo>>(emptyList())
  val peersState: StateFlow<List<AudioPeerInfo>> = _peersState.asStateFlow()

  private val _activeMicState = MutableStateFlow<Pair<String?, String?>>(null to null)
  val activeMicState: StateFlow<Pair<String?, String?>> = _activeMicState.asStateFlow()

  fun setOnHostMicRevokedListener(listener: () -> Unit) {
    onHostMicRevoked = listener
  }

  fun registerWsPeer(peer: WsPeerTransport) {
    wsPeers[peer.id] = peer
    refreshAndBroadcastState()
  }

  fun unregisterWsPeer(peerId: String) {
    wsPeers.remove(peerId)
    synchronized(floorLock) {
      if (activeMicOwnerId == peerId) {
        activeMicOwnerId = null
        activeMicOwnerName = null
      }
    }
    refreshAndBroadcastState()
  }

  fun registerWavClient(client: WavStreamClient) {
    wavClients.add(client)
  }

  fun unregisterWavClient(client: WavStreamClient) {
    client.active = false
    wavClients.remove(client)
  }

  fun claimMicForHost(): Boolean {
    return claimMic(HOST_ID, getHostDeviceName())
  }

  fun releaseMicForHost() {
    releaseMic(HOST_ID)
  }

  fun claimMic(requesterId: String, requesterName: String): Boolean {
    var previousOwner: String?
    synchronized(floorLock) {
      previousOwner = activeMicOwnerId
      if (previousOwner != null && previousOwner != requesterId) {
        if (previousOwner == HOST_ID) {
          onHostMicRevoked?.invoke()
        } else {
          wsPeers[previousOwner]?.sendText(JSONObject().apply { put("type", "mic_revoked") }.toString())
        }
      }
      activeMicOwnerId = requesterId
      activeMicOwnerName = requesterName
    }
    refreshAndBroadcastState()
    return true
  }

  fun releaseMic(requesterId: String) {
    var changed = false
    synchronized(floorLock) {
      if (activeMicOwnerId == requesterId) {
        activeMicOwnerId = null
        activeMicOwnerName = null
        changed = true
      }
    }
    if (changed) refreshAndBroadcastState()
  }

  fun publishPcmFrame(senderId: String, pcmBytes: ByteArray) {
    if (activeMicOwnerId != senderId) return

    // Forward to Hub audio engine (plays on Hub speaker if enabled, records into Hub Camera video if recording)
    audioEngine.feedStudioAudioFrame(pcmBytes, fromLocalMic = (senderId == HOST_ID))

    // Broadcast to all connected WebSocket peers (Android Peers, Windows Browser, OBS Browser Source)
    wsPeers.values.forEach { peer ->
      if (peer.id != senderId) {
        peer.sendBinary(pcmBytes)
      }
    }

    // Forward to HTTP WAV stream clients (OBS Media Source / VLC)
    wavClients.forEach { client ->
      if (client.active) {
        if (!client.queue.offer(pcmBytes)) {
          client.queue.poll()
          client.queue.offer(pcmBytes)
        }
      }
    }
  }

  fun refreshAndBroadcastState() {
    val ownerId = activeMicOwnerId
    val ownerName = activeMicOwnerName
    val list = buildList {
      add(
        AudioPeerInfo(
          id = HOST_ID,
          name = "${getHostDeviceName()} (Host)",
          isHost = true,
          isMicActive = ownerId == HOST_ID,
        )
      )
      wsPeers.values
        .sortedBy { it.connectedAtMs }
        .forEach { p ->
          add(
            AudioPeerInfo(
              id = p.id,
              name = p.deviceName,
              isHost = false,
              isMicActive = ownerId == p.id,
              connectedAtMs = p.connectedAtMs,
            )
          )
        }
    }

    _peersState.value = list
    _activeMicState.value = ownerId to ownerName

    val peersJson = JSONArray()
    list.forEach { p ->
      peersJson.put(
        JSONObject().apply {
          put("id", p.id)
          put("name", p.name)
          put("isHost", p.isHost)
          put("isMicActive", p.isMicActive)
        }
      )
    }

    wsPeers.values.forEach { peer ->
      val msg =
        JSONObject().apply {
          put("type", "state")
          put("selfId", peer.id)
          put("activeMicId", ownerId ?: JSONObject.NULL)
          put("activeMicName", ownerName ?: JSONObject.NULL)
          put("peers", peersJson)
        }
      peer.sendText(msg.toString())
    }
  }

  companion object {
    const val HOST_ID = "HOST"

    fun buildWavStreamingHeader(): ByteArray {
      val header = ByteArray(44)
      val sampleRate = P2pAudioEngine.SAMPLE_RATE
      val channels = P2pAudioEngine.CHANNELS
      val byteRate = sampleRate * channels * (P2pAudioEngine.BITS_PER_SAMPLE / 8)
      val blockAlign = channels * (P2pAudioEngine.BITS_PER_SAMPLE / 8)

      "RIFF".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 0)
      writeIntLE(header, 4, -1) // Streaming unknown length
      "WAVE".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 8)
      "fmt ".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 12)
      writeIntLE(header, 16, 16) // PCM chunk size
      writeShortLE(header, 20, 1) // AudioFormat = PCM
      writeShortLE(header, 22, channels)
      writeIntLE(header, 24, sampleRate)
      writeIntLE(header, 28, byteRate)
      writeShortLE(header, 32, blockAlign)
      writeShortLE(header, 34, P2pAudioEngine.BITS_PER_SAMPLE)
      "data".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 36)
      writeIntLE(header, 40, -1) // Streaming unknown data size
      return header
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, v: Int) {
      buf[offset] = (v and 0xFF).toByte()
      buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
      buf[offset + 2] = ((v ushr 16) and 0xFF).toByte()
      buf[offset + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, v: Int) {
      buf[offset] = (v and 0xFF).toByte()
      buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
    }
  }
}
