package com.example.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.data.StudioRepository
import com.example.model.MountedFolder
import com.example.model.SharedQuickFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

data class BrowseItem(
  val key: String,
  val folderId: String,
  val path: String,
  val quickId: String? = null,
  val name: String,
  val isDir: Boolean,
  val size: Long,
  val mime: String,
  val ext: String,
  val lastModified: Long,
  val subtitle: String = "",
)

data class BrowseResult(
  val folderName: String,
  val canWrite: Boolean,
  val items: List<BrowseItem>,
)

data class ResolvedStreamSource(
  val name: String,
  val mimeType: String,
  val sizeBytes: Long,
  val openStream: () -> InputStream?,
)

data class UploadSink(
  val outputStream: OutputStream,
  val localUriString: String?,
  val onComplete: () -> Unit,
  val onAbort: () -> Unit,
)

class LocalFileGateway(
  private val context: Context,
  private val repository: StudioRepository,
) {

  fun registerMountedFolder(treeUri: Uri): MountedFolder? {
    val resolver = context.contentResolver
    val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    try {
      resolver.takePersistableUriPermission(treeUri, takeFlags)
    } catch (_: SecurityException) {
      try {
        resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
      } catch (_: SecurityException) {
        return null
      }
    }
    val doc = DocumentFile.fromTreeUri(context, treeUri) ?: return null
    val displayName = doc.name?.takeIf { it.isNotBlank() } ?: "Folder HP"
    return MountedFolder(
      id = UUID.nameUUIDFromBytes(treeUri.toString().toByteArray()).toString().take(12),
      treeUriString = treeUri.toString(),
      displayName = displayName,
      canWrite = doc.canWrite(),
      addedAt = System.currentTimeMillis(),
    )
  }

  fun extractQuickFiles(uris: List<Uri>): List<SharedQuickFile> {
    val resolver = context.contentResolver
    return uris.mapNotNull { uri ->
      try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
      } catch (_: Exception) {
      }
      val (name, size) = queryDisplayNameAndSize(uri)
      val mime = resolver.getType(uri) ?: guessMimeFromName(name)
      SharedQuickFile(
        id = UUID.randomUUID().toString().take(12),
        uriString = uri.toString(),
        displayName = name,
        mimeType = mime,
        sizeBytes = size,
        addedAt = System.currentTimeMillis(),
      )
    }
  }

  private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    var size = -1L
    try {
      context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
          if (nameIdx >= 0) {
            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
          }
          if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
            size = cursor.getLong(sizeIdx)
          }
        }
      }
    } catch (_: Exception) {
    }
    return name to size
  }

  fun browse(folderId: String?, relativePath: String?): BrowseResult {
    if (folderId.isNullOrBlank()) {
      val rootItems = mutableListOf<BrowseItem>()
      val quickCount = repository.quickFiles.value.size
      rootItems.add(
        BrowseItem(
          key = "root|quick",
          folderId = "quick",
          path = "",
          name = "Quick Share (File Pilihan HP)",
          isDir = true,
          size = quickCount.toLong(),
          mime = "inode/directory",
          ext = "DIR",
          lastModified = System.currentTimeMillis(),
          subtitle = "$quickCount file siap diunduh",
        )
      )
      repository.mountedFolders.value.forEach { folder ->
        rootItems.add(
          BrowseItem(
            key = "root|${folder.id}",
            folderId = folder.id,
            path = "",
            name = folder.displayName,
            isDir = true,
            size = 0L,
            mime = "inode/directory",
            ext = "DIR",
            lastModified = folder.addedAt,
            subtitle = if (folder.canWrite) "Folder HP (Baca & Tulis)" else "Folder HP (Baca Saja)",
          )
        )
      }
      val receivedCount = repository.transfers.value.count {
        it.direction == com.example.model.TransferDirection.WINDOWS_TO_ANDROID &&
          it.status == com.example.model.TransferStatus.COMPLETED &&
          it.localUriString != null
      }
      if (receivedCount > 0) {
        rootItems.add(
          BrowseItem(
            key = "root|received",
            folderId = "received",
            path = "",
            name = "File Diterima dari Windows",
            isDir = true,
            size = receivedCount.toLong(),
            mime = "inode/directory",
            ext = "DIR",
            lastModified = System.currentTimeMillis(),
            subtitle = "$receivedCount file tersimpan",
          )
        )
      }
      return BrowseResult(folderName = "Root HP", canWrite = false, items = rootItems)
    }

    if (folderId == "quick") {
      val items =
        repository.quickFiles.value.map { q ->
          val ext = q.displayName.substringAfterLast('.', "")
          BrowseItem(
            key = "quick|${q.id}",
            folderId = "quick",
            path = q.displayName,
            quickId = q.id,
            name = q.displayName,
            isDir = false,
            size = q.sizeBytes.coerceAtLeast(0L),
            mime = q.mimeType,
            ext = ext,
            lastModified = q.addedAt,
            subtitle = q.mimeType,
          )
        }
      return BrowseResult(folderName = "Quick Share", canWrite = false, items = items)
    }

    if (folderId == "received") {
      val items =
        repository.transfers.value
          .filter {
            it.direction == com.example.model.TransferDirection.WINDOWS_TO_ANDROID &&
              it.status == com.example.model.TransferStatus.COMPLETED &&
              it.localUriString != null
          }
          .map { rec ->
            val ext = rec.fileName.substringAfterLast('.', "")
            BrowseItem(
              key = "received|${rec.id}",
              folderId = "received",
              path = rec.id,
              name = rec.fileName,
              isDir = false,
              size = rec.totalBytes,
              mime = rec.mimeType,
              ext = ext,
              lastModified = rec.timestampMs,
              subtitle = "Diterima dari Windows",
            )
          }
      return BrowseResult(folderName = "Diterima dari Windows", canWrite = false, items = items)
    }

    val folder =
      repository.mountedFolders.value.firstOrNull { it.id == folderId }
        ?: return BrowseResult(folderName = "Tidak ditemukan", canWrite = false, items = emptyList())

    val rootDoc =
      DocumentFile.fromTreeUri(context, Uri.parse(folder.treeUriString))
        ?: return BrowseResult(folderName = folder.displayName, canWrite = false, items = emptyList())

    val cleanParts = sanitizePathParts(relativePath)
    var currentDoc: DocumentFile = rootDoc
    for (segment in cleanParts) {
      val next = currentDoc.findFile(segment) ?: return BrowseResult(folder.displayName, false, emptyList())
      if (!next.isDirectory) return BrowseResult(folder.displayName, false, emptyList())
      currentDoc = next
    }

    val prefix = cleanParts.joinToString("/")
    val children =
      currentDoc.listFiles().mapNotNull { child ->
        val name = child.name ?: return@mapNotNull null
        val isDir = child.isDirectory
        val itemPath = if (prefix.isEmpty()) name else "$prefix/$name"
        val mime = if (isDir) "inode/directory" else (child.type ?: guessMimeFromName(name))
        val ext = if (isDir) "DIR" else name.substringAfterLast('.', "")
        BrowseItem(
          key = "$folderId|$itemPath",
          folderId = folderId,
          path = itemPath,
          name = name,
          isDir = isDir,
          size = if (isDir) 0L else child.length(),
          mime = mime,
          ext = ext,
          lastModified = child.lastModified(),
          subtitle = if (isDir) "Folder" else mime,
        )
      }.sortedWith(compareByDescending<BrowseItem> { it.isDir }.thenBy { it.name.lowercase() })

    return BrowseResult(
      folderName = folder.displayName,
      canWrite = currentDoc.canWrite(),
      items = children,
    )
  }

  fun resolveStreamSource(folderId: String?, relativePath: String?, quickId: String?): ResolvedStreamSource? {
    if (!quickId.isNullOrBlank()) {
      val q = repository.quickFiles.value.firstOrNull { it.id == quickId } ?: return null
      val uri = Uri.parse(q.uriString)
      val size = if (q.sizeBytes > 0L) q.sizeBytes else queryDisplayNameAndSize(uri).second
      return ResolvedStreamSource(
        name = q.displayName,
        mimeType = q.mimeType,
        sizeBytes = size,
        openStream = { context.contentResolver.openInputStream(uri) },
      )
    }

    if (folderId == "received" && !relativePath.isNullOrBlank()) {
      val rec = repository.transfers.value.firstOrNull { it.id == relativePath } ?: return null
      val uriStr = rec.localUriString ?: return null
      val uri = Uri.parse(uriStr)
      return ResolvedStreamSource(
        name = rec.fileName,
        mimeType = rec.mimeType,
        sizeBytes = rec.totalBytes,
        openStream = {
          if (uri.scheme == "file") FileInputStream(File(uri.path!!))
          else context.contentResolver.openInputStream(uri)
        },
      )
    }

    if (folderId.isNullOrBlank() || relativePath.isNullOrBlank()) return null
    val doc = resolveDocumentFile(folderId, relativePath) ?: return null
    if (doc.isDirectory) return null
    val name = doc.name ?: "file"
    val mime = doc.type ?: guessMimeFromName(name)
    return ResolvedStreamSource(
      name = name,
      mimeType = mime,
      sizeBytes = doc.length(),
      openStream = { context.contentResolver.openInputStream(doc.uri) },
    )
  }

  fun resolveDocumentFile(folderId: String, relativePath: String?): DocumentFile? {
    val folder = repository.mountedFolders.value.firstOrNull { it.id == folderId } ?: return null
    var doc = DocumentFile.fromTreeUri(context, Uri.parse(folder.treeUriString)) ?: return null
    val parts = sanitizePathParts(relativePath)
    for (part in parts) {
      doc = doc.findFile(part) ?: return null
    }
    return doc
  }

  fun collectZipEntries(
    folderId: String,
    relativePath: String?,
    quickId: String?,
    prefixInZip: String = "",
  ): List<Pair<String, ResolvedStreamSource>> {
    if (!quickId.isNullOrBlank()) {
      val src = resolveStreamSource(null, null, quickId) ?: return emptyList()
      return listOf(src.name to src)
    }
    if (folderId == "quick") {
      return repository.quickFiles.value.mapNotNull { q ->
        resolveStreamSource(null, null, q.id)?.let { it.name to it }
      }
    }
    val doc = resolveDocumentFile(folderId, relativePath) ?: return emptyList()
    val out = mutableListOf<Pair<String, ResolvedStreamSource>>()
    collectDocRecursive(doc, prefixInZip, out)
    return out
  }

  private fun collectDocRecursive(
    doc: DocumentFile,
    prefix: String,
    out: MutableList<Pair<String, ResolvedStreamSource>>,
  ) {
    val name = doc.name ?: return
    val entryPath = if (prefix.isEmpty()) name else "$prefix/$name"
    if (doc.isDirectory) {
      doc.listFiles().forEach { child -> collectDocRecursive(child, entryPath, out) }
    } else {
      val mime = doc.type ?: guessMimeFromName(name)
      val uri = doc.uri
      val size = doc.length()
      out.add(
        entryPath to
          ResolvedStreamSource(
            name = name,
            mimeType = mime,
            sizeBytes = size,
            openStream = { context.contentResolver.openInputStream(uri) },
          )
      )
    }
  }

  fun createFolder(folderId: String, parentPath: String?, newFolderName: String): Boolean {
    val cleanName = sanitizeFileName(newFolderName)
    if (cleanName.isBlank()) return false
    val parentDoc = resolveDocumentFile(folderId, parentPath) ?: return false
    if (!parentDoc.isDirectory || !parentDoc.canWrite()) return false
    val existing = parentDoc.findFile(cleanName)
    if (existing != null) return existing.isDirectory
    return parentDoc.createDirectory(cleanName) != null
  }

  fun deleteItem(folderId: String, relativePath: String): Boolean {
    val parts = sanitizePathParts(relativePath)
    if (parts.isEmpty()) return false // Never delete mounted root itself
    val doc = resolveDocumentFile(folderId, relativePath) ?: return false
    return doc.delete()
  }

  fun openUploadSink(
    targetFolderId: String,
    relativePath: String,
    fileName: String,
    mimeType: String,
  ): UploadSink? {
    val cleanName = sanitizeFileName(fileName).ifBlank { "file_${System.currentTimeMillis()}" }
    val relParts = sanitizePathParts(relativePath)
    val subDirs = if (relParts.size > 1) relParts.dropLast(1) else emptyList()
    val effectiveMime = mimeType.ifBlank { guessMimeFromName(cleanName) }

    if (targetFolderId != "downloads") {
      val folder = repository.mountedFolders.value.firstOrNull { it.id == targetFolderId }
      if (folder != null) {
        var dirDoc = DocumentFile.fromTreeUri(context, Uri.parse(folder.treeUriString))
        if (dirDoc != null && dirDoc.canWrite()) {
          for (sub in subDirs) {
            val safeSub = sanitizeFileName(sub)
            if (safeSub.isBlank()) continue
            val existing = dirDoc?.findFile(safeSub)
            dirDoc =
              if (existing != null && existing.isDirectory) existing
              else dirDoc?.createDirectory(safeSub)
          }
          if (dirDoc != null) {
            val targetName = makeUniqueDocName(dirDoc, cleanName)
            val created = dirDoc.createFile(effectiveMime, targetName)
            if (created != null) {
              val stream = context.contentResolver.openOutputStream(created.uri, "w")
              if (stream != null) {
                return UploadSink(
                  outputStream = stream,
                  localUriString = created.uri.toString(),
                  onComplete = {},
                  onAbort = { created.delete() },
                )
              } else {
                created.delete()
              }
            }
          }
        }
      }
    }

    // Default safe zero-permission Downloads destination
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val subRelPath =
        if (subDirs.isEmpty()) "${Environment.DIRECTORY_DOWNLOADS}/Tota Sharing Studio"
        else "${Environment.DIRECTORY_DOWNLOADS}/Tota Sharing Studio/${subDirs.joinToString("/")}"
      val values =
        ContentValues().apply {
          put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
          put(MediaStore.Downloads.MIME_TYPE, effectiveMime)
          put(MediaStore.Downloads.RELATIVE_PATH, subRelPath)
          put(MediaStore.Downloads.IS_PENDING, 1)
        }
      val resolver = context.contentResolver
      val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      if (itemUri != null) {
        val stream = resolver.openOutputStream(itemUri, "w")
        if (stream != null) {
          return UploadSink(
            outputStream = stream,
            localUriString = itemUri.toString(),
            onComplete = {
              val doneValues = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
              resolver.update(itemUri, doneValues, null, null)
            },
            onAbort = {
              try {
                resolver.delete(itemUri, null, null)
              } catch (_: Exception) {
              }
            },
          )
        }
      }
    }

    // Fallback for API 24-28 (zero permissions required via app external Downloads dir)
    val baseDir =
      File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Tota Sharing Studio")
    val targetDir =
      subDirs.fold(baseDir) { acc, part -> File(acc, sanitizeFileName(part)) }.apply { mkdirs() }
    val outFile = makeUniqueJavaFile(targetDir, cleanName)
    val contentUri =
      try {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
      } catch (_: Exception) {
        Uri.fromFile(outFile)
      }
    return UploadSink(
      outputStream = FileOutputStream(outFile),
      localUriString = contentUri.toString(),
      onComplete = {},
      onAbort = { outFile.delete() },
    )
  }

  private fun makeUniqueDocName(parent: DocumentFile, desired: String): String {
    if (parent.findFile(desired) == null) return desired
    val base = desired.substringBeforeLast('.', desired)
    val ext = desired.substringAfterLast('.', "")
    for (i in 1..999) {
      val candidate = if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"
      if (parent.findFile(candidate) == null) return candidate
    }
    return "${System.currentTimeMillis()}_$desired"
  }

  private fun makeUniqueJavaFile(dir: File, desired: String): File {
    var candidate = File(dir, desired)
    if (!candidate.exists()) return candidate
    val base = desired.substringBeforeLast('.', desired)
    val ext = desired.substringAfterLast('.', "")
    for (i in 1..999) {
      val name = if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"
      candidate = File(dir, name)
      if (!candidate.exists()) return candidate
    }
    return File(dir, "${System.currentTimeMillis()}_$desired")
  }

  fun sanitizePathParts(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw
      .replace('\\', '/')
      .split('/')
      .map { it.trim() }
      .filter { it.isNotEmpty() && it != "." && it != ".." }
  }

  fun sanitizeFileName(raw: String): String {
    return raw.replace(Regex("[\\\\/:*?\"<>|\u0000-\u001F]"), "_").trim()
  }

  fun guessMimeFromName(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    if (ext.isEmpty()) return "application/octet-stream"
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
  }
}
