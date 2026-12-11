/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.hm
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One morning's own rating, saved together with what the watch measured that night. */
data class SleepRating(
    val day: String, val ts: Long, val rating: Int, val tags: List<String>,
    val watchScore: Int?, val sleepMin: Int, val deepMin: Int, val remMin: Int, val awakeMin: Int,
)

/** "How did you sleep?" – the morning question, its storage and the feeling-vs-watch comparison. */
object OhSleep {
    private const val PREFS = "openhealth_sleep"
    val TAGS = listOf("😌 Utvilad", "🥱 Trött", "🌫️ Groggy", "🔁 Vaknade ofta", "💭 Mycket drömmar", "🤕 Huvudvärk", "💪 Pigg", "😰 Orolig")
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.ROOT)

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun today(): String = dayFmt.format(Date())

    fun askEnabled(ctx: Context) = p(ctx).getBoolean("ask", true)
    fun setAskEnabled(ctx: Context, b: Boolean) = p(ctx).edit().putBoolean("ask", b).apply()

    fun all(ctx: Context): List<SleepRating> {
        val arr = try { JSONArray(p(ctx).getString("ratings", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val t = o.optJSONArray("tags") ?: JSONArray()
            SleepRating(o.getString("day"), o.optLong("ts"), o.optInt("rating"), (0 until t.length()).map { i -> t.getString(i) },
                if (o.has("watch")) o.optInt("watch") else null, o.optInt("min"), o.optInt("deep"), o.optInt("rem"), o.optInt("awake"))
        }.sortedBy { it.day }
    }

    fun ratedToday(ctx: Context) = all(ctx).any { it.day == today() }

    fun save(ctx: Context, rating: Int, tags: List<String>, snap: OhSnapshot) {
        val day = today()
        val arr = JSONArray()
        all(ctx).filter { it.day != day }.takeLast(730).forEach { r -> arr.put(toJson(r)) }
        arr.put(toJson(SleepRating(day, System.currentTimeMillis(), rating, tags,
            snap.sleepScore, snap.sleepMin, snap.deepMin, snap.remMin, snap.awakeMin)))
        p(ctx).edit().putString("ratings", arr.toString()).apply()
        NotificationManagerCompat.from(ctx).cancel(9700)
    }

    private fun toJson(r: SleepRating) = JSONObject().put("day", r.day).put("ts", r.ts).put("rating", r.rating)
        .put("tags", JSONArray(r.tags)).apply { r.watchScore?.let { put("watch", it) } }
        .put("min", r.sleepMin).put("deep", r.deepMin).put("rem", r.remMin).put("awake", r.awakeMin)

    /** Cheap check before loading data: is it worth asking now? */
    fun mightAsk(ctx: Context): Boolean {
        if (!askEnabled(ctx)) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (h < 4 || h >= 14) return false
        return !p(ctx).getBoolean("asked_" + today(), false) && !ratedToday(ctx)
    }

    /** After a sync: if the watch shows you woke up within the last hours, ask how you slept. */
    fun maybePrompt(ctx: Context, snap: OhSnapshot) {
        if (!mightAsk(ctx)) return
        val wake = snap.wake ?: return
        val now = System.currentTimeMillis()
        if (dayFmt.format(wake) != today() || now - wake.time > 4 * 3_600_000L || now < wake.time) return
        p(ctx).edit().putBoolean("asked_" + today(), true).apply()
        OhReminders.ensureChannel(ctx)
        val open = Intent(ctx, ControlCenterv2::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ControlCenterv2.EXTRA_OPEN_TAB, "today")
            .putExtra(OhFastAlerts.EXTRA_ACTION, "sleep_rate")
        val pi = PendingIntent.getActivity(ctx, 9700, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = (if (snap.sleepMin > 0) "Klockan mätte ${hm(snap.sleepMin)} sömn. " else "") +
            "Hur sov du och hur känner du dig? Ge natten ett betyg 1–10."
        val n = NotificationCompat.Builder(ctx, OhReminders.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("☀️ God morgon! Hur sov du?")
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(pi).build()
        try { NotificationManagerCompat.from(ctx).notify(9700, n) } catch (_: SecurityException) { }
    }

    // ───────────────────────────── UI

    /** Rating dialog: 1–10 plus optional tags. */
    fun rateDialog(ctx: Context, snap: OhSnapshot, preset: Int?, onSaved: () -> Unit) {
        var rating = preset
        val tags = LinkedHashSet<String>()
        val v = Oh.vbox(ctx, 12).apply { val pd = Oh.dp(ctx, 20); setPadding(pd, Oh.dp(ctx, 12), pd, 0) }
        v.addView(Oh.big(ctx, "Hur sov du i natt?", 20f))
        v.addView(Oh.label(ctx, "1 = jättedåligt, helt slut · 10 = perfekt natt, totalt utvilad", 12f))
        val nums = Oh.vbox(ctx, 6)
        val hint = Oh.label(ctx, "", 13f, Oh.text(ctx))
        fun drawNums() {
            nums.removeAllViews()
            (1..10).chunked(5).forEach { row ->
                nums.addView(Oh.hbox(ctx, 6).apply {
                    row.forEach { n ->
                        addView(Oh.pill(ctx, n.toString(), n == rating) { rating = n; drawNums() }.apply { setPadding(0, 0, 0, 0) },
                            Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }, Oh.lp())
            }
            hint.text = when (rating) {
                null -> ""
                in 1..2 -> "Usel natt 😩"
                in 3..4 -> "Dålig natt"
                in 5..6 -> "Okej natt"
                in 7..8 -> "Bra natt"
                else -> "Toppenatt! 🌟"
            }
        }
        drawNums()
        v.addView(nums, Oh.lp()); v.addView(hint)
        if (snap.sleepMin > 0) {
            v.addView(Oh.label(ctx, "Klockan: ${hm(snap.sleepMin)}" + (snap.sleepScore?.let { " · sömnpoäng $it" } ?: ""), 12f))
        }
        v.addView(Oh.label(ctx, "Hur känner du dig? (valfritt)", 13f, Oh.text(ctx), Oh.medium))
        val tagBox = Oh.vbox(ctx, 6)
        fun drawTags() {
            tagBox.removeAllViews()
            TAGS.chunked(2).forEach { row ->
                tagBox.addView(Oh.hbox(ctx, 6).apply {
                    row.forEach { t ->
                        addView(Oh.pill(ctx, t, t in tags) { if (!tags.add(t)) tags.remove(t); drawTags() }.apply {
                            textSize = 13f; maxLines = 1
                        }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }, Oh.lp())
            }
        }
        drawTags()
        v.addView(tagBox, Oh.lp())
        AlertDialog.Builder(ctx)
            .setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton("Spara") { _, _ ->
                val r = rating ?: return@setPositiveButton
                save(ctx, r, tags.toList(), snap); onSaved()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** The Idag card: ask today's rating, or compare feeling vs watch. */
    fun card(ctx: Context, snap: OhSnapshot, onChange: () -> Unit): View {
        val list = all(ctx)
        val card = Oh.card(ctx, padDp = 14, gapDp = 10)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (!ratedToday(ctx) && h >= 4) {
            card.addView(Oh.label(ctx, "😴 HUR SOV DU I NATT?", 11f, Oh.dim(ctx), Oh.medium))
            card.addView(Oh.label(ctx, "Ge natten ett betyg och jämför med vad klockan mätte.", 13f))
            (1..10).chunked(5).forEach { row ->
                card.addView(Oh.hbox(ctx, 6).apply {
                    row.forEach { n ->
                        addView(Oh.pill(ctx, n.toString(), false) { rateDialog(ctx, snap, n, onChange) }.apply { setPadding(0, 0, 0, 0) },
                            Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }, Oh.lp())
            }
        }
        val rated = list.filter { it.watchScore != null }.takeLast(14)
        if (list.isNotEmpty()) {
            card.addView(Oh.label(ctx, "KÄNSLA VS KLOCKA", 11f, Oh.dim(ctx), Oh.medium))
            list.lastOrNull { it.day == today() }?.let { t ->
                card.addView(Oh.label(ctx, "I natt: du ${t.rating}/10" + (t.watchScore?.let { " · klockan $it/100" } ?: ""), 15f, Oh.text(ctx), Oh.medium))
            }
            for (r in list.takeLast(7)) card.addView(compareRow(ctx, r))
            summary(rated)?.let { card.addView(Oh.label(ctx, it, 13f, Oh.text(ctx))) }
            card.addView(Oh.hbox(ctx, 12).apply {
                addView(legend(ctx, Oh.VOID_CYAN, "Du"))
                addView(legend(ctx, Oh.VOID_PURPLE, "Klockan"))
            })
            if (list.size > 7) card.addView(Oh.pill(ctx, "Visa alla nätter", false) { history(ctx) })
        }
        card.addView(Oh.hbox(ctx, 8).apply {
            addView(Oh.label(ctx, "Fråga mig när jag vaknar", 13f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val on = askEnabled(ctx)
            addView(Oh.pill(ctx, if (on) "På" else "Av", on) { setAskEnabled(ctx, !on); onChange() }.apply { minWidth = Oh.dp(ctx, 56) })
        })
        return card
    }

    private fun legend(ctx: Context, c: Int, s: String) = Oh.hbox(ctx, 6).apply {
        addView(OhSegBar(ctx).apply { progress(1f, c) }, LinearLayout.LayoutParams(Oh.dp(ctx, 14), Oh.dp(ctx, 6)))
        addView(Oh.label(ctx, s, 11f))
    }

    private fun compareRow(ctx: Context, r: SleepRating): View = Oh.hbox(ctx, 8).apply {
        val d = dayFmt.parse(r.day) ?: Date()
        addView(Oh.label(ctx, SimpleDateFormat("EEE d/M", Locale.getDefault()).format(d), 12f).apply { minWidth = Oh.dp(ctx, 64) })
        addView(Oh.vbox(ctx, 3).apply {
            addView(OhSegBar(ctx).apply { progress(r.rating / 10f, Oh.VOID_CYAN) }, Oh.lp(h = Oh.dp(ctx, 6)))
            addView(OhSegBar(ctx).apply { progress((r.watchScore ?: 0) / 100f, Oh.VOID_PURPLE) }, Oh.lp(h = Oh.dp(ctx, 6)))
        }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(Oh.label(ctx, "${r.rating} · ${r.watchScore?.toString() ?: "–"}", 12f, Oh.text(ctx), Oh.mono).apply { minWidth = Oh.dp(ctx, 52) })
    }

    /** One sentence on how well your feeling and the watch agree. */
    fun summary(rated: List<SleepRating>): String? {
        if (rated.size < 3) return if (rated.isEmpty()) null else "Betygsätt några nätter till så ser du om du och klockan är överens."
        val diffs = rated.map { it.watchScore!! - it.rating * 10 }
        val agree = diffs.count { abs(it) <= 15 }
        val avg = diffs.average().roundToInt()
        val dir = when {
            avg > 8 -> "Klockan tycker oftast att du sovit bättre än du själv känner (i snitt +$avg)."
            avg < -8 -> "Du känner dig oftast mer utvilad än klockan tror (i snitt ${-avg} poäng mer)."
            else -> "I snitt ligger ni nära varandra."
        }
        return "Överens $agree av ${rated.size} nätter. $dir"
    }

    private fun history(ctx: Context) {
        val v = Oh.vbox(ctx, 8).apply { val pd = Oh.dp(ctx, 20); setPadding(pd, Oh.dp(ctx, 12), pd, 0) }
        for (r in all(ctx).reversed()) {
            v.addView(compareRow(ctx, r))
            val extra = listOfNotNull(if (r.sleepMin > 0) hm(r.sleepMin) else null,
                if (r.deepMin > 0) "djup ${hm(r.deepMin)}" else null, r.tags.joinToString(" ").ifBlank { null })
            if (extra.isNotEmpty()) v.addView(Oh.label(ctx, extra.joinToString(" · "), 11f).apply { setPadding(Oh.dp(ctx, 72), 0, 0, 0) })
        }
        AlertDialog.Builder(ctx).setTitle("Känsla vs klocka")
            .setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    /** Listen for synced data for the whole app lifetime, to ask right after waking up. */
    @JvmStatic
    fun registerSyncListener(app: Context) {
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(app).registerReceiver(
            object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    if (mightAsk(app)) OhData.load(app) { snap -> maybePrompt(app, snap) }
                    OhWidget.refresh(app)
                }
            }, android.content.IntentFilter(nodomain.freeyourgadget.gadgetbridge.GBApplication.ACTION_NEW_DATA))
    }
}
