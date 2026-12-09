package com.cwmoriarty.silvercast.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.cwmoriarty.silvercast.MainActivity
import com.cwmoriarty.silvercast.SilvercastApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        val app = context.applicationContext as? SilvercastApplication
        if (app == null) {
            pendingResult.finish()
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = app.settingsRepository.settings.first()
                if (!settings.startOnBoot) return@launch
                val canStartMediaFgs = Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM ||
                    Settings.canDrawOverlays(context.applicationContext)
                if (!canStartMediaFgs) {
                    postBootReadyNotification(context.applicationContext)
                    return@launch
                }
                try {
                    ReceiverForegroundService.start(context.applicationContext)
                } catch (_: Exception) {
                    postBootReadyNotification(context.applicationContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postBootReadyNotification(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "silvercast_boot"
        val channel = NotificationChannel(
            channelId,
            "Silvercast Startup",
            NotificationManager.IMPORTANCE_DEFAULT
        )
        manager.createNotificationChannel(channel)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            1002,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Silvercast")
            .setContentText("Tap to start listening for casts")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        manager.notify(1002, notification)
    }
}
