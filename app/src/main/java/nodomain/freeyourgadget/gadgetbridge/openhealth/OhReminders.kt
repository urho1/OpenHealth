/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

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
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.util.Calendar
import java.util.Locale

/** What a reminder is about; decides the emoji, default text and which tab a tap opens. */
enum class ReminderKind(val id: String, val emoji: String, val title: String, val body: String, val tab: String) {
    WEIGH("weigh", "⚖️", "Väg dig", "Dags att väga dig", "kropp"),
    FAST("fast", "⏱️", "Fasta", "Dags att starta fastan", "fasta"),
    WATER("water", "💧", "Drick vatten", "Dags för ett glas vatten", "fasta"),
    ELEC("elec", "🧂", "Elektrolyter", "Dags för salt, magnesium eller kalium", "fasta"),
    JOURNAL("journal", "📓", "Journal", "Hur mår du? Skriv några rader i journalen", "fasta"),
    BED("bed", "🌙", "Läggdags", "Dags att varva ner och lägga dig", "sleep"),
    CUSTOM("custom", "🔔", "Egen", "Påminnelse", "today");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: CUSTOM }
}

/**
 * A repeating reminder. [days] holds Calendar.DAY_OF_WEEK values (1 = Sunday … 7 = Saturday);
 * all seven means every day. The notification comes [leadMin] minutes before [hour]:[minute].
 */
data class Reminder(
    val id: Int, val kind: ReminderKind, val text: String, val hour: Int, val minute: Int,
    val days: Set<Int>, val leadMin: Int, val enabled: Boolean,
) {
    val label: String get() = if (kind == ReminderKind.CUSTOM && text.isNotBlank()) text else kind.title
    val timeText: String get() = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

    val daysText: String
        get() = when {
            days.size == 7 -> "Varje dag"
            days == setOf(2, 3, 4, 5, 6) -> "Vardagar"
            days == setOf(1, 7) -> "Helger"
            else -> DAY_ORDER.filter { it in days }.joinToString(", ") { DAY_SHORT[it]!! }
        }

    companion object {
        /** Monday first, as in Sweden. */
        val DAY_ORDER = listOf(2, 3, 4, 5, 6, 7, 1)
        val DAY_SHORT = mapOf(2 to "mån", 3 to "tis", 4 to "ons", 5 to "tor", 6 to "fre", 7 to "lör", 1 to "sön")
        val DAY_LETTER = mapOf(2 to "M", 3 to "T", 4 to "O", 5 to "T", 6 to "F", 7 to "L", 1 to "S")
    }
}

object OhReminders {
    private val LOG = LoggerFactory.getLogger(OhReminders::class.java)
    private const val PREFS = "openhealth_reminders"
    const val CHANNEL = "openhealth_reminders"
    private const val ACTION = "nodomain.freeyourgadget.gadgetbridge.openhealth.REMINDER"
    private const val EXTRA_ID = "reminder_id"

    fun all(ctx: Context): List<Reminder> {
        val arr = try {
            JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", "[]"))
        } catch (_: Exception) { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val d = o.optJSONArray("days") ?: JSONArray()
            Reminder(o.getInt("id"), ReminderKind.of(o.optString("kind")), o.optString("text"),
                o.optInt("hour", 8), o.optInt("minute", 0),
                (0 until d.length()).map { i -> d.getInt(i) }.toSet().ifEmpty { (1..7).toSet() },
                o.optInt("lead", 0), o.optBoolean("enabled", true))
        }
    }

    private fun saveAll(ctx: Context, list: List<Reminder>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().put("id", r.id).put("kind", r.kind.id).put("text", r.text)
                .put("hour", r.hour).put("minute", r.minute).put("days", JSONArray(r.days.sorted()))
                .put("lead", r.leadMin).put("enabled", r.enabled))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", arr.toString()).apply()
    }

    fun newId(ctx: Context): Int = (all(ctx).maxOfOrNull { it.id } ?: 0) + 1

    fun upsert(ctx: Context, r: Reminder) {
        val list = all(ctx).filter { it.id != r.id } + r
        saveAll(ctx, list.sortedBy { it.hour * 60 + it.minute })
        schedule(ctx, r)
    }

    fun delete(ctx: Context, id: Int) {
        cancel(ctx, id)
        saveAll(ctx, all(ctx).filter { it.id != id })
    }

    /** Next time the notification should show (the reminder time minus the lead), or null. */
    fun nextFire(r: Reminder, now: Long = System.currentTimeMillis()): Long? {
        if (!r.enabled || r.days.isEmpty()) return null
        val c = Calendar.getInstance()
        c.timeInMillis = now
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        c.set(Calendar.HOUR_OF_DAY, r.hour); c.set(Calendar.MINUTE, r.minute)
        for (i in 0..8) {
            val fire = c.timeInMillis - r.leadMin * 60_000L
            if (c.get(Calendar.DAY_OF_WEEK) in r.days && fire > now + 1000L) return fire
            c.add(Calendar.DAY_OF_MONTH, 1)
        }
        return null
    }

    fun canExact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return am.canScheduleExactAlarms()
    }

    private fun pending(ctx: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(ctx, 7000 + id,
            Intent(ctx, OhReminderReceiver::class.java).setAction(ACTION).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun cancel(ctx: Context, id: Int) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending(ctx, id))
    }

    fun schedule(ctx: Context, r: Reminder) {
        cancel(ctx, r.id)
        val at = nextFire(r) ?: return
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(ctx, r.id)
        try {
            if (canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    /** Called at app start (also after a reboot or update) so alarms survive. */
    @JvmStatic
    fun rescheduleAll(ctx: Context) {
        try {
            ensureChannel(ctx)
            all(ctx).forEach { schedule(ctx, it) }
            OhFastAlerts.reschedule(ctx)
            OhInsights.rescheduleAll(ctx)
        } catch (e: Exception) {
            LOG.warn("OpenHealth: could not schedule reminders", e)
        }
    }

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Påminnelser", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Påminnelser om att väga dig, fasta, dricka vatten med mera"
        })
    }

    internal fun fire(ctx: Context, id: Int) {
        val r = all(ctx).firstOrNull { it.id == id } ?: return
        ensureChannel(ctx)
        val open = Intent(ctx, ControlCenterv2::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ControlCenterv2.EXTRA_OPEN_TAB, r.kind.tab)
        val pi = PendingIntent.getActivity(ctx, 8000 + id, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = (if (r.kind == ReminderKind.CUSTOM) r.label else r.kind.body) +
            if (r.leadMin > 0) " kl ${r.timeText} (om ${r.leadMin} min)." else "."
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${r.kind.emoji} ${r.label}")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(9000 + id, n)
        } catch (e: SecurityException) {
            LOG.warn("OpenHealth: notification permission missing", e)
        }
        schedule(ctx, r)
    }
}

class OhReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            OhFastAlerts.ACTION_MS -> OhFastAlerts.fireMilestone(context, intent.getLongExtra("start", 0L), intent.getIntExtra("pct", 0))
            OhFastAlerts.ACTION_AFTER -> OhFastAlerts.fireAfter(context)
            OhInsights.ACTION_WEEKLY -> OhInsights.fireWeekly(context)
            OhInsights.ACTION_WATER -> OhInsights.fireWater(context)
            OhWatchBattery.ACTION -> OhWatchBattery.fire(context)
            else -> {
                val id = intent.getIntExtra("reminder_id", -1)
                if (id >= 0) OhReminders.fire(context, id)
            }
        }
    }
}
