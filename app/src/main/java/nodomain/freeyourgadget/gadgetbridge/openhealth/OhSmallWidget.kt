package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import nodomain.freeyourgadget.gadgetbridge.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Small 2×1 widgets the user can pick between on the home screen. */
abstract class OhSmallWidget(private val kind: String) : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        OhData.load(ctx) { snap ->
            try { render(ctx, mgr, ids, kind, snap) } finally { pending.finish() }
        }
    }

    companion object {
        val KINDS: List<Pair<Class<*>, String>> = listOf(
            OhWidgetFast::class.java to "fast",
            OhWidgetWater::class.java to "water",
            OhWidgetSleep::class.java to "sleep",
            OhWidgetSteps::class.java to "steps",
            OhWidgetDagsform::class.java to "dagsform",
            OhWidgetBody::class.java to "body",
        )

        private fun pct(v: Number, goal: Number): Int =
            if (goal.toDouble() <= 0) 0 else (100 * v.toDouble() / goal.toDouble()).roundToInt().coerceIn(0, 100)

        private fun hm(min: Int) = if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
        private fun num(v: Int) = String.format(Locale.getDefault(), "%,d", v).replace(',', ' ').replace(' ', ' ')

        fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray, kind: String, snap: OhSnapshot) {
            val rv = RemoteViews(ctx.packageName, R.layout.oh_widget_small)
            rv.setViewVisibility(R.id.oh_s_btn, View.GONE)
            rv.setViewVisibility(R.id.oh_s_chrono, View.GONE)
            rv.setViewVisibility(R.id.oh_s_value, View.VISIBLE)
            var tab = "fitness"
            var progress: Int? = null
            var center = ""
            when (kind) {
                "fast" -> {
                    tab = "fasta"
                    val f = FastaStore(ctx)
                    val m = f.mode
                    rv.setTextViewText(R.id.oh_s_label, "FASTA · ${m.short}".uppercase())
                    if (f.isRunning) {
                        val goalMs = f.goalHours * 3_600_000L
                        progress = pct(f.elapsedMs, goalMs)
                        center = "$progress%"
                        rv.setViewVisibility(R.id.oh_s_value, View.GONE)
                        rv.setViewVisibility(R.id.oh_s_chrono, View.VISIBLE)
                        rv.setChronometer(R.id.oh_s_chrono, SystemClock.elapsedRealtime() - f.elapsedMs, null, true)
                        val left = ((goalMs - f.elapsedMs) / 60_000L).toInt()
                        rv.setTextViewText(R.id.oh_s_sub, if (left > 0) "${hm(left)} kvar till ${f.goalHours} h" else "Målet nått 🎉")
                    } else {
                        center = m.emoji
                        rv.setTextViewText(R.id.oh_s_value, "Ingen fasta")
                        rv.setTextViewText(R.id.oh_s_sub, "Tryck för att starta")
                    }
                }
                "water" -> {
                    tab = "fasta"
                    val f = FastaStore(ctx)
                    val ml = f.waterToday(); val goal = f.waterGoalMl
                    progress = pct(ml, goal); center = "💧"
                    rv.setTextViewText(R.id.oh_s_label, "VATTEN")
                    rv.setTextViewText(R.id.oh_s_value, String.format(Locale.getDefault(), "%.1f l", ml / 1000f))
                    rv.setTextViewText(R.id.oh_s_sub, String.format(Locale.getDefault(), "av %.1f l · %d %%", goal / 1000f, pct(ml, goal)))
                    rv.setViewVisibility(R.id.oh_s_btn, View.VISIBLE)
                    rv.setOnClickPendingIntent(R.id.oh_s_btn, PendingIntent.getBroadcast(ctx, 8203,
                        Intent(ctx, OhWidget::class.java).setAction(OhWidget.ACTION_WATER),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                }
                "sleep" -> {
                    tab = "sleep"
                    rv.setTextViewText(R.id.oh_s_label, "SÖMN I NATT")
                    progress = snap.sleepScore
                    center = snap.sleepScore?.toString() ?: "–"
                    if (snap.sleepMin > 0) {
                        rv.setTextViewText(R.id.oh_s_value, hm(snap.sleepMin))
                        rv.setTextViewText(R.id.oh_s_sub, "Djup ${hm(snap.deepMin)} · REM ${hm(snap.remMin)}")
                    } else {
                        rv.setTextViewText(R.id.oh_s_value, "–")
                        rv.setTextViewText(R.id.oh_s_sub, "Ingen sömn synkad än")
                    }
                }
                "steps" -> {
                    rv.setTextViewText(R.id.oh_s_label, "STEG IDAG")
                    progress = pct(snap.steps, snap.stepsGoal); center = "👟"
                    rv.setTextViewText(R.id.oh_s_value, if (snap.hasDevice) num(snap.steps) else "–")
                    rv.setTextViewText(R.id.oh_s_sub, "mål ${num(snap.stepsGoal)} · ${pct(snap.steps, snap.stepsGoal)} %")
                }
                "dagsform" -> {
                    val d = snap.dagsform
                    progress = d; center = d?.toString() ?: "–"
                    rv.setTextViewText(R.id.oh_s_label, "DAGSFORM")
                    rv.setTextViewText(R.id.oh_s_value, if (d != null) "$d / 100" else "–")
                    rv.setTextViewText(R.id.oh_s_sub, when {
                        d == null -> "Synka klockan"
                        d >= 75 -> "Redo för en tuff dag"
                        d >= 50 -> "Helt okej form"
                        d >= 30 -> "Ta det lite lugnt"
                        else -> "Vila och återhämta"
                    })
                }
                "body" -> {
                    tab = "kropp"
                    center = "⚖"
                    rv.setTextViewText(R.id.oh_s_label, "VIKT")
                    val w = snap.weights.sortedBy { it.first }
                    val last = w.lastOrNull()
                    if (last != null) {
                        rv.setTextViewText(R.id.oh_s_value, String.format(Locale.getDefault(), "%.1f kg", last.second))
                        val weekAgo = w.lastOrNull { it.first <= last.first - 6 * 86_400_000L }
                        rv.setTextViewText(R.id.oh_s_sub, if (weekAgo != null) {
                            val diff = last.second - weekAgo.second
                            String.format(Locale.getDefault(), "%s%.1f kg senaste veckan", if (diff < 0) "−" else "+", abs(diff))
                        } else "Väg dig igen om några dagar")
                    } else {
                        rv.setTextViewText(R.id.oh_s_value, "–")
                        rv.setTextViewText(R.id.oh_s_sub, "Ingen vägning än")
                    }
                }
            }
            rv.setImageViewBitmap(R.id.oh_s_ring, OhWidget.ring(ctx, progress, center, 52))
            rv.setOnClickPendingIntent(R.id.oh_s_root, OhWidget.openApp(ctx, tab, 8300 + KINDS.indexOfFirst { it.second == kind }))
            try { mgr.updateAppWidget(ids, rv) } catch (_: Exception) { }
        }
    }
}

class OhWidgetFast : OhSmallWidget("fast")
class OhWidgetWater : OhSmallWidget("water")
class OhWidgetSleep : OhSmallWidget("sleep")
class OhWidgetSteps : OhSmallWidget("steps")
class OhWidgetDagsform : OhSmallWidget("dagsform")
class OhWidgetBody : OhSmallWidget("body")
