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
import androidx.compose.material3.RadioButton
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
  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // 3-Icon Action Dock
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StudioIconTile(
            icon = Icons.Rounded.CreateNewFolder,
            caption = "Mount Folder",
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
            caption = "Semua File",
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
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        items(mountedFolders, key = { it.id }) { folder ->
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                Icons.Rounded.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = folder.displayName,
                  style = MaterialTheme.typography.titleMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = if (folder.canWrite) "Baca & Tulis" else "Baca Saja",
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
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
              text = "Quick Share (${quickFiles.size})",
              fontSize = 11.sp,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onClearQuickFiles) { Text("Hapus", fontSize = 11.sp) }
          }
        }
        items(quickFiles, key = { it.id }) { file ->
          val isMedia = file.mimeType.startsWith("image/") || file.mimeType.startsWith("video/")
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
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
                  style = MaterialTheme.typography.titleMedium,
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
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(20.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              Text(
                text = "Pilih Mount Folder atau Media/File di atas untuk akses dari Windows",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      // Custom Save Location Selector (Default: Download)
      item {
        val activeCustomFolder =
          mountedFolders.firstOrNull { it.id == uploadDestinationId && it.canWrite }
        val activeSaveName =
          activeCustomFolder?.displayName ?: "Download / Tota Sharing Studio (Default)"

        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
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
                  Icons.Rounded.DownloadDone,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.secondary,
                  modifier = Modifier.size(16.dp),
                )
                Column {
                  Text(
                    text = "Lokasi Simpan File Diterima",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    text = "Aktif: $activeSaveName",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              FilledTonalButton(
                onClick = onPickSaveFolderClick,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Text("Pilih Folder", fontSize = 11.sp)
              }
            }

            DestinationOption(
              label = "Download / Tota Sharing Studio (Default)",
              selected = uploadDestinationId == "downloads" || activeCustomFolder == null,
              onClick = { onSelectUploadDestination("downloads") },
            )

            mountedFolders.filter { it.canWrite }.forEach { folder ->
              DestinationOption(
                label = folder.displayName,
                selected = uploadDestinationId == folder.id,
                onClick = { onSelectUploadDestination(folder.id) },
              )
            }
          }
        }
      }

      item { Spacer(modifier = Modifier.height(8.dp)) }
    }
  }
}

@Composable
private fun DestinationOption(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(10.dp),
    color =
      if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
      else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize(),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      RadioButton(selected = selected, onClick = onClick)
      Text(text = label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}
