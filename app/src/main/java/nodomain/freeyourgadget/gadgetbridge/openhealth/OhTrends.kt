/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ActivityChartsActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Day-by-day series for the Sömn and Hälsa screens (oldest first, null = no data that day). */
data class OhTrends(
    val dayStarts: List<Long> = emptyList(),
    val sleepMin: List<Int> = emptyList(),
    val sleepScore: List<Int?> = emptyList(),
    val hrv: List<Int?> = emptyList(),
    val restingHr: List<Int?> = emptyList(),
    val stress: List<Int?> = emptyList(),
    val energyToday: List<Float> = emptyList(),
    val stressToday: List<Float> = emptyList(),
) {
    fun avg(l: List<Int?>, last: Int = 7): Int? =
        l.takeLast(last).filterNotNull().filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
}

object OhTrendData {
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    const val DAYS = 30

    fun load(ctx: Context, done: (OhTrends) -> Unit) {
        exec.execute {
            val t = try { read() } catch (_: Exception) { OhTrends() }
            main.post { done(t) }
        }
    }

    private fun dayStart(back: Int): Long = GregorianCalendar.getInstance().apply {
        add(Calendar.DAY_OF_MONTH, -back)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun read(): OhTrends {
        val devices: List<GBDevice> = GBApplication.app().deviceManager.devices
        val starts = (DAYS - 1 downTo 0).map { dayStart(it) }
        if (devices.isEmpty()) return OhTrends(dayStarts = starts)
        val dev = devices[0]
        val c = dev.deviceCoordinator
        val now = System.currentTimeMillis()
        val from = starts.first()
        fun idx(ts: Long): Int = starts.indexOfLast { ts >= it }

        GBApplication.acquireDbReadOnly().use { db ->
            val s = db.daoSession
            val sleep = starts.map { st ->
                var m = 0L
                for (d in devices) try {
                    m += DailyTotals.getDailyTotalsForDevice(d, GregorianCalendar.getInstance().apply { timeInMillis = st }, db).sleep
                } catch (_: Exception) { }
                m.toInt()
            }
            fun <T> daily(samples: List<T>, ts: (T) -> Long, v: (T) -> Int, mode: String): List<Int?> {
                val buckets = List(DAYS) { ArrayList<Int>() }
                for (x in samples) { val i = idx(ts(x)); val value = v(x); if (i >= 0 && value > 0) buckets[i] += value }
                return buckets.map { b -> if (b.isEmpty()) null else if (mode == "last") b.last() else if (mode == "max") b.max() else b.average().roundToInt() }
            }
            val score = try { daily(c.getSleepScoreProvider(dev, s)?.getAllSamples(from, now).orEmpty(), { it.timestamp }, { it.sleepScore }, "max") } catch (_: Exception) { List(DAYS) { null } }
            val hrv = try { daily(c.getHrvValueSampleProvider(dev, s)?.getAllSamples(from, now).orEmpty(), { it.timestamp }, { it.value }, "avg") } catch (_: Exception) { List(DAYS) { null } }
            val rhr = try { daily(c.getHeartRateRestingSampleProvider(dev, s)?.getAllSamples(from, now).orEmpty(), { it.timestamp }, { it.heartRate }, "last") } catch (_: Exception) { List(DAYS) { null } }
            val stressAll = try { c.getStressSampleProvider(dev, s)?.getAllSamples(from, now).orEmpty() } catch (_: Exception) { emptyList() }
            val stress = daily(stressAll, { it.timestamp }, { it.stress }, "avg")
            val today = starts.last()
            val stressToday = stressAll.filter { it.timestamp >= today && it.stress in 1..100 }.map { it.stress.toFloat() }
            val energyToday = try {
                c.getBodyEnergySampleProvider(dev, s)?.getAllSamples(today, now).orEmpty().filter { it.energy in 0..100 }.map { it.energy.toFloat() }
            } catch (_: Exception) { emptyList() }
            return OhTrends(starts, sleep, score, hrv, rhr, stress, energyToday, stressToday)
        }
    }

    fun openChart(ctx: Context, tab: String) {
        val devices = GBApplication.app().deviceManager.devices
        if (devices.isEmpty()) return
        ctx.startActivity(Intent(ctx, ActivityChartsActivity::class.java).apply {
            putExtra(GBDevice.EXTRA_DEVICE, devices[0])
            putExtra(ActivityChartsActivity.EXTRA_SINGLE_FRAGMENT_NAME, tab)
        })
    }
}

/** Simple bar chart with an optional dashed goal line; null values leave a gap. */
class OhBarsView(ctx: Context) : View(ctx) {
    private var values: List<Float?> = emptyList()
    private var goal: Float? = null
    var color = Oh.VOID_CYAN
    var highlightLast = true
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = Oh.dpf(ctx, 1.5f)
        pathEffect = DashPathEffect(floatArrayOf(Oh.dpf(ctx, 4f), Oh.dpf(ctx, 4f)), 0f)
        color = Oh.dim(ctx)
    }
    private val r = RectF()

    fun set(v: List<Float?>, goal: Float? = null) { values = v; this.goal = goal; invalidate() }

    override fun onDraw(c: Canvas) {
        if (values.isEmpty()) return
        val max = maxOf(values.filterNotNull().maxOrNull() ?: 0f, goal ?: 0f).takeIf { it > 0f } ?: return
        val n = values.size
        val gap = Oh.dpf(context, 3f)
        val w = (width - gap * (n - 1)) / n
        values.forEachIndexed { i, v ->
            val x = i * (w + gap)
            if (v == null || v <= 0f) {
                bar.color = Oh.cardAlt(context)
                r.set(x, height - Oh.dpf(context, 3f), x + w, height.toFloat())
            } else {
                bar.color = color
                bar.alpha = if (!highlightLast || i == n - 1) 255 else 150
                r.set(x, height * (1f - v / max), x + w, height.toFloat())
            }
            c.drawRoundRect(r, w / 3, w / 3, bar)
        }
        goal?.let { g -> val y = height * (1f - g / max); c.drawLine(0f, y, width.toFloat(), y, line) }
    }
}
