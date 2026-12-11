/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later.
    The fasting experience is ported from VOID. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.clock
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.hm
import nodomain.freeyourgadget.gadgetbridge.openhealth.IdagFragment.Companion.liters
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Void OpenHealth "Fasta": VOID's methods, phases, hunger waves, journal, achievements and tips. */
class FastaFragment : Fragment() {
    private lateinit var body: LinearLayout
    private lateinit var segRow: LinearLayout
    private lateinit var store: FastaStore
    private val c get() = store.content
    private var section = 0
    private var quoteIdx = -1
    private var achCat = "all"
    private val expandedPhases = HashSet<Int>()
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (section == 0) renderBody()
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        val ctx = requireContext()
        store = FastaStore(ctx)
        body = Oh.vbox(ctx, 14)
        segRow = Oh.hbox(ctx, 6)
        val header = Oh.vbox(ctx, 10).apply {
            addView(Oh.big(ctx, "Fasta", 26f))
            addView(segRow, Oh.lp())
        }
        return Oh.screen(ctx, header, body)
    }

    override fun onResume() {
        super.onResume()
        renderAll()
        handler.postDelayed(tick, 30_000L)
        // Opened from a fasting notification: go straight to a new journal entry
        val i = activity?.intent
        if (i?.getStringExtra(OhFastAlerts.EXTRA_ACTION) == "journal") {
            i.removeExtra(OhFastAlerts.EXTRA_ACTION)
            section = 1; renderAll()
            openJournalEditor(requireContext())
        }
    }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }

    private fun renderAll() { renderSeg(); renderBody() }

    private fun renderSeg() {
        val ctx = context ?: return
        segRow.removeAllViews()
        listOf("Timer", "Journal", "Prestationer", "Tips").forEachIndexed { i, s ->
            segRow.addView(Oh.pill(ctx, s, i == section) { section = i; renderAll() }.apply {
                setPadding(0, 0, 0, 0); textSize = 13f; maxLines = 1
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun renderBody() {
        val ctx = context ?: return
        body.removeAllViews()
        when (section) {
            0 -> renderTimer(ctx)
            1 -> renderJournal(ctx)
            2 -> renderAchievements(ctx)
            else -> renderTips(ctx)
        }
    }

    // ───────────────────────────── Timer

    private fun renderTimer(ctx: Context) {
        val m = store.mode
        // Methods: all five always visible
        val modes = Oh.hbox(ctx, 6)
        for (x in c.modes) {
            val sel = x.id == m.id
            val b = Oh.vbox(ctx, 2).apply {
                gravity = Gravity.CENTER
                minimumHeight = Oh.dp(ctx, 58)
                setPadding(0, Oh.dp(ctx, 6), 0, Oh.dp(ctx, 6))
                background = GradientDrawable().apply {
                    cornerRadius = Oh.dpf(ctx, 16f)
                    setColor(if (sel) Oh.cardAlt(ctx) else Oh.cardColor(ctx))
                    setStroke(Oh.dp(ctx, if (sel) 2 else 1), if (sel) Oh.VOID_CYAN else Oh.cardAlt(ctx))
                }
                addView(Oh.label(ctx, x.emoji, 18f, Oh.text(ctx)).apply { gravity = Gravity.CENTER })
                addView(Oh.label(ctx, x.short, 12f, if (sel) Oh.text(ctx) else Oh.dim(ctx), Oh.medium).apply {
                    gravity = Gravity.CENTER; maxLines = 1
                })
                contentDescription = x.name
            }
            Oh.clickable(b) {
                if (store.isRunning && x.id != m.id) toast(ctx, "Avsluta pågående ${m.name.lowercase()} först")
                else { store.modeId = x.id; expandedPhases.clear(); renderBody() }
            }
            modes.addView(b, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        body.addView(modes, Oh.lp())
        body.addView(Oh.label(ctx, m.desc, 13f))

        body.addView(timerCard(ctx, m))

        if (store.isRunning && !m.isDiet) {
            body.addView(Oh.button(ctx, "🌊  Hunger nu", false) { openHungerWave(ctx) }, Oh.lp())
        }

        body.addView(quoteCard(ctx))
        body.addView(phaseCard(ctx, m))
        body.addView(timelineCard(ctx, m))

        val goal = store.goalHours
        if (store.isRunning && (m.isDiet || store.elapsedHours >= goal * 0.75f)) {
            body.addView(refeedCard(ctx, c.refeedFor(maxOf(store.elapsedHours, goal.toFloat()), m)))
        }
        body.addView(intakeCard(ctx))
        body.addView(alertsCard(ctx))
        body.addView(OhReminderUi.card(ctx) { renderBody() })
        statsCard(ctx)?.let { body.addView(it) }
        body.addView(Oh.label(ctx, "⚠️ " + c.disclaimer, 11f))
    }

    private fun timerCard(ctx: Context, m: VoidMode): View {
        val card = Oh.card(ctx, padDp = 18, radiusDp = 24, gapDp = 14).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val goal = store.goalHours
        val el = store.elapsedMs
        val frac = el / (goal * 3_600_000f)
        val phase = currentPhase(m)
        val size = Oh.dp(ctx, 220)
        val box = FrameLayout(ctx)
        box.addView(OhRingView(ctx, 14f).apply { progress = frac; gradient = Oh.voidGradient },
            FrameLayout.LayoutParams(size, size))
        val big = when {
            !store.isRunning -> if (m.isDiet) "Dag 0" else "0:00"
            m.isDiet -> String.format(Locale.getDefault(), "%.1f d", el / 86_400_000f).replace('.', ',')
            else -> clock(el)
        }
        box.addView(Oh.vbox(ctx, 4).apply {
            gravity = Gravity.CENTER
            addView(Oh.label(ctx, if (store.isRunning && phase != null) "${phase.icon} ${phase.name}" else m.name, 12f).apply {
                gravity = Gravity.CENTER
            })
            addView(Oh.big(ctx, big, 44f).apply { gravity = Gravity.CENTER })
            addView(Oh.label(ctx, if (store.isRunning) "${(frac * 100).roundToInt()} % av ${fmtGoal(goal, m)}"
                                  else "Mål ${fmtGoal(goal, m)}", 13f).apply { gravity = Gravity.CENTER })
        }, FrameLayout.LayoutParams(size, size))
        card.addView(box, LinearLayout.LayoutParams(size, size))

        // Goal stepper
        card.addView(Oh.hbox(ctx, 10).apply {
            gravity = Gravity.CENTER
            addView(Oh.pill(ctx, "−", false) { store.setGoal(m, goal - m.step); renderBody() }.apply {
                minWidth = Oh.dp(ctx, 48); contentDescription = "Minska målet"
            })
            addView(Oh.label(ctx, "Mål  ${fmtGoal(goal, m)}", 15f, Oh.text(ctx), Oh.medium).apply {
                gravity = Gravity.CENTER; minWidth = Oh.dp(ctx, 120)
            })
            addView(Oh.pill(ctx, "+", false) { store.setGoal(m, goal + m.step); renderBody() }.apply {
                minWidth = Oh.dp(ctx, 48); contentDescription = "Öka målet"
            })
        }, Oh.lp())

        val buttons = Oh.hbox(ctx, 10)
        if (store.isRunning) {
            buttons.addView(Oh.button(ctx, "Ändra start", false) { pickStart(ctx) }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            buttons.addView(Oh.button(ctx, if (m.isDiet) "Avsluta" else "Avsluta fastan", true, Oh.VOID_PURPLE) { confirmEnd(ctx) },
                Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            buttons.addView(Oh.button(ctx, "Började tidigare", false) { pickStart(ctx) }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            buttons.addView(Oh.button(ctx, "Starta", true, Oh.VOID_CYAN) {
                store.begin(); expandedPhases.clear(); renderBody(); checkAch(ctx)
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(buttons, Oh.lp())
        return card
    }

    private fun fmtGoal(h: Int, m: VoidMode): String =
        if (m.isDiet) { val d = (h / 24f).roundToInt(); "$d ${if (d == 1) "dag" else "dagar"}" } else "$h h"

    private fun currentPhase(m: VoidMode): VoidPhase? {
        val h = store.elapsedHours
        return m.phases.lastOrNull { h >= it.h } ?: m.phases.firstOrNull()
    }

    private fun quoteCard(ctx: Context): View {
        if (quoteIdx < 0) quoteIdx = ((System.currentTimeMillis() / 3_600_000L) % c.quotes.size).toInt()
        return Oh.card(ctx, padDp = 16, gapDp = 4).apply {
            addView(Oh.label(ctx, "“${c.quotes[quoteIdx]}”", 15f, Oh.text(ctx)).apply {
                setTypeface(typeface, Typeface.ITALIC)
            })
            addView(Oh.label(ctx, "Tryck för nästa", 11f))
            Oh.clickable(this) { quoteIdx = (quoteIdx + 1) % c.quotes.size; renderBody() }
        }
    }

    private fun phaseCard(ctx: Context, m: VoidMode): View {
        val p = (if (store.isRunning) currentPhase(m) else m.phases.firstOrNull()) ?: return View(ctx)
        val card = Oh.card(ctx, padDp = 16, gapDp = 8)
        card.addView(Oh.label(ctx, if (store.isRunning) "JUST NU · ${p.label}" else "SÅ BÖRJAR DET · ${p.label}", 11f, Oh.VOID_CYAN, Oh.medium))
        card.addView(Oh.label(ctx, "${p.icon}  ${p.name}", 18f, Oh.text(ctx), Oh.heading))
        card.addView(Oh.label(ctx, p.desc, 14f, Oh.text(ctx)))
        phaseDetails(ctx, card, p)
        return card
    }

    private fun phaseDetails(ctx: Context, into: LinearLayout, p: VoidPhase) {
        into.addView(section(ctx, "🧬 Vad händer i kroppen"))
        into.addView(Oh.label(ctx, p.body, 13f))
        if (p.feel.isNotEmpty()) {
            into.addView(section(ctx, "💭 Vad du kan känna"))
            into.addView(Oh.label(ctx, p.feel.joinToString("\n") { "•  $it" }, 13f))
        }
        if (p.tips.isNotEmpty()) {
            into.addView(section(ctx, "✅ Att tänka på"))
            into.addView(Oh.label(ctx, p.tips.joinToString("\n") { "•  $it" }, 13f))
        }
        p.warn?.let {
            into.addView(Oh.label(ctx, "⚠️ $it", 13f, Oh.orange(ctx)))
        }
    }

    private fun section(ctx: Context, s: String) = Oh.label(ctx, s, 13f, Oh.text(ctx), Oh.medium).apply {
        setPadding(0, Oh.dp(ctx, 6), 0, 0)
    }

    private fun timelineCard(ctx: Context, m: VoidMode): View {
        val card = Oh.card(ctx, padDp = 14, gapDp = 2)
        card.addView(Oh.label(ctx, "ALLA FASER", 11f, Oh.dim(ctx), Oh.medium).apply { setPadding(0, 0, 0, Oh.dp(ctx, 6)) })
        val cur = if (store.isRunning) m.phases.indexOf(currentPhase(m)) else -1
        m.phases.forEachIndexed { i, p ->
            val past = i < cur
            val now = i == cur
            val row = Oh.hbox(ctx, 12).apply { minimumHeight = Oh.dp(ctx, 48) }
            row.addView(Oh.label(ctx, if (past) "✓" else p.icon, 18f, if (past) Oh.VOID_CYAN else Oh.text(ctx)).apply {
                gravity = Gravity.CENTER; minWidth = Oh.dp(ctx, 28)
            })
            row.addView(Oh.vbox(ctx).apply {
                addView(Oh.label(ctx, p.name, 14f, if (now) Oh.text(ctx) else if (past) Oh.dim(ctx) else Oh.text(ctx),
                    if (now) Oh.heading else Oh.medium))
                addView(Oh.label(ctx, p.label + "  ·  " + p.desc, 12f).apply { maxLines = if (expandedPhases.contains(i)) 10 else 1 })
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Oh.label(ctx, if (expandedPhases.contains(i)) "–" else "+", 18f))
            Oh.clickable(row) { if (!expandedPhases.add(i)) expandedPhases.remove(i); renderBody() }
            card.addView(row)
            if (expandedPhases.contains(i) && !now) {
                val det = Oh.vbox(ctx, 6).apply { setPadding(Oh.dp(ctx, 40), 0, 0, Oh.dp(ctx, 10)) }
                phaseDetails(ctx, det, p)
                card.addView(det)
            }
        }
        return card
    }

    private fun refeedCard(ctx: Context, t: RefeedTier): View = Oh.card(ctx, padDp = 16, gapDp = 8).apply {
        addView(Oh.label(ctx, "SÅ BRYTER DU RÄTT", 11f, Oh.VOID_CYAN, Oh.medium))
        refeedInto(ctx, this, t)
    }

    private fun refeedInto(ctx: Context, into: LinearLayout, t: RefeedTier) {
        into.addView(Oh.label(ctx, t.title, 16f, Oh.text(ctx), Oh.heading))
        for ((ico, txt) in t.steps) {
            into.addView(Oh.hbox(ctx, 10).apply {
                gravity = Gravity.TOP
                addView(Oh.label(ctx, ico, 16f, Oh.text(ctx)).apply { minWidth = Oh.dp(ctx, 26) })
                addView(Oh.label(ctx, txt, 13f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        if (t.avoid.isNotEmpty()) into.addView(Oh.label(ctx, "🚫 Undvik: " + t.avoid.joinToString(" · "), 13f, Oh.orange(ctx)))
        val note = t.note ?: if (t.id != "short") "Vikten stiger ofta 0,5–2 kg dagarna efter. Det är vätska och glykogen, inte fett." else null
        note?.let { into.addView(Oh.label(ctx, "⚖️ $it", 12f)) }
        t.warn?.let { into.addView(Oh.label(ctx, "⚠️ $it", 12f, Oh.red(ctx))) }
    }

    private fun intakeCard(ctx: Context): View {
        val card = Oh.card(ctx, padDp = 14, gapDp = 10)
        card.addView(Oh.label(ctx, "INTAG I DAG", 11f, Oh.dim(ctx), Oh.medium))
        card.addView(counterRow(ctx, "💧", "Vatten", liters(store.waterToday()) + " / " + liters(store.waterGoalMl),
            { store.addWater(-250) }, { store.addWater(250) }))
        for (x in listOf(Triple("salt", "🧂", "Salt"), Triple("magnesium", "💊", "Magnesium"), Triple("potassium", "🥬", "Kalium"))) {
            val n = store.doses(x.first)
            card.addView(counterRow(ctx, x.second, x.third, "$n ${if (n == 1) "dos" else "doser"}",
                { store.addDose(x.first, -1) }, { store.addDose(x.first, 1) }))
        }
        val smart = OhInsights.waterSmart(ctx)
        card.addView(Oh.hbox(ctx, 8).apply {
            addView(Oh.label(ctx, "Påminn om vatten om jag ligger efter (kl 15 och 19)", 13f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.pill(ctx, if (smart) "På" else "Av", smart) { OhInsights.setWaterSmart(ctx, !smart); renderBody() }.apply { minWidth = Oh.dp(ctx, 56) })
        })
        return card
    }

    private fun counterRow(ctx: Context, icon: String, name: String, value: String, minus: () -> Unit, plus: () -> Unit) =
        Oh.hbox(ctx, 8).apply {
            addView(Oh.label(ctx, icon, 18f, Oh.text(ctx)).apply { minWidth = Oh.dp(ctx, 28) })
            addView(Oh.vbox(ctx).apply {
                addView(Oh.label(ctx, name, 14f, Oh.text(ctx), Oh.medium))
                addView(Oh.label(ctx, value, 12f))
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.pill(ctx, "−", false) { minus(); renderBody() }.apply { minWidth = Oh.dp(ctx, 44); contentDescription = "Minska $name" })
            addView(Oh.pill(ctx, "+", false) { plus(); renderBody(); checkAch(ctx) }.apply { minWidth = Oh.dp(ctx, 44); contentDescription = "Öka $name" })
        }

    /** Choose which fasting notifications to get. */
    private fun alertsCard(ctx: Context): View {
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.label(ctx, "🔔 AVISERINGAR UNDER FASTAN", 11f, Oh.dim(ctx), Oh.medium))
        val ms = OhFastAlerts.milestones(ctx)
        card.addView(Oh.hbox(ctx, 6).apply {
            OhFastAlerts.ALL.forEach { p ->
                addView(Oh.pill(ctx, "$p %", p in ms) {
                    OhFastAlerts.setMilestones(ctx, if (p in ms) ms - p else ms + p); renderBody()
                }.apply { setPadding(0, 0, 0, 0); contentDescription = "Avisering vid $p procent" },
                    Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }, Oh.lp())
        val ask = OhFastAlerts.askJournal(ctx)
        card.addView(Oh.hbox(ctx, 8).apply {
            addView(Oh.label(ctx, "Fråga hur jag mår (öppnar journalen)", 13f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.pill(ctx, if (ask) "På" else "Av", ask) { OhFastAlerts.setAskJournal(ctx, !ask); renderBody() }.apply { minWidth = Oh.dp(ctx, 56) })
        })
        card.addView(Oh.label(ctx, "Efter fastan: fråga hur jag mår", 13f))
        val after = OhFastAlerts.afterHours(ctx)
        card.addView(Oh.hbox(ctx, 6).apply {
            listOf(0 to "Av", 1 to "1 h", 2 to "2 h", 4 to "4 h", 8 to "8 h").forEach { (h, n) ->
                addView(Oh.pill(ctx, n, h == after) { OhFastAlerts.setAfterHours(ctx, h); renderBody() }.apply { setPadding(0, 0, 0, 0) },
                    Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }, Oh.lp())
        card.addView(Oh.label(ctx, if (ms.isEmpty()) "Inga aviseringar under fastan." else
            "Du får en avisering vid " + ms.sorted().joinToString(", ") { "$it %" } + " av målet.", 12f))
        return card
    }

    private fun statsCard(ctx: Context): View? {
        val recs = store.records()
        if (recs.isEmpty()) return null
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        val fastH = recs.filter { !c.mode(it.mode).isDiet }.sumOf { it.hours.toDouble() }
        card.addView(Oh.label(ctx, "HISTORIK", 11f, Oh.dim(ctx), Oh.medium))
        card.addView(Oh.hbox(ctx, 10).apply {
            addView(stat(ctx, recs.size.toString(), "avslutade"), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(stat(ctx, recs.count { it.completed }.toString(), "mål nådda"), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(stat(ctx, fastH.roundToInt().toString() + " h", "fastat totalt"), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
        val df = DateFormat.getMediumDateFormat(ctx)
        for (r in recs.takeLast(5).reversed()) {
            val m = c.mode(r.mode)
            card.addView(Oh.hbox(ctx).apply {
                addView(Oh.label(ctx, "${m.emoji}  " + df.format(Date(r.start)) + " · " + m.short, 13f, Oh.text(ctx)),
                    Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.label(ctx, (if (r.completed) "✓ " else "") + hm((r.durationMs / 60_000L).toInt()), 13f,
                    if (r.completed) Oh.VOID_CYAN else Oh.dim(ctx)))
            })
        }
        return card
    }

    private fun stat(ctx: Context, v: String, l: String) = Oh.vbox(ctx, 2).apply {
        addView(Oh.big(ctx, v, 20f))
        addView(Oh.label(ctx, l, 11f))
    }

    private fun pickStart(ctx: Context) {
        val cal = Calendar.getInstance()
        if (store.isRunning) cal.timeInMillis = store.start
        TimePickerDialog(ctx, { _, h, min ->
            val t = Calendar.getInstance()
            t.set(Calendar.HOUR_OF_DAY, h); t.set(Calendar.MINUTE, min); t.set(Calendar.SECOND, 0); t.set(Calendar.MILLISECOND, 0)
            if (t.timeInMillis > System.currentTimeMillis()) t.add(Calendar.DAY_OF_MONTH, -1)
            if (store.mode.isDiet && store.isRunning) {
                // keep the day count, only adjust the time of day
                val days = ((t.timeInMillis - store.start) / 86_400_000L)
                t.add(Calendar.DAY_OF_MONTH, -days.toInt())
            }
            store.begin(t.timeInMillis)
            renderBody()
        }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), DateFormat.is24HourFormat(ctx)).show()
    }

    private fun confirmEnd(ctx: Context) {
        val m = store.mode
        AlertDialog.Builder(ctx)
            .setTitle(if (m.isDiet) "Avsluta perioden?" else "Avsluta fastan?")
            .setMessage("${m.emoji} ${m.name} · ${hm((store.elapsedMs / 60_000L).toInt())} av ${fmtGoal(store.goalHours, m)}")
            .setPositiveButton("Avsluta") { _, _ ->
                val rec = store.finish() ?: return@setPositiveButton
                renderBody()
                val fresh = checkAch(ctx)
                showFinished(ctx, rec, fresh)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showFinished(ctx: Context, r: FastRecord, fresh: List<AchDef>) {
        val m = c.mode(r.mode)
        val v = Oh.vbox(ctx, 8).apply { val p = Oh.dp(ctx, 22); setPadding(p, Oh.dp(ctx, 8), p, 0) }
        v.addView(Oh.big(ctx, if (r.completed) "🎉 Målet nått!" else "Bra jobbat!", 22f))
        v.addView(Oh.label(ctx, "${m.emoji} ${m.name}: ${hm((r.durationMs / 60_000L).toInt())}", 14f, Oh.text(ctx)))
        if (fresh.isNotEmpty()) {
            v.addView(Oh.label(ctx, "Nya prestationer", 13f, Oh.VOID_CYAN, Oh.medium))
            fresh.forEach { v.addView(Oh.label(ctx, "${it.icon}  ${it.name}", 14f, Oh.text(ctx))) }
        }
        refeedInto(ctx, v, c.refeedFor(r.hours, m))
        AlertDialog.Builder(ctx).setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    // ───────────────────────────── Hunger wave

    private fun openHungerWave(ctx: Context) {
        val start = System.currentTimeMillis()
        val fastH = store.elapsedHours
        val past = store.waves().filter { it.passed && it.end > it.start }.map { (it.end - it.start) / 60_000f }.sorted()
        val expect = if (past.isNotEmpty()) maxOf(1, past[past.size / 2].roundToInt()) else 15
        val v = Oh.vbox(ctx, 10).apply { gravity = Gravity.CENTER_HORIZONTAL; val p = Oh.dp(ctx, 22); setPadding(p, Oh.dp(ctx, 12), p, 0) }
        v.addView(Oh.label(ctx, "🌊 HUNGERVÅG", 13f, Oh.VOID_CYAN, Oh.medium))
        val circleSize = Oh.dp(ctx, 140)
        val breath = Oh.label(ctx, "ANDAS IN", 14f, Oh.text(ctx), Oh.medium).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x2200D4FF); setStroke(Oh.dp(ctx, 2), Oh.VOID_CYAN)
            }
        }
        v.addView(breath, LinearLayout.LayoutParams(circleSize, circleSize))
        val anim = ObjectAnimator.ofPropertyValuesHolder(breath,
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 0.75f, 1f),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.75f, 1f)).apply {
            duration = 4000; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
        }
        val elapsed = Oh.big(ctx, "00:00", 30f).apply { gravity = Gravity.CENTER }
        v.addView(elapsed)
        val bar = OhSegBar(ctx)
        v.addView(bar, LinearLayout.LayoutParams(Oh.dp(ctx, 220), Oh.dp(ctx, 6)))
        v.addView(Oh.label(ctx, if (past.isNotEmpty()) "Dina vågor brukar gå över på ca $expect min (${past.size} loggade)."
                                else "Hungervågor brukar klinga av inom 15–20 minuter.", 12f).apply { gravity = Gravity.CENTER })
        val tip = Oh.label(ctx, c.waveTips.first(), 13f, Oh.text(ctx)).apply { gravity = Gravity.CENTER; minLines = 2 }
        v.addView(tip)
        val acts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        c.waveActions.chunked(2).forEach { pair ->
            val row = Oh.hbox(ctx, 8)
            pair.forEach { a ->
                var done = false
                lateinit var b: TextView
                b = Oh.pill(ctx, a.label, false) {
                    if (!done) {
                        done = true
                        when (a.emoji) { "water" -> store.addWater(250); "salt" -> store.addDose("salt", 1) }
                        b.setTextColor(Oh.VOID_CYAN)
                    }
                }
                row.addView(b, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            acts.addView(row, Oh.lp().apply { topMargin = Oh.dp(ctx, 6) })
        }
        v.addView(acts, Oh.lp())

        var saved = false
        fun finish(passed: Boolean) {
            if (saved) return
            saved = true
            val end = System.currentTimeMillis()
            if (end - start >= 10_000L) {
                store.addWave(HungerWave(start, end, passed, fastH))
                if (passed) toast(ctx, "🌊 Snyggt! Vågen varade ${maxOf(1, ((end - start) / 60_000L).toInt())} min.")
            }
        }
        val timer = object : Runnable {
            override fun run() {
                val sec = ((System.currentTimeMillis() - start) / 1000L).toInt()
                elapsed.text = String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60)
                bar.progress(sec / 60f / expect, Oh.VOID_CYAN)
                breath.text = if (sec % 8 < 4) "ANDAS IN" else "ANDAS UT"
                if (sec > 0 && sec % 20 == 0) tip.text = c.waveTips[(sec / 20) % c.waveTips.size]
                handler.postDelayed(this, 1000L)
            }
        }
        val dlg = AlertDialog.Builder(ctx)
            .setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton("✅ Vågen har gått över") { _, _ -> finish(true) }
            .setNegativeButton("Jag vill bryta fastan") { _, _ -> finish(false); confirmEnd(ctx) }
            .setOnDismissListener {
                handler.removeCallbacks(timer); anim.cancel(); finish(true); renderBody(); checkAch(ctx)
            }
            .create()
        dlg.show()
        handler.post(timer)
    }

    // ───────────────────────────── Journal

    private fun renderJournal(ctx: Context) {
        body.addView(Oh.button(ctx, "＋  Ny anteckning", true, Oh.VOID_CYAN) { openJournalEditor(ctx) }, Oh.lp())
        val waves = store.waves().filter { it.end > it.start }
        if (waves.isNotEmpty()) {
            val mins = waves.map { (it.end - it.start) / 60_000f }.sorted()
            body.addView(Oh.card(ctx, padDp = 14, gapDp = 4).apply {
                addView(Oh.label(ctx, "🌊 HUNGERVÅGOR", 11f, Oh.dim(ctx), Oh.medium))
                addView(Oh.label(ctx, "${waves.count { it.passed }} ridna ut av ${waves.size} · brukar gå över på ca ${mins[mins.size / 2].roundToInt()} min",
                    14f, Oh.text(ctx)))
            })
        }
        val entries = store.journal().reversed()
        if (entries.isEmpty()) {
            body.addView(Oh.card(ctx, padDp = 18).apply {
                addView(Oh.label(ctx, "📓", 28f, Oh.text(ctx)))
                addView(Oh.label(ctx, "Skriv hur du mår under fastan: humör, symtom, energi, hunger och fokus. Med tiden ser du mönster.", 14f))
            })
            return
        }
        val df = DateFormat.getMediumDateFormat(ctx)
        val tf = DateFormat.getTimeFormat(ctx)
        for (e in entries.take(60)) {
            body.addView(Oh.card(ctx, padDp = 14, gapDp = 6).apply {
                addView(Oh.hbox(ctx).apply {
                    addView(Oh.label(ctx, df.format(Date(e.ts)) + " " + tf.format(Date(e.ts)) +
                        (e.fastHours?.let { " · timme ${it.toInt()}" } ?: ""), 12f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    e.mood?.let { addView(Oh.label(ctx, it, 20f, Oh.text(ctx))) }
                })
                if (e.symptoms.isNotEmpty()) {
                    addView(Oh.label(ctx, e.symptoms.mapNotNull { id -> c.symptoms.firstOrNull { it.id == id } }
                        .joinToString("  ") { "${it.emoji} ${it.label}" }, 13f, Oh.text(ctx)))
                }
                if (e.ratings.isNotEmpty()) {
                    addView(Oh.label(ctx, c.ratings.filter { e.ratings.containsKey(it.id) }
                        .joinToString("   ") { "${it.label} ${e.ratings[it.id]}/5" }, 13f))
                }
                if (e.note.isNotBlank()) addView(Oh.label(ctx, e.note, 14f, Oh.text(ctx)))
                setOnLongClickListener {
                    AlertDialog.Builder(ctx).setMessage("Ta bort anteckningen?")
                        .setPositiveButton("Ta bort") { _, _ -> store.deleteJournal(e.ts); renderBody() }
                        .setNegativeButton(android.R.string.cancel, null).show()
                    true
                }
            })
        }
    }

    private fun openJournalEditor(ctx: Context) {
        var mood: String? = null
        val symptoms = LinkedHashSet<String>()
        val ratings = HashMap<String, Int>()
        val v = Oh.vbox(ctx, 10).apply { val p = Oh.dp(ctx, 20); setPadding(p, Oh.dp(ctx, 12), p, 0) }
        v.addView(Oh.big(ctx, "Ny anteckning", 20f))

        v.addView(Oh.label(ctx, "Humör", 13f, Oh.text(ctx), Oh.medium))
        val moodRow = Oh.hbox(ctx, 4)
        fun drawMoods() {
            moodRow.removeAllViews()
            c.moods.forEach { e ->
                moodRow.addView(Oh.pill(ctx, e, e == mood) { mood = if (mood == e) null else e; drawMoods() }.apply {
                    textSize = 20f; setPadding(0, 0, 0, 0)
                }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        drawMoods()
        v.addView(moodRow, Oh.lp())

        v.addView(Oh.label(ctx, "Symtom", 13f, Oh.text(ctx), Oh.medium))
        val symBox = Oh.vbox(ctx, 6)
        fun drawSym() {
            symBox.removeAllViews()
            c.symptoms.chunked(3).forEach { row ->
                symBox.addView(Oh.hbox(ctx, 6).apply {
                    row.forEach { s ->
                        addView(Oh.pill(ctx, "${s.emoji} ${s.label}", symptoms.contains(s.id)) {
                            if (!symptoms.add(s.id)) symptoms.remove(s.id); drawSym()
                        }.apply { textSize = 12f; setPadding(Oh.dp(ctx, 4), 0, Oh.dp(ctx, 4), 0); maxLines = 1 },
                            Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                    repeat(3 - row.size) { addView(View(ctx), Oh.lp(0, 1, 1f)) }
                }, Oh.lp())
            }
        }
        drawSym()
        v.addView(symBox, Oh.lp())

        val rateBox = Oh.vbox(ctx, 6)
        fun drawRates() {
            rateBox.removeAllViews()
            c.ratings.forEach { r ->
                rateBox.addView(Oh.label(ctx, r.label, 13f, Oh.text(ctx), Oh.medium))
                rateBox.addView(Oh.hbox(ctx, 6).apply {
                    (1..5).forEach { n ->
                        addView(Oh.pill(ctx, n.toString(), ratings[r.id] == n) {
                            if (ratings[r.id] == n) ratings.remove(r.id) else ratings[r.id] = n; drawRates()
                        }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }, Oh.lp())
            }
        }
        drawRates()
        v.addView(rateBox, Oh.lp())

        val note = EditText(ctx).apply {
            hint = "Anteckning (valfritt)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
        }
        v.addView(note, Oh.lp())

        AlertDialog.Builder(ctx)
            .setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton("Spara") { _, _ ->
                if (mood == null && symptoms.isEmpty() && ratings.isEmpty() && note.text.isBlank()) return@setPositiveButton
                store.addJournal(JournalEntry(System.currentTimeMillis(), mood, symptoms.toList(), ratings,
                    note.text.toString().trim(), if (store.isRunning) store.elapsedHours else null))
                renderBody(); checkAch(ctx)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ───────────────────────────── Achievements

    private fun evaluate(ctx: Context): List<AchStatus> = VoidAchievements.evaluate(store,
        GBApplication.app().deviceManager.devices.isNotEmpty(), KroppStore(ctx).manualWeights())

    /** Unlocks newly earned achievements and returns them. */
    private fun checkAch(ctx: Context): List<AchDef> {
        val all = evaluate(ctx)
        val had = store.unlocked()
        val fresh = all.filter { it.done && !had.containsKey(it.def.id) }.map { it.def }
        store.unlock(fresh.map { it.id })
        if (fresh.size == 1) toast(ctx, "🏆 Ny prestation: ${fresh[0].icon} ${fresh[0].name}")
        else if (fresh.size > 1) toast(ctx, "🏆 ${fresh.size} nya prestationer!")
        return fresh
    }

    private fun renderAchievements(ctx: Context) {
        checkAch(ctx)
        val all = evaluate(ctx)
        val unlocked = store.unlocked()
        body.addView(Oh.card(ctx, padDp = 16, gapDp = 6).apply {
            val n = all.count { it.done }
            addView(Oh.big(ctx, "$n av ${all.size}", 26f))
            addView(Oh.label(ctx, "prestationer upplåsta", 13f))
            addView(OhSegBar(ctx).apply { progress(n / all.size.toFloat(), Oh.VOID_CYAN) }, Oh.lp(h = Oh.dp(ctx, 6)))
        })
        val cats = Oh.hbox(ctx, 6)
        (listOf("all" to "Alla") + c.achCats).forEach { (id, name) ->
            cats.addView(Oh.pill(ctx, name, id == achCat) { achCat = id; renderBody() })
        }
        body.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(cats) })

        val shown = all.filter { achCat == "all" || it.def.cat == achCat }.sortedBy { if (it.done) 0 else 1 }
        shown.chunked(3).forEach { row ->
            body.addView(Oh.hbox(ctx, 8).apply {
                gravity = Gravity.TOP
                row.forEach { a -> addView(badge(ctx, a, unlocked[a.def.id]), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
                repeat(3 - row.size) { addView(View(ctx), Oh.lp(0, 1, 1f)) }
            }, Oh.lp())
        }
    }

    private fun badge(ctx: Context, a: AchStatus, at: Long?): View = Oh.card(ctx, padDp = 10, radiusDp = 16, gapDp = 4).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(Oh.label(ctx, a.def.icon, 28f, Oh.text(ctx)).apply { gravity = Gravity.CENTER; alpha = if (a.done) 1f else 0.3f })
        addView(Oh.label(ctx, a.def.name, 12f, if (a.done) Oh.text(ctx) else Oh.dim(ctx), Oh.medium).apply {
            gravity = Gravity.CENTER; maxLines = 2
        })
        if (!a.done && a.cur != null && a.goal != null && a.goal > 0) {
            addView(OhSegBar(ctx).apply { progress(a.cur / a.goal, Oh.VOID_CYAN) }, Oh.lp(h = Oh.dp(ctx, 4)))
        }
        Oh.clickable(this) {
            val prog = if (a.cur != null && a.goal != null) "\n\n" + fmtNum(a.cur) + " / " + fmtNum(a.goal) else ""
            val when_ = if (a.done && at != null) "\n\nUpplåst " + DateFormat.getMediumDateFormat(ctx).format(Date(at)) else ""
            AlertDialog.Builder(ctx).setTitle("${a.def.icon}  ${a.def.name}")
                .setMessage(a.def.req + prog + when_)
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun fmtNum(f: Float): String =
        if (f == f.toInt().toFloat()) f.toInt().toString() else String.format(Locale.getDefault(), "%.1f", f)

    // ───────────────────────────── Tips

    private fun renderTips(ctx: Context) {
        body.addView(Oh.label(ctx, "ELEKTROLYTER & HÄLSA", 11f, Oh.dim(ctx), Oh.medium))
        for ((ico, title, txt) in c.tips) {
            body.addView(Oh.card(ctx, padDp = 14, gapDp = 4).apply {
                addView(Oh.label(ctx, "$ico  $title", 15f, Oh.text(ctx), Oh.heading))
                addView(Oh.label(ctx, txt, 13f))
            })
        }
        body.addView(Oh.label(ctx, "BRYTA FASTAN RÄTT", 11f, Oh.dim(ctx), Oh.medium).apply { setPadding(0, Oh.dp(ctx, 8), 0, 0) })
        for (t in c.refeed + c.refeedDiet) {
            body.addView(Oh.card(ctx, padDp = 14, gapDp = 8).apply {
                addView(Oh.label(ctx, t.label, 11f, Oh.VOID_CYAN, Oh.medium))
                refeedInto(ctx, this, t)
            })
        }
        body.addView(Oh.label(ctx, "⚠️ " + c.disclaimer, 12f))
    }

    private fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
}
