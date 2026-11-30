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
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.model.MountedFolder
import com.example.model.SharedQuickFile
import com.example.network.NetworkUtils
import com.example.ui.components.StudioIconTile

@Composable
fun FilesAccessScreen(
  mountedFolders: List<MountedFolder>,
  quickFiles: List<SharedQuickFile>,
  uploadDestinationId: String,
  onMountFolderClick: () -> Unit,
  onPickSaveFolderClick: () -> Unit,
  onUnmountFolder: (String) -> Unit,
  onPickMediaClick: () -> Unit,
  onPickDocumentsClick: () -> Unit,
  onRemoveQuickFile: (String) -> Unit,
  onClearQuickFiles: () -> Unit,
  onSelectUploadDestination: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val activeCustomFolder =
    mountedFolders.firstOrNull { it.id == uploadDestinationId && it.canWrite }
  val isDefaultDownload = uploadDestinationId == "downloads" || activeCustomFolder == null
  val activeSaveName =
    activeCustomFolder?.displayName ?: "Download / Tota Sharing Studio (Default)"

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // 1. Clean Save Destination Banner right at the top
      item {
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 1.dp,
          border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(
              Icons.Rounded.DownloadDone,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Simpan File Masuk ke",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = activeSaveName,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            if (!isDefaultDownload) {
              TextButton(
                onClick = { onSelectUploadDestination("downloads") },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
              ) {
                Text("Default", fontSize = 11.sp)
              }
            }
            FilledTonalButton(
              onClick = onPickSaveFolderClick,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
              Text("Ubah", fontSize = 12.sp)
            }
          }
        }
      }

      // 2. Clean 3-Tile File Share Actions
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioIconTile(
            icon = Icons.Rounded.CreateNewFolder,
            caption = "Folder HP",
            active = mountedFolders.isNotEmpty(),
            onClick = onMountFolderClick,
            modifier = Modifier.weight(1f),
            tag = "mount_folder_button",
          )
          StudioIconTile(
            icon = Icons.Rounded.PhotoLibrary,
            caption = "Foto/Video",
            onClick = onPickMediaClick,
            modifier = Modifier.weight(1f),
            tag = "pick_media_button",
          )
          StudioIconTile(
            icon = Icons.Rounded.Description,
            caption = "Dokumen",
            onClick = onPickDocumentsClick,
            modifier = Modifier.weight(1f),
            tag = "pick_documents_button",
          )
        }
      }

      if (mountedFolders.isNotEmpty()) {
        item {
          Text(
            text = "Folder Terpasang (${mountedFolders.size})",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        items(mountedFolders, key = { it.id }) { folder ->
          val isSaveTarget = uploadDestinationId == folder.id && folder.canWrite
          Surface(
            onClick = { if (folder.canWrite) onSelectUploadDestination(folder.id) },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border =
              BorderStroke(
                1.dp,
                if (isSaveTarget) MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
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
                Icons.Rounded.Folder,
                contentDescription = null,
                tint =
                  if (isSaveTarget) MaterialTheme.colorScheme.secondary
                  else MaterialTheme.colorScheme.tertiary,
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = folder.displayName,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    when {
                      isSaveTarget -> "Lokasi simpan aktif • Baca & Tulis"
                      folder.canWrite -> "Ketuk untuk jadikan lokasi simpan"
                      else -> "Baca Saja"
                    },
                  fontSize = 11.sp,
                  color =
                    if (isSaveTarget) MaterialTheme.colorScheme.secondary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              IconButton(
                onClick = { onUnmountFolder(folder.id) },
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Icon(
                  Icons.Rounded.Close,
                  contentDescription = "Lepas ${folder.displayName}",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }

      if (quickFiles.isNotEmpty()) {
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "File Dibagikan (${quickFiles.size})",
              fontSize = 12.sp,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onClearQuickFiles) { Text("Bersihkan", fontSize = 11.sp) }
          }
        }
        items(quickFiles, key = { it.id }) { file ->
          val isMedia = file.mimeType.startsWith("image/") || file.mimeType.startsWith("video/")
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(40.dp),
              ) {
                if (isMedia) {
                  AsyncImage(
                    model = file.uriString,
                    contentDescription = file.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                  )
                } else {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      Icons.AutoMirrored.Rounded.InsertDriveFile,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(20.dp),
                    )
                  }
                }
              }
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = file.displayName,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    if (file.sizeBytes >= 0L) NetworkUtils.formatBytes(file.sizeBytes)
                    else file.mimeType,
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              IconButton(
                onClick = { onRemoveQuickFile(file.id) },
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Icon(
                  Icons.Rounded.Close,
                  contentDescription = "Hapus ${file.displayName}",
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }

      if (mountedFolders.isEmpty() && quickFiles.isEmpty()) {
        item {
          Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "Pilih Folder HP, Foto/Video, atau Dokumen di atas untuk langsung diakses dari PC.",
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(18.dp),
            )
          }
        }
      }

      item { Spacer(modifier = Modifier.height(6.dp)) }
    }
  }
}
