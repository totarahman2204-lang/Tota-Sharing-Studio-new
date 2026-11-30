package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Share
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.DeviceConnectionStatus
import com.example.model.ServerConfig
import com.example.model.ServerRuntimeState
import com.example.model.TransferDirection
import com.example.model.TransferRecord
import com.example.model.TransferStatus
import com.example.network.NetworkUtils
import com.example.ui.components.StudioIconTile
import com.example.ui.components.StudioStatusPill
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun StudioDashboardScreen(
  config: ServerConfig,
  runtimeState: ServerRuntimeState,
  connectionStatus: DeviceConnectionStatus,
  awaitingConnection: Boolean,
  showConnectionSetupDialog: Boolean,
  saveLocationLabel: String,
  transfers: List<TransferRecord>,
  onToggleServer: () -> Unit,
  onRefreshNetwork: () -> Unit,
  onEnableWifi: () -> Unit,
  onEnableHotspot: () -> Unit,
  onStopHotspot: () -> Unit,
  onOpenHotspotSettings: () -> Unit,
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
  var showPinDialog by remember { mutableStateOf(false) }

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
          animation = tween(2000, easing = LinearEasing),
          repeatMode = RepeatMode.Restart,
        ),
      label = "pulse",
    )

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // 1. Minimal Connection Pill Row (Wi-Fi / Hotspot)
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioStatusPill(
            icon =
              if (connectionStatus.isWifiConnected || connectionStatus.isWifiEnabled)
                Icons.Rounded.Wifi
              else Icons.Rounded.WifiOff,
            label = if (connectionStatus.isWifiConnected) "Wi-Fi Aktif" else "Wi-Fi",
            active = connectionStatus.isWifiConnected,
            accentColor = primary,
            onClick = {
              if (!connectionStatus.isWifiConnected) onEnableWifi() else onRefreshNetwork()
            },
            modifier = Modifier.weight(1f),
            tag = "wifi_connection_tile",
          )
          StudioStatusPill(
            icon =
              if (connectionStatus.isHotspotEnabled) Icons.Rounded.WifiTethering
              else Icons.Rounded.WifiTetheringOff,
            label =
              when {
                connectionStatus.isStartingHotspot -> "Menyalakan..."
                connectionStatus.isHotspotEnabled -> "Hotspot Aktif"
                else -> "Hotspot"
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
        }
      }

      // 2. Editorial Hero Power Surface with Soft Atmospheric Halo
      item {
        Surface(
          shape = RoundedCornerShape(28.dp),
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 1.dp,
          border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .drawBehind {
                  if (canShowLocalhostAddress) {
                    drawCircle(
                      brush =
                        Brush.radialGradient(
                          colors = listOf(secondary.copy(alpha = 0.14f), Color.Transparent)
                        ),
                      radius = size.maxDimension * 0.65f,
                    )
                  }
                }
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column {
                Text(
                  text =
                    when {
                      canShowLocalhostAddress -> "${activeEndpoint.label} Terhubung"
                      awaitingConnection || (runtimeState.isRunning && !hasReadyConnection) ->
                        "Menunggu Koneksi..."
                      hasReadyConnection -> "Siap Berbagi"
                      else -> "Pilih Wi-Fi atau Hotspot"
                    },
                  style = MaterialTheme.typography.titleLarge,
                  color =
                    if (canShowLocalhostAddress) secondary
                    else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text =
                    if (canShowLocalhostAddress) "Buka alamat di browser laptop / PC"
                    else "Ketuk tombol daya di bawah untuk mulai",
                  fontSize = 12.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              IconButton(
                onClick = onRefreshNetwork,
                modifier = Modifier.minimumInteractiveComponentSize().testTag("refresh_network_button"),
              ) {
                Icon(
                  Icons.Rounded.Refresh,
                  contentDescription = "Segarkan Jaringan",
                  tint = primary,
                  modifier = Modifier.size(20.dp),
                )
              }
            }

            // Concentric Minimal Power Core
            Box(modifier = Modifier.size(124.dp), contentAlignment = Alignment.Center) {
              Canvas(modifier = Modifier.fillMaxSize()) {
                if (canShowLocalhostAddress) {
                  drawCircle(
                    color = secondary.copy(alpha = (1f - pulse) * 0.35f),
                    radius = (size.minDimension / 2f) * (0.72f + 0.28f * pulse),
                    style = Stroke(width = 2.dp.toPx()),
                  )
                }
              }
              Surface(
                onClick = onToggleServer,
                shape = CircleShape,
                color =
                  if (runtimeState.isRunning) secondary
                  else primary.copy(alpha = 0.14f),
                tonalElevation = if (runtimeState.isRunning) 4.dp else 0.dp,
                modifier = Modifier.size(88.dp).testTag("toggle_server_button"),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  if (connectionStatus.isStartingHotspot) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(28.dp),
                      strokeWidth = 2.5.dp,
                      color = if (runtimeState.isRunning) Color.White else primary,
                    )
                  } else {
                    Icon(
                      imageVector = Icons.Rounded.PowerSettingsNew,
                      contentDescription =
                        if (runtimeState.isRunning) "Matikan Studio" else "Aktifkan Studio",
                      tint =
                        if (runtimeState.isRunning) MaterialTheme.colorScheme.onSecondary
                        else primary,
                      modifier = Modifier.size(34.dp),
                    )
                  }
                }
              }
            }

            // Active URL + Compact 1-Tap Actions
            AnimatedVisibility(visible = canShowLocalhostAddress) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                if (runtimeState.endpoints.size > 1) {
                  val duplicateLabels =
                    runtimeState.endpoints.groupingBy { it.label }.eachCount()
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    runtimeState.endpoints.forEachIndexed { idx, ep ->
                      val chipText =
                        if ((duplicateLabels[ep.label] ?: 0) > 1) "${ep.label} (${ep.ipAddress})"
                        else ep.label
                      FilterChip(
                        selected = idx == selectedEndpointIdx,
                        onClick = { selectedEndpointIdx = idx },
                        label = { Text(chipText, fontSize = 11.sp) },
                      )
                    }
                  }
                }

                Surface(
                  color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                  shape = RoundedCornerShape(16.dp),
                  onClick = { activeUrl?.let(onCopyUrl) },
                  modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize(),
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text(
                      text = activeUrl ?: "",
                      fontFamily = JetBrainsMonoFamily,
                      fontWeight = FontWeight.Bold,
                      fontSize = 15.sp,
                      color = primary,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      modifier = Modifier.weight(1f).testTag("server_url_text"),
                    )
                    Icon(
                      Icons.Rounded.ContentCopy,
                      contentDescription = "Salin",
                      tint = primary,
                      modifier = Modifier.size(18.dp),
                    )
                  }
                }

                if (connectionStatus.isLocalOnlyHotspotActive && !connectionStatus.localHotspotSsid.isNullOrBlank()) {
                  Surface(
                    color = secondary.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                  ) {
                    Row(
                      modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Text(
                        text = "SSID: ${connectionStatus.localHotspotSsid}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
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

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  StudioStatusPill(
                    icon = Icons.Rounded.ContentCopy,
                    label = "Salin",
                    active = false,
                    accentColor = primary,
                    onClick = { activeUrl?.let(onCopyUrl) },
                    modifier = Modifier.weight(1f),
                    tag = "copy_url_button",
                  )
                  StudioStatusPill(
                    icon = Icons.Rounded.Share,
                    label = "Bagikan",
                    active = false,
                    accentColor = primary,
                    onClick = { activeUrl?.let(onShareUrl) },
                    modifier = Modifier.weight(1f),
                    tag = "share_url_button",
                  )
                  StudioStatusPill(
                    icon = Icons.Rounded.QrCode2,
                    label = "QR",
                    active = showQrDialog,
                    accentColor = primary,
                    onClick = { showQrDialog = true },
                    modifier = Modifier.weight(1f),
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
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = runtimeState.errorMessage,
              color = MaterialTheme.colorScheme.onErrorContainer,
              fontSize = 12.sp,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
          }
        }
      }

      // 3. Minimal 3-Pill Quick Settings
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
            onClick = { showPinDialog = true },
            modifier = Modifier.weight(1f),
            tag = "pin_toggle_switch",
          )
          StudioIconTile(
            icon = Icons.Rounded.SettingsEthernet,
            caption = "Port ${config.port}",
            onClick = { showPortDialog = true },
            modifier = Modifier.weight(1f),
            tag = "change_port_button",
          )
          StudioIconTile(
            icon = Icons.Rounded.FolderOpen,
            caption = saveLocationLabel,
            onClick = onNavigateToFiles,
            modifier = Modifier.weight(1f),
          )
        }
      }

      // Subtle Transfer Summary Line
      if (runtimeState.totalBytesSent > 0L || runtimeState.totalBytesReceived > 0L || runtimeState.currentSpeedBytesPerSec > 0L) {
        item {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Kirim ${NetworkUtils.formatBytes(runtimeState.totalBytesSent)} • Terima ${NetworkUtils.formatBytes(runtimeState.totalBytesReceived)}",
              fontFamily = JetBrainsMonoFamily,
              fontSize = 11.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = NetworkUtils.formatSpeed(runtimeState.currentSpeedBytesPerSec),
              fontFamily = JetBrainsMonoFamily,
              fontSize = 11.sp,
              color = secondary,
            )
          }
        }
      }

      if (activeTransfers.isNotEmpty()) {
        items(activeTransfers, key = { it.id }) { transfer ->
          ActiveTransferMiniCard(transfer = transfer)
        }
      }

      item { Spacer(modifier = Modifier.height(6.dp)) }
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

  if (showPinDialog) {
    AlertDialog(
      onDismissRequest = { showPinDialog = false },
      title = { Text("Keamanan PIN Web") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text =
              if (config.pinEnabled) "PIN aktif: ${config.pinCode}. Browser harus memasukkan PIN ini."
              else "PIN sedang mati. Perangkat di jaringan lokal bisa langsung membuka.",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (config.pinEnabled) {
            TextButton(onClick = onRegeneratePin) { Text("Acak PIN Baru") }
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onTogglePin(!config.pinEnabled)
            showPinDialog = false
          }
        ) {
          Text(if (config.pinEnabled) "Matikan PIN" else "Aktifkan PIN")
        }
      },
      dismissButton = { TextButton(onClick = { showPinDialog = false }) { Text("Tutup") } },
    )
  }

  if (showQrDialog && qrBitmap != null && activeUrl != null) {
    AlertDialog(
      onDismissRequest = { showQrDialog = false },
      title = { Text("Scan dari Kamera / Browser") },
      text = {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Surface(color = Color.White, shape = RoundedCornerShape(18.dp), modifier = Modifier.size(210.dp)) {
            Image(
              bitmap = qrBitmap,
              contentDescription = "QR $activeUrl",
              modifier = Modifier.fillMaxSize().padding(14.dp),
            )
          }
          Text(
            text = activeUrl,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 12.sp,
            color = primary,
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
    title = { Text("Nyalakan Koneksi Lokal") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          text = "Pilih Wi-Fi atau Hotspot agar laptop/HP lain bisa terhubung:",
          fontSize = 12.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioIconTile(
            icon = Icons.Rounded.Wifi,
            caption = "Wi-Fi",
            active = connectionStatus.isWifiConnected,
            accentColor = MaterialTheme.colorScheme.primary,
            onClick = onEnableWifi,
            modifier = Modifier.weight(1f),
            tag = "dialog_enable_wifi",
          )
          StudioIconTile(
            icon = Icons.Rounded.WifiTethering,
            caption = "Hotspot",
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
          Text("Pengaturan Hotspot", fontSize = 12.sp)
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
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 1.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            text = "${if (isUpload) "Terima" else "Kirim"} • ${transfer.fileName}",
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
    title = { Text("Port Server") },
    text = {
      OutlinedTextField(
        value = portText,
        onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
        label = { Text("Port (1024 - 65535)") },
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
