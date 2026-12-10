/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of OpenHealth, based on Gadgetbridge and Pulse.

    OpenHealth is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Small view-building helpers so the OpenHealth screens stay readable without XML. */
object Oh {
    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).roundToInt()
    fun dpf(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density
    fun col(ctx: Context, res: Int): Int = ContextCompat.getColor(ctx, res)

    fun bg(ctx: Context) = col(ctx, R.color.pulse_bg)
    fun cardColor(ctx: Context) = col(ctx, R.color.pulse_card)
    fun cardAlt(ctx: Context) = col(ctx, R.color.pulse_card_alt)
    fun text(ctx: Context) = col(ctx, R.color.pulse_text)
    fun dim(ctx: Context) = col(ctx, R.color.pulse_text_dim)
    fun accent(ctx: Context) = GBApplication.getAccentColor(ctx)
    fun orange(ctx: Context) = col(ctx, R.color.pulse_ring_cal)
    fun red(ctx: Context) = col(ctx, R.color.pulse_ring_hr)
    fun blue(ctx: Context) = col(ctx, R.color.pulse_neon_cyan)
    fun purple(ctx: Context) = col(ctx, R.color.pulse_purple)
    val VOID_CYAN = 0xFF00D4FF.toInt()
    val VOID_BLUE = 0xFF4488FF.toInt()
    val VOID_PURPLE = 0xFF9944FF.toInt()
    val voidGradient get() = intArrayOf(VOID_CYAN, VOID_BLUE, VOID_PURPLE, VOID_CYAN)

    /** Root for a tab: fixed header on top, scrolling body below (so nothing slides under the toolbar). */
    fun screen(ctx: Context, header: View, body: LinearLayout): LinearLayout = vbox(ctx).apply {
        setBackgroundColor(bg(ctx))
        val p = dp(ctx, 20)
        header.setPadding(p, dp(ctx, 8), p, dp(ctx, 10))
        addView(header, lp())
        addView(androidx.core.widget.NestedScrollView(ctx).apply {
            isFillViewport = true
            body.setPadding(p, dp(ctx, 4), p, dp(ctx, 28))
            addView(body)
        }, lp(h = 0, weight = 1f))
    }

    val heading: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    /** VOID shows numbers in monospace. */
    val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun vbox(ctx: Context, gapDp: Int = 0): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        if (gapDp > 0) {
            dividerDrawable = spacer(ctx, gapDp)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
    }

    fun hbox(ctx: Context, gapDp: Int = 0): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (gapDp > 0) {
            dividerDrawable = spacer(ctx, gapDp)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
    }

    private fun spacer(ctx: Context, gapDp: Int) = GradientDrawable().apply {
        setSize(dp(ctx, gapDp), dp(ctx, gapDp))
        setColor(0)
    }

    /** A rounded card surface with a hairline border. */
    fun card(ctx: Context, padDp: Int = 16, radiusDp: Int = 20, gapDp: Int = 8): LinearLayout =
        vbox(ctx, gapDp).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpf(ctx, radiusDp.toFloat())
                setColor(cardColor(ctx))
                setStroke(dp(ctx, 1), cardAlt(ctx))
            }
            val p = dp(ctx, padDp)
            setPadding(p, p, p, p)
        }

    fun label(ctx: Context, s: CharSequence, sizeSp: Float = 13f, color: Int = dim(ctx),
              face: Typeface? = null): TextView = TextView(ctx).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        if (face != null) typeface = face
        setLineSpacing(0f, 1.2f)
    }

    /** Large text: numbers in VOID's monospace, words in its serif display face. */
    fun big(ctx: Context, s: CharSequence, sizeSp: Float = 26f): TextView =
        label(ctx, s, sizeSp, text(ctx), if (s.any { it.isDigit() }) mono else heading)

    fun pill(ctx: Context, s: CharSequence, selected: Boolean, onClick: () -> Unit): TextView =
        label(ctx, s, 14f, if (selected) text(ctx) else dim(ctx), medium).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 40)
            setPadding(dp(ctx, 16), 0, dp(ctx, 16), 0)
            background = GradientDrawable().apply {
                cornerRadius = dpf(ctx, 20f)
                setColor(if (selected) cardAlt(ctx) else 0)
                setStroke(dp(ctx, 1), cardAlt(ctx))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun button(ctx: Context, s: CharSequence, filled: Boolean, fill: Int = accent(ctx),
               onClick: () -> Unit): TextView =
        label(ctx, s, 15f, if (filled) bg(ctx) else text(ctx), medium).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 48)
            setPadding(dp(ctx, 18), 0, dp(ctx, 18), 0)
            background = GradientDrawable().apply {
                cornerRadius = dpf(ctx, 24f)
                setColor(if (filled) fill else 0)
                if (!filled) setStroke(dp(ctx, 1), cardAlt(ctx))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
           weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    fun clickable(v: View, onClick: () -> Unit) {
        v.isClickable = true
        v.isFocusable = true
        v.setOnClickListener { onClick() }
    }
}

/** Circular progress ring. */
class OhRingView(ctx: Context, private val strokeDp: Float = 12f) : View(ctx) {
    var progress = 0f
        set(v) { field = max(0f, min(1f, v)); invalidate() }
    var color = Oh.accent(ctx)
        set(v) { field = v; invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Oh.cardAlt(ctx); strokeWidth = Oh.dpf(ctx, strokeDp)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = Oh.dpf(ctx, strokeDp)
    }
    private val box = RectF()
    /** Optional sweep gradient along the arc (VOID cyan → purple). */
    var gradient: IntArray? = null
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        val half = arc.strokeWidth / 2f
        box.set(half, half, width - half, height - half)
        c.drawArc(box, 0f, 360f, false, track)
        if (progress > 0f) {
            val g = gradient
            if (g != null && g.size >= 2) {
                val sg = android.graphics.SweepGradient(width / 2f, height / 2f, g, null)
                val m = android.graphics.Matrix(); m.setRotate(-90f, width / 2f, height / 2f)
                sg.setLocalMatrix(m)
                arc.shader = sg
            } else {
                arc.shader = null
                arc.color = color
            }
            c.drawArc(box, -90f, 360f * progress, false, arc)
        }
    }
}

/** A horizontal rounded bar made of coloured segments (weights are relative). */
class OhSegBar(ctx: Context) : View(ctx) {
    private var segs: List<Pair<Float, Int>> = emptyList()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val box = RectF()

    fun set(segments: List<Pair<Float, Int>>) { segs = segments; invalidate() }

    /** Convenience: a progress bar with value colour over the track colour. */
    fun progress(fraction: Float, color: Int) {
        val f = max(0f, min(1f, fraction))
        set(listOf(f to color, (1f - f) to Oh.cardAlt(context)))
    }

    override fun onDraw(c: Canvas) {
        val total = segs.sumOf { it.first.toDouble() }.toFloat()
        val r = height / 2f
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        clip.reset()
        clip.addRoundRect(box, r, r, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        paint.color = Oh.cardAlt(context)
        c.drawRect(box, paint)
        if (total > 0f) {
            var x = 0f
            for ((w, col) in segs) {
                val segW = width * (w / total)
                paint.color = col
                c.drawRect(x, 0f, x + segW, height.toFloat(), paint)
                x += segW
            }
        }
        c.restore()
    }
}

/** Minimal line chart for trends. */
class OhSparkView(ctx: Context) : View(ctx) {
    private var values: List<Float> = emptyList()
    var color = Oh.accent(ctx)
    var showDot = false
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = Oh.dpf(ctx, 2.2f)
        strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    fun set(v: List<Float>) { values = v; invalidate() }

    override fun onDraw(c: Canvas) {
        if (values.size < 2) return
        val lo = values.minOrNull()!!
        val hi = values.maxOrNull()!!
        val span = if (hi - lo < 0.0001f) 1f else hi - lo
        val pad = Oh.dpf(context, 5f)
        val w = width - pad * 2
        val h = height - pad * 2
        path.reset()
        var lastX = 0f
        var lastY = 0f
        values.forEachIndexed { i, v ->
            val x = pad + w * i / (values.size - 1)
            val y = pad + h * (1f - (v - lo) / span)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            lastX = x; lastY = y
        }
        line.color = color
        c.drawPath(path, line)
        if (showDot) {
            dot.color = color
            c.drawCircle(lastX, lastY, Oh.dpf(context, 4f), dot)
        }
    }
}
