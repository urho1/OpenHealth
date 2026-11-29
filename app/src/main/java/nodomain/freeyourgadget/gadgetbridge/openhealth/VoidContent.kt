/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later.

    The fasting content (methods, phases, refeed guide, quotes, achievements)
    comes from VOID and is loaded from assets/void_content.json. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class VoidMode(
    val id: String, val name: String, val short: String, val emoji: String,
    val isDiet: Boolean, val desc: String, val goal: Int, val min: Int, val max: Int, val step: Int,
    val phases: List<VoidPhase>,
)

data class VoidPhase(
    val h: Int, val icon: String, val label: String, val name: String, val desc: String,
    val body: String, val feel: List<String>, val tips: List<String>, val warn: String?,
)

data class RefeedTier(
    val id: String, val max: Int, val label: String, val title: String,
    val steps: List<Pair<String, String>>, val avoid: List<String>, val note: String?, val warn: String?,
)

data class Labelled(val id: String, val emoji: String, val label: String)

data class AchDef(val id: String, val cat: String, val icon: String, val name: String, val req: String)

class VoidContent private constructor(o: JSONObject) {
    val modes: List<VoidMode>
    val quotes: List<String> = strings(o.getJSONArray("quotes"))
    val refeed: List<RefeedTier>
    val refeedDiet: RefeedTier
    val symptoms: List<Labelled>
    val moods: List<String> = strings(o.getJSONArray("moods"))
    val ratings: List<Labelled>
    val achCats: List<Pair<String, String>>
    val achievements: List<AchDef>
    val waveTips: List<String> = strings(o.getJSONArray("waveTips"))
    val waveActions: List<Labelled>
    val tips: List<Triple<String, String, String>>
    val disclaimer: String = o.getString("disclaimer")

    init {
        val m = o.getJSONObject("modes")
        val ph = o.getJSONObject("phases")
        val order = listOf("if168", "omad", "water", "egg", "lchf")
        modes = order.filter { m.has(it) }.map { id ->
            val x = m.getJSONObject(id)
            VoidMode(id, x.getString("name"), x.getString("short"), x.getString("emoji"),
                x.getString("kind") == "diet", x.getString("desc"), x.getInt("goal"), x.getInt("min"),
                x.getInt("max"), x.getInt("step"),
                objs(ph.getJSONArray(id)).map { p ->
                    VoidPhase(p.getInt("h"), p.getString("icon"), p.getString("label"), p.getString("name"),
                        p.getString("desc"), p.getString("body"), strings(p.optJSONArray("feel")),
                        strings(p.optJSONArray("tips")), p.optString("warn").ifEmpty { null })
                })
        }
        refeed = objs(o.getJSONArray("refeed")).map { tier(it) }
        refeedDiet = tier(o.getJSONObject("refeedDiet"))
        symptoms = objs(o.getJSONArray("symptoms")).map { Labelled(it.getString("id"), it.getString("emoji"), it.getString("label")) }
        ratings = objs(o.getJSONArray("ratings")).map { Labelled(it.getString("id"), "", it.getString("label")) }
        achCats = (0 until o.getJSONArray("achCats").length()).map {
            val a = o.getJSONArray("achCats").getJSONArray(it); a.getString(0) to a.getString(1)
        }
        achievements = objs(o.getJSONArray("achievements")).map {
            AchDef(it.getString("id"), it.getString("cat"), it.getString("icon"), it.getString("name"), it.getString("req"))
        }
        waveActions = objs(o.getJSONArray("waveActions")).map { Labelled(it.getString("id"), it.optString("intake"), it.getString("label")) }
        val t = o.getJSONArray("tips")
        tips = (0 until t.length()).map { val a = t.getJSONArray(it); Triple(a.getString(0), a.getString(1), a.getString(2)) }
    }

    fun mode(id: String?): VoidMode = modes.firstOrNull { it.id == id } ?: modes.first()

    fun refeedFor(hours: Float, mode: VoidMode): RefeedTier =
        if (mode.isDiet) refeedDiet else refeed.firstOrNull { hours <= it.max } ?: refeed.last()

    companion object {
        @Volatile private var inst: VoidContent? = null

        fun get(ctx: Context): VoidContent = inst ?: synchronized(this) {
            inst ?: VoidContent(JSONObject(
                ctx.applicationContext.assets.open("void_content.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            )).also { inst = it }
        }

        private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
        private fun objs(a: JSONArray): List<JSONObject> = (0 until a.length()).map { a.getJSONObject(it) }
        private fun tier(x: JSONObject): RefeedTier {
            val st = x.getJSONArray("steps")
            return RefeedTier(x.getString("id"), x.optInt("max", 100000), x.getString("label"), x.getString("title"),
                (0 until st.length()).map { val s = st.getJSONArray(it); s.getString(0) to s.getString(1) },
                strings(x.optJSONArray("avoid")), x.optString("note").ifEmpty { null }, x.optString("warn").ifEmpty { null })
        }
    }
}
