package com.bogjot.recomp

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The day summary pinned in the notification shade: two rings (calories eaten against the norm,
 * steps against the goal) with the numbers next to them.
 *
 * The page sends fresh numbers whenever the diary changes. A half-hourly alarm refreshes steps from
 * Health Connect when the phone allows background reads, and a midnight alarm starts the new day at zero.
 */
object DailyStatus {
    const val CHANNEL_ID = "daily_status"
    const val ACTION_REFRESH = "com.bogjot.recomp.action.STATUS_REFRESH"
    const val ACTION_MIDNIGHT = "com.bogjot.recomp.action.STATUS_MIDNIGHT"
    const val ACTION_DISMISSED = "com.bogjot.recomp.action.STATUS_DISMISSED"
    private const val NOTIFICATION_ID = 7001
    private const val PREFS = "daily_status"

    class Snapshot(val eaten: Int, val norm: Int, val steps: Int, val stepsGoal: Int)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun today(): String = LocalDate.now().toString()

    fun enabled(context: Context): Boolean = prefs(context).getBoolean("enabled", true)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
        if (on) {
            schedule(context)
            show(context)
        } else {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            cancelAlarms(context)
        }
    }

    /** Today's numbers from the page: {"date","eaten","norm","steps","stepsGoal"}. */
    fun update(context: Context, json: String) {
        val o = try {
            JSONObject(json)
        } catch (_: Exception) {
            return
        }
        val date = o.optString("date")
        if (!Regex("""\d{4}-\d{2}-\d{2}""").matches(date)) return
        prefs(context).edit()
            .putString("date", date)
            .putInt("eaten", o.optInt("eaten", 0).coerceIn(0, 99_999))
            .putInt("norm", o.optInt("norm", 2000).coerceIn(500, 10_000))
            .putInt("steps", o.optInt("steps", 0).coerceIn(0, 300_000))
            .putInt("stepsGoal", o.optInt("stepsGoal", 10_000).coerceIn(500, 100_000))
            .apply()
        show(context)
    }

    private fun snapshot(context: Context): Snapshot {
        val p = prefs(context)
        val sameDay = p.getString("date", "") == today()
        return Snapshot(
            eaten = if (sameDay) p.getInt("eaten", 0) else 0,
            norm = p.getInt("norm", 2000).coerceAtLeast(500),
            steps = if (sameDay) p.getInt("steps", 0) else 0,
            stepsGoal = p.getInt("stepsGoal", 10_000).coerceAtLeast(500)
        )
    }

    private fun storeSteps(context: Context, steps: Int) {
        val p = prefs(context)
        val day = today()
        val edit = p.edit()
        if (p.getString("date", "") != day) edit.putString("date", day).putInt("eaten", 0)
        edit.putInt("steps", steps.coerceIn(0, 300_000)).apply()
    }

    /** Best effort: many phones only let Health Connect be read while the app is open. */
    suspend fun refreshSteps(context: Context) {
        val repo = StepsRepository(context.applicationContext)
        val status = try {
            repo.status()
        } catch (_: Exception) {
            return
        }
        if (status != "granted") return
        val day = today()
        val result = withTimeoutOrNull(8_000) { repo.dailySteps(day, day) } ?: return
        val steps = result[day] ?: return
        storeSteps(context, steps.toInt())
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        // Default importance keeps the summary among regular notifications near the top of the shade;
        // no sound or vibration, so updates stay quiet.
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.status_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.status_channel_description)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun show(context: Context) {
        if (!enabled(context)) return
        if (!prefs(context).contains("date")) return // nothing received from the diary yet
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        ensureChannel(context)
        val s = snapshot(context)
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val kcalColor = when {
            s.eaten > s.norm -> if (night) 0xFFF08B52.toInt() else 0xFFB0460F.toInt()
            night -> 0xFF7D97FF.toInt()
            else -> 0xFF2446D8.toInt()
        }
        val stepsColor = if (night) 0xFF52C486.toInt() else 0xFF1B7A45.toInt()

        val left = s.norm - s.eaten
        val leftText = if (left >= 0) "Осталось ${fmt(left)} ккал" else "Сверх нормы ${fmt(-left)} ккал"
        val stepsText = "${fmt(s.steps)} ${plural(s.steps, "шаг", "шага", "шагов")}"

        val small = RemoteViews(context.packageName, R.layout.notif_status).apply {
            setImageViewBitmap(R.id.ring, ring(context, 40, s, kcalColor, stepsColor, night, false))
            setTextViewText(R.id.title, "Съедено ${fmt(s.eaten)} из ${fmt(s.norm)} ккал")
            setTextViewText(R.id.text, "$leftText · $stepsText")
        }
        val big = RemoteViews(context.packageName, R.layout.notif_status_big).apply {
            setImageViewBitmap(R.id.ring_big, ring(context, 88, s, kcalColor, stepsColor, night, true))
            setTextViewText(R.id.line1, dotted(kcalColor, "Съедено ${fmt(s.eaten)} из ${fmt(s.norm)} ккал"))
            setTextViewText(R.id.line2, leftText)
            setTextViewText(R.id.line3, dotted(stepsColor, "Шаги: ${fmt(s.steps)} из ${fmt(s.stepsGoal)}"))
        }

        val openApp = PendingIntent.getActivity(
            context,
            7000,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle("Съедено ${fmt(s.eaten)} из ${fmt(s.norm)} ккал")
            .setContentText("$leftText · $stepsText")
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setContentIntent(openApp)
            // Android 14+ lets people swipe away even ongoing notifications and some phones clear them
            // with "Clear all": the delete intent puts the summary straight back. It goes away only when
            // turned off in the app.
            .setDeleteIntent(pending(context, ACTION_DISMISSED, 7103))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    fun isShown(context: Context): Boolean = try {
        context.getSystemService(NotificationManager::class.java)
            ?.activeNotifications?.any { it.id == NOTIFICATION_ID } == true
    } catch (_: Exception) {
        false
    }

    // ----- alarms -----

    private fun pending(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            code,
            Intent(context, StatusReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun schedule(context: Context) {
        if (!enabled(context)) return
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        // Inexact and non-waking: refreshed when the phone is awake anyway, so it costs no battery.
        alarms.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_HALF_HOUR,
            AlarmManager.INTERVAL_HALF_HOUR,
            pending(context, ACTION_REFRESH, 7101)
        )
        scheduleMidnight(context)
    }

    fun scheduleMidnight(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val next = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 30)
            set(Calendar.MILLISECOND, 0)
        }
        try {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, pending(context, ACTION_MIDNIGHT, 7102))
        } catch (_: Exception) {
        }
    }

    private fun cancelAlarms(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(pending(context, ACTION_REFRESH, 7101))
        alarms.cancel(pending(context, ACTION_MIDNIGHT, 7102))
    }

    // ----- drawing and text -----

    /** Outer ring: calories eaten against the norm. Inner ring: steps against the goal. */
    private fun ring(
        context: Context,
        sizeDp: Int,
        s: Snapshot,
        kcalColor: Int,
        stepsColor: Int,
        night: Boolean,
        withLabel: Boolean
    ): Bitmap {
        val size = (sizeDp * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(16)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = size * 0.115f
        val gap = size * 0.035f
        val center = size / 2f
        val track = if (night) 0x2EFFFFFF else 0x1F000000
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        fun arc(radius: Float, fraction: Float, color: Int) {
            val rect = RectF(center - radius, center - radius, center + radius, center + radius)
            paint.color = track
            canvas.drawOval(rect, paint)
            if (fraction > 0f) {
                paint.color = color
                canvas.drawArc(rect, -90f, 360f * min(fraction, 1f), false, paint)
            }
        }
        val outer = center - stroke / 2f
        val inner = outer - stroke - gap
        arc(outer, s.eaten / s.norm.toFloat(), kcalColor)
        arc(inner, s.steps / s.stepsGoal.toFloat(), stepsColor)

        if (withLabel) {
            val free = (inner - stroke / 2f) * 2f * 0.86f
            val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (night) 0xFFE7ECF2.toInt() else 0xFF121821.toInt()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textSize = size * 0.16f
            }
            val label = fmt(s.eaten)
            val width = number.measureText(label)
            if (width > free) number.textSize *= free / width
            val unit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (night) 0xFF94A0B0.toInt() else 0xFF5A6474.toInt()
                textAlign = Paint.Align.CENTER
                textSize = size * 0.105f
            }
            val numberBaseline = center + number.textSize * 0.2f
            canvas.drawText(label, center, numberBaseline, number)
            canvas.drawText("ккал", center, numberBaseline + unit.textSize * 1.25f, unit)
        }
        return bitmap
    }

    private fun dotted(color: Int, text: String): CharSequence =
        SpannableStringBuilder("● ").apply {
            setSpan(ForegroundColorSpan(color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(text)
        }

    private fun fmt(n: Int): String = NumberFormat.getIntegerInstance(Locale("ru", "RU")).format(n)

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val m10 = n % 10
        val m100 = n % 100
        return when {
            m10 == 1 && m100 != 11 -> one
            m10 in 2..4 && (m100 < 10 || m100 >= 20) -> few
            else -> many
        }
    }
}

/** Half-hourly refresh, the midnight reset, and putting the summary back after it was swiped or cleared. */
class StatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!DailyStatus.enabled(context)) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    DailyStatus.ACTION_DISMISSED -> {
                        DailyStatus.show(context)
                        // Some shells finish their clear animation after the repost; check once more.
                        delay(1_500)
                        if (!DailyStatus.isShown(context)) DailyStatus.show(context)
                    }
                    else -> {
                        if (intent.action == DailyStatus.ACTION_MIDNIGHT) DailyStatus.scheduleMidnight(context)
                        DailyStatus.refreshSteps(context)
                        DailyStatus.show(context)
                    }
                }
            } catch (_: Exception) {
            } finally {
                result.finish()
            }
        }
    }
}
