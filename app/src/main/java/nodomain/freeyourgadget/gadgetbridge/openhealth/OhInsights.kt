/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.hm
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.liters
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Smaller features on top of the main screens: waist, evening log and what it does to sleep,
 * fasting vs sleep, stress check-ins, bedtime and smart water reminders, and the weekly report.
 */
object OhInsights {
    const val ACTION_WEEKLY = "nodomain.freeyourgadget.gadgetbridge.openhealth.WEEKLY"
    const val ACTION_WATER = "nodomain.freeyourgadget.gadgetbridge.openhealth.WATER"
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.ROOT)
    private fun p(ctx: Context) = ctx.getSharedPreferences("openhealth_sleep", Context.MODE_PRIVATE)
    private fun day(t: Long = System.currentTimeMillis()) = dayFmt.format(Date(t))
    private fun nextDay(k: String) = FastaStore.nextDay(k)
    private fun fmt1(f: Float) = String.format(Locale.getDefault(), "%.1f", f)

    private fun arr(ctx: Context, prefs: String, key: String): JSONArray =
        try { JSONArray(ctx.getSharedPreferences(prefs, Context.MODE_PRIVATE).getString(key, "[]")) } catch (_: Exception) { JSONArray() }

    // ───────────────────────────── Waist (Kropp)

    fun waist(ctx: Context): List<Pair<Long, Float>> = arr(ctx, "openhealth_kropp", "waist").let { a ->
        (0 until a.length()).map { val x = a.getJSONArray(it); x.getLong(0) to x.getDouble(1).toFloat() }.sortedBy { it.first }
    }

    fun addWaist(ctx: Context, cm: Float) {
        val a = arr(ctx, "openhealth_kropp", "waist")
        a.put(JSONArray().put(System.currentTimeMillis()).put(cm.toDouble()))
        ctx.getSharedPreferences("openhealth_kropp", Context.MODE_PRIVATE).edit().putString("waist", a.toString()).apply()
    }

    fun waistCard(ctx: Context, heightCm: Int, onChange: () -> Unit): View {
        val list = waist(ctx)
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.hbox(ctx).apply {
            addView(Oh.label(ctx, "📏 MIDJA", 11f, Oh.dim(ctx), Oh.medium), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.pill(ctx, "＋ Mät", false) { askWaist(ctx, list.lastOrNull()?.second, onChange) })
        })
        val last = list.lastOrNull()
        if (last == null) {
            card.addView(Oh.label(ctx, "Mät runt naveln på morgonen, avslappnad magen. Midjemåttet säger ofta mer om bukfett än vikten gör.", 13f))
            return card
        }
        card.addView(Oh.big(ctx, fmt1(last.second) + " cm", 26f))
        val first = list.first()
        if (list.size >= 2) {
            val d = last.second - first.second
            card.addView(Oh.label(ctx, (if (d > 0) "+" else "") + fmt1(d) + " cm sedan " +
                DateFormat.getMediumDateFormat(ctx).format(Date(first.first)), 13f, if (d <= 0) Oh.VOID_CYAN else Oh.orange(ctx)))
            card.addView(OhSparkView(ctx).apply { set(list.takeLast(30).map { it.second }); showDot = true }, Oh.lp(h = Oh.dp(ctx, 60)))
        }
        if (heightCm >= 100) {
            val whtr = last.second / heightCm
            card.addView(Oh.label(ctx, "Midja/längd: " + String.format(Locale.getDefault(), "%.2f", whtr) + " · " + when {
                whtr < 0.5f -> "under 0,5, bra"
                whtr < 0.6f -> "över 0,5, något förhöjd risk"
                else -> "över 0,6, förhöjd risk"
            }, 12f))
        }
        return card
    }

    private fun askWaist(ctx: Context, prev: Float?, onChange: () -> Unit) {
        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "cm"; prev?.let { setText(fmt1(it)) }
        }
        val pad = Oh.dp(ctx, 20)
        AlertDialog.Builder(ctx).setTitle("Midjemått")
            .setView(LinearLayout(ctx).apply { setPadding(pad, Oh.dp(ctx, 8), pad, 0); addView(input, Oh.lp()) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                input.text.toString().replace(',', '.').toFloatOrNull()?.takeIf { it in 40f..200f }?.let { addWaist(ctx, it); onChange() }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    // ───────────────────────────── Evening log → what helps your sleep

    val EVENING = listOf("coffee" to "☕ Koffein efter 15", "alcohol" to "🍷 Alkohol", "late_food" to "🍔 Sen mat",
        "screen" to "📱 Skärm i sängen", "late_train" to "🏃 Träning sent", "stress" to "😰 Stressig kväll")

    private fun eveningMap(ctx: Context): JSONObject = try { JSONObject(p(ctx).getString("evening", "{}")) } catch (_: Exception) { JSONObject() }

    /** The evening the log belongs to: before 06 it's still last night. */
    private fun eveningDay(): String {
        val c = Calendar.getInstance()
        if (c.get(Calendar.HOUR_OF_DAY) < 6) c.add(Calendar.DAY_OF_MONTH, -1)
        return dayFmt.format(c.time)
    }

    fun eveningTags(ctx: Context, d: String = eveningDay()): Set<String> =
        eveningMap(ctx).optJSONArray(d)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()

    private fun toggleEvening(ctx: Context, tag: String) {
        val m = eveningMap(ctx); val d = eveningDay()
        val set = eveningTags(ctx, d).toMutableSet()
        if (!set.add(tag)) set.remove(tag)
        m.put(d, JSONArray(set.toList()))
        p(ctx).edit().putString("evening", m.toString()).apply()
    }

    fun eveningCard(ctx: Context, trends: OhTrends, onChange: () -> Unit): View {
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.label(ctx, "🌙 KVÄLLSLOGG", 11f, Oh.dim(ctx), Oh.medium))
        card.addView(Oh.label(ctx, "Bocka i det som gäller i kväll. Med tiden ser du vad som ger sämre nätter.", 12f))
        val today = eveningTags(ctx)
        EVENING.chunked(2).forEach { row ->
            card.addView(Oh.hbox(ctx, 6).apply {
                row.forEach { (id, label) ->
                    addView(Oh.pill(ctx, label, id in today) { toggleEvening(ctx, id); onChange() }.apply { textSize = 13f; maxLines = 1 },
                        Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
            }, Oh.lp())
        }
        val res = eveningEffects(ctx, trends)
        if (res.isEmpty()) {
            card.addView(Oh.label(ctx, "Logga några kvällar och betygsätt sömnen på morgonen, så kommer resultaten här.", 12f))
        } else {
            card.addView(Oh.label(ctx, "SÅ PÅVERKAR DET DIN SÖMN", 11f, Oh.VOID_CYAN, Oh.medium))
            res.forEach { card.addView(Oh.label(ctx, it, 13f, Oh.text(ctx))) }
        }
        return card
    }

    /** For each tag with at least 3 nights with and without: compare next morning's rating/score. */
    private fun eveningEffects(ctx: Context, trends: OhTrends): List<String> {
        val m = eveningMap(ctx)
        val ratings = OhSleep.all(ctx).associateBy { it.day }
        val scoreByDay = trends.dayStarts.zip(trends.sleepScore).associate { (t, s) -> day(t) to s }
        val logged = m.keys().asSequence().toList()
        if (logged.size < 4) return emptyList()
        val out = ArrayList<String>()
        for ((id, label) in EVENING) {
            val with = ArrayList<Pair<Int?, Int?>>(); val without = ArrayList<Pair<Int?, Int?>>()
            for (d in logged) {
                val next = nextDay(d)
                val r = ratings[next]?.rating; val s = ratings[next]?.watchScore ?: scoreByDay[next]
                if (r == null && s == null) continue
                val tags = m.optJSONArray(d)
                val has = tags != null && (0 until tags.length()).any { tags.getString(it) == id }
                (if (has) with else without) += r to s
            }
            if (with.size < 3 || without.size < 3) continue
            fun avgR(l: List<Pair<Int?, Int?>>) = l.mapNotNull { it.first }.takeIf { it.isNotEmpty() }?.average()
            fun avgS(l: List<Pair<Int?, Int?>>) = l.mapNotNull { it.second }.takeIf { it.isNotEmpty() }?.average()
            val dr = avgR(with)?.let { a -> avgR(without)?.let { b -> a - b } }
            val ds = avgS(with)?.let { a -> avgS(without)?.let { b -> a - b } }
            val parts = listOfNotNull(dr?.let { "ditt betyg " + (if (it >= 0) "+" else "") + fmt1(it.toFloat()) },
                ds?.let { "sömnpoäng " + (if (it >= 0) "+" else "") + it.roundToInt() })
            if (parts.isNotEmpty()) out += "${label.substringAfter(' ')}: " + parts.joinToString(", ") + " (${with.size} kvällar)"
        }
        return out
    }

    // ───────────────────────────── Fasting vs sleep

    /** Nights (yyyyMMdd of the morning) when a fast was running at 03:00. */
    private fun fastNights(ctx: Context): Set<String> {
        val store = FastaStore(ctx)
        val out = HashSet<String>()
        val spans = store.records().filter { !store.content.mode(it.mode).isDiet }.map { it.start to it.end } +
            (if (store.isRunning && !store.mode.isDiet) listOf(store.start to System.currentTimeMillis()) else emptyList())
        for ((s, e) in spans) {
            val c = Calendar.getInstance(); c.timeInMillis = s
            c.set(Calendar.HOUR_OF_DAY, 3); c.set(Calendar.MINUTE, 0)
            if (c.timeInMillis < s) c.add(Calendar.DAY_OF_MONTH, 1)
            while (c.timeInMillis <= e) { out += dayFmt.format(c.time); c.add(Calendar.DAY_OF_MONTH, 1) }
        }
        return out
    }

    fun fastSleepCard(ctx: Context, trends: OhTrends): View? {
        val fn = fastNights(ctx)
        if (fn.isEmpty()) return null
        val ratings = OhSleep.all(ctx).associateBy { it.day }
        val days = trends.dayStarts.map { day(it) }
        data class N(val fast: Boolean, val rating: Int?, val score: Int?, val hrv: Int?, val min: Int)
        val nights = days.indices.map { i ->
            N(days[i] in fn, ratings[days[i]]?.rating, trends.sleepScore.getOrNull(i), trends.hrv.getOrNull(i), trends.sleepMin.getOrNull(i) ?: 0)
        }.filter { it.min > 0 || it.rating != null }
        val f = nights.filter { it.fast }; val o = nights.filter { !it.fast }
        if (f.size < 2 || o.size < 2) return null
        fun a(l: List<Int?>) = l.filterNotNull().takeIf { it.isNotEmpty() }?.average()
        val card = Oh.card(ctx, padDp = 14, gapDp = 6)
        card.addView(Oh.label(ctx, "⏱️ FASTA OCH SÖMN", 11f, Oh.dim(ctx), Oh.medium))
        fun row(n: String, x: Double?, y: Double?, unit: String, dec: Boolean) {
            if (x == null || y == null) return
            fun s(v: Double) = if (dec) fmt1(v.toFloat()) else v.roundToInt().toString()
            card.addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, n, 13f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, s(x) + unit + "  vs  " + s(y) + unit, 13f, Oh.text(ctx), Oh.mono))
            }, Oh.lp())
        }
        card.addView(Oh.label(ctx, "Nätter under fasta (${f.size})  vs  övriga (${o.size})", 12f))
        row("Ditt betyg", a(f.map { it.rating }), a(o.map { it.rating }), "", true)
        row("Sömnpoäng", a(f.map { it.score }), a(o.map { it.score }), "", false)
        row("HRV", a(f.map { it.hrv }), a(o.map { it.hrv }), " ms", false)
        row("Sömn", a(f.map { it.min.takeIf { m -> m > 0 } })?.div(60), a(o.map { it.min.takeIf { m -> m > 0 } })?.div(60), " h", true)
        card.addView(Oh.label(ctx, "Senaste 30 dagarna. Ju fler nätter, desto säkrare jämförelse.", 11f))
        return card
    }

    // ───────────────────────────── Bedtime reminder (uses the normal reminder engine)

    private const val BED_ID = 900
    fun bedCard(ctx: Context, sleepGoalMin: Int, onChange: () -> Unit): View {
        val r = OhReminders.all(ctx).firstOrNull { it.id == BED_ID }
        val wake = p(ctx).getInt("wake_min", 6 * 60 + 30)
        val goal = if (sleepGoalMin > 0) sleepGoalMin else 480
        val bedMin = ((wake - goal) % 1440 + 1440) % 1440
        val bedText = String.format(Locale.ROOT, "%02d:%02d", bedMin / 60, bedMin % 60)
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.label(ctx, "🛏️ LÄGGDAGS", 11f, Oh.dim(ctx), Oh.medium))
        card.addView(Oh.label(ctx, "Går du upp ${String.format(Locale.ROOT, "%02d:%02d", wake / 60, wake % 60)} behöver du lägga dig $bedText för att hinna sova ${hm(goal)}.", 14f, Oh.text(ctx)))
        card.addView(Oh.hbox(ctx, 10).apply {
            addView(Oh.button(ctx, "Ändra uppvakning", false) {
                android.app.TimePickerDialog(ctx, { _, h, m ->
                    p(ctx).edit().putInt("wake_min", h * 60 + m).apply()
                    if (r != null) setBed(ctx, true, goal)
                    onChange()
                }, wake / 60, wake % 60, DateFormat.is24HourFormat(ctx)).show()
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.button(ctx, if (r?.enabled == true) "Påminnelse på" else "Påminn mig", r?.enabled == true, Oh.VOID_PURPLE) {
                setBed(ctx, r?.enabled != true, goal); onChange()
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, Oh.lp())
        if (r?.enabled == true) card.addView(Oh.label(ctx, "Avisering 30 min innan, varje kväll.", 12f))
        return card
    }

    private fun setBed(ctx: Context, on: Boolean, goalMin: Int) {
        val wake = p(ctx).getInt("wake_min", 6 * 60 + 30)
        val bed = ((wake - goalMin) % 1440 + 1440) % 1440
        if (!on) { OhReminders.all(ctx).firstOrNull { it.id == BED_ID }?.let { OhReminders.upsert(ctx, it.copy(enabled = false)) }; return }
        OhReminders.upsert(ctx, Reminder(BED_ID, ReminderKind.BED, "", bed / 60, bed % 60, (1..7).toSet(), 30, true))
    }

    // ───────────────────────────── Stress check-in vs the watch

    fun stressAll(ctx: Context): List<Triple<Long, Int, Int?>> = arr(ctx, "openhealth_sleep", "stress").let { a ->
        (0 until a.length()).map { val o = a.getJSONObject(it); Triple(o.getLong("ts"), o.getInt("r"), if (o.has("w")) o.getInt("w") else null) }
    }

    private fun addStress(ctx: Context, r: Int, watch: Int?) {
        val a = arr(ctx, "openhealth_sleep", "stress")
        a.put(JSONObject().put("ts", System.currentTimeMillis()).put("r", r).apply { watch?.let { put("w", it) } })
        p(ctx).edit().putString("stress", a.toString()).apply()
    }

    fun stressCard(ctx: Context, watchNow: Int?, onChange: () -> Unit): View {
        val list = stressAll(ctx)
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.label(ctx, "🧠 HUR STRESSAD KÄNNER DU DIG?", 11f, Oh.dim(ctx), Oh.medium))
        card.addView(Oh.label(ctx, "1 = helt lugn · 10 = extremt stressad" + (watchNow?.let { ". Klockan säger $it/100 just nu." } ?: ""), 12f))
        (1..10).chunked(5).forEach { row ->
            card.addView(Oh.hbox(ctx, 6).apply {
                row.forEach { n ->
                    addView(Oh.pill(ctx, n.toString(), false) {
                        addStress(ctx, n, watchNow); onChange()
                        android.widget.Toast.makeText(ctx, "Sparat: $n/10", android.widget.Toast.LENGTH_SHORT).show()
                    }.apply { setPadding(0, 0, 0, 0) }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
            }, Oh.lp())
        }
        val withW = list.filter { it.third != null }.takeLast(20)
        if (withW.size >= 3) {
            val diffs = withW.map { it.third!! - it.second * 10 }
            val agree = diffs.count { abs(it) <= 15 }
            val avg = diffs.average().roundToInt()
            card.addView(Oh.label(ctx, "Överens $agree av ${withW.size} gånger. " + when {
                avg > 10 -> "Klockan mäter oftast mer stress än du känner."
                avg < -10 -> "Du känner dig oftast mer stressad än klockan mäter."
                else -> "Ni ligger nära varandra."
            }, 13f, Oh.text(ctx)))
        }
        val tf = DateFormat.getTimeFormat(ctx); val df = SimpleDateFormat("EEE d/M", Locale.getDefault())
        for ((ts, r, w) in list.takeLast(5).reversed()) {
            card.addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, df.format(Date(ts)) + " " + tf.format(Date(ts)), 12f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, "du $r/10" + (w?.let { " · klockan $it" } ?: ""), 12f, Oh.text(ctx), Oh.mono))
            }, Oh.lp())
        }
        return card
    }

    // ───────────────────────────── Smart water reminder (15:00 and 19:00 if behind)

    fun waterSmart(ctx: Context) = ctx.getSharedPreferences("openhealth_fasta", Context.MODE_PRIVATE).getBoolean("water_smart", false)
    fun setWaterSmart(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences("openhealth_fasta", Context.MODE_PRIVATE).edit().putBoolean("water_smart", on).apply()
        scheduleWater(ctx)
    }

    private fun am(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private fun pi(ctx: Context, action: String, code: Int) = PendingIntent.getBroadcast(ctx, code,
        Intent(ctx, OhReminderReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun nextAt(hour: Int, dow: Int? = null): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, hour); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        while (c.timeInMillis <= System.currentTimeMillis() || (dow != null && c.get(Calendar.DAY_OF_WEEK) != dow)) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    private fun setAlarm(ctx: Context, at: Long, p: PendingIntent) {
        try { am(ctx).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) } catch (_: Exception) { }
    }

    fun scheduleWater(ctx: Context) {
        val p = pi(ctx, ACTION_WATER, 7700)
        am(ctx).cancel(p)
        if (!waterSmart(ctx)) return
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        setAlarm(ctx, if (h < 15) nextAt(15) else if (h < 19) nextAt(19) else nextAt(15), p)
    }

    internal fun fireWater(ctx: Context) {
        val f = FastaStore(ctx)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val frac = f.waterToday() / f.waterGoalMl.coerceAtLeast(1).toFloat()
        val behind = (h < 18 && frac < 0.5f) || (h >= 18 && frac < 0.8f)
        if (behind) notify(ctx, 9800, "💧 Du ligger efter med vattnet",
            "Du har druckit ${liters(f.waterToday())} av ${liters(f.waterGoalMl)} i dag. Ta ett glas nu!", "fasta", null)
        scheduleWater(ctx)
    }

    // ───────────────────────────── Weekly report (Sundays 19:00)

    fun weeklyOn(ctx: Context) = p(ctx).getBoolean("weekly", true)
    fun setWeeklyOn(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("weekly", on).apply(); scheduleWeekly(ctx) }

    fun scheduleWeekly(ctx: Context) {
        val pIntent = pi(ctx, ACTION_WEEKLY, 7800)
        am(ctx).cancel(pIntent)
        if (weeklyOn(ctx)) setAlarm(ctx, nextAt(19, Calendar.SUNDAY), pIntent)
    }

    internal fun fireWeekly(ctx: Context) {
        notify(ctx, 9900, "📊 Din vecka är klar", "Sömn, fasta, vikt och mående de senaste sju dagarna. Tryck för att se rapporten.", "today", "week")
        scheduleWeekly(ctx)
    }

    private fun notify(ctx: Context, id: Int, title: String, text: String, tab: String, action: String?) {
        OhReminders.ensureChannel(ctx)
        val open = Intent(ctx, ControlCenterv2::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ControlCenterv2.EXTRA_OPEN_TAB, tab)
        if (action != null) open.putExtra(OhFastAlerts.EXTRA_ACTION, action)
        val pi = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, OhReminders.CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(pi).build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (_: SecurityException) { }
    }

    /** The weekly report as a dialog. */
    fun showWeek(ctx: Context, snap: OhSnapshot, t: OhTrends) {
        val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
        val v = Oh.vbox(ctx, 10).apply { val pd = Oh.dp(ctx, 22); setPadding(pd, Oh.dp(ctx, 12), pd, 0) }
        v.addView(Oh.big(ctx, "Din vecka", 22f))
        fun row(icon: String, name: String, value: String?) {
            if (value == null) return
            v.addView(Oh.hbox(ctx, 10).apply {
                addView(Oh.label(ctx, icon, 18f, Oh.text(ctx)).apply { minWidth = Oh.dp(ctx, 28) })
                addView(Oh.label(ctx, name, 14f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, value, 14f, Oh.text(ctx), Oh.mono))
            }, Oh.lp())
        }
        val sleep = t.sleepMin.takeLast(7).filter { it > 0 }
        row("😴", "Sömn i snitt", sleep.takeIf { it.isNotEmpty() }?.average()?.toInt()?.let { hm(it) })
        row("⭐", "Sömnpoäng i snitt", t.avg(t.sleepScore)?.toString())
        val rates = OhSleep.all(ctx).filter { it.ts >= weekAgo }
        row("🛌", "Ditt sömnbetyg", rates.takeIf { it.isNotEmpty() }?.map { it.rating }?.average()?.let { fmt1(it.toFloat()) + "/10" })
        row("❤️", "Vilopuls i snitt", t.avg(t.restingHr)?.let { "$it bpm" })
        row("📈", "HRV i snitt", t.avg(t.hrv)?.let { "$it ms" })
        row("🧠", "Stress i snitt", t.avg(t.stress)?.toString())
        val store = FastaStore(ctx)
        val fasts = store.records().filter { it.end >= weekAgo }
        row("⏱️", "Fastor", if (fasts.isEmpty()) "0" else "${fasts.size} st, ${fasts.sumOf { it.hours.toDouble() }.roundToInt()} h")
        row("✅", "Mål nådda", fasts.count { it.completed }.takeIf { fasts.isNotEmpty() }?.toString())
        val w = snap.weights.filter { it.first >= weekAgo }
        if (w.size >= 2) row("⚖️", "Vikt", (if (w.last().second - w.first().second > 0) "+" else "") + fmt1(w.last().second - w.first().second) + " kg")
        else snap.latestWeight?.let { row("⚖️", "Vikt", fmt1(it.second) + " kg") }
        val waterDays = (0 until 7).count { back ->
            val k = day(System.currentTimeMillis() - back * 86_400_000L)
            ctx.getSharedPreferences("openhealth_fasta", Context.MODE_PRIVATE).getInt("water_$k", 0) >= store.waterGoalMl
        }
        row("💧", "Vattenmålet nått", "$waterDays av 7 dagar")
        row("📓", "Journalanteckningar", store.journal().count { it.ts >= weekAgo }.toString())
        v.addView(Oh.label(ctx, "Siffrorna gäller de senaste sju dagarna.", 11f))
        AlertDialog.Builder(ctx).setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    fun rescheduleAll(ctx: Context) { scheduleWater(ctx); scheduleWeekly(ctx); OhWatchBattery.schedule(ctx) }
}
