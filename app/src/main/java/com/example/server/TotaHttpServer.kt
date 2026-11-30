package com.example.server

import android.content.Context
import com.example.data.StudioRepository
import com.example.model.TransferDirection
import com.example.storage.LocalFileGateway
import com.example.storage.ResolvedStreamSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

import android.util.Base64
import com.example.audio.AudioHubBroker
import com.example.audio.AudioStudioCoordinator
import com.example.audio.P2pAudioEngine
import com.example.audio.WavStreamClient
import com.example.audio.WsPeerTransport
import com.example.camera.MjpegStreamClient
import com.example.camera.WsCameraPeerTransport
import com.example.notifications.StudioNotificationHelper
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class TotaHttpServer(
  private val context: Context,
  private val repository: StudioRepository,
  private val fileGateway: LocalFileGateway,
  private val audioCoordinator: AudioStudioCoordinator? = null,
) {

  private val running = AtomicBoolean(false)
  private var serverSocket: ServerSocket? = null
  private var acceptThread: Thread? = null
  private var clientPool: ExecutorService? = null
  private val activeTokens = ConcurrentHashMap.newKeySet<String>()

  @Volatile private var cachedWebHtml: ByteArray? = null
  @Volatile private var cachedObsHtml: ByteArray? = null
  @Volatile private var cachedObsCamHtml: ByteArray? = null

  val actualPort: Int
    get() = serverSocket?.localPort ?: repository.currentConfig.value.port

  fun start(preferredPort: Int): Int {
    if (running.get()) return actualPort
    val socket = bindAvailablePort(preferredPort)
    serverSocket = socket
    running.set(true)
    clientPool = Executors.newCachedThreadPool()

    acceptThread =
      Thread(
          {
            while (running.get()) {
              try {
                val client = socket.accept()
                client.tcpNoDelay = true
                client.sendBufferSize = IO_BUFFER_SIZE
                client.receiveBufferSize = IO_BUFFER_SIZE
                client.soTimeout = 45_000
                clientPool?.execute { handleClient(client) }
              } catch (_: IOException) {
                if (!running.get()) break
              }
            }
          },
          "TotaHttpAccept",
        )
        .apply { start() }

    return socket.localPort
  }

  fun stop() {
    running.set(false)
    try {
      serverSocket?.close()
    } catch (_: Exception) {
    }
    serverSocket = null
    clientPool?.shutdownNow()
    clientPool = null
    activeTokens.clear()
  }

  private fun bindAvailablePort(preferredPort: Int): ServerSocket {
    val candidates = listOf(preferredPort) + (8080..8095).filter { it != preferredPort }
    var lastError: Exception? = null
    for (port in candidates) {
      try {
        return ServerSocket(port, 128, InetAddress.getByName("0.0.0.0")).apply {
          reuseAddress = true
          receiveBufferSize = IO_BUFFER_SIZE
        }
      } catch (e: Exception) {
        lastError = e
      }
    }
    return ServerSocket(0, 128, InetAddress.getByName("0.0.0.0")).also {
      if (lastError != null && it.localPort <= 0) throw lastError
    }
  }

  private fun handleClient(socket: Socket) {
    socket.use { sock ->
      val rawIn = BufferedInputStream(sock.getInputStream(), IO_BUFFER_SIZE)
      val rawOut = BufferedOutputStream(sock.getOutputStream(), IO_BUFFER_SIZE)
      try {
        val req = readHttpRequestHead(rawIn) ?: return
        val isUpgrade = req.headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
        if (req.path == "/ws/audio" && isUpgrade) {
          sock.soTimeout = 0
          try {
            sock.trafficClass = 0x10
          } catch (_: Exception) {
          }
          handleWebSocketAudio(req, rawIn, sock.getOutputStream())
          return
        }
        if (req.path == "/ws/camera" && isUpgrade) {
          sock.soTimeout = 0
          try {
            sock.trafficClass = 0x10
          } catch (_: Exception) {
          }
          handleWebSocketCamera(req, rawIn, sock.getOutputStream())
          return
        }
        routeRequest(req, rawIn, rawOut, sock)
      } catch (_: Exception) {
      } finally {
        try {
          rawOut.flush()
        } catch (_: Exception) {
        }
      }
    }
  }

  private fun routeRequest(
    req: HttpRequestHead,
    bodyIn: InputStream,
    out: BufferedOutputStream,
    socket: Socket? = null,
  ) {
    if (req.method == "OPTIONS") {
      sendResponseHeaders(out, 204, "No Content", emptyMap())
      out.flush()
      return
    }

    val config = repository.currentConfig.value
    val isAuthed = !config.pinEnabled || isRequestAuthorized(req)

    if (req.path == "/" || req.path == "/index.html") {
      val html = loadWebPortalBytes()
      sendBytesResponse(out, 200, "OK", "text/html; charset=utf-8", html)
      return
    }

    if (req.path == "/favicon.ico") {
      sendResponseHeaders(out, 204, "No Content", emptyMap())
      out.flush()
      return
    }

    if (req.path == "/obs-audio") {
      val html = loadObsAudioBytes()
      sendBytesResponse(out, 200, "OK", "text/html; charset=utf-8", html)
      return
    }

    if (req.path == "/obs-camera") {
      val html = loadObsCameraBytes()
      sendBytesResponse(out, 200, "OK", "text/html; charset=utf-8", html)
      return
    }

    if (req.path == "/api/audio/stream.wav" && req.method == "GET") {
      socket?.soTimeout = 0
      handleWavAudioStream(out)
      return
    }

    if (req.path == "/api/camera/stream.mjpeg" && req.method == "GET") {
      socket?.soTimeout = 0
      handleMjpegStream(out)
      return
    }

    if (req.path == "/api/camera/snapshot.jpg" && req.method == "GET") {
      handleCameraSnapshot(out)
      return
    }

    if (req.path == "/api/info" && req.method == "GET") {
      val runtime = repository.runtimeState.value
      val foldersArr = JSONArray()
      repository.mountedFolders.value.forEach { f ->
        foldersArr.put(
          JSONObject().apply {
            put("id", f.id)
            put("name", f.displayName)
            put("canWrite", f.canWrite)
          }
        )
      }
      val payload =
        JSONObject().apply {
          put("deviceName", config.deviceName)
          put("port", actualPort)
          put("pinRequired", config.pinEnabled)
          put("authenticated", isAuthed)
          put("mountedFolders", foldersArr)
          put("quickFilesCount", repository.quickFiles.value.size)
          put("defaultUploadTarget", config.uploadDestinationFolderId)
          put("totalBytesSent", runtime.totalBytesSent)
          put("totalBytesReceived", runtime.totalBytesReceived)
        }
      sendJsonResponse(out, 200, payload)
      return
    }

    if (req.path == "/api/auth" && req.method == "POST") {
      val bodyBytes = readFixedBodyBytes(bodyIn, req.contentLength, maxBytes = 4096)
      val pin =
        try {
          JSONObject(String(bodyBytes, StandardCharsets.UTF_8)).optString("pin", "")
        } catch (_: Exception) {
          ""
        }
      if (!config.pinEnabled || pin == config.pinCode) {
        val token = UUID.randomUUID().toString().replace("-", "")
        activeTokens.add(token)
        val json = JSONObject().apply {
          put("ok", true)
          put("token", token)
        }
        sendJsonResponse(
          out,
          200,
          json,
          extraHeaders = mapOf("Set-Cookie" to "tota_session=$token; Path=/; HttpOnly; SameSite=Lax"),
        )
      } else {
        sendJsonResponse(out, 401, JSONObject().apply { put("ok", false) })
      }
      return
    }

    if (!isAuthed) {
      sendJsonResponse(out, 401, JSONObject().apply { put("error", "PIN_REQUIRED") })
      return
    }

    when {
      req.path == "/api/browse" && req.method == "GET" -> handleBrowse(req, out)
      (req.path == "/api/download" || req.path == "/api/preview") &&
        (req.method == "GET" || req.method == "HEAD") -> {
        handleDownloadOrPreview(req, out, inline = req.path == "/api/preview")
      }
      req.path == "/api/zip" && (req.method == "GET" || req.method == "POST") -> {
        handleZipDownload(req, bodyIn, out)
      }
      req.path == "/api/upload" && (req.method == "POST" || req.method == "PUT") -> {
        handleUpload(req, bodyIn, out)
      }
      req.path == "/api/mkdir" && req.method == "POST" -> handleMkdir(req, bodyIn, out)
      req.path == "/api/item" && req.method == "DELETE" -> handleDelete(req, out)
      req.path == "/api/clips" && req.method == "GET" -> handleGetClips(out)
      req.path == "/api/clips" && req.method == "POST" -> handlePostClip(req, bodyIn, out)
      else -> sendJsonResponse(out, 404, JSONObject().apply { put("error", "Not found") })
    }
  }

  private fun handleBrowse(req: HttpRequestHead, out: BufferedOutputStream) {
    val folderId = req.queryParams["folderId"]
    val path = req.queryParams["path"]
    val result = fileGateway.browse(folderId, path)
    val itemsArr = JSONArray()
    result.items.forEach { item ->
      itemsArr.put(
        JSONObject().apply {
          put("key", item.key)
          put("folderId", item.folderId)
          put("path", item.path)
          if (item.quickId != null) put("quickId", item.quickId)
          put("name", item.name)
          put("isDir", item.isDir)
          put("size", item.size)
          put("mime", item.mime)
          put("ext", item.ext)
          put("lastModified", item.lastModified)
          put("subtitle", item.subtitle)
        }
      )
    }
    sendJsonResponse(
      out,
      200,
      JSONObject().apply {
        put("folderName", result.folderName)
        put("canWrite", result.canWrite)
        put("items", itemsArr)
      },
    )
  }

  private fun handleDownloadOrPreview(
    req: HttpRequestHead,
    out: BufferedOutputStream,
    inline: Boolean,
  ) {
    val folderId = req.queryParams["folderId"]
    val path = req.queryParams["path"]
    val quickId = req.queryParams["quickId"]
    val source = fileGateway.resolveStreamSource(folderId, path, quickId)
    if (source == null) {
      sendJsonResponse(out, 404, JSONObject().apply { put("error", "File not found") })
      return
    }

    val totalSize = source.sizeBytes
    val rangeHeader = req.headers["range"]
    var start = 0L
    var end = if (totalSize > 0L) totalSize - 1L else -1L
    var isPartial = false

    if (rangeHeader != null && totalSize > 0L && rangeHeader.startsWith("bytes=")) {
      val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
      val dashIdx = spec.indexOf('-')
      if (dashIdx >= 0) {
        val startStr = spec.substring(0, dashIdx).trim()
        val endStr = spec.substring(dashIdx + 1).trim()
        if (startStr.isEmpty()) {
          val suffixLen = endStr.toLongOrNull() ?: 0L
          start = (totalSize - suffixLen).coerceAtLeast(0L)
          end = totalSize - 1L
        } else {
          start = startStr.toLongOrNull()?.coerceIn(0L, totalSize - 1L) ?: 0L
          end = endStr.toLongOrNull()?.coerceIn(start, totalSize - 1L) ?: (totalSize - 1L)
        }
        isPartial = true
      }
    }

    val encodedName = encodeRfc5987(source.name)
    val disposition =
      if (inline) "inline; filename*=UTF-8''$encodedName"
      else "attachment; filename*=UTF-8''$encodedName"

    val headers = linkedMapOf<String, String>(
      "Content-Type" to source.mimeType,
      "Content-Disposition" to disposition,
      "Accept-Ranges" to "bytes",
    )
    if (inline) {
      headers["Cache-Control"] = "private, max-age=60"
    }

    val contentLen =
      when {
        totalSize < 0L -> -1L
        isPartial -> (end - start + 1L)
        else -> totalSize
      }
    if (contentLen >= 0L) {
      headers["Content-Length"] = contentLen.toString()
    }
    if (isPartial && totalSize > 0L) {
      headers["Content-Range"] = "bytes $start-$end/$totalSize"
    }

    if (isPartial) {
      sendResponseHeaders(out, 206, "Partial Content", headers)
    } else {
      sendResponseHeaders(out, 200, "OK", headers)
    }

    if (req.method == "HEAD") {
      out.flush()
      return
    }

    val trackTransfer = !inline || totalSize > 512_000L
    val transferId =
      if (trackTransfer) {
        repository.startTransferRecord(
          fileName = source.name,
          relativePath = path ?: source.name,
          direction = TransferDirection.ANDROID_TO_WINDOWS,
          totalBytes = if (contentLen > 0L) contentLen else totalSize.coerceAtLeast(0L),
          mimeType = source.mimeType,
        )
      } else null

    val input = source.openStream()
    if (input == null) {
      if (transferId != null) repository.failTransfer(transferId, "Cannot open file stream")
      return
    }

    val startTimeNs = System.nanoTime()
    var lastReportNs = startTimeNs
    var lastReportBytes = 0L
    var sentBytes = 0L

    try {
      input.use { stream ->
        if (start > 0L) {
          skipExact(stream, start)
        }
        val buffer = ByteArray(IO_BUFFER_SIZE)
        var remaining = if (contentLen >= 0L) contentLen else Long.MAX_VALUE
        while (remaining > 0L) {
          val toRead = minOf(buffer.size.toLong(), remaining).toInt()
          val read = stream.read(buffer, 0, toRead)
          if (read == -1) break
          out.write(buffer, 0, read)
          sentBytes += read
          remaining -= read

          if (transferId != null) {
            val nowNs = System.nanoTime()
            val dtNs = nowNs - lastReportNs
            if (dtNs >= 250_000_000L) {
              val speed = ((sentBytes - lastReportBytes) * 1_000_000_000L) / dtNs.coerceAtLeast(1L)
              repository.updateTransferProgress(transferId, sentBytes, speed)
              lastReportNs = nowNs
              lastReportBytes = sentBytes
            }
          }
        }
        out.flush()
      }
      if (transferId != null) {
        val elapsedNs = (System.nanoTime() - startTimeNs).coerceAtLeast(1L)
        val avgSpeed = (sentBytes * 1_000_000_000L) / elapsedNs
        repository.completeTransfer(transferId, sentBytes, avgSpeed, TransferDirection.ANDROID_TO_WINDOWS)
      }
    } catch (e: Exception) {
      if (transferId != null) repository.failTransfer(transferId, e.message ?: "Stream error")
    }
  }

  private fun handleZipDownload(
    req: HttpRequestHead,
    bodyIn: InputStream,
    out: BufferedOutputStream,
  ) {
    val entries = mutableListOf<Pair<String, ResolvedStreamSource>>()
    if (req.method == "GET") {
      val folderId = req.queryParams["folderId"] ?: ""
      val path = req.queryParams["path"]
      val quickId = req.queryParams["quickId"]
      entries += fileGateway.collectZipEntries(folderId, path, quickId)
    } else {
      val bodyBytes = readFixedBodyBytes(bodyIn, req.contentLength, maxBytes = 1024 * 1024)
      val json = JSONObject(String(bodyBytes, StandardCharsets.UTF_8))
      val arr = json.optJSONArray("items") ?: JSONArray()
      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        entries +=
          fileGateway.collectZipEntries(
            folderId = obj.optString("folderId", ""),
            relativePath = obj.optString("path", "").ifBlank { null },
            quickId = obj.optString("quickId", "").ifBlank { null },
          )
      }
    }

    if (entries.isEmpty()) {
      sendJsonResponse(out, 404, JSONObject().apply { put("error", "No files to zip") })
      return
    }

    val zipName = "TotaSharing-${System.currentTimeMillis()}.zip"
    val totalEstimate = entries.sumOf { it.second.sizeBytes.coerceAtLeast(0L) }
    val transferId =
      repository.startTransferRecord(
        fileName = zipName,
        relativePath = "${entries.size} item(s)",
        direction = TransferDirection.ANDROID_TO_WINDOWS,
        totalBytes = totalEstimate,
        mimeType = "application/zip",
      )

    sendResponseHeaders(
      out,
      200,
      "OK",
      mapOf(
        "Content-Type" to "application/zip",
        "Content-Disposition" to "attachment; filename=\"$zipName\"",
        "Transfer-Encoding" to "chunked",
      ),
    )

    val chunkedOut = ChunkedOutputStream(out)
    val startTimeNs = System.nanoTime()
    var rawBytesStreamed = 0L

    try {
      val usedNames = HashSet<String>()
      ZipOutputStream(BufferedOutputStream(chunkedOut, IO_BUFFER_SIZE)).use { zos ->
        // Store / fast compression maximizes Wi-Fi throughput without CPU bottleneck
        zos.setLevel(Deflater.BEST_SPEED)
        val buf = ByteArray(IO_BUFFER_SIZE)
        for ((desiredName, source) in entries) {
          var uniqueName = desiredName
          var counter = 1
          while (!usedNames.add(uniqueName)) {
            val base = desiredName.substringBeforeLast('.', desiredName)
            val ext = desiredName.substringAfterLast('.', "")
            uniqueName = if (ext.isEmpty()) "$base ($counter)" else "$base ($counter).$ext"
            counter++
          }
          zos.putNextEntry(ZipEntry(uniqueName))
          source.openStream()?.use { srcIn ->
            while (true) {
              val n = srcIn.read(buf)
              if (n <= 0) break
              zos.write(buf, 0, n)
              rawBytesStreamed += n
              repository.updateTransferProgress(transferId, rawBytesStreamed, 0L)
            }
          }
          zos.closeEntry()
        }
        zos.finish()
      }
      chunkedOut.finish()
      out.flush()
      val elapsedNs = (System.nanoTime() - startTimeNs).coerceAtLeast(1L)
      val avgSpeed = (rawBytesStreamed * 1_000_000_000L) / elapsedNs
      repository.completeTransfer(
        transferId,
        rawBytesStreamed,
        avgSpeed,
        TransferDirection.ANDROID_TO_WINDOWS,
      )
    } catch (e: Exception) {
      repository.failTransfer(transferId, e.message ?: "ZIP failed")
    }
  }

  private fun handleUpload(req: HttpRequestHead, bodyIn: InputStream, out: BufferedOutputStream) {
    val fileName =
      decodeHeader(req.headers["x-file-name"])
        ?: req.queryParams["filename"]
        ?: "upload_${System.currentTimeMillis()}"
    val relPath =
      decodeHeader(req.headers["x-relative-path"])
        ?: req.queryParams["relativePath"]
        ?: fileName
    val targetFolderId =
      decodeHeader(req.headers["x-target-folder"])
        ?: req.queryParams["target"]
        ?: repository.currentConfig.value.uploadDestinationFolderId
    val mimeType = req.headers["x-mime-type"] ?: fileGateway.guessMimeFromName(fileName)
    val contentLength = req.contentLength

    val sink = fileGateway.openUploadSink(targetFolderId, relPath, fileName, mimeType)
    if (sink == null) {
      sendJsonResponse(out, 500, JSONObject().apply { put("error", "Cannot create destination file") })
      return
    }

    val transferId =
      repository.startTransferRecord(
        fileName = fileName,
        relativePath = relPath,
        direction = TransferDirection.WINDOWS_TO_ANDROID,
        totalBytes = contentLength.coerceAtLeast(0L),
        mimeType = mimeType,
      )

    val startTimeNs = System.nanoTime()
    var lastReportNs = startTimeNs
    var lastReportBytes = 0L
    var received = 0L

    try {
      sink.outputStream.use { destOut ->
        val bufferedOut = BufferedOutputStream(destOut, IO_BUFFER_SIZE)
        val buffer = ByteArray(IO_BUFFER_SIZE)

        if (req.isChunked) {
          val chunkedIn = ChunkedInputStream(bodyIn)
          while (true) {
            val n = chunkedIn.read(buffer)
            if (n <= 0) break
            bufferedOut.write(buffer, 0, n)
            received += n
            val nowNs = System.nanoTime()
            val dtNs = nowNs - lastReportNs
            if (dtNs >= 250_000_000L) {
              val speed = ((received - lastReportBytes) * 1_000_000_000L) / dtNs.coerceAtLeast(1L)
              repository.updateTransferProgress(transferId, received, speed)
              lastReportNs = nowNs
              lastReportBytes = received
            }
          }
        } else if (contentLength >= 0L) {
          var remaining = contentLength
          while (remaining > 0L) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val n = bodyIn.read(buffer, 0, toRead)
            if (n == -1) throw EOFException("Unexpected EOF during upload")
            bufferedOut.write(buffer, 0, n)
            received += n
            remaining -= n
            val nowNs = System.nanoTime()
            val dtNs = nowNs - lastReportNs
            if (dtNs >= 250_000_000L) {
              val speed = ((received - lastReportBytes) * 1_000_000_000L) / dtNs.coerceAtLeast(1L)
              repository.updateTransferProgress(transferId, received, speed)
              lastReportNs = nowNs
              lastReportBytes = received
            }
          }
        } else {
          while (true) {
            val n = bodyIn.read(buffer)
            if (n == -1) break
            bufferedOut.write(buffer, 0, n)
            received += n
          }
        }
        bufferedOut.flush()
      }

      sink.onComplete()
      val elapsedNs = (System.nanoTime() - startTimeNs).coerceAtLeast(1L)
      val avgSpeed = (received * 1_000_000_000L) / elapsedNs
      repository.completeTransfer(
        id = transferId,
        finalBytes = received,
        avgSpeedBytesPerSec = avgSpeed,
        direction = TransferDirection.WINDOWS_TO_ANDROID,
        localUriString = sink.localUriString,
      )
      StudioNotificationHelper.notifyFileReceived(
        context = context,
        fileName = fileName,
        sizeBytes = received,
        mimeType = mimeType,
        localUriString = sink.localUriString,
      )
      sendJsonResponse(
        out,
        200,
        JSONObject().apply {
          put("ok", true)
          put("bytes", received)
          put("speedBytesPerSec", avgSpeed)
        },
      )
    } catch (e: Exception) {
      sink.onAbort()
      repository.failTransfer(transferId, e.message ?: "Upload interrupted")
      sendJsonResponse(out, 500, JSONObject().apply { put("error", e.message ?: "Upload failed") })
    }
  }

  private fun handleMkdir(req: HttpRequestHead, bodyIn: InputStream, out: BufferedOutputStream) {
    val body = JSONObject(String(readFixedBodyBytes(bodyIn, req.contentLength, 8192), StandardCharsets.UTF_8))
    val folderId = body.optString("folderId", "")
    val parentPath = body.optString("parentPath", "").ifBlank { null }
    val name = body.optString("name", "")
    val ok = fileGateway.createFolder(folderId, parentPath, name)
    if (ok) sendJsonResponse(out, 200, JSONObject().apply { put("ok", true) })
    else sendJsonResponse(out, 400, JSONObject().apply { put("ok", false) })
  }

  private fun handleDelete(req: HttpRequestHead, out: BufferedOutputStream) {
    val folderId = req.queryParams["folderId"] ?: ""
    val path = req.queryParams["path"] ?: ""
    val ok = fileGateway.deleteItem(folderId, path)
    if (ok) sendJsonResponse(out, 200, JSONObject().apply { put("ok", true) })
    else sendJsonResponse(out, 400, JSONObject().apply { put("ok", false) })
  }

  private fun handleGetClips(out: BufferedOutputStream) {
    val arr = JSONArray()
    repository.clips.value.forEach { c ->
      arr.put(
        JSONObject().apply {
          put("id", c.id)
          put("text", c.text)
          put("sender", c.sender)
          put("timestampMs", c.timestampMs)
        }
      )
    }
    sendJsonResponse(out, 200, JSONObject().apply { put("clips", arr) })
  }

  private fun handlePostClip(req: HttpRequestHead, bodyIn: InputStream, out: BufferedOutputStream) {
    val body = JSONObject(String(readFixedBodyBytes(bodyIn, req.contentLength, 65536), StandardCharsets.UTF_8))
    val text = body.optString("text", "")
    val sender = body.optString("sender", "Windows Browser")
    repository.addClip(text, sender, fromRemote = true)
    sendJsonResponse(out, 200, JSONObject().apply { put("ok", true) })
  }

  private fun isRequestAuthorized(req: HttpRequestHead): Boolean {
    val headerToken = req.headers["x-studio-token"]
    if (!headerToken.isNullOrBlank() && headerToken in activeTokens) return true
    val queryToken = req.queryParams["token"]
    if (!queryToken.isNullOrBlank() && queryToken in activeTokens) return true
    val cookieHeader = req.headers["cookie"] ?: return false
    val cookieToken =
      cookieHeader
        .split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("tota_session=") }
        ?.removePrefix("tota_session=")
    return !cookieToken.isNullOrBlank() && cookieToken in activeTokens
  }

  private fun handleWavAudioStream(out: BufferedOutputStream) {
    val coord = audioCoordinator ?: AudioStudioCoordinator.get(context)
    val broker = coord.hubBroker
    sendResponseHeaders(
      out,
      200,
      "OK",
      mapOf(
        "Content-Type" to "audio/wav",
        "Cache-Control" to "no-store",
      ),
    )
    out.write(AudioHubBroker.buildWavStreamingHeader())
    out.flush()

    val client = WavStreamClient(out)
    broker.registerWavClient(client)
    val silence = ByteArray(P2pAudioEngine.FRAME_BYTES)
    try {
      while (running.get() && client.active) {
        val frame = client.queue.poll(30, TimeUnit.MILLISECONDS) ?: silence
        out.write(frame)
        out.flush()
      }
    } catch (_: Exception) {
    } finally {
      broker.unregisterWavClient(client)
    }
  }

  private fun handleCameraSnapshot(out: BufferedOutputStream) {
    val coord = audioCoordinator ?: AudioStudioCoordinator.get(context)
    val jpeg = coord.cameraBroker.latestJpeg()
    if (jpeg == null || jpeg.isEmpty()) {
      sendResponseHeaders(out, 204, "No Content", emptyMap())
      out.flush()
      return
    }
    sendBytesResponse(out, 200, "OK", "image/jpeg", jpeg)
  }

  private fun handleMjpegStream(out: BufferedOutputStream) {
    val coord = audioCoordinator ?: AudioStudioCoordinator.get(context)
    val broker = coord.cameraBroker
    sendResponseHeaders(
      out,
      200,
      "OK",
      mapOf(
        "Content-Type" to "multipart/x-mixed-replace; boundary=totaframe",
        "Cache-Control" to "no-store, no-cache, must-revalidate",
        "Pragma" to "no-cache",
      ),
    )
    out.flush()

    val client = MjpegStreamClient()
    broker.registerMjpegClient(client)
    try {
      while (running.get() && client.active) {
        val jpeg = client.queue.poll(2, TimeUnit.SECONDS)
        if (jpeg != null && jpeg.isNotEmpty()) {
          val partHead =
            "--totaframe\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n"
              .toByteArray(StandardCharsets.US_ASCII)
          out.write(partHead)
          out.write(jpeg)
          out.write("\r\n".toByteArray(StandardCharsets.US_ASCII))
          out.flush()
        }
      }
    } catch (_: Exception) {
    } finally {
      broker.unregisterMjpegClient(client)
    }
  }

  private fun handleWebSocketCamera(
    req: HttpRequestHead,
    input: InputStream,
    rawOut: OutputStream,
  ) {
    val wsKey = req.headers["sec-websocket-key"] ?: return
    val acceptHash =
      MessageDigest.getInstance("SHA-1")
        .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
    val acceptKey = Base64.encodeToString(acceptHash, Base64.NO_WRAP)

    val upgradeResp =
      "HTTP/1.1 101 Switching Protocols\r\n" +
        "Upgrade: websocket\r\n" +
        "Connection: Upgrade\r\n" +
        "Sec-WebSocket-Accept: $acceptKey\r\n\r\n"
    rawOut.write(upgradeResp.toByteArray(StandardCharsets.US_ASCII))
    rawOut.flush()

    val coord = audioCoordinator ?: AudioStudioCoordinator.get(context)
    val broker = coord.cameraBroker
    val peerId = "cam_" + UUID.randomUUID().toString().take(8)
    val deviceName =
      req.queryParams["name"]?.takeIf { it.isNotBlank() } ?: "Kamera ($peerId)"
    val writeLock = Any()

    fun writeWsFrame(opcode: Int, payload: ByteArray) {
      val header = ByteArrayOutputStream(10)
      header.write(0x80 or (opcode and 0x0F))
      val len = payload.size
      when {
        len <= 125 -> header.write(len)
        len <= 65535 -> {
          header.write(126)
          header.write((len ushr 8) and 0xFF)
          header.write(len and 0xFF)
        }
        else -> {
          header.write(127)
          for (i in 7 downTo 0) {
            header.write(((len.toLong() ushr (i * 8)) and 0xFFL).toInt())
          }
        }
      }
      synchronized(writeLock) {
        rawOut.write(header.toByteArray())
        rawOut.write(payload)
        rawOut.flush()
      }
    }

    val transport =
      object : WsCameraPeerTransport {
        override val id: String = peerId
        override val deviceName: String = deviceName

        override fun sendText(json: String) {
          try {
            writeWsFrame(0x1, json.toByteArray(StandardCharsets.UTF_8))
          } catch (_: Exception) {
          }
        }

        override fun sendBinary(jpegBytes: ByteArray) {
          try {
            writeWsFrame(0x2, jpegBytes)
          } catch (_: Exception) {
          }
        }

        override fun close() {
          try {
            writeWsFrame(0x8, ByteArray(0))
          } catch (_: Exception) {
          }
        }
      }

    broker.registerWsPeer(transport)

    try {
      while (running.get()) {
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

        val maskKey = if (masked) ByteArray(4).also { readExactBytes(input, it) } else null
        if (len > 4 * 1024 * 1024L) break
        val payload = ByteArray(len.toInt())
        readExactBytes(input, payload)
        if (maskKey != null) {
          for (i in payload.indices) {
            payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
          }
        }

        when (opcode) {
          0x8 -> break
          0x9 -> writeWsFrame(0xA, payload)
          0x2 -> broker.publishJpegFrame(peerId, payload)
          0x1 -> {
            try {
              val msg = JSONObject(String(payload, StandardCharsets.UTF_8))
              when (msg.optString("type")) {
                "claim_camera" -> broker.claimCamera(peerId, deviceName)
                "release_camera" -> broker.releaseCamera(peerId)
              }
            } catch (_: Exception) {
            }
          }
        }
      }
    } catch (_: Exception) {
    } finally {
      broker.unregisterWsPeer(peerId)
    }
  }

  private fun handleWebSocketAudio(
    req: HttpRequestHead,
    input: InputStream,
    rawOut: OutputStream,
  ) {
    val wsKey = req.headers["sec-websocket-key"] ?: return
    val acceptHash =
      MessageDigest.getInstance("SHA-1")
        .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
    val acceptKey = Base64.encodeToString(acceptHash, Base64.NO_WRAP)

    val upgradeResp =
      "HTTP/1.1 101 Switching Protocols\r\n" +
        "Upgrade: websocket\r\n" +
        "Connection: Upgrade\r\n" +
        "Sec-WebSocket-Accept: $acceptKey\r\n\r\n"
    rawOut.write(upgradeResp.toByteArray(StandardCharsets.US_ASCII))
    rawOut.flush()

    val coord = audioCoordinator ?: AudioStudioCoordinator.get(context)
    val broker = coord.hubBroker
    val peerId = UUID.randomUUID().toString().take(8)
    val deviceName =
      req.queryParams["name"]?.takeIf { it.isNotBlank() } ?: "Perangkat ($peerId)"
    val writeLock = Any()

    fun writeWsFrame(opcode: Int, payload: ByteArray) {
      val header = ByteArrayOutputStream(10)
      header.write(0x80 or (opcode and 0x0F))
      val len = payload.size
      when {
        len <= 125 -> header.write(len)
        len <= 65535 -> {
          header.write(126)
          header.write((len ushr 8) and 0xFF)
          header.write(len and 0xFF)
        }
        else -> {
          header.write(127)
          for (i in 7 downTo 0) {
            header.write(((len.toLong() ushr (i * 8)) and 0xFFL).toInt())
          }
        }
      }
      synchronized(writeLock) {
        rawOut.write(header.toByteArray())
        rawOut.write(payload)
        rawOut.flush()
      }
    }

    val transport =
      object : WsPeerTransport {
        override val id: String = peerId
        override val deviceName: String = deviceName
        override val connectedAtMs: Long = System.currentTimeMillis()

        override fun sendText(json: String) {
          try {
            writeWsFrame(0x1, json.toByteArray(StandardCharsets.UTF_8))
          } catch (_: Exception) {
          }
        }

        override fun sendBinary(pcm: ByteArray) {
          try {
            writeWsFrame(0x2, pcm)
          } catch (_: Exception) {
          }
        }

        override fun close() {
          try {
            writeWsFrame(0x8, ByteArray(0))
          } catch (_: Exception) {
          }
        }
      }

    broker.registerWsPeer(transport)
    coord.syncHubPeersSnapshot(
      broker.peersState.value,
      broker.activeMicOwnerId,
      broker.activeMicOwnerName,
    )

    try {
      while (running.get()) {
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
            ByteArray(4).also { readExactBytes(input, it) }
          } else null

        if (len > 4 * 1024 * 1024L) break
        val payload = ByteArray(len.toInt())
        readExactBytes(input, payload)
        if (maskKey != null) {
          for (i in payload.indices) {
            payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
          }
        }

        when (opcode) {
          0x8 -> break
          0x9 -> writeWsFrame(0xA, payload)
          0x2 -> broker.publishPcmFrame(peerId, payload)
          0x1 -> {
            try {
              val msg = JSONObject(String(payload, StandardCharsets.UTF_8))
              when (msg.optString("type")) {
                "claim_mic" -> {
                  broker.claimMic(peerId, deviceName)
                  coord.syncHubPeersSnapshot(
                    broker.peersState.value,
                    broker.activeMicOwnerId,
                    broker.activeMicOwnerName,
                  )
                }
                "release_mic" -> {
                  broker.releaseMic(peerId)
                  coord.syncHubPeersSnapshot(
                    broker.peersState.value,
                    broker.activeMicOwnerId,
                    broker.activeMicOwnerName,
                  )
                }
              }
            } catch (_: Exception) {
            }
          }
        }
      }
    } catch (_: Exception) {
    } finally {
      broker.unregisterWsPeer(peerId)
      coord.syncHubPeersSnapshot(
        broker.peersState.value,
        broker.activeMicOwnerId,
        broker.activeMicOwnerName,
      )
    }
  }

  private fun readExactBytes(input: InputStream, dest: ByteArray) {
    var offset = 0
    while (offset < dest.size) {
      val n = input.read(dest, offset, dest.size - offset)
      if (n == -1) throw EOFException()
      offset += n
    }
  }

  private fun loadWebPortalBytes(): ByteArray {
    cachedWebHtml?.let { return it }
    val bytes =
      context.assets.open("web/index.html").use { it.readBytes() }
    cachedWebHtml = bytes
    return bytes
  }

  private fun loadObsAudioBytes(): ByteArray {
    cachedObsHtml?.let { return it }
    val bytes = context.assets.open("web/obs_audio.html").use { it.readBytes() }
    cachedObsHtml = bytes
    return bytes
  }

  private fun loadObsCameraBytes(): ByteArray {
    cachedObsCamHtml?.let { return it }
    val bytes = context.assets.open("web/obs_camera.html").use { it.readBytes() }
    cachedObsCamHtml = bytes
    return bytes
  }

  private fun sendJsonResponse(
    out: BufferedOutputStream,
    status: Int,
    json: JSONObject,
    extraHeaders: Map<String, String> = emptyMap(),
  ) {
    val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
    val reason =
      when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        else -> "Error"
      }
    sendBytesResponse(out, status, reason, "application/json; charset=utf-8", bytes, extraHeaders)
  }

  private fun sendBytesResponse(
    out: BufferedOutputStream,
    status: Int,
    reason: String,
    contentType: String,
    bytes: ByteArray,
    extraHeaders: Map<String, String> = emptyMap(),
  ) {
    val headers = linkedMapOf(
      "Content-Type" to contentType,
      "Content-Length" to bytes.size.toString(),
      "Cache-Control" to "no-store",
    )
    headers.putAll(extraHeaders)
    sendResponseHeaders(out, status, reason, headers)
    out.write(bytes)
    out.flush()
  }

  private fun sendResponseHeaders(
    out: BufferedOutputStream,
    status: Int,
    reason: String,
    headers: Map<String, String>,
  ) {
    val sb = StringBuilder()
    sb.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
    sb.append("Connection: close\r\n")
    sb.append("Access-Control-Allow-Origin: *\r\n")
    sb.append("Access-Control-Allow-Headers: Content-Type, X-Studio-Token, X-File-Name, X-Relative-Path, X-Target-Folder, X-Mime-Type\r\n")
    sb.append("Access-Control-Allow-Methods: GET, POST, PUT, DELETE, HEAD, OPTIONS\r\n")
    for ((k, v) in headers) {
      sb.append(k).append(": ").append(v).append("\r\n")
    }
    sb.append("\r\n")
    out.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
  }

  private fun readHttpRequestHead(input: InputStream): HttpRequestHead? {
    val requestLine = readAsciiLine(input) ?: return null
    if (requestLine.isEmpty()) return null
    val parts = requestLine.split(' ')
    if (parts.size < 2) return null
    val method = parts[0].uppercase(Locale.ROOT)
    val rawTarget = parts[1]

    val headers = HashMap<String, String>()
    while (true) {
      val line = readAsciiLine(input) ?: break
      if (line.isEmpty()) break
      val colon = line.indexOf(':')
      if (colon > 0) {
        val key = line.substring(0, colon).trim().lowercase(Locale.ROOT)
        val value = line.substring(colon + 1).trim()
        headers[key] = value
      }
    }

    val qIdx = rawTarget.indexOf('?')
    val rawPath = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
    val queryString = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
    val queryParams = parseQuery(queryString)

    return HttpRequestHead(
      method = method,
      path = rawPath,
      queryParams = queryParams,
      headers = headers,
      contentLength = headers["content-length"]?.toLongOrNull() ?: -1L,
      isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true,
    )
  }

  private fun readAsciiLine(input: InputStream): String? {
    val buf = ByteArrayOutputStream(128)
    var prevWasCr = false
    while (true) {
      val b = input.read()
      if (b == -1) {
        return if (buf.size() == 0) null else buf.toString(StandardCharsets.US_ASCII.name())
      }
      if (b == '\n'.code) {
        val bytes = buf.toByteArray()
        val len = if (prevWasCr && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
        return String(bytes, 0, len, StandardCharsets.US_ASCII)
      }
      prevWasCr = (b == '\r'.code)
      buf.write(b)
      if (buf.size() > 16_384) throw IOException("Header line too long")
    }
  }

  private fun readFixedBodyBytes(input: InputStream, contentLength: Long, maxBytes: Int): ByteArray {
    if (contentLength <= 0L) return ByteArray(0)
    val toRead = minOf(contentLength, maxBytes.toLong()).toInt()
    val out = ByteArray(toRead)
    var offset = 0
    while (offset < toRead) {
      val n = input.read(out, offset, toRead - offset)
      if (n == -1) break
      offset += n
    }
    return if (offset == toRead) out else out.copyOf(offset)
  }

  private fun parseQuery(query: String): Map<String, String> {
    if (query.isEmpty()) return emptyMap()
    val map = LinkedHashMap<String, String>()
    for (pair in query.split('&')) {
      if (pair.isEmpty()) continue
      val eq = pair.indexOf('=')
      val k = urlDecode(if (eq >= 0) pair.substring(0, eq) else pair)
      val v = urlDecode(if (eq >= 0) pair.substring(eq + 1) else "")
      map[k] = v
    }
    return map
  }

  private fun decodeHeader(value: String?): String? {
    if (value.isNullOrBlank()) return null
    return urlDecode(value)
  }

  private fun urlDecode(raw: String): String {
    return try {
      URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
    } catch (_: Exception) {
      raw
    }
  }

  private fun encodeRfc5987(name: String): String {
    return URLEncoder.encode(name, StandardCharsets.UTF_8.name()).replace("+", "%20")
  }

  private fun skipExact(stream: InputStream, bytesToSkip: Long) {
    var remaining = bytesToSkip
    val discard = ByteArray(16_384)
    while (remaining > 0L) {
      val skipped = stream.skip(remaining)
      if (skipped > 0L) {
        remaining -= skipped
      } else {
        val read = stream.read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
        if (read == -1) break
        remaining -= read
      }
    }
  }

  private data class HttpRequestHead(
    val method: String,
    val path: String,
    val queryParams: Map<String, String>,
    val headers: Map<String, String>,
    val contentLength: Long,
    val isChunked: Boolean,
  )

  private class ChunkedOutputStream(private val target: OutputStream) : OutputStream() {
    override fun write(b: Int) {
      write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
      if (len <= 0) return
      val header = "${Integer.toHexString(len)}\r\n".toByteArray(StandardCharsets.US_ASCII)
      target.write(header)
      target.write(b, off, len)
      target.write(CRLF)
    }

    fun finish() {
      target.write(FINAL_CHUNK)
      target.flush()
    }

    companion object {
      private val CRLF = "\r\n".toByteArray(StandardCharsets.US_ASCII)
      private val FINAL_CHUNK = "0\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)
    }
  }

  private class ChunkedInputStream(private val source: InputStream) : InputStream() {
    private var currentChunkRemaining = 0
    private var eof = false

    override fun read(): Int {
      val one = ByteArray(1)
      val n = read(one, 0, 1)
      return if (n == -1) -1 else (one[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
      if (eof || len <= 0) return -1
      if (currentChunkRemaining == 0) {
        val sizeLine = readLine() ?: return -1
        val hex = sizeLine.substringBefore(';').trim()
        val size = hex.toIntOrNull(16) ?: throw IOException("Invalid chunk size: $hex")
        if (size == 0) {
          eof = true
          // Consume trailing CRLF after final chunk
          readLine()
          return -1
        }
        currentChunkRemaining = size
      }
      val toRead = minOf(len, currentChunkRemaining)
      val n = source.read(b, off, toRead)
      if (n == -1) {
        eof = true
        return -1
      }
      currentChunkRemaining -= n
      if (currentChunkRemaining == 0) {
        // Consume CRLF after chunk payload
        readLine()
      }
      return n
    }

    private fun readLine(): String? {
      val buf = ByteArrayOutputStream(32)
      while (true) {
        val c = source.read()
        if (c == -1) return null
        if (c == '\n'.code) {
          val arr = buf.toByteArray()
          val end = if (arr.isNotEmpty() && arr.last() == '\r'.code.toByte()) arr.size - 1 else arr.size
          return String(arr, 0, end, StandardCharsets.US_ASCII)
        }
        buf.write(c)
      }
    }
  }

  companion object {
    const val IO_BUFFER_SIZE = 256 * 1024 // 256 KB streaming buffer for peak Wi-Fi throughput
  }
}
