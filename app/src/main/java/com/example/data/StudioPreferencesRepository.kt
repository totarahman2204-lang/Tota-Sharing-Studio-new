package com.example.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ClipMessage
import com.example.model.MountedFolder
import com.example.model.ServerConfig
import com.example.model.ServerRuntimeState
import com.example.model.SharedQuickFile
import com.example.model.TransferDirection
import com.example.model.TransferRecord
import com.example.model.TransferStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.studioDataStore by preferencesDataStore(name = "tota_sharing_studio_prefs")

class StudioRepository(private val appContext: Context) {

  private object Keys {
    val PORT = intPreferencesKey("server_port")
    val PIN_ENABLED = booleanPreferencesKey("pin_enabled")
    val PIN_CODE = stringPreferencesKey("pin_code")
    val DEVICE_NAME = stringPreferencesKey("device_name")
    val MOUNTED_FOLDERS = stringPreferencesKey("mounted_folders_json")
    val UPLOAD_DEST_ID = stringPreferencesKey("upload_dest_id")
  }

  val configFlow: Flow<ServerConfig> =
    appContext.studioDataStore.data.map { prefs ->
      ServerConfig(
        port = prefs[Keys.PORT] ?: 8080,
        pinEnabled = prefs[Keys.PIN_ENABLED] ?: false,
        pinCode = prefs[Keys.PIN_CODE] ?: "4829",
        deviceName = prefs[Keys.DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: (Build.MODEL ?: "Android"),
        uploadDestinationFolderId = prefs[Keys.UPLOAD_DEST_ID] ?: "downloads",
      )
    }

  val mountedFoldersFlow: Flow<List<MountedFolder>> =
    appContext.studioDataStore.data.map { prefs ->
      parseMountedFolders(prefs[Keys.MOUNTED_FOLDERS]).filter { folder ->
        hasPersistedPermission(folder.treeUriString)
      }
    }

  private val _currentConfig = MutableStateFlow(ServerConfig())
  val currentConfig: StateFlow<ServerConfig> = _currentConfig.asStateFlow()

  private val _mountedFolders = MutableStateFlow<List<MountedFolder>>(emptyList())
  val mountedFolders: StateFlow<List<MountedFolder>> = _mountedFolders.asStateFlow()

  private val _quickFiles = MutableStateFlow<List<SharedQuickFile>>(emptyList())
  val quickFiles: StateFlow<List<SharedQuickFile>> = _quickFiles.asStateFlow()

  private val _transfers = MutableStateFlow<List<TransferRecord>>(emptyList())
  val transfers: StateFlow<List<TransferRecord>> = _transfers.asStateFlow()

  private val _clips = MutableStateFlow<List<ClipMessage>>(emptyList())
  val clips: StateFlow<List<ClipMessage>> = _clips.asStateFlow()

  private val _incomingClipEvents = MutableSharedFlow<ClipMessage>(extraBufferCapacity = 16)
  val incomingClipEvents: SharedFlow<ClipMessage> = _incomingClipEvents.asSharedFlow()

  private val _runtimeState = MutableStateFlow(ServerRuntimeState())
  val runtimeState: StateFlow<ServerRuntimeState> = _runtimeState.asStateFlow()

  suspend fun hydrateInitialState() {
    _currentConfig.value = configFlow.first()
    _mountedFolders.value = mountedFoldersFlow.first()
  }

  fun updateRuntimeState(transform: (ServerRuntimeState) -> ServerRuntimeState) {
    _runtimeState.update(transform)
  }

  suspend fun updatePort(port: Int) {
    val safePort = port.coerceIn(1024, 65535)
    appContext.studioDataStore.edit { it[Keys.PORT] = safePort }
    _currentConfig.update { it.copy(port = safePort) }
  }

  suspend fun setPinEnabled(enabled: Boolean) {
    appContext.studioDataStore.edit { it[Keys.PIN_ENABLED] = enabled }
    _currentConfig.update { it.copy(pinEnabled = enabled) }
  }

  suspend fun setPinCode(pin: String) {
    val clean = pin.filter { it.isDigit() }.take(6).ifEmpty { "4829" }
    appContext.studioDataStore.edit { it[Keys.PIN_CODE] = clean }
    _currentConfig.update { it.copy(pinCode = clean) }
  }

  suspend fun setDeviceName(name: String) {
    val clean = name.trim().ifEmpty { Build.MODEL ?: "Android" }
    appContext.studioDataStore.edit { it[Keys.DEVICE_NAME] = clean }
    _currentConfig.update { it.copy(deviceName = clean) }
  }

  suspend fun setUploadDestinationFolderId(folderId: String) {
    appContext.studioDataStore.edit { it[Keys.UPLOAD_DEST_ID] = folderId }
    _currentConfig.update { it.copy(uploadDestinationFolderId = folderId) }
  }

  suspend fun addMountedFolder(folder: MountedFolder) {
    val updated =
      (_mountedFolders.value.filterNot { it.treeUriString == folder.treeUriString } + folder)
        .sortedBy { it.displayName.lowercase() }
    _mountedFolders.value = updated
    saveMountedFolders(updated)
  }

  suspend fun removeMountedFolder(folderId: String) {
    val removed = _mountedFolders.value.firstOrNull { it.id == folderId }
    if (removed != null) {
      try {
        val uri = Uri.parse(removed.treeUriString)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        appContext.contentResolver.releasePersistableUriPermission(uri, flags)
      } catch (_: Exception) {
      }
    }
    val updated = _mountedFolders.value.filterNot { it.id == folderId }
    _mountedFolders.value = updated
    saveMountedFolders(updated)
    if (_currentConfig.value.uploadDestinationFolderId == folderId) {
      setUploadDestinationFolderId("downloads")
    }
  }

  fun addQuickFiles(files: List<SharedQuickFile>) {
    _quickFiles.update { current ->
      val existingUris = current.map { it.uriString }.toSet()
      val newOnes = files.filterNot { it.uriString in existingUris }
      newOnes + current
    }
  }

  fun removeQuickFile(id: String) {
    _quickFiles.update { current -> current.filterNot { it.id == id } }
  }

  fun clearQuickFiles() {
    _quickFiles.value = emptyList()
  }

  fun addClip(text: String, sender: String, fromRemote: Boolean = false) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    val msg = ClipMessage(id = UUID.randomUUID().toString(), text = clean, sender = sender)
    _clips.update { current -> (listOf(msg) + current).take(30) }
    if (fromRemote) {
      copyClipToSystemClipboard(clean)
      _incomingClipEvents.tryEmit(msg)
    }
  }

  private fun copyClipToSystemClipboard(text: String) {
    val copyAction = Runnable {
      try {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Tota Studio Clip", text))
      } catch (_: Exception) {
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      copyAction.run()
    } else {
      Handler(Looper.getMainLooper()).post(copyAction)
    }
  }

  fun clearClips() {
    _clips.value = emptyList()
  }

  fun startTransferRecord(
    fileName: String,
    relativePath: String,
    direction: TransferDirection,
    totalBytes: Long,
    mimeType: String,
  ): String {
    val id = UUID.randomUUID().toString()
    val rec =
      TransferRecord(
        id = id,
        fileName = fileName,
        relativePath = relativePath,
        direction = direction,
        totalBytes = totalBytes,
        transferredBytes = 0L,
        speedBytesPerSec = 0L,
        status = TransferStatus.ACTIVE,
        mimeType = mimeType,
      )
    _transfers.update { list -> (listOf(rec) + list).take(100) }
    recomputeTransferTelemetry()
    return id
  }

  fun updateTransferProgress(id: String, transferredBytes: Long, speedBytesPerSec: Long) {
    _transfers.update { list ->
      list.map { rec ->
        if (rec.id == id) {
          rec.copy(transferredBytes = transferredBytes, speedBytesPerSec = speedBytesPerSec)
        } else {
          rec
        }
      }
    }
    recomputeTransferTelemetry()
  }

  fun completeTransfer(
    id: String,
    finalBytes: Long,
    avgSpeedBytesPerSec: Long,
    direction: TransferDirection,
    localUriString: String? = null,
  ) {
    _transfers.update { list ->
      list.map { rec ->
        if (rec.id == id) {
          rec.copy(
            transferredBytes = finalBytes,
            totalBytes = if (rec.totalBytes <= 0L) finalBytes else rec.totalBytes,
            speedBytesPerSec = avgSpeedBytesPerSec,
            status = TransferStatus.COMPLETED,
            localUriString = localUriString ?: rec.localUriString,
          )
        } else {
          rec
        }
      }
    }
    _runtimeState.update { state ->
      when (direction) {
        TransferDirection.ANDROID_TO_WINDOWS ->
          state.copy(totalBytesSent = state.totalBytesSent + finalBytes)
        TransferDirection.WINDOWS_TO_ANDROID ->
          state.copy(totalBytesReceived = state.totalBytesReceived + finalBytes)
      }
    }
    recomputeTransferTelemetry()
  }

  fun failTransfer(id: String, errorMessage: String) {
    _transfers.update { list ->
      list.map { rec ->
        if (rec.id == id) {
          rec.copy(status = TransferStatus.FAILED, speedBytesPerSec = 0L, errorMessage = errorMessage)
        } else {
          rec
        }
      }
    }
    recomputeTransferTelemetry()
  }

  fun clearCompletedTransfers() {
    _transfers.update { list -> list.filter { it.status == TransferStatus.ACTIVE } }
  }

  private fun recomputeTransferTelemetry() {
    val active = _transfers.value.filter { it.status == TransferStatus.ACTIVE }
    val totalSpeed = active.sumOf { it.speedBytesPerSec }
    _runtimeState.update {
      it.copy(activeTransfersCount = active.size, currentSpeedBytesPerSec = totalSpeed)
    }
  }

  private suspend fun saveMountedFolders(list: List<MountedFolder>) {
    val arr = JSONArray()
    list.forEach { f ->
      arr.put(
        JSONObject().apply {
          put("id", f.id)
          put("uri", f.treeUriString)
          put("name", f.displayName)
          put("canWrite", f.canWrite)
          put("addedAt", f.addedAt)
        }
      )
    }
    appContext.studioDataStore.edit { it[Keys.MOUNTED_FOLDERS] = arr.toString() }
  }

  private fun parseMountedFolders(raw: String?): List<MountedFolder> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          add(
            MountedFolder(
              id = obj.getString("id"),
              treeUriString = obj.getString("uri"),
              displayName = obj.getString("name"),
              canWrite = obj.optBoolean("canWrite", false),
              addedAt = obj.optLong("addedAt", System.currentTimeMillis()),
            )
          )
        }
      }
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun hasPersistedPermission(uriString: String): Boolean {
    return try {
      val target = Uri.parse(uriString)
      appContext.contentResolver.persistedUriPermissions.any {
        it.uri == target && it.isReadPermission
      }
    } catch (_: Exception) {
      false
    }
  }

  companion object {
    @Volatile private var instance: StudioRepository? = null

    fun get(context: Context): StudioRepository {
      return instance
        ?: synchronized(this) {
          instance ?: StudioRepository(context.applicationContext).also { instance = it }
        }
    }
  }
}
