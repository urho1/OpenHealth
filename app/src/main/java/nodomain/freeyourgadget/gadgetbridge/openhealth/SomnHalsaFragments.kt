/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.PulseSleepActivity
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.hm
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.lighten
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared base: fixed title, scrolling body, reload on sync. */
abstract class OhTabFragment : Fragment() {
    protected lateinit var body: LinearLayout
    protected lateinit var header: LinearLayout
    protected var snap = OhSnapshot()
    protected var trends = OhTrends()
    abstract val title: String

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { reload() }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        val ctx = requireContext()
        body = Oh.vbox(ctx, 14)
        header = Oh.vbox(ctx, 2)
        header.addView(Oh.big(ctx, title, 26f))
        return Oh.screen(ctx, header, body)
    }

    override fun onResume() {
        super.onResume()
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(receiver, IntentFilter(GBApplication.ACTION_NEW_DATA))
        render(); reload()
    }

    override fun onPause() {
        super.onPause()
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
    }

    protected fun reload() {
        val ctx = context ?: return
        OhData.load(ctx) { s -> if (isAdded) { snap = s; render() } }
        OhTrendData.load(ctx) { t -> if (isAdded) { trends = t; render() } }
    }

    protected fun render() {
        val ctx = context ?: return
        body.removeAllViews()
        build(ctx)
    }

    abstract fun build(ctx: Context)

    protected fun section(ctx: Context, s: String) = Oh.label(ctx, s, 11f, Oh.dim(ctx), Oh.medium)

    protected fun dayLabels(ctx: Context, n: Int): View = Oh.hbox(ctx).apply {
        val starts = trends.dayStarts.takeLast(n)
        if (starts.isEmpty()) return@apply
        val f = SimpleDateFormat("d/M", Locale.getDefault())
        addView(Oh.label(ctx, f.format(Date(starts.first())), 10f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(Oh.label(ctx, "I dag", 10f))
    }

    protected fun trendCard(ctx: Context, label: String, value: String, sub: String, values: List<Int?>, color: Int,
                            goal: Float? = null, chart: String?): View =
        Oh.card(ctx, padDp = 14, gapDp = 6).apply {
            addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, label, 12f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (chart != null) addView(Oh.label(ctx, "›", 18f))
            })
            addView(Oh.big(ctx, value, 24f))
            addView(Oh.label(ctx, sub, 12f))
            if (values.any { it != null }) {
                addView(OhBarsView(ctx).apply { this.color = color; set(values.map { it?.toFloat() }, goal) }, Oh.lp(h = Oh.dp(ctx, 56)))
                addView(dayLabels(ctx, values.size))
            }
            if (chart != null) Oh.clickable(this) { OhTrendData.openChart(ctx, chart) }
        }
}

/** Void OpenHealth "Sömn": last night, your own rating vs the watch, and two weeks of nights. */
class SomnFragment : OhTabFragment() {
    override val title = "Sömn"

    private fun showSyncDiag(ctx: Context) {
        OhSyncDiag.run(ctx) { text ->
            if (!isAdded) return@run
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle("Vad har kommit från klockan?")
                .setMessage(text)
                .setPositiveButton("Hämta nu") { _, _ ->
                    nodomain.freeyourgadget.gadgetbridge.GBApplication.deviceService()
                        .onFetchRecordedData(nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes.TYPE_SYNC)
                }
                .setNegativeButton("Stäng", null)
                .show()
        }
    }

    override fun build(ctx: Context) {
        // Last night
        val card = Oh.card(ctx, padDp = 18, radiusDp = 24, gapDp = 12)
        val row = Oh.hbox(ctx, 16)
        val size = Oh.dp(ctx, 104)
        val box = FrameLayout(ctx)
        box.addView(OhRingView(ctx, 10f).apply { progress = (snap.sleepScore ?: 0) / 100f; gradient = Oh.voidGradient },
            FrameLayout.LayoutParams(size, size))
        box.addView(Oh.vbox(ctx).apply {
            gravity = Gravity.CENTER
            addView(Oh.big(ctx, snap.sleepScore?.toString() ?: "–", 30f).apply { gravity = Gravity.CENTER })
            addView(Oh.label(ctx, "Sömnpoäng", 10f).apply { gravity = Gravity.CENTER })
        }, FrameLayout.LayoutParams(size, size))
        row.addView(box)
        val tf = DateFormat.getTimeFormat(ctx)
        row.addView(Oh.vbox(ctx, 4).apply {
            addView(Oh.label(ctx, "I NATT", 11f, Oh.VOID_CYAN, Oh.medium))
            addView(Oh.big(ctx, if (snap.sleepMin > 0) hm(snap.sleepMin) else "–", 28f))
            if (snap.bedtime != null && snap.wake != null) {
                addView(Oh.label(ctx, tf.format(snap.bedtime!!) + " – " + tf.format(snap.wake!!), 13f))
            }
            val goal = snap.sleepGoalMin
            if (snap.sleepMin > 0 && goal > 0) {
                val diff = snap.sleepMin - goal
                addView(Oh.label(ctx, if (diff >= 0) "Målet ${hm(goal)} nått" else "${hm(-diff)} under målet", 12f,
                    if (diff >= 0) Oh.VOID_CYAN else Oh.orange(ctx)))
            }
        }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        if (snap.sleepMin > 0) {
            val deep = Oh.purple(ctx); val light = lighten(Oh.VOID_BLUE); val rem = Oh.VOID_CYAN; val awake = Oh.orange(ctx)
            card.addView(OhSegBar(ctx).apply {
                set(listOf(snap.deepMin.toFloat() to deep, snap.lightMin.toFloat() to light,
                    snap.remMin.toFloat() to rem, snap.awakeMin.toFloat() to awake))
            }, Oh.lp(h = Oh.dp(ctx, 12)))
            card.addView(Oh.hbox(ctx, 8).apply {
                listOf(Triple("Djup", snap.deepMin, deep), Triple("Lätt", snap.lightMin, light),
                    Triple("REM", snap.remMin, rem), Triple("Vaken", snap.awakeMin, awake)).forEach { (n, m, c) ->
                    addView(Oh.vbox(ctx, 2).apply {
                        addView(Oh.hbox(ctx, 4).apply {
                            addView(OhSegBar(ctx).apply { progress(1f, c) }, LinearLayout.LayoutParams(Oh.dp(ctx, 8), Oh.dp(ctx, 8)))
                            addView(Oh.label(ctx, n, 11f))
                        })
                        addView(Oh.label(ctx, hm(m), 13f, Oh.text(ctx), Oh.mono))
                    }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
            })
        } else {
            card.addView(Oh.label(ctx, "Ingen sömn registrerad i natt än. Synka klockan på morgonen.", 13f))
            card.addView(Oh.button(ctx, "Felsök synken", false) { showSyncDiag(ctx) }, Oh.lp())
        }
        Oh.clickable(card) { startActivity(Intent(ctx, PulseSleepActivity::class.java)) }
        body.addView(card)

        // Own rating vs watch
        body.addView(OhSleep.card(ctx, snap) { render() })

        body.addView(OhInsights.eveningCard(ctx, trends) { render() })
        OhInsights.fastSleepCard(ctx, trends)?.let { body.addView(it) }
        body.addView(OhInsights.bedCard(ctx, snap.sleepGoalMin) { render() })
        body.addView(OhWatchBattery.card(ctx) { render() })

        // Two weeks
        val nights = trends.sleepMin.takeLast(14)
        val avg = nights.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        body.addView(trendCard(ctx, "SÖMN 14 NÄTTER", avg?.let { hm(it) } ?: "–", "i snitt per natt · streck = ditt mål",
            nights.map { it.takeIf { m -> m > 0 } }, Oh.VOID_BLUE, snap.sleepGoalMin.toFloat(), "sleep"))
        val sc = trends.sleepScore.takeLast(14)
        if (sc.any { it != null }) {
            body.addView(trendCard(ctx, "SÖMNPOÄNG", trends.avg(sc, 14)?.toString() ?: "–", "snitt senaste två veckorna",
                sc, Oh.VOID_PURPLE, null, "sleep"))
        }
        body.addView(trendCard(ctx, "HRV UNDER NATTEN", snap.hrv?.let { "$it ms" } ?: "–",
            (trends.avg(trends.hrv)?.let { "7-dagarssnitt $it ms" } ?: "Ingen HRV ännu"), trends.hrv.takeLast(14), Oh.VOID_CYAN, null, "hrvstatus"))

        body.addView(Oh.button(ctx, "Visa detaljerade sömndiagram", false) { startActivity(Intent(ctx, PulseSleepActivity::class.java)) }, Oh.lp())
    }
}

/** Void OpenHealth "Hälsa": Body Battery, resting HR, HRV, stress, SpO₂ and breathing, with trends. */
class HalsaFragment : OhTabFragment() {
    override val title = "Hälsa"

    override fun build(ctx: Context) {
        // Body Battery
        val card = Oh.card(ctx, padDp = 18, radiusDp = 24, gapDp = 10)
        val row = Oh.hbox(ctx, 16)
        val size = Oh.dp(ctx, 96)
        val box = FrameLayout(ctx)
        box.addView(OhRingView(ctx, 10f).apply { progress = (snap.bodyEnergy ?: 0) / 100f; gradient = Oh.voidGradient },
            FrameLayout.LayoutParams(size, size))
        box.addView(Oh.big(ctx, snap.bodyEnergy?.toString() ?: "–", 28f).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(size, size))
        row.addView(box)
        row.addView(Oh.vbox(ctx, 4).apply {
            addView(Oh.label(ctx, "ENERGI (BODY BATTERY)", 11f, Oh.VOID_CYAN, Oh.medium))
            val e = snap.bodyEnergy
            addView(Oh.label(ctx, when {
                e == null -> "Ingen data i dag än."
                e >= 70 -> "Mycket energi kvar. Bra läge för träning."
                e >= 40 -> "Lagom med energi. Lyssna på kroppen."
                else -> "Låg energi. Vila och återhämtning ger mest nu."
            }, 13f, Oh.text(ctx)))
        }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        if (trends.energyToday.size >= 2) {
            card.addView(OhSparkView(ctx).apply { set(trends.energyToday); color = Oh.VOID_CYAN; showDot = true }, Oh.lp(h = Oh.dp(ctx, 70)))
            card.addView(Oh.label(ctx, "Energi under dagen", 11f))
        }
        Oh.clickable(card) { OhTrendData.openChart(ctx, "bodyenergy") }
        body.addView(card)

        body.addView(trendCard(ctx, "VILOPULS", snap.restingHr?.let { "$it bpm" } ?: "–",
            trends.avg(trends.restingHr)?.let { "7-dagarssnitt $it bpm · lägre är oftast bättre" } ?: "Ingen vilopuls ännu",
            trends.restingHr.takeLast(30), Oh.red(ctx), null, "heartrate"))

        val h = snap.hrv; val base = snap.hrvBaseline
        body.addView(trendCard(ctx, "HRV", h?.let { "$it ms" } ?: "–",
            when {
                h == null || base == null -> "Mäts under natten"
                h >= base -> "Över ditt snitt ($base ms): kroppen har återhämtat sig"
                else -> "Under ditt snitt ($base ms): ta det lite lugnare"
            }, trends.hrv.takeLast(30), Oh.VOID_CYAN, null, "hrvstatus"))

        val stressCard = Oh.card(ctx, padDp = 14, gapDp = 6).apply {
            addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, "STRESS", 12f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, "›", 18f))
            })
            val s = snap.stress
            addView(Oh.big(ctx, s?.toString() ?: "–", 24f))
            addView(Oh.label(ctx, when {
                s == null -> "Ingen stressmätning i dag"
                s <= 25 -> "Vila"
                s <= 50 -> "Låg stress"
                s <= 75 -> "Medel"
                else -> "Hög stress. Prova en andningsövning."
            } + (trends.avg(trends.stress)?.let { " · 7-dagarssnitt $it" } ?: ""), 12f))
            if (trends.stressToday.size >= 2) {
                addView(OhSparkView(ctx).apply { set(trends.stressToday); color = Oh.orange(ctx) }, Oh.lp(h = Oh.dp(ctx, 56)))
                addView(Oh.label(ctx, "Stress under dagen", 11f))
            }
            Oh.clickable(this) { OhTrendData.openChart(ctx, "stress") }
        }
        body.addView(stressCard)

        body.addView(OhInsights.stressCard(ctx, snap.stress) { render() })

        body.addView(Oh.hbox(ctx, 10).apply {
            addView(Oh.card(ctx, padDp = 14, gapDp = 4).apply {
                addView(Oh.label(ctx, "SpO₂", 12f))
                addView(Oh.big(ctx, snap.spo2?.let { "$it %" } ?: "–", 22f))
                addView(Oh.label(ctx, "Syremättnad", 11f))
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.card(ctx, padDp = 14, gapDp = 4).apply {
                addView(Oh.label(ctx, "Andning", 12f))
                addView(Oh.big(ctx, snap.respiration?.let { "$it/min" } ?: "–", 22f))
                addView(Oh.label(ctx, "Andetag per minut", 11f))
                Oh.clickable(this) { OhTrendData.openChart(ctx, "respiratoryrate") }
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, Oh.lp())

        body.addView(Oh.label(ctx, "Tryck på ett kort för detaljerade diagram. Värdena kommer från klockan och är inte medicinska mätningar.", 11f))
    }
}
