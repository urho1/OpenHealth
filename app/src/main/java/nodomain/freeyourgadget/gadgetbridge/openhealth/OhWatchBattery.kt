package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import java.util.Calendar
import java.util.Locale

/** Evening check: is the watch charged enough to track the night? */
object OhWatchBattery {
    const val ACTION = "nodomain.freeyourgadget.gadgetbridge.openhealth.WATCH_BATTERY"
    private const val NOTIF_ID = 9700

    private fun p(ctx: Context) = ctx.getSharedPreferences("openhealth_sleep", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = p(ctx).getBoolean("bat_on", true)
    fun atMin(ctx: Context) = p(ctx).getInt("bat_min", 21 * 60)
    fun threshold(ctx: Context) = p(ctx).getInt("bat_pct", 40)

    private fun pi(ctx: Context) = PendingIntent.getBroadcast(ctx, 7600,
        Intent(ctx, OhReminderReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pi(ctx)
        am.cancel(pending)
        if (!enabled(ctx)) return
        val m = atMin(ctx)
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, m / 60); set(Calendar.MINUTE, m % 60)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1)
        }
        try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, pending) } catch (_: Exception) { }
    }

    /** Watches with a known battery level (first level). */
    private fun watches(): List<GBDevice> = try {
        GBApplication.app().deviceManager.devices.filter { it.getBatteryLevel() in 0..100 }
    } catch (_: Exception) { emptyList() }

    private fun charging(d: GBDevice) = d.getBatteryState(0) == BatteryState.BATTERY_CHARGING ||
        d.getBatteryState(0) == BatteryState.BATTERY_CHARGING_FULL

    internal fun fire(ctx: Context) {
        val low = watches().filter { !charging(it) && it.getBatteryLevel() <= threshold(ctx) }
        for (d in low) {
            OhReminders.ensureChannel(ctx)
            val open = Intent(ctx, ControlCenterv2::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(ControlCenterv2.EXTRA_OPEN_TAB, "sleep")
            val pending = PendingIntent.getActivity(ctx, NOTIF_ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val text = "${d.aliasOrName} har ${d.getBatteryLevel()} % kvar. Ladda en stund nu så räcker den hela natten och sömnen mäts."
            val n = NotificationCompat.Builder(ctx, OhReminders.CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("🔋 Ladda klockan före natten").setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true).setContentIntent(pending).build()
            try { NotificationManagerCompat.from(ctx).notify(NOTIF_ID, n) } catch (_: SecurityException) { }
            break
        }
        schedule(ctx)
    }

    fun card(ctx: Context, onChange: () -> Unit): View {
        val on = enabled(ctx)
        val m = atMin(ctx)
        val time = String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.label(ctx, "🔋 KLOCKANS BATTERI", 11f, Oh.dim(ctx), Oh.medium))
        val w = watches().firstOrNull()
        if (w != null) {
            card.addView(Oh.hbox(ctx, 10).apply {
                addView(Oh.label(ctx, w.aliasOrName, 14f, Oh.text(ctx)), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, "${w.getBatteryLevel()} %" + if (charging(w)) " ⚡" else "", 16f,
                    if (w.getBatteryLevel() <= threshold(ctx)) Oh.orange(ctx) else Oh.text(ctx), Oh.mono))
            }, Oh.lp())
        }
        card.addView(Oh.label(ctx,
            if (on) "Kl $time kollar jag batteriet. Under ${threshold(ctx)} % får du en påminnelse att ladda, så att natten mäts."
            else "Få en kvällspåminnelse om klockan har för lite batteri för natten.", 13f))
        card.addView(Oh.hbox(ctx, 10).apply {
            addView(Oh.button(ctx, "Tid $time", false) {
                android.app.TimePickerDialog(ctx, { _, h, mm ->
                    p(ctx).edit().putInt("bat_min", h * 60 + mm).apply(); schedule(ctx); onChange()
                }, m / 60, m % 60, DateFormat.is24HourFormat(ctx)).show()
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.button(ctx, "Under ${threshold(ctx)} %", false) {
                val steps = intArrayOf(20, 30, 40, 50, 60)
                val next = steps[(steps.indexOf(threshold(ctx)) + 1).mod(steps.size)]
                p(ctx).edit().putInt("bat_pct", next).apply(); onChange()
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, Oh.lp())
        card.addView(Oh.button(ctx, if (on) "Påminnelse på" else "Påminn mig", on, Oh.VOID_PURPLE) {
            p(ctx).edit().putBoolean("bat_on", !on).apply(); schedule(ctx); onChange()
        }, Oh.lp())
        return card
    }
}
