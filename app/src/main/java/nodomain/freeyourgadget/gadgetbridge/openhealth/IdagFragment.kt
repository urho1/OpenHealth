/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.fragment.app.Fragment
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.activities.PulseSleepActivity
import nodomain.freeyourgadget.gadgetbridge.activities.PulseWorkoutsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ActivityChartsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** OpenHealth "Idag": Dagsform plus the day's most useful numbers in one place. */
class IdagFragment : Fragment() {
    private lateinit var content: LinearLayout
    private var snap = OhSnapshot()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { reload() }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        val ctx = requireContext()
        content = Oh.vbox(ctx, 14).apply {
            val p = Oh.dp(ctx, 20)
            setPadding(p, Oh.dp(ctx, 12), p, Oh.dp(ctx, 28))
        }
        return ScrollView(ctx).apply {
            setBackgroundColor(Oh.bg(ctx))
            isFillViewport = true
            addView(content)
        }
    }

    override fun onResume() {
        super.onResume()
        LocalBroadcastManager.getInstance(requireContext())
            .registerReceiver(receiver, IntentFilter(GBApplication.ACTION_NEW_DATA))
        render()
        reload()
    }

    override fun onPause() {
        super.onPause()
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
    }

    private fun reload() {
        OhData.load(requireContext()) { s ->
            if (!isAdded) return@load
            snap = s
            render()
        }
    }

    private fun openTab(i: Int) { (activity as? ControlCenterv2)?.openTab(i) }

    private fun openChart(tab: String, title: Int) {
        val devices = GBApplication.app().deviceManager.devices
        if (devices.isEmpty()) return
        startActivity(Intent(requireContext(), ActivityChartsActivity::class.java).apply {
            putExtra(nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.EXTRA_DEVICE, devices[0])
            putExtra(ActivityChartsActivity.EXTRA_SINGLE_FRAGMENT_NAME, tab)
            putExtra(ActivityChartsActivity.EXTRA_ACTIONBAR_TITLE, title)
        })
    }

    private fun render() {
        val ctx = context ?: return
        content.removeAllViews()

        // Header
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greet = when {
            hour < 5 -> R.string.oh_greet_night
            hour < 10 -> R.string.oh_greet_morning
            hour < 18 -> R.string.oh_greet_day
            else -> R.string.oh_greet_evening
        }
        val date = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(Date())
            .replaceFirstChar { it.titlecase(Locale.getDefault()) }
        content.addView(Oh.vbox(ctx, 2).apply {
            addView(Oh.label(ctx, date, 13f))
            addView(Oh.big(ctx, getString(greet), 26f))
        })

        if (!snap.hasDevice) {
            content.addView(Oh.card(ctx, gapDp = 10).apply {
                addView(Oh.label(ctx, getString(R.string.oh_no_device_title), 17f, Oh.text(ctx), Oh.heading))
                addView(Oh.label(ctx, getString(R.string.oh_no_device_body), 14f))
                addView(Oh.button(ctx, getString(R.string.oh_no_device_button), true) {
                    startActivity(Intent(ctx, DiscoveryActivityV2::class.java))
                })
            })
        }

        content.addView(dagsformCard(ctx))

        // 2×2 cards
        val grid = GridLayout(ctx).apply { columnCount = 2 }
        val gap = Oh.dp(ctx, 6)
        listOf(fastaTile(ctx), weightTile(ctx), sleepTile(ctx), pulseTile(ctx)).forEachIndexed { i, v ->
            grid.addView(v, GridLayout.LayoutParams(
                GridLayout.spec(i / 2, 1f), GridLayout.spec(i % 2, 1f)).apply {
                width = 0
                setMargins(if (i % 2 == 0) 0 else gap, if (i < 2) 0 else gap * 2, if (i % 2 == 0) gap else 0, 0)
            })
        }
        content.addView(grid)

        content.addView(activityCard(ctx))

        content.addView(Oh.card(ctx, padDp = 14).apply {
            addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, getString(R.string.oh_workouts), 15f, Oh.text(ctx), Oh.medium), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, "›", 20f))
            })
            Oh.clickable(this) { startActivity(Intent(ctx, PulseWorkoutsActivity::class.java)) }
        })
    }

    private fun dagsformCard(ctx: Context): View {
        val score = snap.dagsform
        val card = Oh.card(ctx, padDp = 18, radiusDp = 24, gapDp = 0)
        val row = Oh.hbox(ctx, 16)
        val ringBox = FrameLayout(ctx)
        val ring = OhRingView(ctx, 11f).apply { progress = (score ?: 0) / 100f }
        ringBox.addView(ring, FrameLayout.LayoutParams(Oh.dp(ctx, 112), Oh.dp(ctx, 112)))
        ringBox.addView(Oh.vbox(ctx).apply {
            gravity = Gravity.CENTER
            addView(Oh.big(ctx, score?.toString() ?: "–", 34f).apply { gravity = Gravity.CENTER })
            addView(Oh.label(ctx, getString(R.string.oh_dagsform), 11f).apply { gravity = Gravity.CENTER })
        }, FrameLayout.LayoutParams(Oh.dp(ctx, 112), Oh.dp(ctx, 112)).apply { gravity = Gravity.CENTER })
        row.addView(ringBox)

        val (title, body) = when {
            score == null -> getString(R.string.oh_form_none_title) to getString(R.string.oh_form_none_body)
            score >= 75 -> getString(R.string.oh_form_high_title) to explain()
            score >= 50 -> getString(R.string.oh_form_mid_title) to explain()
            else -> getString(R.string.oh_form_low_title) to explain()
        }
        row.addView(Oh.vbox(ctx, 6).apply {
            addView(Oh.label(ctx, title, 17f, Oh.text(ctx), Oh.heading))
            addView(Oh.label(ctx, body, 13f))
            addView(Oh.hbox(ctx, 12).apply {
                addView(mini(ctx, getString(R.string.oh_energy), snap.bodyEnergy?.toString()))
                addView(mini(ctx, getString(R.string.oh_sleep), snap.sleepScore?.toString()))
                addView(mini(ctx, "HRV", snap.hrv?.let { "$it ms" }))
            })
        }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        return card
    }

    private fun mini(ctx: Context, label: String, value: String?) =
        Oh.label(ctx, "$label ${value ?: "–"}", 12f)

    private fun explain(): String {
        val parts = ArrayList<String>()
        if (snap.sleepMin > 0) parts += getString(R.string.oh_explain_sleep, hm(snap.sleepMin))
        val h = snap.hrv; val b = snap.hrvBaseline
        if (h != null && b != null) {
            parts += getString(if (h >= b) R.string.oh_explain_hrv_up else R.string.oh_explain_hrv_down)
        }
        val fasta = FastaStore(requireContext())
        if (fasta.isRunning) {
            val hours = ((System.currentTimeMillis() - fasta.start) / 3600_000L).toInt()
            parts += if (fasta.mode.isDiet) getString(R.string.oh_explain_diet, fastName(fasta.mode))
                     else getString(R.string.oh_explain_fast, hours)
        }
        return if (parts.isEmpty()) getString(R.string.oh_form_none_body) else parts.joinToString(" ")
    }

    private fun tile(ctx: Context, label: String, value: String, extra: View?, footer: String, onClick: () -> Unit): View =
        Oh.card(ctx, padDp = 14, gapDp = 6).apply {
            addView(Oh.label(ctx, label, 12f))
            addView(Oh.big(ctx, value, 24f).apply { maxLines = 1 })
            if (extra != null) addView(extra, Oh.lp(h = Oh.dp(ctx, 10)))
            addView(Oh.label(ctx, footer, 12f).apply { maxLines = 2 })
            Oh.clickable(this, onClick)
        }

    private fun fastaTile(ctx: Context): View {
        val f = FastaStore(ctx)
        if (!f.isRunning) {
            return tile(ctx, getString(R.string.oh_tab_fasta), getString(R.string.oh_fast_none_short), null,
                getString(R.string.oh_fast_start_hint)) { openTab(4) }
        }
        val elapsed = System.currentTimeMillis() - f.start
        return if (f.mode.isDiet) {
            val day = (elapsed / 86_400_000L).toInt() + 1
            tile(ctx, fastName(f.mode), getString(R.string.oh_day_n, day),
                OhSegBar(ctx).apply { progress(day / f.mode.goalDays.toFloat(), Oh.orange(ctx)) },
                getString(R.string.oh_goal_days, f.mode.goalDays)) { openTab(4) }
        } else {
            val goal = f.mode.goalHours * 3600_000L
            val left = goal - elapsed
            tile(ctx, getString(R.string.oh_tab_fasta) + " · " + fastName(f.mode), clock(elapsed),
                OhSegBar(ctx).apply { progress(elapsed / goal.toFloat(), Oh.orange(ctx)) },
                if (left > 0) getString(R.string.oh_left, hm((left / 60_000L).toInt())) else getString(R.string.oh_goal_reached)
            ) { openTab(4) }
        }
    }

    private fun weightTile(ctx: Context): View {
        val w = snap.latestWeight
        val spark = if (snap.weights.size >= 2) OhSparkView(ctx).apply {
            set(snap.weights.takeLast(30).map { it.second })
        } else null
        return tile(ctx, getString(R.string.oh_weight),
            w?.let { String.format(Locale.getDefault(), "%.1f kg", it.second) } ?: "–",
            spark,
            snap.bmi?.let { String.format(Locale.getDefault(), "BMI %.1f", it) } ?: getString(R.string.oh_weight_add_hint)
        ) { openTab(3) }
    }

    private fun sleepTile(ctx: Context): View {
        val bar = if (snap.sleepMin > 0) OhSegBar(ctx).apply {
            set(listOf(snap.deepMin.toFloat() to Oh.col(ctx, R.color.pulse_purple),
                snap.lightMin.toFloat() to lighten(Oh.col(ctx, R.color.pulse_purple)),
                snap.remMin.toFloat() to Oh.col(ctx, R.color.accent_violet),
                snap.awakeMin.toFloat() to Oh.dim(ctx)))
        } else null
        return tile(ctx, getString(R.string.oh_sleep),
            if (snap.sleepMin > 0) hm(snap.sleepMin) else "–", bar,
            if (snap.sleepMin > 0) getString(R.string.oh_sleep_footer, hm(snap.deepMin), hm(snap.remMin))
            else getString(R.string.oh_no_data)
        ) { startActivity(Intent(ctx, PulseSleepActivity::class.java)) }
    }

    private fun pulseTile(ctx: Context): View {
        val footer = listOfNotNull(
            snap.stress?.let { getString(R.string.oh_stress_n, it) },
            snap.spo2?.let { "SpO₂ $it %" }
        ).joinToString(" · ").ifEmpty { getString(R.string.oh_no_data) }
        return tile(ctx, getString(R.string.oh_resting_hr),
            snap.restingHr?.let { "$it bpm" } ?: "–", null, footer
        ) { openChart("heartrate", R.string.menuitem_hr) }
    }

    private fun activityCard(ctx: Context): View {
        val f = FastaStore(ctx)
        val card = Oh.card(ctx, padDp = 14, gapDp = 10)
        card.addView(Oh.label(ctx, getString(R.string.oh_activity_today), 12f))
        val row = Oh.hbox(ctx, 10)
        fun col(value: String, label: String, frac: Float, color: Int) = Oh.vbox(ctx, 4).apply {
            addView(Oh.big(ctx, value, 18f))
            addView(Oh.label(ctx, label, 11f))
            addView(OhSegBar(ctx).apply { progress(frac, color) }, Oh.lp(h = Oh.dp(ctx, 5)))
        }
        val nf = java.text.NumberFormat.getIntegerInstance()
        row.addView(col(nf.format(snap.steps), getString(R.string.oh_steps_of, nf.format(snap.stepsGoal)),
            snap.steps / snap.stepsGoal.coerceAtLeast(1).toFloat(), Oh.accent(ctx)), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val im = snap.intensityToday
        row.addView(col(im?.toString() ?: "–", getString(R.string.oh_intensity_min),
            (im ?: 0) / 30f, Oh.orange(ctx)), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(col(liters(f.waterToday()), getString(R.string.oh_water_of, liters(f.waterGoalMl)),
            f.waterToday() / f.waterGoalMl.coerceAtLeast(1).toFloat(), Oh.blue(ctx)), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        Oh.clickable(card) { openChart("stepsweek", R.string.steps) }
        return card
    }

    private fun fastName(m: FastMode) = OhText.fastName(requireContext(), m)

    companion object {
        fun hm(min: Int): String = if (min >= 60) "${min / 60} h ${min % 60}" else "$min min"
        fun clock(ms: Long): String {
            val m = ms / 60_000L
            return String.format(Locale.ROOT, "%d:%02d", m / 60, m % 60)
        }
        fun liters(ml: Int): String = String.format(Locale.getDefault(), "%.1f l", ml / 1000f)
        fun lighten(c: Int): Int {
            val r = (android.graphics.Color.red(c) + 255) / 2
            val g = (android.graphics.Color.green(c) + 255) / 2
            val b = (android.graphics.Color.blue(c) + 255) / 2
            return android.graphics.Color.rgb(r, g, b)
        }
    }
}

object OhText {
    fun fastName(ctx: Context, m: FastMode): String = ctx.getString(when (m) {
        FastMode.F16_8 -> R.string.oh_mode_16_8
        FastMode.F18_6 -> R.string.oh_mode_18_6
        FastMode.F20_4 -> R.string.oh_mode_20_4
        FastMode.OMAD -> R.string.oh_mode_omad
        FastMode.WATER -> R.string.oh_mode_water
        FastMode.LCHF -> R.string.oh_mode_lchf
        FastMode.EGG -> R.string.oh_mode_egg
    })
}
