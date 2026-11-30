package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.network.NetworkUtils
import java.util.concurrent.atomic.AtomicInteger

object StudioNotificationHelper {

  private const val CHANNEL_RECEIVED_FILES = "tota_received_files_channel"
  private val nextNotifId = AtomicInteger(6100)

  fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      if (mgr.getNotificationChannel(CHANNEL_RECEIVED_FILES) == null) {
        val channel =
          NotificationChannel(
              CHANNEL_RECEIVED_FILES,
              "File Diterima",
              NotificationManager.IMPORTANCE_HIGH,
            )
            .apply {
              description = "Notifikasi status bar setiap kali menerima file baru"
              enableVibration(true)
            }
        mgr.createNotificationChannel(channel)
      }
    }
  }

  fun notifyFileReceived(
    context: Context,
    fileName: String,
    sizeBytes: Long,
    mimeType: String,
    localUriString: String?,
  ) {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      return
    }
    ensureChannels(context)

    val notifId = nextNotifId.incrementAndGet()
    val viewIntent =
      localUriString?.let { uriStr ->
        val candidate =
          Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uriStr), mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
          }
        if (candidate.resolveActivity(context.packageManager) != null) candidate else null
      }
        ?: Intent(context, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

    val pendingIntent =
      PendingIntent.getActivity(
        context,
        notifId,
        viewIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )

    val notification =
      NotificationCompat.Builder(context, CHANNEL_RECEIVED_FILES)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle("File diterima: $fileName")
        .setContentText("${NetworkUtils.formatBytes(sizeBytes)} • Ketuk untuk membuka")
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)
        .build()

    try {
      NotificationManagerCompat.from(context).notify(notifId, notification)
    } catch (_: SecurityException) {
    }
  }
}
