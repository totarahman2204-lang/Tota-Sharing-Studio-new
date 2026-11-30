package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.StudioViewModel
import com.example.ui.TotaStudioApp
import com.example.ui.theme.TotaSharingTheme

class MainActivity : ComponentActivity() {

  private val studioViewModel: StudioViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleShareIntent(intent)

    setContent {
      var pendingCameraAction by remember { mutableStateOf<(() -> Unit)?>(null) }
      val lifecycleOwner = LocalLifecycleOwner.current

      DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
          if (event == Lifecycle.Event.ON_RESUME) {
            studioViewModel.refreshNetworkEndpoints()
          }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
      }

      val mountFolderLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
          uri?.let { studioViewModel.mountFolder(it) }
        }

      val saveFolderLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
          uri?.let { studioViewModel.setCustomSaveFolder(it) }
        }

      val pickMediaLauncher =
        rememberLauncherForActivityResult(
          ActivityResultContracts.PickMultipleVisualMedia()
        ) { uris ->
          if (uris.isNotEmpty()) studioViewModel.addQuickFilesFromUris(uris)
        }

      val pickDocumentsLauncher =
        rememberLauncherForActivityResult(
          ActivityResultContracts.OpenMultipleDocuments()
        ) { uris ->
          if (uris.isNotEmpty()) studioViewModel.addQuickFilesFromUris(uris)
        }

      val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
          studioViewModel.toggleServer()
        }

      val hotspotPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
          studioViewModel.onHotspotPermissionResult(granted) { intent ->
            try {
              startActivity(intent)
            } catch (_: Exception) {
            }
          }
        }

      val micPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
          if (granted) studioViewModel.toggleLocalMic()
        }

      val cameraPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
          if (granted) pendingCameraAction?.invoke()
          pendingCameraAction = null
        }

      val onToggleServerRequested = {
        val isRunning = studioViewModel.runtimeState.value.isRunning
        if (!isRunning && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          val granted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
              PackageManager.PERMISSION_GRANTED
          if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          } else {
            studioViewModel.toggleServer()
          }
        } else {
          studioViewModel.toggleServer()
        }
      }

      val onEnableWifiRequested = {
        studioViewModel.onWifiEnableTriggered { panelIntent ->
          try {
            startActivity(panelIntent)
          } catch (_: Exception) {
          }
        }
      }

      val onEnableHotspotRequested = {
        val perm = studioViewModel.connectionController.requiredHotspotPermission()
        if (perm != null && !studioViewModel.connectionController.hasHotspotPermission()) {
          hotspotPermissionLauncher.launch(perm)
        } else {
          studioViewModel.onHotspotPermissionResult(true) { settingsIntent ->
            try {
              startActivity(settingsIntent)
            } catch (_: Exception) {
            }
          }
        }
      }

      val onOpenHotspotSettingsRequested = {
        studioViewModel.openSystemHotspotSettings { settingsIntent ->
          try {
            startActivity(settingsIntent)
          } catch (_: Exception) {
          }
        }
      }

      val onToggleMicRequested = {
        val micOn = studioViewModel.audioState.value.isLocalMicOn
        if (!micOn &&
          ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
          micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
          studioViewModel.toggleLocalMic()
        }
      }

      val onOpenCameraRequested: (() -> Unit) -> Unit = { onGranted ->
        if (
          ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
          onGranted()
        } else {
          pendingCameraAction = onGranted
          cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
      }

      TotaSharingTheme {
        TotaStudioApp(
          viewModel = studioViewModel,
          onToggleServerRequested = onToggleServerRequested,
          onEnableWifiRequested = onEnableWifiRequested,
          onEnableHotspotRequested = onEnableHotspotRequested,
          onOpenHotspotSettingsRequested = onOpenHotspotSettingsRequested,
          onMountFolderClick = { mountFolderLauncher.launch(null) },
          onPickSaveFolderClick = { saveFolderLauncher.launch(null) },
          onPickMediaClick = {
            pickMediaLauncher.launch(
              PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
            )
          },
          onPickDocumentsClick = { pickDocumentsLauncher.launch(arrayOf("*/*")) },
          onToggleMicRequested = onToggleMicRequested,
          onOpenCameraRequested = onOpenCameraRequested,
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleShareIntent(intent)
  }

  private fun handleShareIntent(intent: Intent?) {
    if (intent == null) return
    val uris = mutableListOf<Uri>()
    when (intent.action) {
      Intent.ACTION_SEND -> {
        val single =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
          } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
          }
        if (single != null) uris.add(single)
      }
      Intent.ACTION_SEND_MULTIPLE -> {
        val list =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
          } else {
            @Suppress("DEPRECATION") intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
          }
        if (list != null) uris.addAll(list)
      }
    }
    if (uris.isNotEmpty()) {
      studioViewModel.addQuickFilesFromUris(uris)
      studioViewModel.startServerIfStopped()
    }
  }
}
