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
    private lateinit var header: LinearLayout
    private var snap = OhSnapshot()

    private val exportLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) try {
            OhBackup.export(requireContext(), uri)
            android.widget.Toast.makeText(requireContext(), "✅ Säkerhetskopian är sparad", android.widget.Toast.LENGTH_LONG).show()
            render()
        } catch (e: Exception) {
            android.widget.Toast.makeText(requireContext(), "Kunde inte spara: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private val importLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFrom(uri)
    }

    private fun importFrom(uri: android.net.Uri) {
        val ctx = requireContext()
        val o = try { OhBackup.read(ctx, uri) } catch (e: Exception) {
            androidx.appcompat.app.AlertDialog.Builder(ctx).setMessage("Filen gick inte att läsa: ${e.message}")
                .setPositiveButton(android.R.string.ok, null).show(); return
        }
        when (OhBackup.kind(o)) {
            "own" -> androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle("Återställa säkerhetskopian?")
                .setMessage("All data i Void OpenHealth (fastor, journal, vikter, sömnbetyg, påminnelser) ersätts med innehållet i filen. Klockans data påverkas inte.")
                .setPositiveButton("Återställ") { _, _ ->
                    OhBackup.restoreOwn(ctx, o); reload()
                    android.widget.Toast.makeText(ctx, "✅ Återställd", android.widget.Toast.LENGTH_LONG).show()
                }
                .setNegativeButton(android.R.string.cancel, null).show()
            "void" -> {
                val sum = OhBackup.importVoid(ctx, o)
                reload()
                androidx.appcompat.app.AlertDialog.Builder(ctx).setTitle("VOID-data importerad")
                    .setMessage("Lade till: $sum.\n\nSådant som redan fanns hoppades över, så du kan importera samma fil igen utan dubbletter.")
                    .setPositiveButton(android.R.string.ok, null).show()
            }
            else -> androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setMessage("Det här ser inte ut som en säkerhetskopia från Void OpenHealth eller VOID.")
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun backupCard(ctx: Context): View = Oh.card(ctx, padDp = 14, gapDp = 8).apply {
        addView(Oh.label(ctx, "💾 SÄKERHETSKOPIA", 11f, Oh.dim(ctx), Oh.medium))
        val last = OhBackup.lastExport(ctx)
        val days = if (last > 0) ((System.currentTimeMillis() - last) / 86_400_000L).toInt() else -1
        addView(Oh.label(ctx, when {
            last == 0L -> "Du har ingen säkerhetskopia än. Spara en fil, till exempel i Drive eller på datorn, så försvinner inget om du byter telefon."
            days == 0 -> "Senast sparad i dag."
            else -> "Senast sparad för $days dagar sedan."
        }, 13f, if (last == 0L || days > 14) Oh.orange(ctx) else Oh.dim(ctx)))
        addView(Oh.hbox(ctx, 10).apply {
            addView(Oh.button(ctx, "Importera", false) { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.button(ctx, "Spara kopia", true, Oh.VOID_CYAN) { exportLauncher.launch(OhBackup.fileName()) },
                Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, Oh.lp())
        addView(Oh.label(ctx, "Importera tar både Void OpenHealth-kopior och din gamla VOID-backup (.json).", 11f))
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { reload() }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        val ctx = requireContext()
        content = Oh.vbox(ctx, 14)
        header = Oh.vbox(ctx, 2)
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
        OhData.load(requireContext()) { s ->
            if (!isAdded) return@load
            snap = s
            render()
            // Opened from the morning notification: ask for the rating right away
            val i = activity?.intent
            if (i?.getStringExtra(OhFastAlerts.EXTRA_ACTION) == "sleep_rate") {
                i.removeExtra(OhFastAlerts.EXTRA_ACTION)
                OhSleep.rateDialog(requireContext(), snap, null) { render() }
            } else if (i?.getStringExtra(OhFastAlerts.EXTRA_ACTION) == "week") {
                i.removeExtra(OhFastAlerts.EXTRA_ACTION)
                showWeek()
            }
        }
    }

    private fun showWeek() {
        val ctx = context ?: return
        OhTrendData.load(ctx) { t -> if (isAdded) OhInsights.showWeek(requireContext(), snap, t) }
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
        header.removeAllViews()
        header.addView(Oh.label(ctx, date, 13f))
        header.addView(Oh.big(ctx, getString(greet), 26f))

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

        content.addView(OhSleep.card(ctx, snap) { render() })

        content.addView(activityCard(ctx))

        content.addView(Oh.card(ctx, padDp = 14).apply {
            addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, getString(R.string.oh_workouts), 15f, Oh.text(ctx), Oh.medium), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, "›", 20f))
            })
            Oh.clickable(this) { startActivity(Intent(ctx, PulseWorkoutsActivity::class.java)) }
        })

        content.addView(Oh.card(ctx, padDp = 14, gapDp = 8).apply {
            addView(Oh.label(ctx, "📊 VECKORAPPORT", 11f, Oh.dim(ctx), Oh.medium))
            addView(Oh.label(ctx, "Sömn, fasta, vikt och mående för veckan. Kommer som avisering söndagar kl 19.", 13f))
            val on = OhInsights.weeklyOn(ctx)
            addView(Oh.hbox(ctx, 10).apply {
                addView(Oh.button(ctx, if (on) "Avisering på" else "Avisering av", on, Oh.VOID_PURPLE) {
                    OhInsights.setWeeklyOn(ctx, !on); render()
                }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.button(ctx, "Visa nu", false) { showWeek() }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }, Oh.lp())
        })

        content.addView(backupCard(ctx))
    }

    private fun dagsformCard(ctx: Context): View {
        val score = snap.dagsform
        val card = Oh.card(ctx, padDp = 18, radiusDp = 24, gapDp = 0)
        val row = Oh.hbox(ctx, 16)
        val ringBox = FrameLayout(ctx)
        val ring = OhRingView(ctx, 11f).apply { progress = (score ?: 0) / 100f; gradient = Oh.voidGradient }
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
            parts += if (fasta.mode.isDiet) getString(R.string.oh_explain_diet, fasta.mode.name)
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
        val m = f.mode
        val elapsed = f.elapsedMs
        val goal = f.goalHours * 3600_000L
        return if (m.isDiet) {
            val day = (elapsed / 86_400_000L).toInt() + 1
            val goalDays = maxOf(1, f.goalHours / 24)
            tile(ctx, "${m.emoji} ${m.name}", getString(R.string.oh_day_n, day),
                OhSegBar(ctx).apply { progress(elapsed / goal.toFloat(), Oh.VOID_CYAN) },
                getString(R.string.oh_goal_days, goalDays)) { openTab(4) }
        } else {
            val left = goal - elapsed
            tile(ctx, "${m.emoji} ${m.name}", clock(elapsed),
                OhSegBar(ctx).apply { progress(elapsed / goal.toFloat(), Oh.VOID_CYAN) },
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
