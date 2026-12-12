package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SalesChartTest {
    private val today = LocalDate.of(2026, 12, 12)                      // a Saturday; this week's Monday = 7 Dec
    private val months = (1..12).map { it.toDouble() }
    private val prev = (1..12).map { it * 2.0 }
    private val weeks = (1..53).map { (it % 5).toDouble() }
    private val days = List(84 + 6) { 1.0 }                              // 14 Sep (12 weeks before 7 Dec) … Sat 12 Dec

    private fun d(y: Int, m: Int, dd: Int) = LocalDate.of(y, m, dd).toEpochDay()
    private fun info(weekly: Boolean = false, all: Boolean = true) = StoreInfo(
        months = months, prev = prev,
        weeks = if (weekly) weeks.takeLast(26) else null, weeksFrom = if (weekly) "2026-12-07" else "",
        salesWeeks = if (all) weeks else null, salesDays = if (all) days else null, salesFrom = if (all) "2026-12-07" else "")

    @Test
    fun threeLevelsOnOneTimeAxis() {
        val s = SalesChart.series(info(), today)
        assertEquals(12, s.months.size)
        assertEquals(d(2026, 1, 1), s.months.first().s)
        assertEquals(d(2027, 1, 1), s.months.last().e)
        assertTrue(s.months.last().cur)
        assertEquals(24.0, s.months.last().pv)
        assertEquals("D", s.months.last().l1)
        assertEquals(53, s.weeks.size)
        assertEquals(d(2026, 12, 7), s.weeks.last().s)
        assertEquals("50", s.weeks.last().l1)
        assertEquals("dic", s.weeks.last().l2)                         // first week of the month says the month
        assertEquals(d(2026, 9, 14), s.days.first().s)
        assertEquals(d(2026, 12, 14), s.days.last().e)                   // up to Sunday of this week
        val sun = s.days.last()
        assertTrue(sun.noData)                                           // tomorrow: no bar, a dashed box
        assertTrue(s.days.first { it.s == d(2026, 12, 12) }.cur)
        assertEquals("S", s.days.first { it.s == d(2026, 12, 12) }.l1)
        assertEquals(listOf(0, 1, 2), s.levels)
    }

    @Test
    fun detersivoOpensOnWeeksOthersOnMonths() {
        val det = SalesChart.start(SalesChart.series(info(weekly = true), today))!!
        assertEquals(1, det.level)
        assertEquals(d(2026, 12, 14).toDouble(), det.b, 0.0)
        assertEquals(70.0, det.b - det.a, 0.0)
        val other = SalesChart.start(SalesChart.series(info(), today))!!
        assertEquals(0, other.level)
        // older office program: DETERSIVO still has its 26 weeks, no days; the others only months
        val old = SalesChart.series(info(weekly = true, all = false), today)
        assertEquals(listOf(0, 1), old.levels)
        assertEquals(listOf(0), SalesChart.series(info(all = false), today).levels)
        // data two weeks old: moved to this week (the newest weeks 0); a month old: no weeks / days
        val stale = SalesChart.series(info().copy(salesFrom = "2026-11-23"), today)
        assertEquals(0.0, stale.weeks.last().v, 0.0)
        assertTrue(stale.days.first { it.s == d(2026, 12, 1) }.noData)    // after the publishing day: no data, not 0
        assertEquals(listOf(0), SalesChart.series(info().copy(salesFrom = "2026-11-02"), today).levels)
    }

    @Test
    fun tapAMonthThenAWeekAndBack() {
        val s = SalesChart.series(info(), today)
        val st = SalesChart.start(s)!!
        val nov = s.months[10]
        val (w, msg) = SalesChart.drill(s, st, nov)
        assertNull(msg)
        assertEquals(1, w!!.level)
        assertEquals(d(2026, 11, 2).toDouble() to d(2026, 11, 30).toDouble(), w.focus)   // weeks 45–48 (Thursday in November)
        assertTrue(w.a <= d(2026, 11, 2) && w.b >= d(2026, 11, 30))
        assertEquals(0.0, (w.a - d(2026, 1, 5)) % 7, 0.0)                // starts on a Monday
        st.set(w)
        val wk46 = s.weeks.first { it.s == d(2026, 11, 9) }
        val (dd, m2) = SalesChart.drill(s, st, wk46)
        assertNull(m2)
        assertEquals(2, dd!!.level)
        assertEquals(d(2026, 11, 9).toDouble(), dd.a, 0.0)
        assertEquals(7.0, dd.b - dd.a, 0.0)
        // a week before the 13 weeks of days: says why
        val old = s.weeks.first { it.s == d(2026, 6, 1) }
        assertEquals(null to SalesChart.OLD_DAYS, SalesChart.drill(s, st, old))
        // a day: nothing
        st.set(dd)
        assertEquals(null to null, SalesChart.drill(s, st, s.days[70]))
    }

    @Test
    fun theSwitchJumpsStraightToALevel() {
        val s = SalesChart.series(info(), today)
        val st = SalesChart.start(s)!!
        assertNull(SalesChart.jump(s, st, 0))                             // already there
        val days = SalesChart.jump(s, st, 2)!!                            // months → days: this week
        assertEquals(d(2026, 12, 7).toDouble(), days.a, 0.0)
        st.set(days)
        val wk = SalesChart.jump(s, st, 1)!!                              // days → weeks: that week highlighted
        assertEquals(d(2026, 12, 7).toDouble() to d(2026, 12, 14).toDouble(), wk.focus)
        assertEquals(d(2026, 12, 14).toDouble(), wk.b, 0.0)               // newest weeks as far right as they go
        st.set(SalesChart.drill(s, ChartState(0, 0.0, 0.0), s.months[10]).first!!)
        assertEquals(d(2026, 11, 23).toDouble(), SalesChart.jump(s, st, 2)!!.a, 0.0)   // last week of the band
        assertNotNull(SalesChart.jump(s, st, 0))
    }

    @Test
    fun headerTexts() {
        val s = SalesChart.series(info(), today)
        val (t0, _, r0) = SalesChart.texts(s, 0, 0.0, 0.0)
        assertEquals("Vendite al mese", t0)
        assertEquals("media 6 pz", r0)                                   // 1…11 (this month not finished)
        val (t1, l1, _) = SalesChart.texts(s, 1, d(2026, 10, 5).toDouble(), d(2026, 12, 14).toDouble())
        assertEquals("Vendite alla settimana", t1)
        assertEquals("ott – dic 2026 · tocca una settimana", l1)
        val (t2, l2, r2) = SalesChart.texts(s, 2, d(2026, 11, 9).toDouble(), d(2026, 11, 16).toDouble())
        assertEquals("Vendite al giorno", t2)
        assertEquals("Sett. 46 · 9–15 nov 2026", l2)
        assertEquals("totale 7 pz", r2)
        assertEquals("Sett. 49 · 30 nov – 6 dic 2026", SalesChart.texts(s, 2, d(2026, 11, 30).toDouble(), d(2026, 12, 7).toDouble()).second)
        assertEquals("totale 6 pz", SalesChart.texts(s, 2, d(2026, 12, 7).toDouble(), d(2026, 12, 14).toDouble()).third)   // Sunday not yet
    }
}
