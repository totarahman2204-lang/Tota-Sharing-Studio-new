package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.DeviceConnectionStatus
import com.example.ui.screens.AudioStudioScreen
import com.example.ui.screens.FilesAccessScreen
import com.example.ui.screens.StudioDashboardScreen
import com.example.ui.screens.TransfersScreen

enum class StudioTab(
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
) {
  STUDIO(R.string.nav_studio, Icons.Rounded.Hub, Icons.Outlined.Hub, "tab_studio"),
  FILES(R.string.nav_files, Icons.Rounded.FolderCopy, Icons.Outlined.FolderCopy, "tab_files"),
  AUDIO(R.string.nav_audio, Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq, "tab_audio"),
  ACTIVITY(
    R.string.nav_activity,
    Icons.Rounded.ChatBubble,
    Icons.Outlined.ChatBubbleOutline,
    "tab_transfers",
  ),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TotaStudioApp(
  viewModel: StudioViewModel,
  onToggleServerRequested: () -> Unit,
  onEnableWifiRequested: () -> Unit,
  onEnableHotspotRequested: () -> Unit,
  onOpenHotspotSettingsRequested: () -> Unit,
  onMountFolderClick: () -> Unit,
  onPickSaveFolderClick: () -> Unit,
  onPickMediaClick: () -> Unit,
  onPickDocumentsClick: () -> Unit,
  onToggleMicRequested: () -> Unit,
  onOpenCameraRequested: (onGranted: () -> Unit) -> Unit,
) {
  val config by viewModel.config.collectAsStateWithLifecycle()
  val runtimeState by viewModel.runtimeState.collectAsStateWithLifecycle()
  val connectionStatus by viewModel.connectionStatus.collectAsStateWithLifecycle()
  val awaitingConnection by viewModel.awaitingConnectionForServer.collectAsStateWithLifecycle()
  val showConnectionDialog by viewModel.showConnectionSetupDialog.collectAsStateWithLifecycle()
  val mountedFolders by viewModel.mountedFolders.collectAsStateWithLifecycle()
  val quickFiles by viewModel.quickFiles.collectAsStateWithLifecycle()
  val transfers by viewModel.transfers.collectAsStateWithLifecycle()
  val clips by viewModel.clips.collectAsStateWithLifecycle()
  val audioState by viewModel.audioState.collectAsStateWithLifecycle()
  val remoteCameraBitmap by viewModel.remoteCameraBitmap.collectAsStateWithLifecycle()

  var currentTab by rememberSaveable { mutableStateOf(StudioTab.STUDIO) }
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(Unit) {
    viewModel.toastEvents.collect { msg -> snackbarHostState.showSnackbar(msg) }
  }

  BackHandler(enabled = currentTab != StudioTab.STUDIO) {
    currentTab = StudioTab.STUDIO
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isExpanded = maxWidth >= 600.dp

    if (isExpanded) {
      Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
      ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          NavigationRail(
            modifier = Modifier.fillMaxHeight().statusBarsPadding(),
            containerColor = MaterialTheme.colorScheme.surface,
          ) {
            Spacer(modifier = Modifier.size(14.dp))
            Image(
              painter = painterResource(id = R.drawable.tota_sharing_icon),
              contentDescription = stringResource(R.string.app_name),
              modifier = Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)),
            )
            Spacer(modifier = Modifier.size(18.dp))
            StudioTab.entries.forEach { tab ->
              val selected = currentTab == tab
              NavigationRailItem(
                selected = selected,
                onClick = { currentTab = tab },
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = stringResource(tab.labelRes),
                  )
                },
                label = { Text(stringResource(tab.labelRes), fontSize = 11.sp) },
                modifier = Modifier.testTag(tab.testTag),
              )
            }
          }

          Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            StudioTopBar(
              isRunning = runtimeState.isRunning,
              activeMicOwner = audioState.activeMicOwnerName,
              activeCamOwner = audioState.activeCameraOwnerName,
            )
            StudioTabContent(
              currentTab = currentTab,
              viewModel = viewModel,
              config = config,
              runtimeState = runtimeState,
              connectionStatus = connectionStatus,
              awaitingConnection = awaitingConnection,
              showConnectionDialog = showConnectionDialog,
              mountedFolders = mountedFolders,
              quickFiles = quickFiles,
              transfers = transfers,
              clips = clips,
              audioState = audioState,
              remoteCameraBitmap = remoteCameraBitmap,
              onToggleServerRequested = onToggleServerRequested,
              onEnableWifiRequested = onEnableWifiRequested,
              onEnableHotspotRequested = onEnableHotspotRequested,
              onOpenHotspotSettingsRequested = onOpenHotspotSettingsRequested,
              onMountFolderClick = onMountFolderClick,
              onPickSaveFolderClick = onPickSaveFolderClick,
              onPickMediaClick = onPickMediaClick,
              onPickDocumentsClick = onPickDocumentsClick,
              onToggleMicRequested = onToggleMicRequested,
              onOpenCameraRequested = onOpenCameraRequested,
              onNavigateToFiles = { currentTab = StudioTab.FILES },
            )
          }
        }
      }
    } else {
      Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
          StudioTopBar(
            isRunning = runtimeState.isRunning,
            activeMicOwner = audioState.activeMicOwnerName,
            activeCamOwner = audioState.activeCameraOwnerName,
          )
        },
        bottomBar = {
          FloatingPillBottomBar(
            currentTab = currentTab,
            onSelectTab = { currentTab = it },
          )
        },
      ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          StudioTabContent(
            currentTab = currentTab,
            viewModel = viewModel,
            config = config,
            runtimeState = runtimeState,
            connectionStatus = connectionStatus,
            awaitingConnection = awaitingConnection,
            showConnectionDialog = showConnectionDialog,
            mountedFolders = mountedFolders,
            quickFiles = quickFiles,
            transfers = transfers,
            clips = clips,
            audioState = audioState,
            remoteCameraBitmap = remoteCameraBitmap,
            onToggleServerRequested = onToggleServerRequested,
            onEnableWifiRequested = onEnableWifiRequested,
            onEnableHotspotRequested = onEnableHotspotRequested,
            onOpenHotspotSettingsRequested = onOpenHotspotSettingsRequested,
            onMountFolderClick = onMountFolderClick,
            onPickSaveFolderClick = onPickSaveFolderClick,
            onPickMediaClick = onPickMediaClick,
            onPickDocumentsClick = onPickDocumentsClick,
            onToggleMicRequested = onToggleMicRequested,
            onOpenCameraRequested = onOpenCameraRequested,
            onNavigateToFiles = { currentTab = StudioTab.FILES },
          )
        }
      }
    }
  }
}

@Composable
private fun FloatingPillBottomBar(
  currentTab: StudioTab,
  onSelectTab: (StudioTab) -> Unit,
) {
  Box(
    modifier =
      Modifier.fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 18.dp, vertical = 10.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(30.dp),
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 3.dp,
      shadowElevation = 8.dp,
      border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
      modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        StudioTab.entries.forEach { tab ->
          val selected = currentTab == tab
          val pillColor by
            animateColorAsState(
              targetValue =
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
              animationSpec = tween(220),
              label = "navPill",
            )
          val contentTint by
            animateColorAsState(
              targetValue =
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              animationSpec = tween(220),
              label = "navTint",
            )

          Box(
            modifier =
              Modifier.weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(22.dp))
                .background(pillColor)
                .clickable { onSelectTab(tab) }
                .padding(vertical = 8.dp)
                .testTag(tab.testTag),
            contentAlignment = Alignment.Center,
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Icon(
                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                contentDescription = stringResource(tab.labelRes),
                tint = contentTint,
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = stringResource(tab.labelRes),
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentTint,
                maxLines = 1,
              )
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioTopBar(
  isRunning: Boolean,
  activeMicOwner: String?,
  activeCamOwner: String?,
) {
  TopAppBar(
    colors =
      TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.background,
        titleContentColor = MaterialTheme.colorScheme.onBackground,
      ),
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Image(
          painter = painterResource(id = R.drawable.tota_sharing_icon),
          contentDescription = null,
          modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)),
        )
        Text(
          text = stringResource(R.string.app_name),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
      }
    },
    actions = {
      val liveText =
        when {
          activeCamOwner != null -> "CAM LIVE"
          activeMicOwner != null -> "MIC LIVE"
          isRunning -> "Aktif"
          else -> "Offline"
        }
      val liveColor =
        if (isRunning || activeMicOwner != null || activeCamOwner != null)
          MaterialTheme.colorScheme.secondary
        else MaterialTheme.colorScheme.onSurfaceVariant

      Surface(
        shape = RoundedCornerShape(99.dp),
        color = liveColor.copy(alpha = 0.12f),
        modifier = Modifier.padding(end = 14.dp),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(liveColor))
          Text(
            text = liveText,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = liveColor,
          )
        }
      }
    },
  )
}

@Composable
private fun StudioTabContent(
  currentTab: StudioTab,
  viewModel: StudioViewModel,
  config: com.example.model.ServerConfig,
  runtimeState: com.example.model.ServerRuntimeState,
  connectionStatus: DeviceConnectionStatus,
  awaitingConnection: Boolean,
  showConnectionDialog: Boolean,
  mountedFolders: List<com.example.model.MountedFolder>,
  quickFiles: List<com.example.model.SharedQuickFile>,
  transfers: List<com.example.model.TransferRecord>,
  clips: List<com.example.model.ClipMessage>,
  audioState: com.example.model.AudioStudioState,
  remoteCameraBitmap: android.graphics.Bitmap?,
  onToggleServerRequested: () -> Unit,
  onEnableWifiRequested: () -> Unit,
  onEnableHotspotRequested: () -> Unit,
  onOpenHotspotSettingsRequested: () -> Unit,
  onMountFolderClick: () -> Unit,
  onPickSaveFolderClick: () -> Unit,
  onPickMediaClick: () -> Unit,
  onPickDocumentsClick: () -> Unit,
  onToggleMicRequested: () -> Unit,
  onOpenCameraRequested: (onGranted: () -> Unit) -> Unit,
  onNavigateToFiles: () -> Unit,
) {
  Crossfade(targetState = currentTab, label = "tabCrossfade") { tab ->
    when (tab) {
      StudioTab.STUDIO -> {
        val customSaveFolder =
          mountedFolders.firstOrNull {
            it.id == config.uploadDestinationFolderId && it.canWrite
          }
        val saveLocationLabel = customSaveFolder?.displayName ?: "Download"
        StudioDashboardScreen(
          config = config,
          runtimeState = runtimeState,
          connectionStatus = connectionStatus,
          awaitingConnection = awaitingConnection,
          showConnectionSetupDialog = showConnectionDialog,
          saveLocationLabel = saveLocationLabel,
          transfers = transfers,
          onToggleServer = onToggleServerRequested,
          onRefreshNetwork = viewModel::refreshNetworkEndpoints,
          onEnableWifi = onEnableWifiRequested,
          onEnableHotspot = onEnableHotspotRequested,
          onStopHotspot = viewModel::stopLocalHotspot,
          onOpenHotspotSettings = onOpenHotspotSettingsRequested,
          onDismissConnectionSetup = viewModel::dismissConnectionSetupDialog,
          onCopyUrl = { url -> viewModel.copyToClipboard("Tota Sharing Studio URL", url) },
          onShareUrl = viewModel::shareTextUrl,
          onTogglePin = viewModel::setPinEnabled,
          onRegeneratePin = viewModel::regeneratePin,
          onUpdatePort = viewModel::updatePort,
          onNavigateToFiles = onNavigateToFiles,
        )
      }
      StudioTab.FILES ->
        FilesAccessScreen(
          mountedFolders = mountedFolders,
          quickFiles = quickFiles,
          uploadDestinationId = config.uploadDestinationFolderId,
          onMountFolderClick = onMountFolderClick,
          onPickSaveFolderClick = onPickSaveFolderClick,
          onUnmountFolder = viewModel::unmountFolder,
          onPickMediaClick = onPickMediaClick,
          onPickDocumentsClick = onPickDocumentsClick,
          onRemoveQuickFile = viewModel::removeQuickFile,
          onClearQuickFiles = viewModel::clearQuickFiles,
          onSelectUploadDestination = viewModel::setUploadDestination,
        )
      StudioTab.AUDIO ->
        AudioStudioScreen(
          audioState = audioState,
          runtimeState = runtimeState,
          remoteCameraBitmap = remoteCameraBitmap,
          onToggleMicRequested = onToggleMicRequested,
          onToggleSpeaker = viewModel::toggleSpeakerMonitor,
          onMicGainChange = viewModel::setMicGain,
          onSpeakerGainChange = viewModel::setSpeakerGain,
          onConnectPeer = viewModel::connectToAudioHub,
          onSwitchToHost = viewModel::switchAudioToHostMode,
          onOpenCameraRequested = onOpenCameraRequested,
          onStartCameraShare = viewModel::startOrBindCameraShare,
          onFlipSharedCamera = viewModel::flipSharedCamera,
          onStopCameraShare = viewModel::stopCameraShare,
          onStartRemoteAudioTrack = viewModel::startRemoteAudioTrackForVideo,
          onUpdateRecordingSeconds = viewModel::updateRecordingSeconds,
          onFinalizeVideo = viewModel::finalizeRemoteAudioVideo,
          onCancelVideo = viewModel::cancelRemoteAudioVideo,
          onCopyText = viewModel::copyToClipboard,
        )
      StudioTab.ACTIVITY ->
        TransfersScreen(
          transfers = transfers,
          clips = clips,
          onOpenFile = viewModel::openReceivedFile,
          onClearHistory = viewModel::clearCompletedTransfers,
          onSendClip = viewModel::sendClipFromPhone,
          onCopyClip = { text -> viewModel.copyToClipboard("Tota Clip", text) },
          onClearClips = viewModel::clearClips,
        )
    }
  }
}
