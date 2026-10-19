package com.bogjot.recomp

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Reminders. The page sends the list as JSON:
 * [{"time":"07:30","text":"...","on":true,"days":[1,2,3,4,5,6,7]}, ...] where days are 1 = Monday … 7 = Sunday.
 * Each reminder is a one-shot exact alarm that re-arms itself for its next day when it fires.
 */
object Reminders {
    const val CHANNEL_ID = "reminders"
    const val EXTRA_INDEX = "index"
    private const val PREFS = "reminders"
    private const val KEY_LIST = "list"
    private const val MAX = 24

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                )
                channel.description = context.getString(R.string.channel_description)
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun save(context: Context, json: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LIST, json).apply()
    }

    fun raw(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LIST, "[]") ?: "[]"

    private fun load(context: Context): JSONArray = try {
        JSONArray(raw(context))
    } catch (_: Exception) {
        JSONArray()
    }

    /** Weekdays (1 = Monday … 7 = Sunday) a reminder fires on; empty or missing means every day. */
    private fun daysOf(item: JSONObject): Set<Int> {
        val array = item.optJSONArray("days") ?: return ALL_DAYS
        val days = HashSet<Int>()
        for (i in 0 until array.length()) {
            val d = array.optInt(i, 0)
            if (d in 1..7) days.add(d)
        }
        return if (days.isEmpty()) ALL_DAYS else days
    }

    private val ALL_DAYS: Set<Int> = (1..7).toSet()

    fun text(context: Context, index: Int): String? = load(context).optJSONObject(index)?.optString("text")

    private fun pendingIntent(context: Context, index: Int): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_INDEX, index)
        return PendingIntent.getBroadcast(
            context,
            1000 + index,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun scheduleAll(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        for (i in 0 until MAX) alarmManager.cancel(pendingIntent(context, i))
        val list = load(context)
        for (i in 0 until minOf(list.length(), MAX)) {
            val item = list.optJSONObject(i) ?: continue
            if (!item.optBoolean("on", true)) continue
            scheduleOne(context, alarmManager, i, item.optString("time"), daysOf(item))
        }
    }

    fun scheduleNext(context: Context, index: Int) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val item = load(context).optJSONObject(index) ?: return
        if (!item.optBoolean("on", true)) return
        scheduleOne(context, alarmManager, index, item.optString("time"), daysOf(item))
    }

    private fun scheduleOne(context: Context, alarmManager: AlarmManager, index: Int, time: String, days: Set<Int>) {
        val parts = time.split(":")
        val hour = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return
        val minute = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return
        if (hour !in 0..23 || minute !in 0..59) return

        val now = System.currentTimeMillis()
        var calendar: Calendar? = null
        for (offset in 0..7) {
            val candidate = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, offset)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            // Calendar: Sunday = 1 … Saturday = 7  →  ISO: Monday = 1 … Sunday = 7
            val isoDay = (candidate.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1
            if (candidate.timeInMillis > now + 1000 && isoDay in days) {
                calendar = candidate
                break
            }
        }
        val triggerAt = calendar?.timeInMillis ?: return
        val pending = pendingIntent(context, index)
        val canExact = Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()
        try {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val index = intent.getIntExtra(Reminders.EXTRA_INDEX, -1)
        if (index < 0) return
        val title = Reminders.text(context, index)?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.reminder_default)

        Reminders.ensureChannel(context)
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, Reminders.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.reminder_text))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()

        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) {
            try {
                manager.notify(2000 + index, notification)
            } catch (_: SecurityException) {
            }
        }
        Reminders.scheduleNext(context, index)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.scheduleAll(context)
        DailyStatus.schedule(context)
        DailyStatus.show(context)
    }
}
