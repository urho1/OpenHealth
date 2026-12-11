/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.health.openscale.core.bluetooth.scales.DeviceSupport
import com.health.openscale.core.service.ScannedDeviceInfo
import java.util.Locale

/** The scale card on Kropp, plus the pairing and weighing dialogs. */
object OhScaleUi {

    private fun fmt(v: Float, d: Int = 1) = String.format(Locale.getDefault(), "%.${d}f", v)

    fun card(ctx: Context, onChange: () -> Unit): View {
        val saved = OhScaleStore.saved(ctx)
        val card = Oh.card(ctx, padDp = 14, gapDp = 10)
        card.addView(Oh.label(ctx, "⚖️ VÅG", 11f, Oh.dim(ctx), Oh.medium))
        if (saved == null) {
            card.addView(Oh.label(ctx, "Koppla din våg så kommer vikt, fett, muskler, vatten och ben in automatiskt. Över 70 vågar stöds, bland annat Huawei, Xiaomi, Renpho, Eufy och Beurer.", 13f))
            card.addView(Oh.button(ctx, "Koppla våg", true, Oh.VOID_CYAN) { pair(ctx, onChange) }, Oh.lp())
        } else {
            card.addView(Oh.label(ctx, saved.model.ifBlank { saved.name }, 16f, Oh.text(ctx), Oh.heading))
            card.addView(Oh.label(ctx, saved.name + " · " + saved.address, 12f))
            card.addView(Oh.hbox(ctx, 10).apply {
                addView(Oh.button(ctx, "Glöm vågen", false) {
                    AlertDialog.Builder(ctx).setMessage("Glömma vågen? Dina mätningar finns kvar.")
                        .setPositiveButton("Glöm") { _, _ -> OhScaleStore.forget(ctx); onChange() }
                        .setNegativeButton(android.R.string.cancel, null).show()
                }, Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Oh.button(ctx, "Väg dig", true, Oh.VOID_CYAN) { weigh(ctx, saved, onChange) },
                    Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }, Oh.lp())
        }
        return card
    }

    private fun statusView(ctx: Context): Pair<LinearLayout, android.widget.TextView> {
        val v = Oh.vbox(ctx, 12).apply { gravity = Gravity.CENTER_HORIZONTAL; val p = Oh.dp(ctx, 22); setPadding(p, Oh.dp(ctx, 16), p, 0) }
        v.addView(android.widget.ProgressBar(ctx))
        val status = Oh.label(ctx, "", 14f, Oh.text(ctx)).apply { gravity = Gravity.CENTER }
        v.addView(status)
        return v to status
    }

    fun pair(ctx: Context, onChange: () -> Unit) {
        val (v, status) = statusView(ctx)
        val list = Oh.vbox(ctx, 8)
        v.addView(list, Oh.lp())
        lateinit var dlg: AlertDialog
        lateinit var session: OhScaleSession
        session = OhScaleSession(ctx, object : OhScaleSession.Listener {
            override fun onStatus(text: String) { status.text = text }
            override fun onError(text: String) { status.text = text }
            override fun onFound(info: ScannedDeviceInfo, support: DeviceSupport) {
                list.addView(Oh.card(ctx, padDp = 12, gapDp = 2).apply {
                    addView(Oh.label(ctx, support.displayName, 15f, Oh.text(ctx), Oh.medium))
                    addView(Oh.label(ctx, "${info.name} · ${info.address}", 12f))
                    Oh.clickable(this) {
                        OhScaleStore.save(ctx, SavedScale(info.address, info.name, support.displayName))
                        session.finish(); dlg.dismiss(); onChange()
                        android.widget.Toast.makeText(ctx, "Vågen är kopplad. Tryck Väg dig nästa gång du ställer dig på den.", android.widget.Toast.LENGTH_LONG).show()
                    }
                }, Oh.lp())
                status.text = "Tryck på din våg i listan."
            }
            override fun onFinished() {
                if (list.childCount == 0) status.text = "Ingen våg hittades. Ställ dig på vågen så att den vaknar och försök igen."
            }
        })
        dlg = AlertDialog.Builder(ctx).setTitle("Koppla våg")
            .setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { session.finish() }
            .show()
        session.scan()
    }

    fun weigh(ctx: Context, saved: SavedScale, onChange: () -> Unit) {
        val (v, status) = statusView(ctx)
        val result = Oh.vbox(ctx, 6)
        v.addView(result, Oh.lp())
        var got = false
        lateinit var session: OhScaleSession
        session = OhScaleSession(ctx, object : OhScaleSession.Listener {
            override fun onStatus(text: String) { if (!got && text.isNotBlank()) status.text = text }
            override fun onError(text: String) { if (!got && text.isNotBlank()) status.text = text }
            override fun onReading(r: ScaleReading) {
                if (!OhScaleStore.add(ctx, r)) return
                got = true
                status.text = "✓ Klart!"
                result.addView(Oh.big(ctx, fmt(r.weightKg) + " kg", 34f).apply { gravity = Gravity.CENTER })
                fun row(n: String, x: String?) { if (x != null) result.addView(Oh.hbox(ctx).apply {
                    addView(Oh.label(ctx, n, 14f), Oh.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(Oh.label(ctx, x, 14f, Oh.text(ctx), Oh.mono))
                }, Oh.lp()) }
                row("Kroppsfett", r.fatPct?.let { fmt(it) + " %" })
                row("Muskler", r.musclePct?.let { fmt(it) + " %" })
                row("Vatten", r.waterPct?.let { fmt(it) + " %" })
                row("Benmassa", r.boneKg?.let { fmt(it) + " kg" })
                row("Visceralt fett", r.visceral?.let { fmt(it, 0) })
                row("BMR", r.bmr?.let { fmt(it, 0) + " kcal" })
                onChange()
            }
            override fun onFinished() {
                if (!got) status.text = status.text.ifBlank { "Ingen mätning kom in. Försök igen." }
            }
        })
        AlertDialog.Builder(ctx).setTitle("Väg dig")
            .setView(android.widget.ScrollView(ctx).apply { addView(v) })
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { session.finish() }
            .show()
        session.weigh(saved)
    }
}
