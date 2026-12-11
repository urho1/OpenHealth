/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.os.Handler
import android.os.Looper
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.charts.SleepAnalysis
import nodomain.freeyourgadget.gadgetbridge.devices.GarminIntensityMinutesSampleProvider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import org.slf4j.LoggerFactory
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Everything the OpenHealth screens need for "today", read from the local database. */
data class OhSnapshot(
    val hasDevice: Boolean = false,
    val steps: Int = 0,
    val stepsGoal: Int = 8000,
    val intensityToday: Int? = null,
    val sleepMin: Int = 0,
    val deepMin: Int = 0,
    val lightMin: Int = 0,
    val remMin: Int = 0,
    val awakeMin: Int = 0,
    val sleepScore: Int? = null,
    val bedtime: Date? = null,
    val wake: Date? = null,
    val sleepWeek: List<Int> = emptyList(),
    val sleepGoalMin: Int = 480,
    val bodyEnergy: Int? = null,
    val hrv: Int? = null,
    val hrvBaseline: Int? = null,
    val restingHr: Int? = null,
    val stress: Int? = null,
    val spo2: Int? = null,
    val respiration: Int? = null,
    /** (timestamp ms, kg), oldest first; scale and manual entries merged. */
    val weights: List<Pair<Long, Float>> = emptyList(),
    val heightCm: Int = 0,
) {
    /**
     * Dagsform: OpenHealth's own readiness score (0–100). A weighted mix of sleep score,
     * Body Battery, last night's HRV against the 7-day baseline, and (inverted) stress.
     * Missing parts are left out and the rest re-weighted.
     */
    val dagsform: Int?
        get() {
            val parts = ArrayList<Pair<Double, Double>>()
            sleepScore?.let { parts += it.toDouble() to 0.35 }
            bodyEnergy?.let { parts += it.toDouble() to 0.35 }
            if (hrv != null && hrvBaseline != null && hrvBaseline > 0) {
                val ratio = hrv.toDouble() / hrvBaseline
                parts += (50.0 + (ratio - 1.0) * 250.0).coerceIn(0.0, 100.0) to 0.20
            }
            stress?.let { parts += (100.0 - it).coerceIn(0.0, 100.0) to 0.10 }
            if (parts.isEmpty()) return null
            val w = parts.sumOf { it.second }
            return (parts.sumOf { it.first * it.second } / w).roundToInt().coerceIn(0, 100)
        }

    val latestWeight: Pair<Long, Float>? get() = weights.lastOrNull()

    val bmi: Float?
        get() {
            val kg = latestWeight?.second ?: return null
            if (heightCm < 100) return null
            val m = heightCm / 100f
            return kg / (m * m)
        }
}

object OhData {
    private val LOG = LoggerFactory.getLogger(OhData::class.java)
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun load(ctx: Context, done: (OhSnapshot) -> Unit) {
        val app = ctx.applicationContext
        exec.execute {
            val s = try { read(app) } catch (e: Exception) {
                LOG.warn("OpenHealth: snapshot failed", e); OhSnapshot()
            }
            main.post { done(s) }
        }
    }

    private fun dayStart(offsetDays: Int = 0): Calendar = GregorianCalendar.getInstance().apply {
        add(Calendar.DAY_OF_MONTH, offsetDays)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private fun read(ctx: Context): OhSnapshot {
        val user = ActivityUser()
        val manual = KroppStore(ctx).manualWeights() + OhScaleStore.readings(ctx).map { it.ts to it.weightKg }
        val devices: List<GBDevice> = GBApplication.app().deviceManager.devices
        if (devices.isEmpty()) {
            return OhSnapshot(weights = manual.sortedBy { it.first }, heightCm = user.heightCm,
                stepsGoal = user.stepsGoal, sleepGoalMin = user.sleepDurationGoal)
        }
        val now = System.currentTimeMillis()
        val todayStart = dayStart().timeInMillis
        var snap = OhSnapshot(hasDevice = true, stepsGoal = user.stepsGoal, sleepGoalMin = user.sleepDurationGoal,
            heightCm = user.heightCm)

        GBApplication.acquireDbReadOnly().use { db ->
            val session = db.daoSession
            val primary = devices[0]
            val c = primary.deviceCoordinator
            val today = GregorianCalendar.getInstance()

            var steps = 0L
            for (d in devices) {
                try { steps += DailyTotals.getDailyTotalsForDevice(d, today, db).steps } catch (_: Exception) { }
            }

            fun <T> latest(block: () -> T?): T? = try { block() } catch (_: Exception) { null }

            val energy = latest { c.getBodyEnergySampleProvider(primary, session)?.getLatestSample(now) }
                ?.takeIf { it.timestamp >= todayStart }?.energy
            val stress = latest { c.getStressSampleProvider(primary, session)?.getLatestSample(now) }
                ?.takeIf { it.timestamp >= todayStart }?.stress
            val spo2 = latest { c.getSpo2SampleProvider(primary, session)?.getLatestSample(now) }
                ?.takeIf { it.timestamp >= todayStart - 12 * 3600_000L }?.spo2
            val rhr = latest { c.getHeartRateRestingSampleProvider(primary, session)?.getLatestSample(now) }
                ?.takeIf { it.timestamp >= todayStart - 12 * 3600_000L && it.heartRate > 0 }?.heartRate
            val resp = latest { c.getRespiratoryRateSampleProvider(primary, session)?.getLatestSample(now) }
                ?.takeIf { it.timestamp >= todayStart - 12 * 3600_000L }?.respiratoryRate?.roundToInt()

            var hrv: Int? = null
            var hrvBase: Int? = null
            try {
                val hp = c.getHrvValueSampleProvider(primary, session)
                hrv = hp?.getLatestSample(now)?.takeIf { it.timestamp >= todayStart - 12 * 3600_000L }?.value
                val week = hp?.getAllSamples(dayStart(-7).timeInMillis, todayStart).orEmpty().map { it.value }.filter { it > 0 }
                if (week.size >= 3) hrvBase = week.average().roundToInt()
            } catch (_: Exception) { }

            var intensity: Int? = null
            try {
                var t = 0
                for (im in GarminIntensityMinutesSampleProvider(primary, session).getAllSamples(todayStart, now)) {
                    t += (im.moderate ?: 0) + (im.vigorous ?: 0) * 2
                }
                intensity = t
            } catch (_: Exception) { }

            // Last night's main sleep session (ending before noon today).
            var score: Int? = null
            for (d in devices) {
                val x = latest { d.deviceCoordinator.getSleepScoreProvider(d, session)?.getLatestSample(now) }
                if (x != null && x.timestamp >= todayStart - 12 * 3600_000L && x.sleepScore > 0) {
                    score = maxOf(score ?: 0, x.sleepScore)
                }
            }
            val noon = dayStart().apply { set(Calendar.HOUR_OF_DAY, 12) }.timeInMillis.coerceAtMost(now)
            val toSec = (noon / 1000L).toInt()
            var best: SleepAnalysis.SleepSession? = null
            var bestAsleep = -1L
            for (d in devices) {
                try {
                    val samples = d.deviceCoordinator.getSampleProvider(d, session)
                        ?.getAllActivitySamples(toSec - 24 * 3600, toSec) ?: continue
                    for (ss in SleepAnalysis().calculateSleepSessions(samples)) {
                        val asleep = ss.lightSleepDuration + ss.deepSleepDuration + ss.remSleepDuration
                        if (asleep > bestAsleep) { bestAsleep = asleep; best = ss }
                    }
                } catch (_: Exception) { }
            }
            val deep = ((best?.deepSleepDuration ?: 0L) / 60).toInt()
            val light = ((best?.lightSleepDuration ?: 0L) / 60).toInt()
            val rem = ((best?.remSleepDuration ?: 0L) / 60).toInt()
            val awake = ((best?.awakeSleepDuration ?: 0L) / 60).toInt()
            val asleep = deep + light + rem
            if (score == null && asleep > 0 && user.sleepDurationGoal > 0) {
                var sc = 70.0 * asleep / user.sleepDurationGoal
                if (asleep + awake > 0) sc += 30.0 * (deep + rem) / (asleep + awake)
                score = sc.roundToInt().coerceIn(1, 100)
            }

            val sleepWeek = (6 downTo 0).map { back ->
                var m = 0L
                val day = dayStart(-back)
                for (d in devices) {
                    try { m += DailyTotals.getDailyTotalsForDevice(d, day, db).sleep } catch (_: Exception) { }
                }
                m.toInt()
            }

            // Weights: every device that stores them (scales), plus manual entries.
            val weights = ArrayList<Pair<Long, Float>>(manual)
            val since = dayStart(-365).timeInMillis
            for (d in devices) {
                try {
                    d.deviceCoordinator.getWeightSampleProvider(d, session)?.getAllSamples(since, now).orEmpty()
                        .filter { it.weightKg > 0f }
                        .forEach { weights += it.timestamp to it.weightKg }
                } catch (_: Exception) { }
            }

            snap = snap.copy(
                steps = steps.toInt(), intensityToday = intensity,
                sleepMin = asleep, deepMin = deep, lightMin = light, remMin = rem, awakeMin = awake,
                sleepScore = score, bedtime = best?.sleepStart, wake = best?.sleepEnd, sleepWeek = sleepWeek,
                bodyEnergy = energy, hrv = hrv, hrvBaseline = hrvBase, restingHr = rhr, stress = stress,
                spo2 = spo2, respiration = resp, weights = weights.sortedBy { it.first },
            )
        }
        return snap
    }
}
