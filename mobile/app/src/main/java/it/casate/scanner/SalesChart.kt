package it.casate.scanner

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

/*
 * The sales chart on the item's card (2026-12-12, the store: «month → tap a month: its weeks → tap a week: its days,
 * very smooth, and a smooth way back»; design approved the same day).
 *  · Three levels on one time axis: 0 = month (gen … dic of this year, grey = the same month of last year; RONALDO,
 *    2027-01-01), 1 = week, 2 = day.
 *  · Tap a bar: the chart zooms into it, the bar splits into the bars of the next level (they grow from its height).
 *  · Back: the small switch «Mese · Sett. · Giorno» in the card's header (jumps to any level at once; the bars merge
 *    back into their month / week), or the back key (one step back through what was looked at, then the card closes).
 *  · Weeks and days scroll sideways (days a whole week at a time).
 *  · The card keeps its height on every level: nothing else on the page moves.
 *  · DETERSIVO items (ordered once a week) open on the weeks, the others on the months.
 * Under the bars: «gen feb …» · weeks: from – to and the month under every bar, «14–20 / dic», «28–3 / dic–gen» (2027-01-01:
 * with the months only it was not clear; one date alone had been read as that day) · days: «lun 30».
 * Days only for the last 13 weeks (the store chose it on 2026-12-12): an older week says so.
 */

/** One bar: the days [s, e) as epoch days, its value; pv = the same month one year earlier (months only); [label2] = a second line under it. */
internal data class Bar(val s: Long, val e: Long, val v: Double, val pv: Double? = null, val cur: Boolean = false,
                        val noData: Boolean = false, val label: String = "", val label2: String = "")

/** The three levels of one item; any of them may be empty (not published). */
internal class Series(val months: List<Bar>, val weeks: List<Bar>, val days: List<Bar>, val today: Long, val weekly: Boolean) {
    fun bars(level: Int) = when (level) { 0 -> months; 1 -> weeks; else -> days }
    fun has(level: Int) = bars(level).isNotEmpty()
    val levels get() = (0..2).filter { has(it) }
    /** The year of the months (grey = the one before). */
    val year get() = LocalDate.ofEpochDay(months.first().s).year
}

/** Where the chart is: the level, the days shown [a, b), the period that was tapped (light band) and the way back. */
internal class ChartState(var level: Int, var a: Double, var b: Double, var focus: Pair<Double, Double>? = null) {
    data class Snap(val level: Int, val a: Double, val b: Double, val focus: Pair<Double, Double>?)
    val stack = ArrayList<Snap>()
    fun snap() = Snap(level, a, b, focus)
    fun set(s: Snap) { level = s.level; a = s.a; b = s.b; focus = s.focus }
}

internal object SalesChart {
    const val WEEKS_SHOWN = 8
    private val DAYS = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")
    val MONTHS_SHORT = listOf("gen", "feb", "mar", "apr", "mag", "giu", "lug", "ago", "set", "ott", "nov", "dic")
    const val OLD_DAYS = "Vendite al giorno solo delle ultime 13 settimane"

    fun num(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.ITALY, "%.1f", v)

    private fun date(s: String) = runCatching { LocalDate.parse(s) }.getOrNull()
    fun mondayOf(d: Long) = LocalDate.ofEpochDay(d).with(DayOfWeek.MONDAY).toEpochDay()

    /** The publishing day, from the days sent (on the 1st the numbers can still be last month's); null = no days sent. */
    private fun published(info: StoreInfo): LocalDate? {
        val n = info.salesDays?.size?.takeIf { it > 0 && info.salesWeeks != null } ?: return null
        return date(info.salesFrom)?.minusWeeks(12)?.plusDays(n - 1L)
    }

    fun series(info: StoreInfo, today: LocalDate = LocalDate.now()): Series {
        val t = today.toEpochDay()
        // this year's months, and last year's: both from the 24 published ones (nothing sold in 12 months = not sent = 0)
        val m0 = info.months?.takeIf { it.size == 12 }
        val p0 = info.prev?.takeIf { it.size == 12 }
        val months = if (m0 == null && p0 == null) emptyList() else {
            val two = (p0 ?: List(12) { 0.0 }) + (m0 ?: List(12) { 0.0 })
            val last = YearMonth.from(published(info) ?: today)        // the month of the last value
            fun at(m: YearMonth) = two.getOrNull(23 - ChronoUnit.MONTHS.between(m, last).toInt()) ?: 0.0
            val now = YearMonth.from(today)
            (1..12).map { k ->
                val m = YearMonth.of(today.year, k)
                Bar(m.atDay(1).toEpochDay(), m.plusMonths(1).atDay(1).toEpochDay(), at(m), at(m.minusYears(1)), m == now,
                    noData = m > now, label = MONTHS_SHORT[k - 1])
            }
        }
        // weeks: every item's (new office program), else the DETERSIVO ones; moved so the last one is this week
        // (data a week or two old: the newest weeks count 0, as before), too old = none
        val all = info.salesWeeks != null
        val list = (if (all) info.salesWeeks else info.weeks).orEmpty()
        val from = date(if (all) info.salesFrom else info.weeksFrom)
        val monday = today.with(DayOfWeek.MONDAY)
        val gap = if (from != null) ChronoUnit.WEEKS.between(from, monday).toInt() else -1
        if (list.isEmpty() || from == null || gap < 0 || gap > 2) return Series(months, emptyList(), emptyList(), t, info.weeks != null)
        val wv = (list + List(gap) { 0.0 }).takeLast(list.size)
        val weeks = wv.indices.map { k ->
            val d = monday.minusWeeks((wv.size - 1 - k).toLong())
            val e = d.plusDays(6)
            val m = MONTHS_SHORT[d.monthValue - 1]
            Bar(d.toEpochDay(), d.toEpochDay() + 7, wv[k], cur = k == wv.size - 1, label = "${d.dayOfMonth}–${e.dayOfMonth}",
                label2 = if (d.monthValue == e.monthValue) m else "$m–${MONTHS_SHORT[e.monthValue - 1]}")
        }
        // days: from the Monday 12 weeks before `from` to the publishing day; the days after it (not sold yet / not published) empty
        val dv = info.salesDays.takeIf { all }
        val days = if (dv == null) emptyList() else {
            val d0 = from.minusWeeks(12).toEpochDay()
            (d0 until monday.toEpochDay() + 7).map { d ->
                val k = (d - d0).toInt()
                val ld = LocalDate.ofEpochDay(d)
                Bar(d, d + 1, dv.getOrNull(k) ?: 0.0, cur = d == t, noData = d > t || k >= dv.size,
                    label = "${DAYS[ld.dayOfWeek.value - 1]} ${ld.dayOfMonth}")
            }
        }
        return Series(months, weeks, days, t, info.weeks != null)
    }

    /** Where the chart opens: DETERSIVO on the last 10 weeks, the others on the months. */
    fun start(s: Series): ChartState? = when {
        s.weekly && s.has(1) || !s.has(0) && s.has(1) -> lastWeeks(s).let { ChartState(1, it.first, it.second) }
        s.has(0) -> ChartState(0, s.months.first().s.toDouble(), s.months.last().e.toDouble())
        else -> null
    }

    private fun lastWeeks(s: Series): Pair<Double, Double> { val b = s.weeks.last().e.toDouble(); return clamp(s, 1, b - 7 * WEEKS_SHOWN, 7.0 * WEEKS_SHOWN) }

    /** [a, a + w) kept inside the level's bars. */
    fun clamp(s: Series, level: Int, a: Double, w: Double): Pair<Double, Double> {
        val bars = s.bars(level)
        val lo = bars.first().s.toDouble()
        val hi = bars.last().e.toDouble()
        if (w >= hi - lo) return lo to lo + w
        val x = a.coerceIn(lo, hi - w)
        return x to x + w
    }

    fun monthWin(s: Series) = s.months.first().s.toDouble() to s.months.last().e.toDouble()

    /** 8 weeks with [center] about in the middle (the newest ones: as far right as they go). */
    fun weekWin(s: Series, center: Double): Pair<Double, Double> = clamp(s, 1, (mondayOf(center.toLong()) - 28).toDouble(), 7.0 * WEEKS_SHOWN)

    /**
     * The weeks of a month: those whose Thursday is in it (like the ISO weeks); the first days of a month can have none yet:
     * the week they are in. A month still to come: last year's (its grey bar).
     */
    fun weeksOf(s: Series, m: Bar): List<Bar> {
        val a = if (m.noData) lastYear(m.s) else m.s
        val b = if (m.noData) lastYear(m.e) else m.e
        return s.weeks.filter { it.s + 3 >= a && it.s + 3 < b }.ifEmpty { s.weeks.filter { it.s < b && it.e > a } }
    }
    private fun lastYear(d: Long) = LocalDate.ofEpochDay(d).minusYears(1).toEpochDay()

    /** Tapping [bar]: the next level, or a short message why not (null, null = nothing to do). */
    fun drill(s: Series, st: ChartState, bar: Bar): Pair<ChartState.Snap?, String?> = when (st.level) {
        0 -> {
            val ws = weeksOf(s, bar)
            if (ws.isEmpty()) null to (if (s.has(1)) "Vendite settimanali non disponibili per questo mese" else null)
            else {
                val w = weekWin(s, (ws.first().s + ws.last().e) / 2.0)
                ChartState.Snap(1, w.first, w.second, ws.first().s.toDouble() to ws.last().e.toDouble()) to null
            }
        }
        1 -> when {
            bar.s > s.today -> null to null
            !s.has(2) -> null to "Vendite al giorno non ancora pubblicate"
            bar.s < s.days.first().s -> null to OLD_DAYS
            else -> ChartState.Snap(2, bar.s.toDouble(), bar.e.toDouble(), bar.s.toDouble() to bar.e.toDouble()) to null
        }
        else -> null to null
    }

    /** The switch: straight to [level] from where the chart is. */
    fun jump(s: Series, st: ChartState, level: Int): ChartState.Snap? {
        if (level == st.level || !s.has(level)) return null
        return when (level) {
            0 -> monthWin(s).let { ChartState.Snap(0, it.first, it.second, null) }
            1 -> if (st.level == 2) {
                val w = weekWin(s, st.a + 3)
                ChartState.Snap(1, w.first, w.second, st.a to st.a + 7)
            } else {
                // from the months: the weeks of this month
                val m = s.months.firstOrNull { it.cur }
                val ws = if (m != null) weeksOf(s, m) else emptyList()
                if (ws.isEmpty()) lastWeeks(s).let { ChartState.Snap(1, it.first, it.second, null) }
                else weekWin(s, (ws.first().s + ws.last().e) / 2.0).let { ChartState.Snap(1, it.first, it.second, ws.first().s.toDouble() to ws.last().e.toDouble()) }
            }
            else -> {
                // the week tapped before (the band), else the newest week on screen; never one without days
                val cur = mondayOf(s.today).toDouble()
                var ws = if (st.level == 1) (st.focus?.let { it.second - 7 } ?: (mondayOf((st.b - 1).toLong()).toDouble())) else cur
                ws = min(ws, cur)
                ws = max(ws, s.days.first().s.toDouble())
                ChartState.Snap(2, ws, ws + 7, ws to ws + 7)
            }
        }
    }

    /** The line under the title: the week in words ([strong], [note]) and its pieces ([value], [tail]); months: only [tail] (the legend is drawn by the card). */
    data class Head(val title: String, val strong: String, val note: String, val value: String, val tail: String)

    /** The two years of the months for the legend: «2026 · media 34 pz» and «2027 · media 36 pz» (finished months only; none yet: «2027»). */
    fun years(s: Series): Pair<String, String> {
        fun t(y: Int, v: List<Double>) = if (v.isEmpty()) "$y" else "$y · media ${Math.round(v.average())} pz"
        return t(s.year - 1, s.months.map { it.pv ?: 0.0 }) to t(s.year, s.months.filter { it.e <= s.today }.map { it.v })
    }

    /** «14 – 20 dic», «30 nov – 6 dic»: never a week number, nobody in the stores counts them (RONALDO, 2026-12-31). */
    fun range(monday: Long): String {
        val d0 = LocalDate.ofEpochDay(monday)
        val d1 = d0.plusDays(6)
        val m1 = MONTHS_SHORT[d1.monthValue - 1]
        return if (d0.monthValue == d1.monthValue) "${d0.dayOfMonth} – ${d1.dayOfMonth} $m1"
        else "${d0.dayOfMonth} ${MONTHS_SHORT[d0.monthValue - 1]} – ${d1.dayOfMonth} $m1"
    }

    /** «questa settimana», «settimana scorsa», «4 settimane fa». */
    fun ago(s: Series, monday: Long): String = when (val n = (mondayOf(s.today) - monday) / 7) {
        0L -> "questa settimana"
        1L -> "settimana scorsa"
        else -> "$n settimane fa"
    }

    /** The week the header talks about: the newest one shown whole (this week, unless scrolled back). It is the blue bar. */
    fun headWeek(s: Series, b: Double): Bar? = s.weeks.lastOrNull { it.e <= b + 0.5 }

    fun texts(s: Series, level: Int, a: Double, b: Double): Head = when (level) {
        0 -> Head("Vendite al mese", "", "", "", "")
        1 -> {
            val shown = s.weeks.filter { it.s >= a - 0.5 && it.e <= b + 0.5 && !it.cur }
            val avg = if (shown.isEmpty()) "" else "media ${InStore.avgText(shown.sumOf { it.v } / shown.size)}"
            val w = headWeek(s, b)
            Head("Vendite alla settimana", w?.let { range(it.s) } ?: "", w?.let { ago(s, it.s) } ?: "", w?.let { "${num(it.v)} pz" } ?: "", avg)
        }
        else -> {
            val m = a.toLong()
            val tot = s.days.filter { it.s >= m && it.s < m + 7 && !it.noData }.sumOf { it.v }
            Head("Vendite al giorno", range(m), ago(s, m), "${num(tot)} pz", "totale")
        }
    }
}
