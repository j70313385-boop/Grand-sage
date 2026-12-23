package com.arena.assistantia

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val title = intent.getStringExtra(EXTRA_TITLE) ?: return
        val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ReminderScheduler.complete(context, id)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Rappels Grand Sage", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openAppIntent = PendingIntent.getActivity(
            context,
            id.hashCode(),
            Intent(context, MainActivity::class.java)
                .setData(android.net.Uri.parse("grand-sage://notification/$id")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Rappel — Grand Sage")
            .setContentText(title)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .build()
        notificationManager.notify(id.hashCode(), notification)
        ReminderScheduler.complete(context, id)
    }

    companion object {
        const val ACTION_REMINDER = "com.arena.assistantia.ACTION_REMINDER"
        const val EXTRA_ID = "reminder_id"
        const val EXTRA_TITLE = "reminder_title"
        private const val CHANNEL_ID = "grand_sage_reminders"
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            ReminderScheduler.rescheduleAll(context)
            val voiceSettings = VoiceSettingsStore(context).load()
            if (voiceSettings.wakeEnabled) {
                VoiceSettingsStore(context).save(voiceSettings.copy(wakeEnabled = false))
                Log.i("BootReceiver", "Le réveil vocal devra être réactivé manuellement après le redémarrage.")
            }
        } catch (error: Exception) {
            Log.e("BootReceiver", "Impossible de restaurer les rappels.", error)
        }
    }
}
