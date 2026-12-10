/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.hm

/**
 * Notifications during a fast (25/50/75/100 %) and an optional "how do you feel now?"
 * journal reminder some hours after the fast has ended.
 */
object OhFastAlerts {
    const val ACTION_MS = "nodomain.freeyourgadget.gadgetbridge.openhealth.FAST_MILESTONE"
    const val ACTION_AFTER = "nodomain.freeyourgadget.gadgetbridge.openhealth.FAST_AFTER"
    const val EXTRA_ACTION = "oh_action"
    val ALL = listOf(25, 50, 75, 100)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("openhealth_fasta", Context.MODE_PRIVATE)

    fun milestones(ctx: Context): Set<Int> =
        prefs(ctx).getStringSet("fa_ms", ALL.map { it.toString() }.toSet())!!.mapNotNull { it.toIntOrNull() }.toSet()

    fun setMilestones(ctx: Context, s: Set<Int>) {
        prefs(ctx).edit().putStringSet("fa_ms", s.map { it.toString() }.toSet()).apply()
        reschedule(ctx)
    }

    /** Ask "how do you feel?" and open the journal from the milestone notifications. */
    fun askJournal(ctx: Context) = prefs(ctx).getBoolean("fa_journal", true)
    fun setAskJournal(ctx: Context, b: Boolean) = prefs(ctx).edit().putBoolean("fa_journal", b).apply()

    /** Hours after the fast to ask about the journal; 0 = off. */
    fun afterHours(ctx: Context) = prefs(ctx).getInt("fa_after", 2)
    fun setAfterHours(ctx: Context, h: Int) = prefs(ctx).edit().putInt("fa_after", h).apply()

    private fun am(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pi(ctx: Context, action: String, code: Int, start: Long, pct: Int): PendingIntent =
        PendingIntent.getBroadcast(ctx, code,
            Intent(ctx, OhReminderReceiver::class.java).setAction(action).putExtra("start", start).putExtra("pct", pct),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun set(ctx: Context, at: Long, p: PendingIntent) {
        try {
            if (OhReminders.canExact(ctx)) am(ctx).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else am(ctx).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } catch (e: SecurityException) {
            am(ctx).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    /** (Re)arm the milestone alarms for the running fast. */
    fun reschedule(ctx: Context) {
        val store = FastaStore(ctx)
        for (p in ALL) am(ctx).cancel(pi(ctx, ACTION_MS, 7500 + p, 0, p))
        if (!store.isRunning) return
        val goalMs = store.goalHours * 3_600_000L
        val now = System.currentTimeMillis()
        for (p in milestones(ctx)) {
            val at = store.start + goalMs * p / 100
            if (at > now) set(ctx, at, pi(ctx, ACTION_MS, 7500 + p, store.start, p))
        }
    }

    /** Called when a fast ends. */
    fun onFinished(ctx: Context, end: Long) {
        for (p in ALL) am(ctx).cancel(pi(ctx, ACTION_MS, 7500 + p, 0, p))
        val h = afterHours(ctx)
        if (h > 0) set(ctx, end + h * 3_600_000L, pi(ctx, ACTION_AFTER, 7600, end, 0))
    }

    internal fun fireMilestone(ctx: Context, start: Long, pct: Int) {
        val store = FastaStore(ctx)
        if (!store.isRunning || store.start != start) return
        val m = store.mode
        val el = hm((store.elapsedMs / 60_000L).toInt())
        val goal = if (m.isDiet) "${store.goalHours / 24} dagar" else "${store.goalHours} h"
        val title = if (pct >= 100) "🎉 ${m.name}: målet nått!" else "${m.emoji} $pct % av ${m.name.lowercase()} klar"
        val text = (if (pct >= 100) "Du har klarat $goal. " else "$el av $goal. ") +
            if (askJournal(ctx)) "Hur mår du? Tryck för att skriva i journalen." else "Bra jobbat, fortsätt så!"
        notify(ctx, 9500 + pct, title, text, if (askJournal(ctx)) "journal" else null)
    }

    internal fun fireAfter(ctx: Context) {
        notify(ctx, 9600, "📓 Hur mår du efter fastan?",
            "Skriv några rader om energi, hunger och humör nu när du har ätit igen.", "journal")
    }

    private fun notify(ctx: Context, id: Int, title: String, text: String, action: String?) {
        OhReminders.ensureChannel(ctx)
        val open = Intent(ctx, ControlCenterv2::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ControlCenterv2.EXTRA_OPEN_TAB, "fasta")
        if (action != null) open.putExtra(EXTRA_ACTION, action)
        val p = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, OhReminders.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setContentIntent(p).build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (_: SecurityException) { }
    }
}
