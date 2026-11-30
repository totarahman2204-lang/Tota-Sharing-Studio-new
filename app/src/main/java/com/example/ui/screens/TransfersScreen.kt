package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SwapVert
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ClipMessage
import com.example.model.TransferDirection
import com.example.model.TransferRecord
import com.example.model.TransferStatus
import com.example.network.NetworkUtils
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TransfersScreen(
  transfers: List<TransferRecord>,
  clips: List<ClipMessage>,
  onOpenFile: (TransferRecord) -> Unit,
  onClearHistory: () -> Unit,
  onSendClip: (String) -> Unit,
  onCopyClip: (String) -> Unit,
  onClearClips: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
  var clipDraft by remember { mutableStateOf("") }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Compact Clip Drop bar
      item {
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 1.dp,
          border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column {
                Text("Clip Teks Cepat", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                  "Teks masuk otomatis disalin ke clipboard",
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (clips.isNotEmpty()) {
                TextButton(onClick = onClearClips) { Text("Hapus", fontSize = 11.sp) }
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OutlinedTextField(
                value = clipDraft,
                onValueChange = { clipDraft = it },
                placeholder = { Text("Tulis / tempel teks ke PC...", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("clip_input_field"),
              )
              IconButton(
                onClick = {
                  onSendClip(clipDraft)
                  clipDraft = ""
                },
                enabled = clipDraft.isNotBlank(),
                modifier = Modifier.minimumInteractiveComponentSize().testTag("send_clip_button"),
              ) {
                Icon(
                  Icons.AutoMirrored.Rounded.Send,
                  contentDescription = "Kirim Clip",
                  tint = MaterialTheme.colorScheme.primary,
                )
              }
            }
          }
        }
      }

      if (clips.isNotEmpty()) {
        items(clips.take(5), key = { it.id }) { clip ->
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = clip.sender,
                  fontSize = 10.sp,
                  color = MaterialTheme.colorScheme.primary,
                )
                Text(text = clip.text, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
              }
              IconButton(
                onClick = { onCopyClip(clip.text) },
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "Salin", modifier = Modifier.size(16.dp))
              }
            }
          }
        }
      }

      // Transfer Header
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Riwayat Transfer (${transfers.size})",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (transfers.any { it.status != TransferStatus.ACTIVE }) {
            IconButton(
              onClick = onClearHistory,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("clear_transfers_button"),
            ) {
              Icon(
                Icons.Rounded.DeleteSweep,
                contentDescription = "Bersihkan Riwayat",
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }

      if (transfers.isEmpty()) {
        item {
          Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                Icons.Rounded.SwapVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
              )
              Text(
                text = "Belum ada transfer file",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        items(transfers, key = { it.id }) { record ->
          val isFromWindows = record.direction == TransferDirection.WINDOWS_TO_ANDROID
          val tint =
            if (isFromWindows) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector =
                    if (isFromWindows) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                  contentDescription = null,
                  tint = tint,
                  modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = record.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text =
                      "${NetworkUtils.formatBytes(record.totalBytes)} • ${NetworkUtils.formatSpeed(record.speedBytesPerSec)} • ${timeFormat.format(Date(record.timestampMs))}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                if (record.status == TransferStatus.COMPLETED && isFromWindows && record.localUriString != null) {
                  IconButton(
                    onClick = { onOpenFile(record) },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                  ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Buka", tint = tint, modifier = Modifier.size(18.dp))
                  }
                } else {
                  Icon(
                    imageVector =
                      when (record.status) {
                        TransferStatus.COMPLETED -> Icons.Rounded.CheckCircle
                        TransferStatus.ACTIVE -> Icons.Rounded.SwapVert
                        else -> Icons.Rounded.ErrorOutline
                      },
                    contentDescription = null,
                    tint =
                      if (record.status == TransferStatus.FAILED) MaterialTheme.colorScheme.error
                      else tint,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
              if (record.status == TransferStatus.ACTIVE) {
                LinearProgressIndicator(
                  progress = { record.progressFraction },
                  modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                  color = tint,
                )
              }
            }
          }
        }
      }

      item { Spacer(modifier = Modifier.height(8.dp)) }
    }
  }
}
