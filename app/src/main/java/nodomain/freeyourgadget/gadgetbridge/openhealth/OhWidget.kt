package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import java.util.Locale

/** Home-screen widget: Dagsform ring, running fast, water (+ glass) and steps. */
class OhWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        OhData.load(ctx) { snap ->
            try { render(ctx, mgr, ids, snap) } finally { pending.finish() }
        }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_WATER) {
            FastaStore(ctx).addWater(GLASS_ML)
            return
        }
        super.onReceive(ctx, intent)
    }

    companion object {
        const val ACTION_WATER = "nodomain.freeyourgadget.gadgetbridge.openhealth.WIDGET_WATER"
        private const val GLASS_ML = 250

        /** Ask every placed widget to redraw. Cheap when none are placed. */
        @JvmStatic
        fun refresh(ctx: Context) {
            val app = ctx.applicationContext
            val mgr = AppWidgetManager.getInstance(app) ?: return
            fun idsOf(c: Class<*>) = try { mgr.getAppWidgetIds(ComponentName(app, c)) } catch (_: Exception) { IntArray(0) }
            val big = idsOf(OhWidget::class.java)
            val small = OhSmallWidget.KINDS.map { (cls, kind) -> kind to idsOf(cls) }.filter { it.second.isNotEmpty() }
            if (big.isEmpty() && small.isEmpty()) return
            OhData.load(app) { snap ->
                if (big.isNotEmpty()) render(app, mgr, big, snap)
                for ((kind, ids) in small) OhSmallWidget.render(app, mgr, ids, kind, snap)
            }
        }

        internal fun openApp(ctx: Context, tab: String, code: Int): PendingIntent {
            val i = Intent(ctx, ControlCenterv2::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(ControlCenterv2.EXTRA_OPEN_TAB, tab)
            return PendingIntent.getActivity(ctx, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray, snap: OhSnapshot) {
            val f = FastaStore(ctx)
            val rv = RemoteViews(ctx.packageName, R.layout.oh_widget)
            val score = snap.dagsform
            rv.setImageViewBitmap(R.id.oh_w_ring, ring(ctx, score))
            rv.setTextViewText(R.id.oh_w_title, if (score != null) "Dagsform" else "Void OpenHealth")

            if (f.isRunning) {
                rv.setViewVisibility(R.id.oh_w_fast, View.VISIBLE)
                rv.setViewVisibility(R.id.oh_w_nofast, View.GONE)
                rv.setChronometer(R.id.oh_w_chrono, SystemClock.elapsedRealtime() - f.elapsedMs, null, true)
                rv.setTextViewText(R.id.oh_w_goal, " / ${f.goalHours} h")
            } else {
                rv.setViewVisibility(R.id.oh_w_fast, View.GONE)
                rv.setViewVisibility(R.id.oh_w_nofast, View.VISIBLE)
                rv.setChronometer(R.id.oh_w_chrono, SystemClock.elapsedRealtime(), null, false)
            }
            rv.setTextViewText(R.id.oh_w_water, "💧 " + String.format(Locale.getDefault(), "%.1f / %.1f l",
                f.waterToday() / 1000f, f.waterGoalMl / 1000f))
            rv.setTextViewText(R.id.oh_w_steps, if (snap.hasDevice)
                "👟 " + String.format(Locale.getDefault(), "%,d", snap.steps).replace(',', ' ') + " steg" else "👟 Ingen klocka")

            rv.setOnClickPendingIntent(R.id.oh_w_root, openApp(ctx, "fitness", 8100))
            rv.setOnClickPendingIntent(R.id.oh_w_ring, openApp(ctx, "fitness", 8101))
            rv.setOnClickPendingIntent(R.id.oh_w_info, openApp(ctx, "fasta", 8102))
            rv.setOnClickPendingIntent(R.id.oh_w_add, PendingIntent.getBroadcast(ctx, 8103,
                Intent(ctx, OhWidget::class.java).setAction(ACTION_WATER),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            try { mgr.updateAppWidget(ids, rv) } catch (_: Exception) { }
        }

        /** VOID gradient ring with the score in monospace. */
        private fun ring(ctx: Context, score: Int?): Bitmap = ring(ctx, score, score?.toString() ?: "–", 76)

        /** VOID gradient ring: [progress] 0–100 (null = empty track), [center] text. */
        internal fun ring(ctx: Context, progress: Int?, center: String, dp: Int): Bitmap {
            val score = progress
            val size = (dp * ctx.resources.displayMetrics.density).toInt().coerceIn(96, 320)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val stroke = size * 0.11f
            val r = RectF(stroke / 2 + 2, stroke / 2 + 2, size - stroke / 2 - 2, size - stroke / 2 - 2)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND }
            p.color = Oh.cardColor(ctx)
            c.drawArc(r, 0f, 360f, false, p)
            if (score != null) {
                p.shader = SweepGradient(size / 2f, size / 2f, Oh.voidGradient, null)
                c.save(); c.rotate(-90f, size / 2f, size / 2f)
                c.drawArc(r, 0f, 360f * score.coerceIn(0, 100) / 100f, false, p)
                c.restore()
            }
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Oh.text(ctx); textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = size * when { center.length <= 2 -> 0.32f; center.length == 3 -> 0.26f; else -> 0.2f }
            }
            val y = size / 2f - (t.descent() + t.ascent()) / 2
            c.drawText(center, size / 2f, y, t)
            return bmp
        }
    }
}
