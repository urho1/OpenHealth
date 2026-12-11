/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Backup of everything Void OpenHealth stores itself (fasting, journal, waves, achievements,
 * weights, scale readings, sleep ratings, reminders), plus import of a backup from the VOID web app.
 * Watch data lives in Gadgetbridge's database and has its own export under settings.
 */
object OhBackup {
    private val PREFS = listOf("openhealth_fasta", "openhealth_kropp", "openhealth_reminders", "openhealth_sleep",
        "openhealth_scale", "openhealth_scale_driver")
    private const val META = "openhealth_backup_meta"

    fun fileName(): String = "void-openhealth-" + SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date()) + ".json"

    fun lastExport(ctx: Context): Long = ctx.getSharedPreferences(META, Context.MODE_PRIVATE).getLong("last", 0L)

    // ───────────────────────────── Own format

    fun build(ctx: Context): JSONObject {
        val prefs = JSONObject()
        for (name in PREFS) {
            val o = JSONObject()
            for ((k, v) in ctx.getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                val t = when (v) {
                    is String -> JSONObject().put("t", "s").put("v", v)
                    is Int -> JSONObject().put("t", "i").put("v", v)
                    is Long -> JSONObject().put("t", "l").put("v", v)
                    is Boolean -> JSONObject().put("t", "b").put("v", v)
                    is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                    is Set<*> -> JSONObject().put("t", "set").put("v", JSONArray(v.map { it.toString() }))
                    else -> null
                }
                if (t != null) o.put(k, t)
            }
            prefs.put(name, o)
        }
        return JSONObject().put("app", "VoidOpenHealth").put("version", 1)
            .put("exportedAt", System.currentTimeMillis()).put("prefs", prefs)
    }

    fun export(ctx: Context, uri: Uri) {
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(build(ctx).toString(1).toByteArray(Charsets.UTF_8)) }
        ctx.getSharedPreferences(META, Context.MODE_PRIVATE).edit().putLong("last", System.currentTimeMillis()).apply()
    }

    fun read(ctx: Context, uri: Uri): JSONObject =
        JSONObject(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) })

    fun kind(o: JSONObject): String? = when (o.optString("app")) {
        "VoidOpenHealth" -> "own"
        "VOID" -> "void"
        else -> if (o.has("data") && o.optJSONObject("data")?.has("fastes") == true) "void" else null
    }

    /** Replaces all OpenHealth data with the backup. */
    fun restoreOwn(ctx: Context, o: JSONObject) {
        val prefs = o.getJSONObject("prefs")
        for (name in PREFS) {
            val src = prefs.optJSONObject(name) ?: continue
            val e = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            for (k in src.keys()) {
                val x = src.getJSONObject(k)
                when (x.getString("t")) {
                    "s" -> e.putString(k, x.getString("v"))
                    "i" -> e.putInt(k, x.getInt("v"))
                    "l" -> e.putLong(k, x.getLong("v"))
                    "b" -> e.putBoolean(k, x.getBoolean("v"))
                    "f" -> e.putFloat(k, x.getDouble("v").toFloat())
                    "set" -> { val a = x.getJSONArray("v"); e.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
                }
            }
            e.commit()
        }
        OhReminders.rescheduleAll(ctx)
    }

    // ───────────────────────────── VOID import (merges, never deletes)

    data class Summary(var fasts: Int = 0, var journal: Int = 0, var waves: Int = 0, var weights: Int = 0,
                       var days: Int = 0, var achievements: Int = 0, var running: Boolean = false) {
        override fun toString(): String = listOfNotNull(
            "$fasts fastor", "$journal journalanteckningar", "$waves hungervågor", "$weights vägningar",
            "$days dagar med intag", "$achievements prestationer", if (running) "pågående fasta" else null
        ).joinToString(", ")
    }

    fun importVoid(ctx: Context, root: JSONObject): Summary {
        val s = Summary()
        val d = root.optJSONObject("data") ?: JSONObject()
        val st = root.optJSONObject("state") ?: JSONObject()
        val fp = ctx.getSharedPreferences("openhealth_fasta", Context.MODE_PRIVATE)
        FastaStore(ctx) // runs the store's own migration first
        val e = fp.edit()
        val content = VoidContent.get(ctx)
        fun modeId(x: String?) = content.mode(x).id

        // Finished fasts
        val recs = try { JSONArray(fp.getString("records", "[]")) } catch (_: Exception) { JSONArray() }
        val have = (0 until recs.length()).map { recs.getJSONObject(it).optLong("start") }.toHashSet()
        d.optJSONArray("fastes")?.let { a ->
            for (i in 0 until a.length()) {
                val f = a.getJSONObject(i)
                val start = f.optLong("start"); val end = f.optLong("end")
                if (start <= 0 || end <= start || !have.add(start)) continue
                val m = modeId(f.optString("mode"))
                recs.put(JSONObject().put("mode", m).put("start", start).put("end", end)
                    .put("goal", f.optInt("goalHours", content.mode(m).goal)).put("completed", f.optBoolean("completed")))
                s.fasts++
            }
        }
        e.putString("records", sortBy(recs, "start").toString())

        // Journal
        val jr = try { JSONArray(fp.getString("journal", "[]")) } catch (_: Exception) { JSONArray() }
        val jHave = (0 until jr.length()).map { jr.getJSONObject(it).optLong("ts") }.toHashSet()
        d.optJSONArray("logs")?.let { a ->
            for (i in 0 until a.length()) {
                val l = a.getJSONObject(i)
                val ts = time(l.opt("date")); if (ts <= 0 || !jHave.add(ts)) continue
                val moodAny = l.opt("mood")
                val mood = when (moodAny) { is JSONArray -> (0 until moodAny.length()).joinToString("") { moodAny.getString(it) }; is String -> moodAny; else -> "" }
                val o = JSONObject().put("ts", ts).put("mood", mood)
                    .put("symptoms", l.optJSONArray("symptoms") ?: JSONArray())
                    .put("ratings", l.optJSONObject("ratings") ?: JSONObject())
                    .put("note", l.optString("notes"))
                if (l.optDouble("fastingHours", 0.0) > 0) o.put("fastH", l.optDouble("fastingHours"))
                jr.put(o); s.journal++
            }
        }
        e.putString("journal", sortBy(jr, "ts").toString())

        // Hunger waves
        val wv = try { JSONArray(fp.getString("waves", "[]")) } catch (_: Exception) { JSONArray() }
        val wHave = (0 until wv.length()).map { wv.getJSONObject(it).optLong("start") }.toHashSet()
        d.optJSONArray("hunger")?.let { a ->
            for (i in 0 until a.length()) {
                val w = a.getJSONObject(i)
                val start = w.optLong("start"); val end = w.optLong("end")
                if (start <= 0 || end <= start || !wHave.add(start)) continue
                wv.put(JSONObject().put("start", start).put("end", end).put("passed", w.optBoolean("passed", true))
                    .put("fastH", w.optDouble("fastHours", w.optDouble("fastH", 0.0))))
                s.waves++
            }
        }
        e.putString("waves", sortBy(wv, "start").toString())

        // Intake per day: VOID counts glasses (250 ml) and doses
        d.optJSONObject("intake")?.let { o ->
            for (k in o.keys()) {
                val x = o.optJSONObject(k) ?: continue
                val day = k.replace("-", "")
                if (day.length != 8) continue
                var any = false
                val ml = x.optInt("water") * 250
                if (ml > fp.getInt("water_$day", 0)) { e.putInt("water_$day", ml); any = true }
                for (n in listOf("salt", "magnesium", "potassium")) {
                    val v = x.optInt(n)
                    if (v > fp.getInt("dose_${n}_$day", 0)) { e.putInt("dose_${n}_$day", v); any = true }
                }
                if (any) s.days++
            }
        }
        d.optJSONObject("settings")?.optInt("waterGoal", 0)?.takeIf { it > 0 }?.let { e.putInt("water_goal", it * 250) }

        // Goals per method and a running fast
        st.optJSONObject("goals")?.let { g -> for (k in g.keys()) e.putInt("goal_" + modeId(k), g.optInt(k)) }
        if (st.optBoolean("fasting") && fp.getLong("start", 0L) == 0L && st.optLong("startTime") > 0) {
            val m = modeId(st.optString("mode"))
            e.putString("mode", m).putLong("start", st.optLong("startTime") + st.optLong("totalPausedMs"))
            if (st.optInt("goalHours") > 0) e.putInt("goal_$m", st.optInt("goalHours"))
            s.running = true
        }

        // Achievements
        val ach = try { JSONObject(fp.getString("ach", "{}")) } catch (_: Exception) { JSONObject() }
        root.optJSONObject("achievements")?.let { a ->
            for (k in a.keys()) if (!ach.has(k)) {
                val v = a.opt(k)
                ach.put(k, when (v) { is Number -> v.toLong(); is JSONObject -> v.optLong("at", System.currentTimeMillis()); else -> System.currentTimeMillis() })
                s.achievements++
            }
        }
        e.putString("ach", ach.toString())
        e.commit()

        // Weights and waist
        val kp = ctx.getSharedPreferences("openhealth_kropp", Context.MODE_PRIVATE)
        val ws = try { JSONArray(kp.getString("weights", "[]")) } catch (_: Exception) { JSONArray() }
        val wsHave = (0 until ws.length()).map { ws.getJSONArray(it).getLong(0) }.toHashSet()
        d.optJSONArray("weights")?.let { a ->
            for (i in 0 until a.length()) {
                val w = a.getJSONObject(i)
                val ts = time(w.opt("date")); val kg = w.optDouble("weight", 0.0)
                if (ts <= 0 || kg <= 0 || !wsHave.add(ts)) continue
                ws.put(JSONArray().put(ts).put(kg)); s.weights++
            }
        }
        val waist = try { JSONArray(kp.getString("waist", "[]")) } catch (_: Exception) { JSONArray() }
        d.optJSONArray("waist")?.let { a ->
            for (i in 0 until a.length()) {
                val w = a.getJSONObject(i)
                val ts = time(w.opt("date")); val cm = w.optDouble("cm", 0.0)
                if (ts > 0 && cm > 0) waist.put(JSONArray().put(ts).put(cm))
            }
        }
        kp.edit().putString("weights", ws.toString()).putString("waist", waist.toString()).commit()
        OhFastAlerts.reschedule(ctx)
        return s
    }

    private fun time(v: Any?): Long = when (v) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull() ?: try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).parse(v.take(19))?.time ?: 0L
        } catch (_: Exception) { 0L }
        else -> 0L
    }

    private fun sortBy(a: JSONArray, key: String): JSONArray {
        val list = (0 until a.length()).map { a.getJSONObject(it) }.sortedBy { it.optLong(key) }
        return JSONArray().apply { list.forEach { put(it) } }
    }
}
