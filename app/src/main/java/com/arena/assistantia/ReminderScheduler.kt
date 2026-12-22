package com.arena.assistantia

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.util.UUID

data class ScheduledReminder(val id: String, val title: String, val triggerAtMillis: Long)

object ReminderScheduler {
    private const val PREFERENCES = "grand_sage_reminders"
    private const val ENTRY_PREFIX = "reminder_"

    fun schedule(context: Context, title: String, triggerAtMillis: Long): ScheduledReminder {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty() && cleanTitle.length <= 120) { "Le rappel doit avoir un titre de 1 à 120 caractères." }
        require(triggerAtMillis > System.currentTimeMillis()) { "L'heure du rappel doit être dans le futur." }

        val reminder = ScheduledReminder(UUID.randomUUID().toString(), cleanTitle, triggerAtMillis)
        check(preferences(context).edit().putString(storageKey(reminder.id), reminder.toJson()).commit()) {
            "Impossible d'enregistrer le rappel."
        }
        try {
            scheduleAlarm(context, reminder)
        } catch (error: Exception) {
            preferences(context).edit().remove(storageKey(reminder.id)).commit()
            throw error
        }
        return reminder
    }

    fun all(context: Context): List<ScheduledReminder> {
        return preferences(context).all.entries
            .filter { it.key.startsWith(ENTRY_PREFIX) }
            .mapNotNull { entry -> (entry.value as? String)?.let(::parseReminder) }
            .sortedBy { it.triggerAtMillis }
    }

    fun cancel(context: Context, id: String) {
        cancelAlarm(context, id)
        check(preferences(context).edit().remove(storageKey(id)).commit()) {
            "Impossible de supprimer le rappel."
        }
    }

    fun complete(context: Context, id: String) {
        check(preferences(context).edit().remove(storageKey(id)).commit()) {
            "Impossible de terminer le rappel."
        }
    }

    fun rescheduleAll(context: Context) {
        val now = System.currentTimeMillis()
        all(context).forEach { reminder ->
            if (reminder.triggerAtMillis > now) {
                scheduleAlarm(context, reminder)
            } else {
                complete(context, reminder.id)
            }
        }
    }

    private fun scheduleAlarm(context: Context, reminder: ScheduledReminder) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
            ?: error("Le service d'alarmes Android est indisponible.")
        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            reminder.triggerAtMillis,
            reminderPendingIntent(context, reminder)
        )
    }

    private fun cancelAlarm(context: Context, id: String) {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ReminderReceiver.ACTION_REMINDER)
            .setData(Uri.parse("grand-sage://reminder/$id"))
        PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )?.let { pendingIntent ->
            context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    private fun reminderPendingIntent(context: Context, reminder: ScheduledReminder): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ReminderReceiver.ACTION_REMINDER)
            .setData(Uri.parse("grand-sage://reminder/${reminder.id}"))
            .putExtra(ReminderReceiver.EXTRA_ID, reminder.id)
            .putExtra(ReminderReceiver.EXTRA_TITLE, reminder.title)
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ScheduledReminder.toJson(): String =
        JSONObject()
            .put("id", id)
            .put("title", title)
            .put("triggerAtMillis", triggerAtMillis)
            .toString()

    private fun parseReminder(raw: String): ScheduledReminder {
        val json = JSONObject(raw)
        return ScheduledReminder(
            id = json.getString("id"),
            title = json.getString("title"),
            triggerAtMillis = json.getLong("triggerAtMillis")
        )
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private fun storageKey(id: String) = "$ENTRY_PREFIX$id"
}
