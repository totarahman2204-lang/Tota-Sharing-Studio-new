package com.example.camera

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

class P2pCameraClient(
  private val onRemoteFrame: (ByteArray) -> Unit,
  private val onCameraState: (activeId: String?, activeName: String?) -> Unit,
  private val onCameraRevoked: () -> Unit,
  private val onDisconnected: () -> Unit = {},
) {

  private val connected = AtomicBoolean(false)
  private var socket: Socket? = null
  private var rawOut: OutputStream? = null
  private val writeLock = Any()
  private val random = SecureRandom()

  fun connect(hostAndPort: String, deviceName: String) {
    disconnect()
    Thread(
        {
          try {
            val cleaned =
              hostAndPort
                .trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .removePrefix("ws://")
                .substringBefore('/')
            val host = cleaned.substringBefore(':').trim()
            val port = cleaned.substringAfter(':', "8080").toIntOrNull() ?: 8080
            if (host.isBlank()) return@Thread

            val sock = Socket()
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), 5000)
            socket = sock

            val out = sock.getOutputStream()
            rawOut = out
            val input = BufferedInputStream(sock.getInputStream(), 65536)

            val keyBytes = ByteArray(16)
            random.nextBytes(keyBytes)
            val wsKey = android.util.Base64.encodeToString(keyBytes, android.util.Base64.NO_WRAP)
            val encodedName = URLEncoder.encode(deviceName, "UTF-8")

            val handshake =
              "GET /ws/camera?name=$encodedName HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $wsKey\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            out.write(handshake.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val statusLine = readLineAscii(input) ?: throw IOException("Closed")
            if (!statusLine.contains("101")) throw IOException("Upgrade failed")
            while (true) {
              val h = readLineAscii(input) ?: break
              if (h.isEmpty()) break
            }

            connected.set(true)
            readLoop(input)
          } catch (_: Exception) {
            disconnect()
          }
        },
        "TotaWsCamPeerConnect",
      )
      .start()
  }

  fun claimCamera() {
    sendTextFrame(JSONObject().apply { put("type", "claim_camera") }.toString())
  }

  fun releaseCamera() {
    sendTextFrame(JSONObject().apply { put("type", "release_camera") }.toString())
  }

  fun sendJpegFrame(jpegBytes: ByteArray) {
    if (!connected.get()) return
    sendWsFrame(0x2, jpegBytes)
  }

  private fun sendTextFrame(text: String) {
    if (!connected.get()) return
    sendWsFrame(0x1, text.toByteArray(StandardCharsets.UTF_8))
  }

  fun disconnect() {
    val was = connected.getAndSet(false)
    try {
      socket?.close()
    } catch (_: Exception) {
    }
    socket = null
    rawOut = null
    if (was) onDisconnected()
  }

  private fun readLoop(input: InputStream) {
    try {
      while (connected.get()) {
        val b0 = input.read()
        if (b0 == -1) break
        val b1 = input.read()
        if (b1 == -1) break

        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
          val hi = input.read()
          val lo = input.read()
          if (hi == -1 || lo == -1) break
          len = ((hi shl 8) or lo).toLong()
        } else if (len == 127L) {
          var l = 0L
          for (i in 0 until 8) {
            val v = input.read()
            if (v == -1) throw EOFException()
            l = (l shl 8) or (v.toLong() and 0xFFL)
          }
          len = l
        }

        val maskKey = if (masked) ByteArray(4).also { readExact(input, it) } else null
        if (len > 4 * 1024 * 1024L) break
        val payload = ByteArray(len.toInt())
        readExact(input, payload)
        if (maskKey != null) {
          for (i in payload.indices) {
            payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
          }
        }

        when (opcode) {
          0x8 -> break
          0x9 -> sendWsFrame(0xA, payload)
          0x2 -> onRemoteFrame(payload)
          0x1 -> {
            try {
              val json = JSONObject(String(payload, StandardCharsets.UTF_8))
              when (json.optString("type")) {
                "camera_revoked" -> onCameraRevoked()
                "camera_state" -> {
                  val activeId =
                    json.optString("activeCameraId").takeIf {
                      it.isNotEmpty() && !json.isNull("activeCameraId")
                    }
                  val activeName =
                    json.optString("activeCameraName").takeIf {
                      it.isNotEmpty() && !json.isNull("activeCameraName")
                    }
                  onCameraState(activeId, activeName)
                }
              }
            } catch (_: Exception) {
            }
          }
        }
      }
    } catch (_: Exception) {
    } finally {
      disconnect()
    }
  }

  private fun sendWsFrame(opcode: Int, payload: ByteArray) {
    val out = rawOut ?: return
    val mask = ByteArray(4)
    random.nextBytes(mask)

    val header = ByteArrayOutputStream(14)
    header.write(0x80 or (opcode and 0x0F))
    val len = payload.size
    when {
      len <= 125 -> header.write(0x80 or len)
      len <= 65535 -> {
        header.write(0x80 or 126)
        header.write((len ushr 8) and 0xFF)
        header.write(len and 0xFF)
      }
      else -> {
        header.write(0x80 or 127)
        for (i in 7 downTo 0) {
          header.write(((len.toLong() ushr (i * 8)) and 0xFFL).toInt())
        }
      }
    }
    header.write(mask)
    val maskedPayload = ByteArray(len)
    for (i in 0 until len) {
      maskedPayload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
    }
    synchronized(writeLock) {
      try {
        out.write(header.toByteArray())
        out.write(maskedPayload)
        out.flush()
      } catch (_: Exception) {
        disconnect()
      }
    }
  }

  private fun readExact(input: InputStream, dest: ByteArray) {
    var offset = 0
    while (offset < dest.size) {
      val n = input.read(dest, offset, dest.size - offset)
      if (n == -1) throw EOFException()
      offset += n
    }
  }

  private fun readLineAscii(input: InputStream): String? {
    val buf = ByteArrayOutputStream(128)
    while (true) {
      val b = input.read()
      if (b == -1) return if (buf.size() == 0) null else buf.toString("US-ASCII")
      if (b == '\n'.code) {
        val arr = buf.toByteArray()
        val end = if (arr.isNotEmpty() && arr.last() == '\r'.code.toByte()) arr.size - 1 else arr.size
        return String(arr, 0, end, StandardCharsets.US_ASCII)
      }
      buf.write(b)
    }
  }
}
