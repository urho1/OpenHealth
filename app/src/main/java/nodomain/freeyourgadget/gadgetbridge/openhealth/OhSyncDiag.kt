package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.GarminSleepStageSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.PendingFileProvider
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminEventSampleProvider
import java.io.File
import java.util.concurrent.Executors

/** Plain-language sync check: what has actually arrived from the watch? */
object OhSyncDiag {
    private val exec = Executors.newSingleThreadExecutor()

    fun run(ctx: Context, done: (String) -> Unit) {
        val app = ctx.applicationContext
        exec.execute {
            val out = try { collect(app) } catch (e: Exception) { "Kunde inte läsa databasen: ${e.javaClass.simpleName}" }
            Handler(Looper.getMainLooper()).post { done(out) }
        }
    }

    private fun ago(ctx: Context, t: Long?): String =
        if (t == null || t <= 0) "aldrig" else DateUtils.getRelativeDateTimeString(ctx, t,
            DateUtils.MINUTE_IN_MILLIS, DateUtils.WEEK_IN_MILLIS, 0).toString()

    private fun collect(ctx: Context): String {
        val devices = GBApplication.app().deviceManager.devices
        if (devices.isEmpty()) return "Ingen klocka parkopplad."
        val lines = ArrayList<String>()
        val now = System.currentTimeMillis()
        GBApplication.acquireDB().use { h ->
            val s = h.daoSession
            for (d in devices) {
                lines += "${d.aliasOrName} (${d.getStateString(ctx)})"
                val act = try { d.deviceCoordinator.getSampleProvider(d, s)?.latestActivitySample?.timestamp?.toLong()?.times(1000) } catch (_: Exception) { null }
                lines += "• Senaste minutdata: ${ago(ctx, act)}"
                if (d.deviceCoordinator.javaClass.name.contains(".garmin.")) {
                    val stages = try { GarminSleepStageSampleProvider(d, s).getAllSamples(now - 4 * 86_400_000L, now) } catch (_: Exception) { emptyList() }
                    lines += "• Sömnfaser senaste 4 dygnen: ${stages.size} st" +
                        (stages.maxOfOrNull { it.timestamp }?.let { ", senast ${ago(ctx, it)}" } ?: "")
                    val ev = try { GarminEventSampleProvider(d, s).getSleepEvents(now - 4 * 86_400_000L, now) } catch (_: Exception) { emptyList() }
                    lines += "• Sömnhändelser: ${ev.size} st" +
                        (ev.maxOfOrNull { it.timestamp }?.let { ", senast ${ago(ctx, it)}" } ?: "")
                    val pending = try { PendingFileProvider(d, s).allPendingFiles.size } catch (_: Exception) { -1 }
                    if (pending >= 0) lines += "• Filer som väntar på att läsas in: $pending"
                    val dir = try { d.deviceCoordinator.getWritableExportDirectory(d, false) } catch (_: Exception) { null }
                    val sleepFile = dir?.let { latest(File(it, "SLEEP")) }
                    lines += "• Senaste sömnfil från klockan: " + (sleepFile?.let { ago(ctx, it.lastModified()) } ?: "ingen")
                    val mon = dir?.let { latest(File(it, "MONITOR")) }
                    lines += "• Senaste aktivitetsfil: " + (mon?.let { ago(ctx, it.lastModified()) } ?: "ingen")
                    val types = dir?.listFiles()?.filter { it.isDirectory }?.map { t ->
                        val files = t.walkTopDown().filter { it.isFile }.toList()
                        val first = files.minOfOrNull { it.lastModified() } ?: 0L
                        "${t.name} ${files.size} (från ${android.text.format.DateFormat.format("d/M", first)})"
                    }?.sorted().orEmpty()
                    lines += "• Filtyper: " + (if (types.isEmpty()) "inga" else types.joinToString(", "))
                }
            }
        }
        return lines.joinToString("\n")
    }

    private fun latest(dir: File): File? =
        dir.walkTopDown().filter { it.isFile }.maxByOrNull { it.lastModified() }
}
