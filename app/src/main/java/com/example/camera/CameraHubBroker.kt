package com.example.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

interface WsCameraPeerTransport {
  val id: String
  val deviceName: String
  fun sendText(json: String)
  fun sendBinary(jpegBytes: ByteArray)
  fun close()
}

class MjpegStreamClient {
  val queue = ArrayBlockingQueue<ByteArray>(2)
  @Volatile var active = true
}

class CameraHubBroker(
  private val getHostDeviceName: () -> String,
) {

  private val wsPeers = ConcurrentHashMap<String, WsCameraPeerTransport>()
  private val mjpegClients = CopyOnWriteArrayList<MjpegStreamClient>()
  private val floorLock = Any()

  private val latestJpegRef = AtomicReference<ByteArray?>(null)

  @Volatile var activeCameraOwnerId: String? = null
    private set

  @Volatile var activeCameraOwnerName: String? = null
    private set

  @Volatile private var onHostCameraRevoked: (() -> Unit)? = null
  @Volatile private var onCameraStateChanged: ((ownerId: String?, ownerName: String?) -> Unit)? = null
  @Volatile private var lastDecodeMs = 0L

  private val _remotePreviewBitmap = MutableStateFlow<Bitmap?>(null)
  val remotePreviewBitmap: StateFlow<Bitmap?> = _remotePreviewBitmap.asStateFlow()

  fun setListeners(
    onHostRevoked: () -> Unit,
    onStateChanged: (ownerId: String?, ownerName: String?) -> Unit,
  ) {
    onHostCameraRevoked = onHostRevoked
    onCameraStateChanged = onStateChanged
  }

  fun latestJpeg(): ByteArray? = latestJpegRef.get()

  fun registerWsPeer(peer: WsCameraPeerTransport) {
    wsPeers[peer.id] = peer
    sendStateToPeer(peer)
    latestJpegRef.get()?.let { frame -> peer.sendBinary(frame) }
  }

  fun unregisterWsPeer(peerId: String) {
    wsPeers.remove(peerId)
    var cleared = false
    synchronized(floorLock) {
      if (activeCameraOwnerId == peerId) {
        activeCameraOwnerId = null
        activeCameraOwnerName = null
        latestJpegRef.set(null)
        _remotePreviewBitmap.value = null
        cleared = true
      }
    }
    if (cleared) broadcastState()
  }

  fun registerMjpegClient(client: MjpegStreamClient) {
    mjpegClients.add(client)
    latestJpegRef.get()?.let { frame ->
      client.queue.offer(frame)
    }
  }

  fun unregisterMjpegClient(client: MjpegStreamClient) {
    client.active = false
    mjpegClients.remove(client)
  }

  fun claimCameraForHost(): Boolean = claimCamera(HOST_CAMERA_ID, "${getHostDeviceName()} (HP)")

  fun releaseCameraForHost() = releaseCamera(HOST_CAMERA_ID)

  fun claimCamera(requesterId: String, requesterName: String): Boolean {
    synchronized(floorLock) {
      val prev = activeCameraOwnerId
      if (prev != null && prev != requesterId) {
        if (prev == HOST_CAMERA_ID) {
          onHostCameraRevoked?.invoke()
        } else {
          wsPeers[prev]?.sendText(JSONObject().apply { put("type", "camera_revoked") }.toString())
        }
      }
      activeCameraOwnerId = requesterId
      activeCameraOwnerName = requesterName
    }
    broadcastState()
    return true
  }

  fun releaseCamera(requesterId: String) {
    var changed = false
    synchronized(floorLock) {
      if (activeCameraOwnerId == requesterId) {
        activeCameraOwnerId = null
        activeCameraOwnerName = null
        latestJpegRef.set(null)
        _remotePreviewBitmap.value = null
        changed = true
      }
    }
    if (changed) broadcastState()
  }

  fun publishJpegFrame(senderId: String, jpegBytes: ByteArray) {
    if (jpegBytes.isEmpty()) return
    // Auto-claim gracefully if no active owner yet
    if (activeCameraOwnerId == null) {
      val name = wsPeers[senderId]?.deviceName ?: getHostDeviceName()
      claimCamera(senderId, name)
    }
    if (activeCameraOwnerId != senderId) return

    latestJpegRef.set(jpegBytes)

    // Update Android UI preview whenever frame comes from Website / Desktop / Peer
    if (senderId != HOST_CAMERA_ID) {
      updateRemotePreviewBitmap(jpegBytes)
    } else if (_remotePreviewBitmap.value != null) {
      _remotePreviewBitmap.value = null
    }

    // Fan-out to HTTP MJPEG streams (OBS Media Source, VLC, <img src="/api/camera/stream.mjpeg">)
    mjpegClients.forEach { client ->
      if (client.active) {
        while (client.queue.size >= 1) {
          client.queue.poll()
        }
        client.queue.offer(jpegBytes)
      }
    }

    // Fan-out to WebSocket camera viewers (other Android Peers / Browsers)
    wsPeers.values.forEach { peer ->
      if (peer.id != senderId) {
        peer.sendBinary(jpegBytes)
      }
    }
  }

  fun updateRemotePreviewFromPeerClient(jpegBytes: ByteArray?) {
    if (jpegBytes == null) {
      _remotePreviewBitmap.value = null
      return
    }
    updateRemotePreviewBitmap(jpegBytes)
  }

  private fun updateRemotePreviewBitmap(jpegBytes: ByteArray) {
    val now = System.currentTimeMillis()
    if (now - lastDecodeMs < 35L) return
    lastDecodeMs = now
    try {
      val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
      if (bmp != null) {
        _remotePreviewBitmap.value = bmp
      }
    } catch (_: Exception) {
    }
  }

  fun broadcastState() {
    val ownerId = activeCameraOwnerId
    val ownerName = activeCameraOwnerName
    onCameraStateChanged?.invoke(ownerId, ownerName)
    wsPeers.values.forEach { sendStateToPeer(it) }
  }

  private fun sendStateToPeer(peer: WsCameraPeerTransport) {
    val msg =
      JSONObject().apply {
        put("type", "camera_state")
        put("selfId", peer.id)
        put("activeCameraId", activeCameraOwnerId ?: JSONObject.NULL)
        put("activeCameraName", activeCameraOwnerName ?: JSONObject.NULL)
      }
    peer.sendText(msg.toString())
  }

  companion object {
    const val HOST_CAMERA_ID = "HOST_CAM"
  }
}
