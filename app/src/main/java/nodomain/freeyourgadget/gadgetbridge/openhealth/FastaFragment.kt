/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.TimePickerDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.clock
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.hm
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.liters
import java.util.Calendar
import java.util.Date

/** OpenHealth "Fasta": VOID's fasting methods, timer, phases, water and electrolytes. */
class FastaFragment : Fragment() {
    private lateinit var content: LinearLayout
    private lateinit var store: FastaStore
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 30_000L) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        val ctx = requireContext()
        store = FastaStore(ctx)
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

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }

    private fun render() {
        val ctx = context ?: return
        content.removeAllViews()
        content.addView(Oh.big(ctx, getString(R.string.oh_tab_fasta), 26f))

        // Method chips
        val chips = Oh.hbox(ctx, 8)
        for (m in FastMode.entries) {
            chips.addView(Oh.pill(ctx, OhText.fastName(ctx, m), m == store.mode) {
                store.mode = m; render()
            })
        }
        content.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })

        content.addView(timerCard(ctx))
        if (store.isRunning && !store.mode.isDiet) content.addView(phaseCard(ctx))
        content.addView(drinkRow(ctx))
        historyCard(ctx)?.let { content.addView(it) }
        content.addView(Oh.label(ctx, getString(R.string.oh_fast_disclaimer), 11f))
    }

    private fun timerCard(ctx: Context): View {
        val m = store.mode
        val card = Oh.card(ctx, padDp = 20, radiusDp = 24, gapDp = 14).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val elapsed = if (store.isRunning) System.currentTimeMillis() - store.start else 0L
        val (progress, big, sub) = if (m.isDiet) {
            val day = if (store.isRunning) (elapsed / 86_400_000L).toInt() + 1 else 0
            Triple(day / m.goalDays.toFloat(), if (store.isRunning) getString(R.string.oh_day_n, day) else "–",
                getString(R.string.oh_goal_days, m.goalDays))
        } else {
            val goal = m.goalHours * 3600_000L
            Triple(elapsed / goal.toFloat(), if (store.isRunning) clock(elapsed) else "0:00",
                getString(R.string.oh_goal_hours, m.goalHours))
        }
        val box = FrameLayout(ctx)
        val size = Oh.dp(ctx, 200)
        box.addView(OhRingView(ctx, 14f).apply { this.progress = progress; color = Oh.orange(ctx) },
            FrameLayout.LayoutParams(size, size))
        box.addView(Oh.vbox(ctx, 4).apply {
            gravity = Gravity.CENTER
            addView(Oh.label(ctx, if (store.isRunning) getString(R.string.oh_fast_running, OhText.fastName(ctx, m))
                                  else getString(R.string.oh_fast_none), 12f).apply { gravity = Gravity.CENTER })
            addView(Oh.big(ctx, big, 42f).apply { gravity = Gravity.CENTER })
            addView(Oh.label(ctx, sub, 13f).apply { gravity = Gravity.CENTER })
        }, FrameLayout.LayoutParams(size, size))
        card.addView(box, LinearLayout.LayoutParams(size, size))

        val buttons = Oh.hbox(ctx, 10)
        if (store.isRunning) {
            buttons.addView(Oh.button(ctx, getString(R.string.oh_fast_change_start), false) { pickStart(ctx) },
                Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            buttons.addView(Oh.button(ctx, getString(R.string.oh_fast_end), true, Oh.orange(ctx)) { confirmEnd(ctx) },
                Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            buttons.addView(Oh.button(ctx, getString(R.string.oh_fast_started_earlier), false) { pickStart(ctx) },
                Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            buttons.addView(Oh.button(ctx, getString(R.string.oh_fast_start_now), true, Oh.orange(ctx)) {
                store.begin(); render()
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(buttons, Oh.lp())
        return card
    }

    /** Pick a start time today; a time later than now means yesterday. */
    private fun pickStart(ctx: Context) {
        val cal = Calendar.getInstance()
        if (store.isRunning) cal.timeInMillis = store.start
        TimePickerDialog(ctx, { _, h, min ->
            val c = Calendar.getInstance()
            c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, min)
            c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            if (c.timeInMillis > System.currentTimeMillis()) c.add(Calendar.DAY_OF_MONTH, -1)
            store.begin(c.timeInMillis)
            render()
        }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), DateFormat.is24HourFormat(ctx)).show()
    }

    private fun confirmEnd(ctx: Context) {
        val dur = System.currentTimeMillis() - store.start
        AlertDialog.Builder(ctx)
            .setTitle(R.string.oh_fast_end)
            .setMessage(getString(R.string.oh_fast_end_msg, hm((dur / 60_000L).toInt())))
            .setPositiveButton(R.string.oh_fast_end) { _, _ -> store.finish(); render() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun phaseCard(ctx: Context): View {
        val hours = (System.currentTimeMillis() - store.start) / 3600_000f
        val phases = listOf(
            0 to R.string.oh_phase_0, 4 to R.string.oh_phase_4, 8 to R.string.oh_phase_8,
            12 to R.string.oh_phase_12, 16 to R.string.oh_phase_16, 18 to R.string.oh_phase_18,
            24 to R.string.oh_phase_24,
        )
        val current = phases.indexOfLast { hours >= it.first }.coerceAtLeast(0)
        val card = Oh.card(ctx, padDp = 14, gapDp = 10)
        card.addView(Oh.label(ctx, getString(R.string.oh_body_now), 12f))
        val from = (current - 1).coerceAtLeast(0)
        val to = (current + 1).coerceAtMost(phases.size - 1)
        for (i in from..to) {
            val (h, res) = phases[i]
            val color = when {
                i < current -> Oh.accent(ctx)
                i == current -> Oh.orange(ctx)
                else -> Oh.cardAlt(ctx)
            }
            card.addView(Oh.hbox(ctx, 10).apply {
                addView(OhSegBar(ctx).apply { progress(1f, color) }, LinearLayout.LayoutParams(Oh.dp(ctx, 10), Oh.dp(ctx, 10)))
                addView(Oh.label(ctx, "$h h · " + getString(res), 13f,
                    if (i == current) Oh.text(ctx) else Oh.dim(ctx)))
            })
        }
        return card
    }

    private fun drinkRow(ctx: Context): View {
        val row = Oh.hbox(ctx, 10)
        val water = Oh.card(ctx, padDp = 12, radiusDp = 18, gapDp = 6).apply {
            addView(Oh.label(ctx, getString(R.string.oh_water), 11f))
            addView(Oh.big(ctx, liters(store.waterToday()) + " / " + liters(store.waterGoalMl), 18f))
            addView(Oh.pill(ctx, "+ 250 ml", false) { store.addWater(250); render() }.apply {
                setOnLongClickListener { store.addWater(-250); render(); true }
                contentDescription = getString(R.string.oh_water_add_desc)
            })
        }
        row.addView(water, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val el = Oh.card(ctx, padDp = 12, radiusDp = 18, gapDp = 6).apply {
            addView(Oh.label(ctx, getString(R.string.oh_electrolytes), 11f))
            val names = listOf("salt" to R.string.oh_el_salt, "kalium" to R.string.oh_el_potassium, "magnesium" to R.string.oh_el_magnesium)
            for ((key, res) in names) {
                val on = store.electrolyte(key)
                addView(Oh.pill(ctx, (if (on) "✓ " else "") + getString(res), on) {
                    store.toggleElectrolyte(key); render()
                }.apply { minHeight = Oh.dp(ctx, 36) })
            }
        }
        row.addView(el, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun historyCard(ctx: Context): View? {
        val hist = store.history().takeLast(5).reversed()
        if (hist.isEmpty()) return null
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.label(ctx, getString(R.string.oh_fast_history), 12f))
        val df = DateFormat.getMediumDateFormat(ctx)
        for (r in hist) {
            card.addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, df.format(Date(r.start)) + " · " + OhText.fastName(ctx, r.mode), 13f, Oh.text(ctx)),
                    Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, hm(((r.end - r.start) / 60_000L).toInt()), 13f))
            })
        }
        return card
    }
}
