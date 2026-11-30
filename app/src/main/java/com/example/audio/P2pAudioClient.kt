package com.example.audio

import com.example.model.AudioPeerInfo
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

class P2pAudioClient(
  private val audioEngine: P2pAudioEngine,
  private val onConnectedChanged: (Boolean, String?) -> Unit,
  private val onRoomState: (selfId: String?, activeMicId: String?, activeMicName: String?, peers: List<AudioPeerInfo>) -> Unit,
  private val onMicRevoked: () -> Unit,
) {

  private val connected = AtomicBoolean(false)
  private var socket: Socket? = null
  private var rawOut: OutputStream? = null
  private val writeLock = Any()
  private var readerThread: Thread? = null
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
            if (host.isBlank()) {
              onConnectedChanged(false, "Alamat IP host tidak valid")
              return@Thread
            }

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
              "GET /ws/audio?name=$encodedName HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $wsKey\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            out.write(handshake.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val statusLine = readLineAscii(input) ?: throw IOException("Koneksi ditutup oleh Host")
            if (!statusLine.contains("101")) {
              throw IOException("Gagal upgrade WebSocket: $statusLine")
            }
            while (true) {
              val h = readLineAscii(input) ?: break
              if (h.isEmpty()) break
            }

            connected.set(true)
            onConnectedChanged(true, null)

            readerThread =
              Thread({ readLoop(input) }, "TotaWsPeerReader").apply { start() }
          } catch (e: Exception) {
            connected.set(false)
            onConnectedChanged(false, e.message ?: "Gagal terhubung ke Host")
          }
        },
        "TotaWsPeerConnect",
      )
      .start()
  }

  fun claimMic() {
    sendTextFrame(JSONObject().apply { put("type", "claim_mic") }.toString())
  }

  fun releaseMic() {
    sendTextFrame(JSONObject().apply { put("type", "release_mic") }.toString())
  }

  fun sendPcmFrame(pcm: ByteArray) {
    if (!connected.get()) return
    sendWsFrame(opcode = 0x2, payload = pcm)
  }

  fun sendTextFrame(text: String) {
    if (!connected.get()) return
    sendWsFrame(opcode = 0x1, payload = text.toByteArray(StandardCharsets.UTF_8))
  }

  fun disconnect() {
    val wasConnected = connected.getAndSet(false)
    try {
      socket?.close()
    } catch (_: Exception) {
    }
    socket = null
    rawOut = null
    if (wasConnected) {
      onConnectedChanged(false, null)
    }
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

        val maskKey =
          if (masked) {
            ByteArray(4).also { readExact(input, it) }
          } else null

        if (len > 4 * 1024 * 1024L) break
        val payload = ByteArray(len.toInt())
        readExact(input, payload)
        if (maskKey != null) {
          for (i in payload.indices) {
            payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
          }
        }

        when (opcode) {
          0x8 -> break // Close
          0x9 -> sendWsFrame(0xA, payload) // Pong
          0x2 -> audioEngine.feedStudioAudioFrame(payload, fromLocalMic = false)
          0x1 -> handleControlJson(String(payload, StandardCharsets.UTF_8))
        }
      }
    } catch (_: Exception) {
    } finally {
      if (connected.getAndSet(false)) {
        onConnectedChanged(false, "Terputus dari Host")
      }
    }
  }

  private fun handleControlJson(raw: String) {
    try {
      val json = JSONObject(raw)
      when (json.optString("type")) {
        "mic_revoked" -> onMicRevoked()
        "state" -> {
          val selfId = json.optString("selfId").takeIf { it.isNotEmpty() && !json.isNull("selfId") }
          val activeMicId =
            json.optString("activeMicId").takeIf { it.isNotEmpty() && !json.isNull("activeMicId") }
          val activeMicName =
            json.optString("activeMicName").takeIf { it.isNotEmpty() && !json.isNull("activeMicName") }
          val arr = json.optJSONArray("peers")
          val peers = buildList {
            if (arr != null) {
              for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                add(
                  AudioPeerInfo(
                    id = p.optString("id"),
                    name = p.optString("name"),
                    isHost = p.optBoolean("isHost", false),
                    isMicActive = p.optBoolean("isMicActive", false),
                  )
                )
              }
            }
          }
          onRoomState(selfId, activeMicId, activeMicName, peers)
        }
      }
    } catch (_: Exception) {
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
