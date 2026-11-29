/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The fasting and diet methods carried over from VOID. */
enum class FastMode(val key: String, val goalHours: Int, val isDiet: Boolean, val goalDays: Int = 0) {
    F16_8("16:8", 16, false),
    F18_6("18:6", 18, false),
    F20_4("20:4", 20, false),
    OMAD("omad", 23, false),
    WATER("vatten", 36, false),
    LCHF("lchf", 0, true, 30),
    EGG("agg", 0, true, 3);

    companion object {
        fun of(key: String?): FastMode = entries.firstOrNull { it.key == key } ?: F16_8
    }
}

data class FastRecord(val mode: FastMode, val start: Long, val end: Long)

/** Fasting, water and electrolytes. Everything is stored locally in app preferences. */
class FastaStore(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("openhealth_fasta", Context.MODE_PRIVATE)
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.ROOT)

    var mode: FastMode
        get() = FastMode.of(p.getString("mode", null))
        set(v) = p.edit().putString("mode", v.key).apply()

    /** Start of the running fast, or 0 when none is running. */
    var start: Long
        get() = p.getLong("start", 0L)
        set(v) = p.edit().putLong("start", v).apply()

    val isRunning get() = start > 0L

    fun begin(at: Long = System.currentTimeMillis()) { start = at }

    fun finish(at: Long = System.currentTimeMillis()) {
        if (!isRunning) return
        val arr = historyJson()
        arr.put(JSONObject().put("mode", mode.key).put("start", start).put("end", at))
        // keep the last 365 records
        val trimmed = JSONArray()
        val from = maxOf(0, arr.length() - 365)
        for (i in from until arr.length()) trimmed.put(arr.get(i))
        p.edit().putString("history", trimmed.toString()).putLong("start", 0L).apply()
    }

    fun history(): List<FastRecord> {
        val arr = historyJson()
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            FastRecord(FastMode.of(o.optString("mode")), o.optLong("start"), o.optLong("end"))
        }
    }

    private fun historyJson(): JSONArray = try {
        JSONArray(p.getString("history", "[]"))
    } catch (e: Exception) { JSONArray() }

    private fun today() = dayFmt.format(Date())

    var waterGoalMl: Int
        get() = p.getInt("water_goal", 2500)
        set(v) = p.edit().putInt("water_goal", v).apply()

    fun waterToday(): Int = p.getInt("water_" + today(), 0)

    fun addWater(ml: Int) {
        val k = "water_" + today()
        p.edit().putInt(k, maxOf(0, p.getInt(k, 0) + ml)).apply()
    }

    fun electrolyte(name: String): Boolean = p.getBoolean("el_${name}_" + today(), false)

    fun toggleElectrolyte(name: String) {
        val k = "el_${name}_" + today()
        p.edit().putBoolean(k, !p.getBoolean(k, false)).apply()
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
