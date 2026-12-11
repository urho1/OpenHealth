/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.text.InputType
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import java.util.Date
import java.util.Locale

/** OpenHealth "Kropp": weight trend and body composition (scale or manual). */
class KroppFragment : Fragment() {
    private lateinit var content: LinearLayout
    private lateinit var header: LinearLayout
    private var snap = OhSnapshot()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { reload() }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        val ctx = requireContext()
        content = Oh.vbox(ctx, 14)
        header = Oh.hbox(ctx, 12)
        return Oh.screen(ctx, header, content)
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
        OhData.load(requireContext()) { s -> if (isAdded) { snap = s; render() } }
    }

    private fun kg(v: Float) = String.format(Locale.getDefault(), "%.1f kg", v)

    private fun render() {
        val ctx = context ?: return
        content.removeAllViews()

        val last = snap.latestWeight
        header.removeAllViews()
        header.apply {
            addView(Oh.vbox(ctx, 2).apply {
                addView(Oh.big(ctx, getString(R.string.oh_tab_kropp), 26f))
                addView(Oh.label(ctx, if (last != null)
                    getString(R.string.oh_last_weighed, DateFormat.getMediumDateFormat(ctx).format(Date(last.first)) + " " +
                        DateFormat.getTimeFormat(ctx).format(Date(last.first)))
                    else getString(R.string.oh_no_weight), 12f))
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.button(ctx, getString(R.string.oh_add_weight), true) { askWeight(ctx) })
        }

        content.addView(OhScaleUi.card(ctx) { reload() })

        // Weight + trend
        val card = Oh.card(ctx, padDp = 18, radiusDp = 24, gapDp = 10)
        card.addView(Oh.label(ctx, getString(R.string.oh_weight), 12f))
        card.addView(Oh.big(ctx, last?.let { kg(it.second) } ?: "–", 36f))
        val month = snap.weights.filter { it.first >= System.currentTimeMillis() - 30L * 86_400_000L }
        if (month.size >= 2) {
            val diff = month.last().second - month.first().second
            card.addView(Oh.label(ctx, getString(R.string.oh_change_30d,
                (if (diff > 0) "+" else "") + String.format(Locale.getDefault(), "%.1f", diff)), 13f,
                if (diff <= 0) Oh.accent(ctx) else Oh.orange(ctx)))
            card.addView(OhSparkView(ctx).apply { set(month.map { it.second }); showDot = true },
                Oh.lp(h = Oh.dp(ctx, 110)))
        } else {
            card.addView(Oh.label(ctx, getString(R.string.oh_trend_hint), 13f))
        }
        content.addView(card)

        // Composition
        content.addView(Oh.card(ctx, padDp = 14, gapDp = 10).apply {
            addView(Oh.label(ctx, getString(R.string.oh_composition), 12f))
            addView(row(ctx, "BMI", snap.bmi?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "–"))
            val r = OhScaleStore.latest(ctx)
            fun pct(v: Float?) = v?.let { String.format(Locale.getDefault(), "%.1f %%", it) } ?: "–"
            addView(row(ctx, getString(R.string.oh_body_fat), pct(r?.fatPct)))
            addView(row(ctx, getString(R.string.oh_muscle), pct(r?.musclePct)))
            addView(row(ctx, getString(R.string.oh_water_pct), pct(r?.waterPct)))
            addView(row(ctx, getString(R.string.oh_bone), r?.boneKg?.let { kg(it) } ?: "–"))
            r?.visceral?.let { addView(row(ctx, "Visceralt fett", String.format(Locale.getDefault(), "%.0f", it))) }
            r?.bmr?.let { addView(row(ctx, "BMR", String.format(Locale.getDefault(), "%.0f kcal", it))) }
            if (r == null) addView(Oh.label(ctx, "Fett, muskler, vatten och ben visas här efter första vägningen med vågen.", 12f))
        })

        content.addView(OhInsights.waistCard(ctx, snap.heightCm) { render() })
        content.addView(OhReminderUi.card(ctx) { render() })

        // Recent weigh-ins
        val recent = snap.weights.takeLast(7).reversed()
        if (recent.isNotEmpty()) {
            content.addView(Oh.card(ctx, padDp = 14, gapDp = 8).apply {
                addView(Oh.label(ctx, getString(R.string.oh_recent_weights), 12f))
                val df = DateFormat.getMediumDateFormat(ctx)
                for ((t, w) in recent) addView(row(ctx, df.format(Date(t)), kg(w)))
            })
        }
    }

    private fun row(ctx: Context, label: String, value: String) = Oh.hbox(ctx).apply {
        addView(Oh.label(ctx, label, 14f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(Oh.label(ctx, value, 14f, Oh.text(ctx), Oh.medium))
    }

    private fun askWeight(ctx: Context) {
        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "kg"
            snap.latestWeight?.let { setText(String.format(Locale.getDefault(), "%.1f", it.second)) }
        }
        val pad = Oh.dp(ctx, 20)
        val wrap = LinearLayout(ctx).apply { setPadding(pad, Oh.dp(ctx, 8), pad, 0); addView(input, Oh.lp()) }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.oh_add_weight)
            .setView(wrap)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val v = input.text.toString().replace(',', '.').toFloatOrNull()
                if (v != null && v in 20f..400f) {
                    KroppStore(ctx).addWeight(v)
                    reload()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
