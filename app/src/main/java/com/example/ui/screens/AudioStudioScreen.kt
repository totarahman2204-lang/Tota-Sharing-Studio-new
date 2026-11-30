package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.automirrored.rounded.StopScreenShare
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.AudioConnectionMode
import com.example.model.AudioStudioState
import com.example.model.ServerRuntimeState
import com.example.ui.components.StudioIconTile
import com.example.ui.components.StudioStatusPill
import com.example.ui.components.StudioVuMeterBar
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@Composable
fun AudioStudioScreen(
  audioState: AudioStudioState,
  runtimeState: ServerRuntimeState,
  remoteCameraBitmap: Bitmap?,
  onToggleMicRequested: () -> Unit,
  onToggleSpeaker: () -> Unit,
  onMicGainChange: (Float) -> Unit,
  onSpeakerGainChange: (Float) -> Unit,
  onConnectPeer: (String) -> Unit,
  onSwitchToHost: () -> Unit,
  onOpenCameraRequested: (onGranted: () -> Unit) -> Unit,
  onStartCameraShare: (LifecycleOwner, PreviewView?) -> Unit,
  onFlipSharedCamera: (LifecycleOwner, PreviewView?) -> Unit,
  onStopCameraShare: () -> Unit,
  onStartRemoteAudioTrack: () -> File,
  onUpdateRecordingSeconds: (Long) -> Unit,
  onFinalizeVideo: (File) -> Unit,
  onCancelVideo: (File) -> Unit,
  onCopyText: (String, String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  var showJoinDialog by remember { mutableStateOf(false) }
  var showObsDialog by remember { mutableStateOf(false) }
  var showGainDialog by remember { mutableStateOf(false) }
  var showCameraRecorder by rememberSaveable { mutableStateOf(false) }
  val sharedPreviewView = remember { PreviewView(context) }

  val primary = MaterialTheme.colorScheme.primary
  val secondary = MaterialTheme.colorScheme.secondary
  val baseUrl = runtimeState.primaryUrl

  LaunchedEffect(audioState.isLocalCameraSharing) {
    if (audioState.isLocalCameraSharing) {
      onStartCameraShare(lifecycleOwner, sharedPreviewView)
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      if (audioState.isLocalCameraSharing) {
        onStopCameraShare()
      }
    }
  }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // 1. Compact 2-Pill Host / Peer Mode Switcher
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioStatusPill(
            icon = Icons.Rounded.Hub,
            label = "Host Hub",
            active = audioState.mode == AudioConnectionMode.HUB_HOST,
            accentColor = primary,
            onClick = onSwitchToHost,
            modifier = Modifier.weight(1f),
            tag = "audio_mode_host",
          )
          StudioStatusPill(
            icon = Icons.Rounded.Link,
            label =
              if (audioState.mode == AudioConnectionMode.PEER_CLIENT && audioState.isPeerConnected)
                "Peer Aktif"
              else "Gabung Peer",
            active = audioState.mode == AudioConnectionMode.PEER_CLIENT,
            accentColor = secondary,
            onClick = { showJoinDialog = true },
            modifier = Modifier.weight(1f),
            tag = "audio_mode_peer",
          )
        }
      }

      // 2. Clean Live Level Card
      item {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 1.dp,
          border =
            if (audioState.activeMicOwnerName != null)
              BorderStroke(1.dp, secondary.copy(alpha = 0.5f))
            else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
              ) {
                Box(
                  modifier =
                    Modifier.size(9.dp)
                      .clip(CircleShape)
                      .background(
                        if (audioState.activeMicOwnerName != null) secondary
                        else MaterialTheme.colorScheme.outline
                      )
                )
                Text(
                  text =
                    audioState.activeMicOwnerName?.let { "Mic Aktif: $it" }
                      ?: "Siap • 1 Mic Jernih Tanpa Storing",
                  fontSize = 13.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Text(
                text = "${audioState.peers.size} device",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = primary,
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                "Mic",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(42.dp),
              )
              StudioVuMeterBar(level = audioState.micLevel, color = secondary)
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                "Masuk",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(42.dp),
              )
              StudioVuMeterBar(level = audioState.incomingLevel, color = primary)
            }
          }
        }
      }

      // 3. Spacious 2x2 Primary Controls Grid
      item {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            StudioIconTile(
              icon = if (audioState.isLocalMicOn) Icons.Rounded.Mic else Icons.Rounded.MicOff,
              caption = if (audioState.isLocalMicOn) "Mic ON" else "Mic HP",
              active = audioState.isLocalMicOn,
              accentColor = secondary,
              onClick = onToggleMicRequested,
              modifier = Modifier.weight(1f),
              tag = "audio_mic_toggle",
            )
            StudioIconTile(
              icon =
                if (audioState.isSpeakerMonitorOn) Icons.AutoMirrored.Rounded.VolumeUp
                else Icons.AutoMirrored.Rounded.VolumeOff,
              caption = if (audioState.isSpeakerMonitorOn) "Speaker ON" else "Dengar Audio",
              active = audioState.isSpeakerMonitorOn,
              accentColor = primary,
              onClick = onToggleSpeaker,
              modifier = Modifier.weight(1f),
              tag = "audio_speaker_toggle",
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            StudioIconTile(
              icon =
                if (audioState.isLocalCameraSharing) Icons.AutoMirrored.Rounded.StopScreenShare
                else Icons.AutoMirrored.Rounded.ScreenShare,
              caption = if (audioState.isLocalCameraSharing) "Kamera Live" else "Share Kamera",
              active = audioState.isLocalCameraSharing,
              accentColor = secondary,
              onClick = {
                if (audioState.isLocalCameraSharing) {
                  onStopCameraShare()
                } else {
                  onOpenCameraRequested {
                    onStartCameraShare(lifecycleOwner, sharedPreviewView)
                  }
                }
              },
              modifier = Modifier.weight(1f),
              tag = "camera_share_toggle",
            )
            StudioIconTile(
              icon = Icons.Rounded.Videocam,
              caption = "Rekam Video",
              active = showCameraRecorder,
              accentColor = MaterialTheme.colorScheme.tertiary,
              onClick = {
                if (audioState.isLocalCameraSharing) onStopCameraShare()
                onOpenCameraRequested { showCameraRecorder = true }
              },
              modifier = Modifier.weight(1f),
              tag = "audio_camera_button",
            )
          }
        }
      }

      // 4. Clean 2-Pill Utility Strip (OBS Desktop & Volume/Anti-Storing)
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioStatusPill(
            icon = Icons.Rounded.CastConnected,
            label = "OBS / Desktop",
            active = showObsDialog,
            accentColor = primary,
            onClick = { showObsDialog = true },
            modifier = Modifier.weight(1f),
            tag = "audio_obs_button",
          )
          StudioStatusPill(
            icon = Icons.Rounded.Tune,
            label = "Level Mic/Speaker",
            active = showGainDialog,
            accentColor = secondary,
            onClick = { showGainDialog = true },
            modifier = Modifier.weight(1f),
            tag = "audio_gain_button",
          )
        }
      }

      // 5. Live Bidirectional Camera Feed (shown only when active)
      if (audioState.isLocalCameraSharing || remoteCameraBitmap != null) {
        item {
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, secondary.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text =
                    if (audioState.isLocalCameraSharing) "Kamera HP Live"
                    else "Kamera: ${audioState.activeCameraOwnerName ?: "Perangkat"}",
                  fontSize = 13.sp,
                  fontWeight = FontWeight.SemiBold,
                  color = secondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                if (audioState.isLocalCameraSharing) {
                  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                      onClick = { onFlipSharedCamera(lifecycleOwner, sharedPreviewView) },
                      modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                      Icon(
                        Icons.Rounded.Cameraswitch,
                        contentDescription = "Putar Kamera",
                        modifier = Modifier.size(18.dp),
                      )
                    }
                    IconButton(
                      onClick = onStopCameraShare,
                      modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                      Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Hentikan Share Kamera",
                        modifier = Modifier.size(18.dp),
                      )
                    }
                  }
                }
              }

              Box(
                modifier =
                  Modifier.fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
              ) {
                if (audioState.isLocalCameraSharing) {
                  AndroidView(
                    factory = { sharedPreviewView },
                    modifier = Modifier.fillMaxSize(),
                  )
                } else if (remoteCameraBitmap != null) {
                  Image(
                    bitmap = remoteCameraBitmap.asImageBitmap(),
                    contentDescription = "Live Kamera Jarak Jauh",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                  )
                }
              }
            }
          }
        }
      }

      // 6. Connected Peers (shown cleanly if > 0, subtle line if empty)
      if (audioState.peers.isNotEmpty()) {
        item {
          Text(
            text = "Terhubung (${audioState.peers.size})",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        items(audioState.peers, key = { it.id }) { peer ->
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border =
              BorderStroke(
                1.dp,
                if (peer.isMicActive) secondary.copy(alpha = 0.6f)
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
              ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = if (peer.isMicActive) Icons.Rounded.Mic else Icons.Rounded.Devices,
                contentDescription = null,
                tint = if (peer.isMicActive) secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = peer.name,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = if (peer.isMicActive) "Mengirim suara" else "Mendengar / Terhubung",
                  fontSize = 11.sp,
                  color = if (peer.isMicActive) secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }

      item { Spacer(modifier = Modifier.height(6.dp)) }
    }
  }

  if (showJoinDialog) {
    JoinPeerDialog(
      initialHost = audioState.peerTargetHost,
      onDismiss = { showJoinDialog = false },
      onConnect = { host ->
        showJoinDialog = false
        onConnectPeer(host)
      },
    )
  }

  if (showObsDialog) {
    ObsStudioDialog(
      baseUrl = baseUrl,
      onDismiss = { showObsDialog = false },
      onCopy = onCopyText,
    )
  }

  if (showGainDialog) {
    AudioGainDialog(
      audioState = audioState,
      onMicGainChange = onMicGainChange,
      onSpeakerGainChange = onSpeakerGainChange,
      onDismiss = { showGainDialog = false },
    )
  }

  if (showCameraRecorder) {
    StudioCameraRecorderDialog(
      audioState = audioState,
      onClose = { showCameraRecorder = false },
      onStartRemoteAudioTrack = onStartRemoteAudioTrack,
      onUpdateRecordingSeconds = onUpdateRecordingSeconds,
      onFinalizeVideo = onFinalizeVideo,
      onCancelVideo = onCancelVideo,
    )
  }
}

@Composable
private fun AudioGainDialog(
  audioState: AudioStudioState,
  onMicGainChange: (Float) -> Unit,
  onSpeakerGainChange: (Float) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Level & Anti-Storing") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          text = "Atur daya serap mic dan speaker agar suara tetap jernih tanpa storing.",
          fontSize = 12.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Daya Serap Mic", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
              text = String.format(Locale.US, "%.1fx", audioState.micGain),
              fontFamily = JetBrainsMonoFamily,
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.secondary,
            )
          }
          Slider(
            value = audioState.micGain,
            onValueChange = onMicGainChange,
            valueRange = 0.3f..1.8f,
          )
        }
        Column {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Volume Speaker", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
              text = String.format(Locale.US, "%.1fx", audioState.speakerGain),
              fontFamily = JetBrainsMonoFamily,
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Slider(
            value = audioState.speakerGain,
            onValueChange = onSpeakerGainChange,
            valueRange = 0.2f..1.6f,
          )
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Selesai") } },
  )
}

@Composable
private fun JoinPeerDialog(
  initialHost: String,
  onDismiss: () -> Unit,
  onConnect: (String) -> Unit,
) {
  var hostInput by remember { mutableStateOf(initialHost.ifBlank { "192.168." }) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Gabung Studio Peer") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Masukkan IP:Port HP Host (contoh 192.168.1.15:8080)",
          fontSize = 12.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = hostInput,
          onValueChange = { hostInput = it },
          label = { Text("IP:Port Host") },
          singleLine = true,
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConnect(hostInput) },
        enabled = hostInput.isNotBlank(),
      ) {
        Text("Hubungkan")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
  )
}

@Composable
private fun ObsStudioDialog(
  baseUrl: String?,
  onDismiss: () -> Unit,
  onCopy: (String, String) -> Unit,
) {
  val obsAudioUrl = baseUrl?.let { "$it/obs-audio" } ?: "Aktifkan Server di Studio dulu"
  val obsWavUrl = baseUrl?.let { "$it/api/audio/stream.wav" } ?: "Aktifkan Server di Studio dulu"
  val obsCamBrowserUrl = baseUrl?.let { "$it/obs-camera" } ?: "Aktifkan Server di Studio dulu"
  val obsCamMjpegUrl = baseUrl?.let { "$it/api/camera/stream.mjpeg" } ?: "Aktifkan Server di Studio dulu"

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Link OBS & Desktop") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ObsCopyRow(
          title = "Audio • Browser Source",
          url = obsAudioUrl,
          enabled = baseUrl != null,
          accent = MaterialTheme.colorScheme.primary,
          onCopy = { onCopy("OBS Audio Browser", obsAudioUrl) },
        )
        ObsCopyRow(
          title = "Audio • Media / VLC (WAV)",
          url = obsWavUrl,
          enabled = baseUrl != null,
          accent = MaterialTheme.colorScheme.secondary,
          onCopy = { onCopy("OBS WAV Stream", obsWavUrl) },
        )
        ObsCopyRow(
          title = "Kamera • Browser Source",
          url = obsCamBrowserUrl,
          enabled = baseUrl != null,
          accent = MaterialTheme.colorScheme.primary,
          onCopy = { onCopy("OBS Kamera Browser", obsCamBrowserUrl) },
        )
        ObsCopyRow(
          title = "Kamera • Media / VLC (MJPEG)",
          url = obsCamMjpegUrl,
          enabled = baseUrl != null,
          accent = MaterialTheme.colorScheme.secondary,
          onCopy = { onCopy("OBS Kamera MJPEG", obsCamMjpegUrl) },
        )
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
  )
}

@Composable
private fun ObsCopyRow(
  title: String,
  url: String,
  enabled: Boolean,
  accent: Color,
  onCopy: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Surface(
      color = MaterialTheme.colorScheme.surfaceVariant,
      shape = RoundedCornerShape(10.dp),
      onClick = { if (enabled) onCopy() },
      modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize(),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = url,
          fontFamily = JetBrainsMonoFamily,
          fontSize = 11.sp,
          color = accent,
          modifier = Modifier.weight(1f),
        )
        Icon(Icons.Rounded.ContentCopy, contentDescription = "Salin", modifier = Modifier.size(16.dp))
      }
    }
  }
}

@Composable
private fun StudioCameraRecorderDialog(
  audioState: AudioStudioState,
  onClose: () -> Unit,
  onStartRemoteAudioTrack: () -> File,
  onUpdateRecordingSeconds: (Long) -> Unit,
  onFinalizeVideo: (File) -> Unit,
  onCancelVideo: (File) -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  var useFrontCamera by remember { mutableStateOf(false) }
  var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
  var activeRecording by remember { mutableStateOf<Recording?>(null) }
  var isRecording by remember { mutableStateOf(false) }
  var cancelRequested by remember { mutableStateOf(false) }
  var elapsedSec by remember { mutableStateOf(0L) }

  val previewView = remember { PreviewView(context) }

  LaunchedEffect(useFrontCamera) {
    bindCameraUseCases(
      context = context,
      lifecycleOwner = lifecycleOwner,
      previewView = previewView,
      useFront = useFrontCamera,
      onVideoCaptureReady = { vc -> videoCapture = vc },
    )
  }

  LaunchedEffect(isRecording) {
    if (isRecording) {
      elapsedSec = 0L
      while (isRecording) {
        delay(1000L)
        elapsedSec++
        onUpdateRecordingSeconds(elapsedSec)
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      activeRecording?.stop()
    }
  }

  Dialog(
    onDismissRequest = { if (!isRecording) onClose() },
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
      AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
      )

      Row(
        modifier =
          Modifier.fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          color = Color.Black.copy(alpha = 0.65f),
          shape = RoundedCornerShape(99.dp),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              Icons.Rounded.Mic,
              contentDescription = null,
              tint =
                if (audioState.activeMicOwnerName != null) Color(0xFF10B981)
                else Color(0xFF94A3B8),
              modifier = Modifier.size(16.dp),
            )
            Text(
              text =
                audioState.activeMicOwnerName?.let { "Input: $it" }
                  ?: "Menunggu Mic P2P...",
              color = Color.White,
              fontSize = 11.sp,
            )
          }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          IconButton(
            onClick = { if (!isRecording) useFrontCamera = !useFrontCamera },
            enabled = !isRecording,
            modifier =
              Modifier.size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
          ) {
            Icon(Icons.Rounded.Cameraswitch, contentDescription = "Ganti Kamera", tint = Color.White)
          }
          IconButton(
            onClick = {
              if (isRecording) {
                cancelRequested = true
                activeRecording?.stop()
                isRecording = false
              }
              onClose()
            },
            modifier =
              Modifier.size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
          ) {
            Icon(Icons.Rounded.Close, contentDescription = "Tutup Kamera", tint = Color.White)
          }
        }
      }

      Column(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 24.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        StudioVuMeterBar(
          level = maxOf(audioState.incomingLevel, audioState.micLevel),
          color = Color(0xFF10B981),
          modifier = Modifier.widthIn(max = 260.dp),
        )

        AnimatedVisibility(visible = isRecording) {
          val mm = elapsedSec / 60
          val ss = elapsedSec % 60
          Text(
            text = String.format(Locale.US, "REC %02d:%02d", mm, ss),
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFEF4444),
            fontSize = 14.sp,
          )
        }

        Surface(
          onClick = {
            val vc = videoCapture ?: return@Surface
            if (!isRecording) {
              val tempVideo = File(context.cacheDir, "tota_cam_${System.currentTimeMillis()}.mp4")
              cancelRequested = false
              val outputOpts = FileOutputOptions.Builder(tempVideo).build()
              activeRecording =
                vc.output.prepareRecording(context, outputOpts).start(
                  ContextCompat.getMainExecutor(context)
                ) { event ->
                  when (event) {
                    is VideoRecordEvent.Start -> {
                      isRecording = true
                      onStartRemoteAudioTrack()
                    }
                    is VideoRecordEvent.Finalize -> {
                      isRecording = false
                      activeRecording = null
                      if (!cancelRequested && !event.hasError()) {
                        onFinalizeVideo(tempVideo)
                      } else {
                        onCancelVideo(tempVideo)
                      }
                    }
                  }
                }
            } else {
              activeRecording?.stop()
            }
          },
          shape = CircleShape,
          color = if (isRecording) Color(0xFFEF4444) else Color.White,
          border = BorderStroke(4.dp, Color.White.copy(alpha = 0.4f)),
          modifier = Modifier.size(74.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector =
                if (isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
              contentDescription = if (isRecording) "Berhenti Rekam" else "Mulai Rekam",
              tint = if (isRecording) Color.White else Color(0xFFEF4444),
              modifier = Modifier.size(34.dp),
            )
          }
        }

        Text(
          text =
            if (isRecording) "Merekam video dengan audio P2P aktif..."
            else "Video otomatis memakai suara dari Mic P2P aktif",
          color = Color.White.copy(alpha = 0.8f),
          fontSize = 11.sp,
        )
      }
    }
  }
}

private fun bindCameraUseCases(
  context: Context,
  lifecycleOwner: LifecycleOwner,
  previewView: PreviewView,
  useFront: Boolean,
  onVideoCaptureReady: (VideoCapture<Recorder>) -> Unit,
) {
  val providerFuture = ProcessCameraProvider.getInstance(context)
  providerFuture.addListener(
    {
      try {
        val provider = providerFuture.get()
        val preview =
          Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val recorder =
          Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build()
        val vc = VideoCapture.withOutput(recorder)
        val selector =
          if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA
          else CameraSelector.DEFAULT_BACK_CAMERA
        provider.unbindAll()
        provider.bindToLifecycle(lifecycleOwner, selector, preview, vc)
        onVideoCaptureReady(vc)
      } catch (_: Exception) {
      }
    },
    ContextCompat.getMainExecutor(context),
  )
}
