/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class FastRecord(val mode: String, val start: Long, val end: Long, val goalHours: Int, val completed: Boolean) {
    val durationMs get() = end - start
    val hours get() = durationMs / 3_600_000f
}

data class JournalEntry(
    val ts: Long, val mood: String?, val symptoms: List<String>, val ratings: Map<String, Int>,
    val note: String, val fastHours: Float?,
)

data class HungerWave(val start: Long, val end: Long, val passed: Boolean, val fastHours: Float)

/** Fasting, intake, journal and hunger waves. Everything is stored locally in app preferences. */
class FastaStore(private val ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("openhealth_fasta", Context.MODE_PRIVATE)
    val content: VoidContent get() = VoidContent.get(ctx)

    init { migrate() }

    /** Version 1 used other mode keys and boolean electrolytes. */
    private fun migrate() {
        if (p.getInt("schema", 1) >= 2) return
        val map = mapOf("16:8" to "if168", "18:6" to "if168", "20:4" to "if168", "omad" to "omad",
            "vatten" to "water", "lchf" to "lchf", "agg" to "egg")
        val e = p.edit()
        p.getString("mode", null)?.let { old ->
            e.putString("mode", map[old] ?: "if168")
            if (old == "18:6") e.putInt("goal_if168", 18)
            if (old == "20:4") e.putInt("goal_if168", 20)
        }
        try {
            val old = JSONArray(p.getString("history", "[]"))
            val recs = JSONArray()
            for (i in 0 until old.length()) {
                val o = old.getJSONObject(i)
                val m = map[o.optString("mode")] ?: "if168"
                val goal = content.mode(m).goal
                val dur = (o.optLong("end") - o.optLong("start")) / 3_600_000f
                recs.put(JSONObject().put("mode", m).put("start", o.optLong("start")).put("end", o.optLong("end"))
                    .put("goal", goal).put("completed", dur >= goal * 0.9f))
            }
            e.putString("records", recs.toString()).remove("history")
        } catch (_: Exception) { }
        for ((k, v) in p.all) {
            if (k.startsWith("el_") && v == true) {
                // el_<name>_<yyyyMMdd>  ->  dose_<name>_<yyyyMMdd> = 1
                val parts = k.split("_")
                if (parts.size == 3) {
                    val name = if (parts[1] == "kalium") "potassium" else parts[1]
                    e.putInt("dose_${name}_${parts[2]}", 1)
                }
                e.remove(k)
            }
        }
        e.putInt("schema", 2).apply()
    }

    var modeId: String
        get() = content.mode(p.getString("mode", "if168")).id
        set(v) = p.edit().putString("mode", v).apply()

    val mode: VoidMode get() = content.mode(modeId)

    fun goalFor(m: VoidMode): Int = p.getInt("goal_" + m.id, m.goal).coerceIn(m.min, m.max)
    fun setGoal(m: VoidMode, h: Int) {
        p.edit().putInt("goal_" + m.id, h.coerceIn(m.min, m.max)).commit()
        OhFastAlerts.reschedule(ctx)
    }
    val goalHours: Int get() = goalFor(mode)

    /** Start of the running fast or diet period, or 0 when none is running. */
    var start: Long
        get() = p.getLong("start", 0L)
        set(v) = p.edit().putLong("start", v).apply()

    val isRunning get() = start > 0L
    val elapsedMs get() = if (isRunning) System.currentTimeMillis() - start else 0L
    val elapsedHours get() = elapsedMs / 3_600_000f

    fun begin(at: Long = System.currentTimeMillis()) {
        p.edit().putLong("start", at).commit()
        OhFastAlerts.reschedule(ctx)
        OhWidget.refresh(ctx)
    }

    fun finish(at: Long = System.currentTimeMillis()): FastRecord? {
        if (!isRunning) return null
        val goal = goalHours
        val rec = FastRecord(modeId, start, at, goal, (at - start) >= goal * 0.9f * 3_600_000f)
        val arr = json("records")
        arr.put(JSONObject().put("mode", rec.mode).put("start", rec.start).put("end", rec.end)
            .put("goal", rec.goalHours).put("completed", rec.completed))
        p.edit().putString("records", tail(arr, 1000).toString()).putLong("start", 0L).commit()
        OhFastAlerts.onFinished(ctx, at)
        OhWidget.refresh(ctx)
        return rec
    }

    fun records(): List<FastRecord> = json("records").let { a ->
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            FastRecord(o.optString("mode", "if168"), o.optLong("start"), o.optLong("end"), o.optInt("goal"), o.optBoolean("completed"))
        }
    }

    // ── Intake (per day)
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.ROOT)
    fun dayKey(t: Long = System.currentTimeMillis()): String = dayFmt.format(Date(t))

    var waterGoalMl: Int
        get() = p.getInt("water_goal", 2500)
        set(v) = p.edit().putInt("water_goal", v).apply()

    fun waterToday(): Int = p.getInt("water_" + dayKey(), 0)
    fun addWater(ml: Int) {
        val k = "water_" + dayKey()
        p.edit().putInt(k, maxOf(0, p.getInt(k, 0) + ml)).apply()
        OhWidget.refresh(ctx)
    }

    fun doses(name: String, day: String = dayKey()): Int = p.getInt("dose_${name}_$day", 0)
    fun addDose(name: String, d: Int) {
        val k = "dose_${name}_" + dayKey()
        p.edit().putInt(k, maxOf(0, p.getInt(k, 0) + d)).apply()
    }

    /** Days (yyyyMMdd) where the water goal was reached. */
    fun waterGoalDays(): Int = p.all.count { (k, v) -> k.startsWith("water_") && k != "water_goal" && (v as? Int ?: 0) >= waterGoalMl }

    /** Longest run of consecutive days with any electrolyte logged. */
    fun electrolyteBestRun(): Int {
        val days = p.all.filter { (k, v) -> k.startsWith("dose_") && (v as? Int ?: 0) > 0 }
            .keys.map { it.substringAfterLast('_') }.toSortedSet()
        return longestRun(days)
    }

    fun electrolyteDays(): Set<String> = p.all.filter { (k, v) -> k.startsWith("dose_") && (v as? Int ?: 0) > 0 }
        .keys.map { it.substringAfterLast('_') }.toSet()

    // ── Journal
    fun journal(): List<JournalEntry> = json("journal").let { a ->
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            val sy = o.optJSONArray("symptoms") ?: JSONArray()
            val ra = o.optJSONObject("ratings") ?: JSONObject()
            JournalEntry(o.optLong("ts"), o.optString("mood").ifEmpty { null },
                (0 until sy.length()).map { i -> sy.getString(i) },
                ra.keys().asSequence().associateWith { k -> ra.optInt(k) },
                o.optString("note"), if (o.has("fastH")) o.optDouble("fastH").toFloat() else null)
        }
    }

    fun addJournal(e: JournalEntry) {
        val arr = json("journal")
        arr.put(JSONObject().put("ts", e.ts).put("mood", e.mood ?: "")
            .put("symptoms", JSONArray(e.symptoms)).put("ratings", JSONObject(e.ratings as Map<*, *>))
            .put("note", e.note).apply { e.fastHours?.let { put("fastH", it.toDouble()) } })
        p.edit().putString("journal", tail(arr, 2000).toString()).apply()
    }

    fun deleteJournal(ts: Long) {
        val arr = json("journal")
        val out = JSONArray()
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optLong("ts") != ts) out.put(arr.get(i))
        p.edit().putString("journal", out.toString()).apply()
    }

    // ── Hunger waves
    fun waves(): List<HungerWave> = json("waves").let { a ->
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            HungerWave(o.optLong("start"), o.optLong("end"), o.optBoolean("passed", true), o.optDouble("fastH", 0.0).toFloat())
        }
    }

    fun addWave(w: HungerWave) {
        val arr = json("waves")
        arr.put(JSONObject().put("start", w.start).put("end", w.end).put("passed", w.passed).put("fastH", w.fastHours.toDouble()))
        p.edit().putString("waves", tail(arr, 1000).toString()).apply()
    }

    // ── Achievements (unlock times)
    fun unlocked(): Map<String, Long> {
        val o = try { JSONObject(p.getString("ach", "{}")) } catch (_: Exception) { JSONObject() }
        return o.keys().asSequence().associateWith { o.optLong(it) }
    }

    fun unlock(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val o = try { JSONObject(p.getString("ach", "{}")) } catch (_: Exception) { JSONObject() }
        val now = System.currentTimeMillis()
        ids.forEach { if (!o.has(it)) o.put(it, now) }
        p.edit().putString("ach", o.toString()).apply()
    }

    private fun json(key: String): JSONArray = try { JSONArray(p.getString(key, "[]")) } catch (_: Exception) { JSONArray() }
    private fun tail(a: JSONArray, max: Int): JSONArray {
        if (a.length() <= max) return a
        val out = JSONArray()
        for (i in a.length() - max until a.length()) out.put(a.get(i))
        return out
    }

    companion object {
        val keyFmt = SimpleDateFormat("yyyyMMdd", Locale.ROOT)

        /** Longest run of consecutive calendar days in a set of yyyyMMdd keys. */
        fun longestRun(days: Collection<String>): Int {
            var best = 0; var run = 0; var prev: String? = null
            for (k in days.toSortedSet()) {
                run = if (prev != null && nextDay(prev) == k) run + 1 else 1
                best = maxOf(best, run); prev = k
            }
            return best
        }

        fun nextDay(k: String): String {
            val c = Calendar.getInstance(); c.time = keyFmt.parse(k) ?: return ""
            c.add(Calendar.DAY_OF_MONTH, 1)
            return keyFmt.format(c.time)
        }

        fun daysBetween(start: Long, end: Long): List<String> {
            val out = ArrayList<String>()
            val c = Calendar.getInstance(); c.timeInMillis = start
            var guard = 0
            while (c.timeInMillis <= end && guard++ < 4000) {
                out += keyFmt.format(c.time)
                c.add(Calendar.DAY_OF_MONTH, 1)
            }
            val last = keyFmt.format(Date(end))
            if (out.lastOrNull() != last) out += last
            return out
        }
    }
}

/** Manually entered weights, used until (and alongside) a connected scale. */
class KroppStore(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("openhealth_kropp", Context.MODE_PRIVATE)

    fun manualWeights(): List<Pair<Long, Float>> {
        val arr = try { JSONArray(p.getString("weights", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONArray(it)
            o.getLong(0) to o.getDouble(1).toFloat()
        }
    }

    fun addWeight(kg: Float, at: Long = System.currentTimeMillis()) {
        val arr = try { JSONArray(p.getString("weights", "[]")) } catch (e: Exception) { JSONArray() }
        arr.put(JSONArray().put(at).put(kg.toDouble()))
        p.edit().putString("weights", arr.toString()).apply()
    }
}
