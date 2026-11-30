package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material.icons.rounded.WifiTetheringOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import com.example.model.DeviceConnectionStatus
import com.example.model.ServerConfig
import com.example.model.ServerRuntimeState
import com.example.model.TransferDirection
import com.example.model.TransferRecord
import com.example.model.TransferStatus
import com.example.network.NetworkUtils
import com.example.ui.components.StudioIconTile
import com.example.ui.components.StudioMetricChip
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun StudioDashboardScreen(
  config: ServerConfig,
  runtimeState: ServerRuntimeState,
  connectionStatus: DeviceConnectionStatus,
  awaitingConnection: Boolean,
  showConnectionSetupDialog: Boolean,
  connectedAudioPeersCount: Int,
  transfers: List<TransferRecord>,
  onToggleServer: () -> Unit,
  onRefreshNetwork: () -> Unit,
  onEnableWifi: () -> Unit,
  onEnableHotspot: () -> Unit,
  onStopHotspot: () -> Unit,
  onOpenHotspotSettings: () -> Unit,
  onOpenConnectionSetup: () -> Unit,
  onDismissConnectionSetup: () -> Unit,
  onCopyUrl: (String) -> Unit,
  onShareUrl: (String) -> Unit,
  onTogglePin: (Boolean) -> Unit,
  onRegeneratePin: () -> Unit,
  onUpdatePort: (Int) -> Unit,
  onNavigateToFiles: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var selectedEndpointIdx by remember(runtimeState.endpoints) { mutableIntStateOf(0) }
  var showQrDialog by remember { mutableStateOf(false) }
  var showPortDialog by remember { mutableStateOf(false) }

  val activeEndpoint =
    runtimeState.endpoints.getOrNull(selectedEndpointIdx) ?: runtimeState.primaryEndpoint
  val activeUrl = activeEndpoint?.urlForPort(runtimeState.port)
  val hasReadyConnection = connectionStatus.hasActiveLocalConnection(runtimeState.endpoints)
  val canShowLocalhostAddress = runtimeState.isRunning && activeUrl != null && hasReadyConnection

  val qrBitmap =
    remember(activeUrl, showQrDialog) {
      if (showQrDialog && activeUrl != null) NetworkUtils.generateQrBitmap(activeUrl, 512) else null
    }
  val activeTransfers = remember(transfers) { transfers.filter { it.status == TransferStatus.ACTIVE } }

  val primary = MaterialTheme.colorScheme.primary
  val secondary = MaterialTheme.colorScheme.secondary

  val infiniteTransition = rememberInfiniteTransition(label = "studioPulse")
  val pulse by
    infiniteTransition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(1800, easing = LinearEasing),
          repeatMode = RepeatMode.Restart,
        ),
      label = "pulse",
    )

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Wi-Fi & Hotspot Connection Reader & Controller Strip
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioIconTile(
            icon = if (connectionStatus.isWifiConnected || connectionStatus.isWifiEnabled) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
            caption =
              when {
                connectionStatus.isWifiConnected -> "Wi-Fi"
                connectionStatus.isWifiEnabled -> "Wi-Fi Siap"
                else -> "Wi-Fi Mati"
              },
            active = connectionStatus.isWifiConnected,
            accentColor = primary,
            onClick = {
              if (!connectionStatus.isWifiConnected) onEnableWifi() else onRefreshNetwork()
            },
            modifier = Modifier.weight(1f),
            tag = "wifi_connection_tile",
          )
          StudioIconTile(
            icon = if (connectionStatus.isHotspotEnabled) Icons.Rounded.WifiTethering else Icons.Rounded.WifiTetheringOff,
            caption =
              when {
                connectionStatus.isStartingHotspot -> "Menyalakan..."
                connectionStatus.isHotspotEnabled -> "Hotspot"
                else -> "Hotspot Mati"
              },
            active = connectionStatus.isHotspotEnabled,
            accentColor = secondary,
            onClick = {
              if (connectionStatus.isLocalOnlyHotspotActive) onStopHotspot()
              else onEnableHotspot()
            },
            modifier = Modifier.weight(1f),
            tag = "hotspot_connection_tile",
          )
          StudioIconTile(
            icon = Icons.Rounded.Settings,
            caption = "Atur Koneksi",
            onClick = onOpenConnectionSetup,
            modifier = Modifier.weight(1f),
            tag = "connection_setup_tile",
          )
        }
      }

      // Minimal Icon-First Power Hub
      item {
        Surface(
          shape = MaterialTheme.shapes.large,
          color = MaterialTheme.colorScheme.surface,
          border =
            BorderStroke(
              1.dp,
              if (canShowLocalhostAddress) secondary.copy(alpha = 0.55f)
              else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
            ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  imageVector =
                    if (activeEndpoint?.isHotspot == true) Icons.Rounded.WifiTethering
                    else Icons.Rounded.Wifi,
                  contentDescription = "Jaringan",
                  tint = if (canShowLocalhostAddress) secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = activeEndpoint?.label ?: "Wi-Fi / Hotspot",
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              IconButton(
                onClick = onRefreshNetwork,
                modifier = Modifier.size(36.dp).testTag("refresh_network_button"),
              ) {
                Icon(
                  Icons.Rounded.Refresh,
                  contentDescription = "Segarkan IP",
                  tint = primary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }

            // Big Power Icon Button
            Box(modifier = Modifier.size(104.dp), contentAlignment = Alignment.Center) {
              Canvas(modifier = Modifier.fillMaxSize()) {
                if (canShowLocalhostAddress) {
                  drawCircle(
                    color = secondary.copy(alpha = (1f - pulse) * 0.45f),
                    radius = (size.minDimension / 2f) * (0.68f + 0.32f * pulse),
                    style = Stroke(width = 3.dp.toPx()),
                  )
                }
              }
              Surface(
                onClick = onToggleServer,
                shape = CircleShape,
                color =
                  if (runtimeState.isRunning) secondary.copy(alpha = 0.16f)
                  else primary.copy(alpha = 0.14f),
                border =
                  BorderStroke(
                    2.dp,
                    if (runtimeState.isRunning) secondary else primary,
                  ),
                modifier = Modifier.size(76.dp).testTag("toggle_server_button"),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  if (connectionStatus.isStartingHotspot) {
                    CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 2.5.dp)
                  } else {
                    Icon(
                      imageVector = Icons.Rounded.PowerSettingsNew,
                      contentDescription =
                        if (runtimeState.isRunning) "Matikan Server" else "Aktifkan Server",
                      tint = if (runtimeState.isRunning) secondary else primary,
                      modifier = Modifier.size(34.dp),
                    )
                  }
                }
              }
            }

            Text(
              text =
                when {
                  canShowLocalhostAddress -> "Host Lokal Aktif • Port ${runtimeState.port}"
                  awaitingConnection || (runtimeState.isRunning && !hasReadyConnection) ->
                    "Menunggu Wi-Fi atau Hotspot menyala..."
                  hasReadyConnection -> "Siap (${activeEndpoint?.label ?: "Lokal"}) • Ketuk untuk aktifkan"
                  else -> "Wi-Fi & Hotspot mati • Ketuk untuk menyalakan"
                },
              fontSize = 12.sp,
              color =
                if (canShowLocalhostAddress) secondary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              fontWeight = FontWeight.Medium,
            )

            // Only reveal localhost/LAN URL AFTER Wi-Fi or Hotspot is turned ON and active!
            AnimatedVisibility(visible = canShowLocalhostAddress) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                if (runtimeState.endpoints.size > 1) {
                  val duplicateLabels =
                    runtimeState.endpoints.groupingBy { it.label }.eachCount()
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    runtimeState.endpoints.forEachIndexed { idx, ep ->
                      val chipText =
                        if ((duplicateLabels[ep.label] ?: 0) > 1) {
                          "${ep.label} (${ep.ipAddress})"
                        } else {
                          ep.label
                        }
                      FilterChip(
                        selected = idx == selectedEndpointIdx,
                        onClick = { selectedEndpointIdx = idx },
                        leadingIcon = {
                          Icon(
                            imageVector =
                              if (ep.isHotspot) Icons.Rounded.WifiTethering
                              else Icons.Rounded.Wifi,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                          )
                        },
                        label = { Text(chipText, fontSize = 12.sp, fontWeight = FontWeight.Medium) },
                      )
                    }
                  }
                }

                Surface(
                  color = MaterialTheme.colorScheme.surfaceVariant,
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Text(
                    text = activeUrl ?: "",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                      Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("server_url_text"),
                  )
                }

                // If app-managed Hotspot is active, show SSID & Password for Windows PC
                if (connectionStatus.isLocalOnlyHotspotActive && !connectionStatus.localHotspotSsid.isNullOrBlank()) {
                  Surface(
                    color = secondary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                  ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                      Text(
                        text = "Hotspot Wi-Fi: ${connectionStatus.localHotspotSsid}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = secondary,
                      )
                      if (!connectionStatus.localHotspotPassphrase.isNullOrBlank()) {
                        Text(
                          text = "Sandi: ${connectionStatus.localHotspotPassphrase}",
                          fontFamily = JetBrainsMonoFamily,
                          fontSize = 11.sp,
                          color = MaterialTheme.colorScheme.onSurface,
                        )
                      }
                    }
                  }
                }

                // 3 Icon-First Actions with tiny labels
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  StudioIconTile(
                    icon = Icons.Rounded.ContentCopy,
                    caption = "Salin",
                    onClick = { activeUrl?.let(onCopyUrl) },
                    modifier = Modifier.weight(1f),
                    tag = "copy_url_button",
                  )
                  StudioIconTile(
                    icon = Icons.Rounded.Share,
                    caption = "Bagikan",
                    onClick = { activeUrl?.let(onShareUrl) },
                    modifier = Modifier.weight(1f),
                    tag = "share_url_button",
                  )
                  StudioIconTile(
                    icon = Icons.Rounded.QrCode2,
                    caption = "QR Code",
                    onClick = { showQrDialog = true },
                    modifier = Modifier.weight(1f),
                    active = showQrDialog,
                    tag = "qr_code_button",
                  )
                }
              }
            }
          }
        }
      }

      if (!runtimeState.errorMessage.isNullOrBlank()) {
        item {
          Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = runtimeState.errorMessage,
              color = MaterialTheme.colorScheme.onErrorContainer,
              fontSize = 12.sp,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
          }
        }
      }

      // 4-Tile Compact Icon Telemetry
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          StudioMetricChip(
            icon = Icons.Rounded.Speed,
            value = NetworkUtils.formatSpeed(runtimeState.currentSpeedBytesPerSec),
            caption = "Speed",
            accent = secondary,
            modifier = Modifier.weight(1f),
          )
          StudioMetricChip(
            icon = Icons.Rounded.ArrowUpward,
            value = NetworkUtils.formatBytes(runtimeState.totalBytesSent),
            caption = "Kirim",
            accent = primary,
            modifier = Modifier.weight(1f),
          )
          StudioMetricChip(
            icon = Icons.Rounded.ArrowDownward,
            value = NetworkUtils.formatBytes(runtimeState.totalBytesReceived),
            caption = "Terima",
            accent = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.weight(1f),
          )
          StudioMetricChip(
            icon = Icons.Rounded.Devices,
            value = "$connectedAudioPeersCount",
            caption = "Audio Peer",
            accent = primary,
            modifier = Modifier.weight(1f),
          )
        }
      }

      // Quick Icon Dock for PIN, Port, Files
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioIconTile(
            icon = if (config.pinEnabled) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
            caption = if (config.pinEnabled) "PIN ${config.pinCode}" else "PIN Mati",
            active = config.pinEnabled,
            accentColor = secondary,
            onClick = { onTogglePin(!config.pinEnabled) },
            modifier = Modifier.weight(1f),
            tag = "pin_toggle_switch",
          )
          if (config.pinEnabled) {
            StudioIconTile(
              icon = Icons.Rounded.Casino,
              caption = "Acak PIN",
              onClick = onRegeneratePin,
              modifier = Modifier.weight(1f),
              tag = "regenerate_pin_button",
            )
          }
          StudioIconTile(
            icon = Icons.Rounded.SettingsEthernet,
            caption = "Port ${config.port}",
            onClick = { showPortDialog = true },
            modifier = Modifier.weight(1f),
            tag = "change_port_button",
          )
          StudioIconTile(
            icon = Icons.Rounded.FolderShared,
            caption = "File HP",
            onClick = onNavigateToFiles,
            modifier = Modifier.weight(1f),
          )
        }
      }

      if (activeTransfers.isNotEmpty()) {
        items(activeTransfers, key = { it.id }) { transfer ->
          ActiveTransferMiniCard(transfer = transfer)
        }
      }
    }
  }

  if (showConnectionSetupDialog) {
    ConnectionSetupDialog(
      connectionStatus = connectionStatus,
      onDismiss = onDismissConnectionSetup,
      onEnableWifi = onEnableWifi,
      onEnableHotspot = onEnableHotspot,
      onOpenHotspotSettings = onOpenHotspotSettings,
    )
  }

  if (showQrDialog && qrBitmap != null && activeUrl != null) {
    AlertDialog(
      onDismissRequest = { showQrDialog = false },
      title = { Text("QR Studio", style = MaterialTheme.typography.titleLarge) },
      text = {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Surface(color = Color.White, shape = RoundedCornerShape(16.dp), modifier = Modifier.size(220.dp)) {
            Image(
              bitmap = qrBitmap,
              contentDescription = "QR $activeUrl",
              modifier = Modifier.fillMaxSize().padding(12.dp),
            )
          }
          Text(
            text = activeUrl,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 12.sp,
            color = primary,
          )
          Text(
            text = "Scan dari perangkat lain / browser di Wi-Fi atau Hotspot yang sama",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      confirmButton = { TextButton(onClick = { showQrDialog = false }) { Text("Tutup") } },
    )
  }

  if (showPortDialog) {
    PortConfigDialog(
      currentPort = config.port,
      onDismiss = { showPortDialog = false },
      onConfirm = { newPort ->
        showPortDialog = false
        onUpdatePort(newPort)
      },
    )
  }
}

@Composable
private fun ConnectionSetupDialog(
  connectionStatus: DeviceConnectionStatus,
  onDismiss: () -> Unit,
  onEnableWifi: () -> Unit,
  onEnableHotspot: () -> Unit,
  onOpenHotspotSettings: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Aktifkan Koneksi Lokal") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          text =
            "Wi-Fi dan Hotspot saat ini tidak aktif. Nyalakan salah satu agar host lokal dan alamat Studio bisa dibuat:",
          fontSize = 12.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioIconTile(
            icon = Icons.Rounded.Wifi,
            caption = if (connectionStatus.isWifiConnected) "Wi-Fi Aktif" else "Nyalakan Wi-Fi",
            active = connectionStatus.isWifiConnected,
            accentColor = MaterialTheme.colorScheme.primary,
            onClick = onEnableWifi,
            modifier = Modifier.weight(1f),
            tag = "dialog_enable_wifi",
          )
          StudioIconTile(
            icon = Icons.Rounded.WifiTethering,
            caption = if (connectionStatus.isHotspotEnabled) "Hotspot Aktif" else "Nyalakan Hotspot",
            active = connectionStatus.isHotspotEnabled,
            accentColor = MaterialTheme.colorScheme.secondary,
            onClick = onEnableHotspot,
            modifier = Modifier.weight(1f),
            tag = "dialog_enable_hotspot",
          )
        }
        TextButton(
          onClick = onOpenHotspotSettings,
          modifier = Modifier.align(Alignment.End),
        ) {
          Text("Buka Pengaturan Hotspot Sistem", fontSize = 12.sp)
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
  )
}

@Composable
private fun ActiveTransferMiniCard(transfer: TransferRecord) {
  val isUpload = transfer.direction == TransferDirection.WINDOWS_TO_ANDROID
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            Icons.Rounded.Bolt,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "${if (isUpload) "PC→HP" else "HP→PC"} • ${transfer.fileName}",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = NetworkUtils.formatSpeed(transfer.speedBytesPerSec),
          fontFamily = JetBrainsMonoFamily,
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.secondary,
        )
      }
      LinearProgressIndicator(
        progress = { transfer.progressFraction },
        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(99.dp)),
      )
    }
  }
}

@Composable
private fun PortConfigDialog(
  currentPort: Int,
  onDismiss: () -> Unit,
  onConfirm: (Int) -> Unit,
) {
  var portText by remember { mutableStateOf(currentPort.toString()) }
  val parsed = portText.toIntOrNull()
  val isValid = parsed != null && parsed in 1024..65535

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Port TCP") },
    text = {
      OutlinedTextField(
        value = portText,
        onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
        label = { Text("1024 - 65535") },
        singleLine = true,
        isError = !isValid,
      )
    },
    confirmButton = {
      Button(onClick = { if (parsed != null) onConfirm(parsed) }, enabled = isValid) {
        Text("Simpan")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
  )
}
