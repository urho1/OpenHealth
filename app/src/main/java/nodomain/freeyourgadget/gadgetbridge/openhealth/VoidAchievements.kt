/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later.
    Achievement rules ported from VOID. */
package nodomain.freeyourgadget.gadgetbridge.openhealth

data class AchStatus(val def: AchDef, val done: Boolean, val cur: Float?, val goal: Float?)

object VoidAchievements {
    private const val DAY = 86_400_000L

    fun evaluate(store: FastaStore, hasDevice: Boolean, weights: List<Pair<Long, Float>>): List<AchStatus> {
        val c = store.content
        val recs = store.records()
        fun kindOf(m: String) = c.mode(m).isDiet
        fun counts(r: FastRecord) = r.durationMs >= if (kindOf(r.mode)) DAY else 4 * 3_600_000L
        fun goalDone(r: FastRecord) = r.completed && r.durationMs >= 0.9 * r.goalHours * 3_600_000L
        val counted = recs.filter(::counts)
        val fastHrs = recs.filter { !kindOf(it.mode) }.map { it.hours }
        fun of(m: String) = recs.filter { it.mode == m }
        fun done(m: String) = of(m).filter(::goalDone)
        fun maxH(m: String) = of(m).maxOfOrNull { it.hours } ?: 0f
        fun maxD(m: String) = of(m).maxOfOrNull { it.durationMs / DAY.toFloat() } ?: 0f
        fun sumH(m: String?) = (if (m == null) recs.filter { !kindOf(it.mode) } else of(m)).sumOf { it.hours.toDouble() }.toFloat()
        fun row(m: String) = FastaStore.longestRun(done(m).map { store.dayKey(it.end) })
        fun inWeek(m: String): Int {
            val ends = done(m).map { it.end }.sorted()
            return ends.maxOfOrNull { t -> ends.count { it >= t && it < t + 7 * DAY } } ?: 0
        }
        // Days with a completed fast, or covered by a diet period (also the running one)
        val streakDays = HashSet<String>()
        for (r in counted) {
            if (kindOf(r.mode)) streakDays += FastaStore.daysBetween(r.start, r.end)
            else if (goalDone(r)) streakDays += store.dayKey(r.end)
        }
        if (store.isRunning && store.mode.isDiet) streakDays += FastaStore.daysBetween(store.start, System.currentTimeMillis())
        val bestStreak = FastaStore.longestRun(streakDays)
        val maxFast = fastHrs.maxOrNull() ?: 0f
        val modesTried = counted.map { it.mode }.toSet().size
        val waves = store.waves()
        val wavesPassed = waves.count { it.passed }
        val journal = store.journal().size
        val waterDays = store.waterGoalDays()
        val elecRun = store.electrolyteBestRun()
        val elecDays = store.electrolyteDays()
        val yearW = weights.filter { it.first >= System.currentTimeMillis() - 365 * DAY }
        val kgDrop = if (yearW.size > 1) maxOf(0f, yearW.maxOf { it.second } - yearW.last().second) else 0f
        val saltFast = of("water").any { r ->
            r.hours >= 24 && FastaStore.daysBetween(r.start, r.end).all { it in elecDays }
        }

        fun s(id: String, done: Boolean, cur: Number? = null, goal: Number? = null): Pair<String, Triple<Boolean, Float?, Float?>> =
            id to Triple(done, cur?.toFloat()?.let { minOf(it, goal!!.toFloat()) }, goal?.toFloat())

        val rules = mapOf(
            s("first", counted.isNotEmpty(), counted.size, 1),
            s("h12", maxFast >= 12, maxFast, 12), s("h24", maxFast >= 24, maxFast, 24),
            s("fasts5", counted.size >= 5, counted.size, 5), s("fasts10", counted.size >= 10, counted.size, 10),
            s("fasts25", counted.size >= 25, counted.size, 25),
            s("goal10", recs.count(::goalDone) >= 10, recs.count(::goalDone), 10),
            s("hours100", sumH(null) >= 100, sumH(null).toInt(), 100), s("hours500", sumH(null) >= 500, sumH(null).toInt(), 500),
            s("streak3", bestStreak >= 3, bestStreak, 3), s("streak7", bestStreak >= 7, bestStreak, 7),
            s("streak14", bestStreak >= 14, bestStreak, 14),
            s("explorer", modesTried >= 3, modesTried, 3), s("allmodes", modesTried >= 5, modesTried, 5),
            s("w_first", maxH("water") >= 12, maxH("water"), 12), s("w36", maxH("water") >= 36, maxH("water"), 36),
            s("h48", maxFast >= 48, maxFast, 48), s("h72", maxFast >= 72, maxFast, 72),
            s("void", maxH("water") >= 72, maxH("water"), 72),
            s("w5", of("water").count { it.hours >= 12 } >= 5, of("water").count { it.hours >= 12 }, 5),
            s("w_total", sumH("water") >= 100, sumH("water").toInt(), 100),
            s("w_salt", saltFast),
            s("i_first", done("if168").isNotEmpty(), done("if168").size, 1), s("i7", done("if168").size >= 7, done("if168").size, 7),
            s("i30", done("if168").size >= 30, done("if168").size, 30), s("i_row5", row("if168") >= 5, row("if168"), 5),
            s("i_week", inWeek("if168") >= 5, inWeek("if168"), 5), s("i_18", maxH("if168") >= 18, maxH("if168"), 18),
            s("o_first", done("omad").isNotEmpty(), done("omad").size, 1), s("o_row3", row("omad") >= 3, row("omad"), 3),
            s("o7", done("omad").size >= 7, done("omad").size, 7), s("o20", done("omad").size >= 20, done("omad").size, 20),
            s("o24", maxH("omad") >= 24, maxH("omad"), 24),
            s("e_first", maxD("egg") >= 1, maxD("egg"), 1), s("e3", maxD("egg") >= 3, maxD("egg"), 3),
            s("e5", maxD("egg") >= 5, maxD("egg"), 5),
            s("e2", of("egg").count(::counts) >= 2, of("egg").count(::counts), 2),
            s("l7", maxD("lchf") >= 7, maxD("lchf"), 7), s("l14", maxD("lchf") >= 14, maxD("lchf"), 14),
            s("l30", maxD("lchf") >= 30, maxD("lchf"), 30), s("l60", maxD("lchf") >= 60, maxD("lchf"), 60),
            s("l90", maxD("lchf") >= 90, maxD("lchf"), 90),
            s("hydrated", waterDays >= 5, waterDays, 5), s("hydro30", waterDays >= 30, waterDays, 30),
            s("elec7", elecRun >= 7, elecRun, 7),
            s("journal5", journal >= 5, journal, 5), s("journal30", journal >= 30, journal, 30),
            s("wave10", wavesPassed >= 10, wavesPassed, 10),
            s("wave_calm", waves.any { it.passed && it.end - it.start < 10 * 60_000L }),
            s("weightlog", weights.size >= 3, weights.size, 3), s("kg5", kgDrop >= 5, kgDrop, 5),
            s("garmin", hasDevice),
        )
        val unlocked = store.unlocked()
        return c.achievements.mapNotNull { def ->
            val r = rules[def.id] ?: return@mapNotNull null
            AchStatus(def, r.first || unlocked.containsKey(def.id), r.second, r.third)
        }
    }
}
