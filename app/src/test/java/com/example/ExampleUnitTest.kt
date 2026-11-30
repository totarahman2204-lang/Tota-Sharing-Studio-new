package com.example

import com.example.audio.AudioHubBroker
import com.example.audio.P2pAudioEngine
import com.example.model.AudioConnectionMode
import com.example.model.AudioPeerInfo
import com.example.model.AudioStudioState
import com.example.model.NetworkEndpoint
import com.example.model.TransferDirection
import com.example.model.TransferRecord
import com.example.model.TransferStatus
import com.example.network.NetworkUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

class ExampleUnitTest {

  @Test
  fun `byte and speed formatting are accurate`() {
    assertEquals("0 B", NetworkUtils.formatBytes(0L))
    assertEquals("512 B", NetworkUtils.formatBytes(512L))
    assertEquals("1.00 KB", NetworkUtils.formatBytes(1024L))
    assertEquals("10.00 MB", NetworkUtils.formatBytes(10L * 1024L * 1024L))
    assertEquals("0 KB/s", NetworkUtils.formatSpeed(0L))
    assertEquals("50.00 MB/s", NetworkUtils.formatSpeed(50L * 1024L * 1024L))
  }

  @Test
  fun `endpoint classification labels Hotspot and Wi-Fi clearly`() {
    val (apHotspot, apLabel) = NetworkUtils.classifyEndpoint("ap0", "192.168.43.1")
    assertTrue(apHotspot)
    assertEquals("Hotspot", apLabel)

    val (gatewayHotspot, gatewayLabel) = NetworkUtils.classifyEndpoint("wlan0", "192.168.137.1")
    assertTrue(gatewayHotspot)
    assertEquals("Hotspot", gatewayLabel)

    val (wifiHotspot, wifiLabel) = NetworkUtils.classifyEndpoint("wlan0", "192.168.1.42")
    assertTrue(!wifiHotspot)
    assertEquals("Wi-Fi", wifiLabel)

    val ep =
      NetworkEndpoint(
        interfaceName = "wlan0",
        ipAddress = "192.168.1.42",
        label = "Wi-Fi",
        isHotspot = false,
        isPrimary = true,
      )
    assertEquals("http://192.168.1.42:8080", ep.urlForPort(8080))

    val disconnectedStatus =
      com.example.model.DeviceConnectionStatus(
        isWifiEnabled = false,
        isWifiConnected = false,
        isHotspotEnabled = false,
      )
    assertTrue(!disconnectedStatus.hasActiveLocalConnection(emptyList()))

    val wifiReadyStatus =
      com.example.model.DeviceConnectionStatus(
        isWifiEnabled = true,
        isWifiConnected = true,
        isHotspotEnabled = false,
      )
    assertTrue(wifiReadyStatus.hasActiveLocalConnection(listOf(ep)))

    val active =
      TransferRecord(
        id = "t1",
        fileName = "backup.zip",
        relativePath = "backup.zip",
        direction = TransferDirection.ANDROID_TO_WINDOWS,
        totalBytes = 1000L,
        transferredBytes = 250L,
        speedBytesPerSec = 5_000_000L,
        status = TransferStatus.ACTIVE,
        mimeType = "application/zip",
      )
    assertEquals(0.25f, active.progressFraction, 0.001f)

    val audioState =
      AudioStudioState(
        mode = AudioConnectionMode.HUB_HOST,
        activeMicOwnerId = "peer-b",
        activeMicOwnerName = "Perangkat B",
        peers =
          listOf(
            AudioPeerInfo("HOST", "Perangkat A", isHost = true, isMicActive = false),
            AudioPeerInfo("peer-b", "Perangkat B", isHost = false, isMicActive = true),
            AudioPeerInfo("obs", "OBS Studio", isHost = false, isMicActive = false),
          ),
      )
    assertEquals(3, audioState.peers.size)
    assertEquals("Perangkat B", audioState.activeMicOwnerName)
  }

  @Test
  fun `audio hub broker routes active mic frames and builds valid wav streaming header`() {
    val engine = P2pAudioEngine()
    val broker = AudioHubBroker(engine) { "Device A" }
    assertEquals(960, P2pAudioEngine.FRAME_BYTES)

    val wavHeader = AudioHubBroker.buildWavStreamingHeader()
    assertEquals(44, wavHeader.size)
    assertEquals("RIFF", String(wavHeader, 0, 4, StandardCharsets.US_ASCII))
    assertEquals("WAVE", String(wavHeader, 8, 4, StandardCharsets.US_ASCII))

    // Verify zero-noise DSP & soft limiter never clips out-of-range
    val loudFrame = ByteArray(P2pAudioEngine.FRAME_BYTES)
    var i = 0
    while (i + 1 < loudFrame.size) {
      val s = Short.MAX_VALUE.toInt()
      loudFrame[i] = (s and 0xFF).toByte()
      loudFrame[i + 1] = ((s ushr 8) and 0xFF).toByte()
      i += 2
    }
    val (cleaned, rms) = engine.processCleanMicFrame(loudFrame, 1.8f)
    assertEquals(P2pAudioEngine.FRAME_BYTES, cleaned.size)
    assertTrue(rms in 0f..1f)

    // Non-owner frame is ignored cleanly without throwing
    broker.publishPcmFrame("unknown-peer", ByteArray(P2pAudioEngine.FRAME_BYTES))
  }

  @Test
  fun `camera hub broker stores and clears active jpeg frame`() {
    val camBroker = com.example.camera.CameraHubBroker { "Device A" }
    val sampleJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
    camBroker.claimCameraForHost()
    camBroker.publishJpegFrame(com.example.camera.CameraHubBroker.HOST_CAMERA_ID, sampleJpeg)
    assertEquals(4, camBroker.latestJpeg()?.size)
    assertEquals("Device A (HP)", camBroker.activeCameraOwnerName)
    camBroker.releaseCameraForHost()
    assertEquals(null, camBroker.latestJpeg())
  }

  @Test
  fun `embedded web portal and obs audio camera assets exist`() {
    val webCandidates = listOf(File("src/main/assets/web/index.html"), File("app/src/main/assets/web/index.html"))
    val obsAudioCandidates = listOf(File("src/main/assets/web/obs_audio.html"), File("app/src/main/assets/web/obs_audio.html"))
    val obsCamCandidates = listOf(File("src/main/assets/web/obs_camera.html"), File("app/src/main/assets/web/obs_camera.html"))
    val webFile = webCandidates.firstOrNull { it.exists() }
    val obsAudioFile = obsAudioCandidates.firstOrNull { it.exists() }
    val obsCamFile = obsCamCandidates.firstOrNull { it.exists() }
    assertTrue(webFile != null && webFile.readText().contains("/ws/audio") && webFile.readText().contains("/ws/camera"))
    assertTrue(obsAudioFile != null && obsAudioFile.readText().contains("OBS"))
    assertTrue(obsCamFile != null && obsCamFile.readText().contains("/ws/camera"))
  }
}
