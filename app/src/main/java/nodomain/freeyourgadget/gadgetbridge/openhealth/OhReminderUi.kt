/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog

/** The "Påminnelser" card and its editor, shared by the Kropp and Fasta screens. */
object OhReminderUi {

    fun card(ctx: Context, onChange: () -> Unit): View {
        val list = OhReminders.all(ctx)
        val card = Oh.card(ctx, padDp = 14, gapDp = 8)
        card.addView(Oh.hbox(ctx).apply {
            addView(Oh.label(ctx, "🔔 PÅMINNELSER", 11f, Oh.dim(ctx), Oh.medium), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Oh.pill(ctx, "＋ Ny", false) { edit(ctx, null, onChange) })
        })
        if (list.isEmpty()) {
            card.addView(Oh.label(ctx, "Få en avisering när det är dags att väga dig, fasta eller dricka vatten. Välj tid, dagar och hur långt innan.", 13f))
        }
        for (r in list) {
            val row = Oh.hbox(ctx, 10).apply { minimumHeight = Oh.dp(ctx, 52) }
            row.addView(Oh.label(ctx, r.kind.emoji, 20f, Oh.text(ctx)).apply { minWidth = Oh.dp(ctx, 30) })
            row.addView(Oh.vbox(ctx).apply {
                addView(Oh.label(ctx, "${r.timeText}  ${r.label}", 15f, if (r.enabled) Oh.text(ctx) else Oh.dim(ctx), Oh.medium))
                addView(Oh.label(ctx, r.daysText + if (r.leadMin > 0) " · ${r.leadMin} min innan" else "", 12f))
            }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Oh.pill(ctx, if (r.enabled) "På" else "Av", r.enabled) {
                OhReminders.upsert(ctx, r.copy(enabled = !r.enabled)); onChange()
            }.apply { minWidth = Oh.dp(ctx, 56); contentDescription = if (r.enabled) "Stäng av ${r.label}" else "Slå på ${r.label}" })
            Oh.clickable(row) { edit(ctx, r, onChange) }
            card.addView(row)
        }
        if (list.any { it.enabled } && !OhReminders.canExact(ctx) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            card.addView(Oh.label(ctx, "Android kan skjuta upp aviseringen några minuter. Tillåt exakta tider så kommer den på minuten.", 12f, Oh.orange(ctx)))
            card.addView(Oh.button(ctx, "Tillåt exakta tider", false) {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
            }, Oh.lp())
        }
        return card
    }

    fun edit(ctx: Context, existing: Reminder?, onChange: () -> Unit) {
        var kind = existing?.kind ?: ReminderKind.WEIGH
        var hour = existing?.hour ?: 8
        var minute = existing?.minute ?: 0
        val days = (existing?.days ?: (1..7).toSet()).toMutableSet()
        // "1 gång/vecka": tapping a day moves the single day instead of adding one
        var weekly = days.size == 1
        var lead = existing?.leadMin ?: 10

        val v = Oh.vbox(ctx, 12).apply { val p = Oh.dp(ctx, 20); setPadding(p, Oh.dp(ctx, 12), p, 0) }
        v.addView(Oh.big(ctx, if (existing == null) "Ny påminnelse" else "Ändra påminnelse", 20f))

        val kindBox = Oh.vbox(ctx, 6)
        val text = EditText(ctx).apply {
            hint = "Vad ska du påminnas om?"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(existing?.text ?: "")
        }
        fun drawKinds() {
            kindBox.removeAllViews()
            ReminderKind.entries.chunked(3).forEach { row ->
                kindBox.addView(Oh.hbox(ctx, 6).apply {
                    row.forEach { k ->
                        addView(Oh.pill(ctx, "${k.emoji} ${k.title}", k == kind) { kind = k; drawKinds() }.apply {
                            textSize = 13f; setPadding(Oh.dp(ctx, 4), 0, Oh.dp(ctx, 4), 0); maxLines = 1
                        }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }, Oh.lp())
            }
            text.visibility = if (kind == ReminderKind.CUSTOM) View.VISIBLE else View.GONE
        }
        v.addView(Oh.label(ctx, "Vad", 13f, Oh.text(ctx), Oh.medium))
        v.addView(kindBox, Oh.lp())
        v.addView(text, Oh.lp())
        drawKinds()

        v.addView(Oh.label(ctx, "Tid", 13f, Oh.text(ctx), Oh.medium))
        lateinit var timeBtn: android.widget.TextView
        timeBtn = Oh.button(ctx, String.format("%02d:%02d", hour, minute), false) {
            TimePickerDialog(ctx, { _, h, m ->
                hour = h; minute = m; timeBtn.text = String.format("%02d:%02d", h, m)
            }, hour, minute, DateFormat.is24HourFormat(ctx)).show()
        }.apply { textSize = 22f }
        v.addView(timeBtn, Oh.lp())

        v.addView(Oh.label(ctx, "Dagar", 13f, Oh.text(ctx), Oh.medium))
        val dayRow = Oh.hbox(ctx, 4)
        val quick = Oh.hbox(ctx, 6)
        fun drawDays() {
            dayRow.removeAllViews()
            Reminder.DAY_ORDER.forEach { d ->
                dayRow.addView(Oh.pill(ctx, Reminder.DAY_LETTER[d]!!, d in days) {
                    if (weekly) { days.clear(); days.add(d) }
                    else if (!days.add(d) && days.size > 1) days.remove(d)
                    drawDays()
                }.apply { setPadding(0, 0, 0, 0); contentDescription = Reminder.DAY_SHORT[d] },
                    Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            quick.removeAllViews()
            listOf("Varje dag" to (1..7).toSet(), "Vardagar" to setOf(2, 3, 4, 5, 6), "1 gång/vecka" to null).forEach { (n, set) ->
                val sel = if (set == null) weekly else (!weekly && days == set)
                quick.addView(Oh.pill(ctx, n, sel) {
                    if (set == null) {
                        weekly = true
                        if (days.size != 1) { val keep = Reminder.DAY_ORDER.firstOrNull { it in days } ?: 2; days.clear(); days.add(keep) }
                    } else { weekly = false; days.clear(); days.addAll(set) }
                    drawDays()
                }.apply {
                    textSize = 12f; setPadding(Oh.dp(ctx, 4), 0, Oh.dp(ctx, 4), 0); maxLines = 1
                }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        drawDays()
        v.addView(dayRow, Oh.lp())
        v.addView(quick, Oh.lp())
        v.addView(Oh.label(ctx, "1 gång/vecka: tryck sedan på den veckodag du vill ha.", 12f))

        v.addView(Oh.label(ctx, "Avisera", 13f, Oh.text(ctx), Oh.medium))
        val leadRow = Oh.hbox(ctx, 4)
        fun drawLead() {
            leadRow.removeAllViews()
            listOf(0, 5, 10, 15, 30, 60).forEach { m ->
                leadRow.addView(Oh.pill(ctx, if (m == 0) "Prick" else "$m min", m == lead) { lead = m; drawLead() }.apply {
                    textSize = 12f; setPadding(0, 0, 0, 0); maxLines = 1
                }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        drawLead()
        v.addView(leadRow, Oh.lp())
        v.addView(Oh.label(ctx, "Hur långt innan tiden du vill få aviseringen.", 12f))

        val b = AlertDialog.Builder(ctx)
            .setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton("Spara") { _, _ ->
                val r = Reminder(existing?.id ?: OhReminders.newId(ctx), kind, text.text.toString().trim(),
                    hour, minute, days.toSet(), lead, true)
                OhReminders.upsert(ctx, r)
                val next = OhReminders.nextFire(r)
                if (next != null) {
                    android.widget.Toast.makeText(ctx, "Nästa avisering: " +
                        DateFormat.getMediumDateFormat(ctx).format(java.util.Date(next)) + " " +
                        DateFormat.getTimeFormat(ctx).format(java.util.Date(next)), android.widget.Toast.LENGTH_LONG).show()
                }
                onChange()
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (existing != null) b.setNeutralButton("Ta bort") { _, _ -> OhReminders.delete(ctx, existing.id); onChange() }
        b.show()
    }
}
