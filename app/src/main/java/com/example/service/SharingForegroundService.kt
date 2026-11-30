package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.AudioStudioCoordinator
import com.example.data.StudioRepository
import com.example.network.NetworkUtils
import com.example.server.TotaHttpServer
import com.example.storage.LocalFileGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SharingForegroundService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private lateinit var repository: StudioRepository
  private lateinit var audioCoordinator: AudioStudioCoordinator
  private lateinit var httpServer: TotaHttpServer

  private var wifiLock: WifiManager.WifiLock? = null
  private var wakeLock: PowerManager.WakeLock? = null

  override fun onCreate() {
    super.onCreate()
    repository = StudioRepository.get(applicationContext)
    audioCoordinator = AudioStudioCoordinator.get(applicationContext)
    httpServer =
      TotaHttpServer(
        applicationContext,
        repository,
        LocalFileGateway(applicationContext, repository),
        audioCoordinator,
      )
    ensureNotificationChannel()
    com.example.notifications.StudioNotificationHelper.ensureChannels(applicationContext)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopServerAndSelf()
      return START_NOT_STICKY
    }

    if (intent?.action == ACTION_ELEVATE_MIC) {
      if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
      ) {
        val micNotification = buildNotification("Mikrofon & Server Studio Aktif")
        ServiceCompat.startForeground(
          this,
          NOTIFICATION_ID,
          micNotification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
        )
      }
      return START_STICKY
    }

    val preferredPort = intent?.getIntExtra(EXTRA_PORT, repository.currentConfig.value.port)
      ?: repository.currentConfig.value.port
    val includeMic = intent?.getBooleanExtra(EXTRA_INCLUDE_MIC, false) == true

    val initialNotification = buildNotification("Mengaktifkan server lokal...")
    val micPermGranted =
      ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val fgsType =
        if (includeMic && micPermGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
      ServiceCompat.startForeground(
        this,
        NOTIFICATION_ID,
        initialNotification,
        fgsType,
      )
    } else {
      startForeground(NOTIFICATION_ID, initialNotification)
    }

    acquireHardwareLocks()

    serviceScope.launch {
      try {
        repository.hydrateInitialState()
        val boundPort = httpServer.start(preferredPort)
        val endpoints = NetworkUtils.discoverLocalEndpoints()
        com.example.network.DeviceConnectionController.get(applicationContext).refreshStatus()
        repository.updateRuntimeState {
          it.copy(
            isRunning = true,
            port = boundPort,
            endpoints = endpoints,
            errorMessage = null,
          )
        }
        audioCoordinator.hubBroker.refreshAndBroadcastState()
        audioCoordinator.syncHubPeersSnapshot(
          audioCoordinator.hubBroker.peersState.value,
          audioCoordinator.hubBroker.activeMicOwnerId,
          audioCoordinator.hubBroker.activeMicOwnerName,
        )
        val urlText =
          endpoints.firstOrNull()?.urlForPort(boundPort)
            ?: "Menunggu koneksi Wi-Fi / Hotspot (Port $boundPort)"
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIFICATION_ID, buildNotification("Buka di Windows: $urlText"))
      } catch (e: Exception) {
        repository.updateRuntimeState {
          it.copy(isRunning = false, errorMessage = e.message ?: "Gagal memulai server")
        }
        releaseHardwareLocks()
        ServiceCompat.stopForeground(this@SharingForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
      }
    }

    return START_STICKY
  }

  override fun onDestroy() {
    httpServer.stop()
    releaseHardwareLocks()
    repository.updateRuntimeState {
      it.copy(isRunning = false, activeTransfersCount = 0, currentSpeedBytesPerSec = 0L)
    }
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun stopServerAndSelf() {
    httpServer.stop()
    releaseHardwareLocks()
    repository.updateRuntimeState {
      it.copy(isRunning = false, activeTransfersCount = 0, currentSpeedBytesPerSec = 0L)
    }
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun acquireHardwareLocks() {
    try {
      if (wifiLock == null) {
        val wifiMgr = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
          else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wifiMgr.createWifiLock(mode, "TotaSharingStudio:WifiLock").apply {
          setReferenceCounted(false)
          acquire()
        }
      }
      if (wakeLock == null) {
        val powerMgr = applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock =
          powerMgr.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TotaSharingStudio:WakeLock").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L) // Max 6 hours safety timeout
          }
      }
    } catch (_: Exception) {
    }
  }

  private fun releaseHardwareLocks() {
    try {
      wifiLock?.let { if (it.isHeld) it.release() }
    } catch (_: Exception) {
    }
    wifiLock = null
    try {
      wakeLock?.let { if (it.isHeld) it.release() }
    } catch (_: Exception) {
    }
    wakeLock = null
  }

  private fun ensureNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      val channel =
        NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
          )
          .apply { description = getString(R.string.notification_channel_desc) }
      mgr.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(statusText: String): Notification {
    val openIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val stopIntent =
      PendingIntent.getService(
        this,
        1,
        Intent(this, SharingForegroundService::class.java).apply { action = ACTION_STOP },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle(getString(R.string.app_name))
      .setContentText(statusText)
      .setSmallIcon(android.R.drawable.stat_sys_upload_done)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openIntent)
      .addAction(android.R.drawable.ic_media_pause, getString(R.string.stop_server), stopIntent)
      .build()
  }

  companion object {
    private const val CHANNEL_ID = "tota_sharing_server_channel"
    private const val NOTIFICATION_ID = 4201
    private const val ACTION_STOP = "com.example.action.STOP_SERVER"
    private const val ACTION_ELEVATE_MIC = "com.example.action.ELEVATE_MIC"
    private const val EXTRA_PORT = "extra_port"
    private const val EXTRA_INCLUDE_MIC = "extra_include_mic"

    fun start(context: Context, port: Int, includeMic: Boolean = false) {
      val intent =
        Intent(context, SharingForegroundService::class.java).apply {
          putExtra(EXTRA_PORT, port)
          putExtra(EXTRA_INCLUDE_MIC, includeMic)
        }
      ContextCompat.startForegroundService(context, intent)
    }

    fun elevateForMicrophone(context: Context) {
      val intent =
        Intent(context, SharingForegroundService::class.java).apply { action = ACTION_ELEVATE_MIC }
      try {
        ContextCompat.startForegroundService(context, intent)
      } catch (_: Exception) {
      }
    }

    fun stop(context: Context) {
      val intent =
        Intent(context, SharingForegroundService::class.java).apply { action = ACTION_STOP }
      try {
        context.startService(intent)
      } catch (_: Exception) {
      }
    }
  }
}
