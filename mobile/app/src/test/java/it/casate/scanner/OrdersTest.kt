package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** «Ordini» · «Prenota scarico» · «Merce arrivata» of 2026-12-29 (Orders.kt). */
class OrdersTest {
    private val today = "2026-12-29"
    private fun bk(d: String, id: Int = 1) = ABooking(d, "day", "09:00", "18:00", "confirmed", id, "P-1")
    private fun o(id: Int, sup: String = "COLZANI S.P.A", on: String? = "2026-12-09", exp: String? = null, b: ABooking? = null, late: Boolean = false,
                  store: Int = 3, no: String? = null, lines: Int = 0, res: String? = null) =
        AOrder(id, sup, on, exp, "confirmed", true, late, 10, lines, null, res, null, 0, orderNo = no, booking = b, entityCode = store)
    private fun view(l: List<AOrder>, two: Boolean = true) =
        ArrivalsView(today, l, emptyList(), emptyList(), emptyList(), emptyList(), if (two) listOf(3 to "SAN FILIPPO", 0 to "BMS") else listOf(1 to "FOIANO"))

    @Test fun lateCountsFromTheDayOfTheOrder() {
        assertEquals(Orders.Right("20 giorni", late = true), Orders.right(o(1, exp = "2026-12-27"), today))
        assertEquals("a booked day that passed", Orders.Right("20 giorni", late = true), Orders.right(o(1, b = bk("2026-12-28")), today))
        assertFalse("booked again: not late any more", Orders.isLate(o(1, exp = "2026-12-20", late = true, b = bk("2026-12-30")), today))
        assertEquals(Orders.Right("mer 30"), Orders.right(o(1, b = bk("2026-12-30")), today))
        assertEquals(Orders.Right("gio 7 gen", quiet = true), Orders.right(o(1, exp = "2027-01-07"), today))
        assertEquals("oggi", Orders.right(o(1, exp = today), today).text)
        assertEquals("no order date: the day it was due", "dom 27", Orders.right(o(1, on = null, exp = "2026-12-27"), today).text)
    }

    @Test fun theLists() {
        val l = listOf(o(1, exp = "2026-12-27"), o(2, exp = today), o(3, b = bk(today)), o(4), o(5, exp = "2026-12-31"))
        assertEquals(listOf("In ritardo" to listOf(1), "Da prenotare" to listOf(2, 5, 4), "Già prenotati" to listOf(3)),
            Orders.toBookList(l, today).map { s -> s.title to s.orders.map { it.id } })
        assertEquals(listOf("Oggi" to listOf(2, 3), "In ritardo" to listOf(1), "Prossimi giorni" to listOf(5), "Senza data" to listOf(4)),
            Orders.comingList(l, today).map { s -> s.title to s.orders.map { it.id } })
        assertEquals("the number on Oggi = late + to book", 4, Orders.toBook(l, today).size)
        assertEquals(listOf(1), Orders.find(listOf(o(1, no = "1612"), o(2, "MERCURY")), "col").map { it.id })
        assertEquals(listOf(1), Orders.find(listOf(o(1, no = "1612"), o(2, "MERCURY")), "161").map { it.id })
    }

    @Test fun sanFilippoAndBmsAreApart() {
        val l = listOf(o(1, store = 3), o(2, store = 0), o(3, store = -1))
        val v = view(l)
        assertEquals(listOf(3 to "S. Filippo", 0 to "BMS"), Orders.stores(v))
        assertEquals(listOf(1, 3), Orders.of(l, v, 3).map { it.id })
        assertEquals(listOf(2), Orders.of(l, v, 0).map { it.id })
        assertEquals("BMS · Ordine 9 dic", Orders.line(l[1], v))
        val one = view(l, two = false)
        assertTrue(Orders.stores(one).isEmpty())
        assertEquals(3, Orders.of(l, one, 1).size)
        assertEquals("Ordine 9 dic", Orders.line(l[1], one))
    }

    @Test fun wordsOfARow() {
        assertEquals("Ordine 9 dic · 74 articoli", Orders.sub(o(1, lines = 74)))
        assertEquals("nothing said when the items are not known", "Ordine 9 dic", Orders.sub(o(1)))
        val twins = listOf(o(1, no = "1612", lines = 1), o(2, no = "1712"))
        assertEquals("Ordine 9 dic · n. 1612 · 1 articolo", Orders.sub(twins[0], twins))
        assertEquals("Colzani", Orders.name("COLZANI S.P.A"))
        assertEquals("BMS", Orders.name("BMS"))
        assertEquals("Merce respinta" to 3, Orders.arrivedSub(o(1, res = "refused")))
    }

    @Test fun logosByName() {
        assertEquals(R.drawable.sup_colzani, Logos.of("COLZANI S.P.A"))
        assertEquals(R.drawable.sup_colzani, Logos.of("Colzani S.p.A."))
        assertEquals(0, Logos.of("FORNITORE MAI VISTO"))
        assertEquals(R.drawable.sup_foxi_italia_fox_italy, Logos.of("FOXITALY SRL"))
    }

    @Test fun theMonth() {
        fun day(d: String, free: Int) = CalDay(d, listOf(CalSlot("day", "09:00", "18:00", 5, free)))
        val days = listOf(day(today, 0), day("2026-12-30", 1), day("2026-12-31", 4), CalDay("2027-01-01", emptyList()), day("2027-01-04", 5))
        val m = Orders.month(LocalDate.of(2026, 12, 1), days, today)
        assertEquals(35, m.size)
        assertNull("December 2026 begins on a Tuesday", m[0])
        assertEquals(listOf("", "pieno", "1 posto", "4 posti"), m.filterNotNull().takeLast(4).map { it.sub })
        assertEquals("2026-12-30", Orders.firstFree(days, today))
        assertEquals(2, Orders.months(days, today).size)
        assertEquals("mercoledì 30", Orders.sayDay("2026-12-30", today))
        assertEquals("lunedì 4 gennaio", Orders.sayDay("2027-01-04", today))
    }

    @Test fun whatIsStillMissingBeforeConfirming() {
        val r = Orders.Receipt(photo = true, number = "2093", colli = 30, who = "Anna")
        assertNull(Orders.todo(r))
        assertEquals("Fotografa la bolla", Orders.todo(r.copy(photo = false)))
        assertEquals("Scrivi il numero della bolla", Orders.todo(r.copy(number = " ")))
        assertEquals("Scrivi cosa manca", Orders.todo(r.copy(result = "partial")))
        assertEquals("Scrivi quanti colli sono arrivati", Orders.todo(r.copy(colli = 0)))
        assertEquals("Scegli chi ha ricevuto la merce", Orders.todo(r.copy(who = "")))
        assertEquals("Scegli perché", Orders.todo(r.copy(result = "refused", colli = 0)))
        assertNull("refused without a note: no photo and no number", Orders.todo(Orders.Receipt("refused", who = "Anna", reason = "no_ddt")))
        assertEquals("Controlla l'importo", Orders.todo(r.copy(amount = "12,3,4")))
        assertEquals(1234.5, Orders.amount("1.234,50")!!, 0.001)
        assertEquals("Arrivati 30 colli su 33", Orders.arrivedText(30, 33))
        assertEquals("Arrivati 33 colli", Orders.arrivedText(33, 33))
    }

    /** 2026-12-29, real scanner: the same supplier many times in the list (ERP name, name on the orders, typed by hand). */
    @Test fun oneRowPerSupplier() {
        val r = Suppliers.list(listOf("MELONI WALTER SPA", "Meloni", "MELONI PROMO", "MELONI WALTER", "CINQUI NOVE SETTE", "597",
            "CINQUENOVESETTE S.R.L.", "F.LLI ZAMBETTI SRL", "ZAMBETII", "Zambetti invernale", "SAIS", "SAIS INVERNALE", "SAIS SRL"))
        assertEquals(listOf("MELONI WALTER SPA", "CINQUENOVESETTE S.R.L.", "F.LLI ZAMBETTI SRL", "SAIS SRL"), r.map { it.name })
        assertEquals(listOf("CINQUENOVESETTE S.R.L."), Suppliers.find(r, "597").map { it.name })
    }

    /** Long names have a short one on the add button only; everywhere else they keep their name (2027-01-01). */
    @Test fun shortNameOnTheButton() {
        assertEquals("Sun Distribuzione", Orders.name("SUN DISTRIBUZIONE SRL"))
        assertEquals("Aggiungi a Sunlux", Route.button(Orders.name("SUN DISTRIBUZIONE SRL")))
        assertEquals("Aggiungi a La Briantina", Route.button("La Briantina"))
        for ((n, b) in listOf("CENTURY ITALIA" to "Century", "S.N. COMMERCIALE DI NOERNI FUSCHILLO E C. SAS" to "S.N.", "Nestlè Purina Commerciale Srl" to "Purina",
            "CUKI confresco SRL" to "Cuki", "MARCHETTI ANGIOLO S.R.L" to "Marchetti", "BELLI E FORTI" to "Belli e Forti", "EUROMARKETING" to "Euromarketing"))
            assertEquals("Aggiungi a $b", Route.button(Orders.name(n)))
        assertEquals("Aggiungi in lista", Route.button("Un Nome Molto Lungo"))
    }

    /** Names that look alike but are different companies keep their rows. */
    @Test fun differentSuppliersStayApart() {
        val l = listOf("SUNLUX SRL", "SUN DISTRIBUZIONE SRL", "HD GROUP S.R.L.", "HD STAR S.R.L.", "HD", "CANTINI RAFFAELLO SRL",
            "CANTINI DISTRIBUTION SERVICE SRL", "CANTINI", "NEW VISION", "NEW VISION MILANO SRL", "GIMI", "VILEDA", "ROYAL OFFICE SRL", "ROYAL PET SRL")
        assertEquals(l, Suppliers.list(l).map { it.name })
    }

    // ---- the week of «Merce arrivata» (2026-12-31); today is Tuesday 29 December
    private fun gone(o: AOrder, day: String, res: String = "full", ddt: String? = null) =
        o.copy(isOpen = false, lastResult = res, lastAt = java.time.Instant.parse("${day}T09:00:00Z").toEpochMilli(), lastDdt = ddt)
    private fun Orders.Week.at(d: Int) = days.first { it.day == d }.entries.map { Orders.name(it.order.supplier) to it.sub }

    @Test fun weekPutsEveryOrderOnItsDay() {
        val open = listOf(o(1, "VILEDA", exp = "2026-12-20", b = bk(today).copy(pallets = 2)), o(2, "HENKEL", exp = "2026-12-30"), o(3, "GEKO", b = bk("2026-12-30").copy(parcels = 12)),
            o(4, "FACCO", exp = "2026-12-28", b = bk("2026-12-28").copy(pallets = 3)), o(5, "LATEX", exp = "2026-12-10"), o(6, "SAPI"), o(7, "SAIS", exp = "2027-01-07"))
        val recent = listOf(gone(o(8, "GICOS", exp = "2026-12-20", b = bk("2026-12-28").copy(pallets = 1)), "2026-12-28"), gone(o(9, "DOPLA"), today, "refused"), gone(o(10, "METALTEX"), "2026-12-23"))
        val w = Orders.week(open, recent, today, 0)
        assertEquals(listOf("LUN", "MAR", "MER", "GIO", "VEN", "SAB", "DOM"), w.days.map { it.name })
        assertEquals(listOf(28, 29, 30, 31, 1, 2, 3), w.days.map { it.day })
        assertEquals("Questa settimana" to "28 dic – 3 gen", w.title to w.range)
        assertEquals("to come first, then what came", listOf("Facco" to "Non arrivato · 3 bancali", "Gicos" to "Arrivato · 1 bancale"), w.at(28))
        assertEquals(listOf("Vileda" to "Prenotato · 2 bancali", "Dopla" to "Merce respinta"), w.at(29))
        assertEquals("what is only expected is on no day", listOf("Geko" to "Prenotato · 12 colli"), w.at(30))
        assertEquals("booked and did not come; never booked (also past the day guessed), on any week", 1 to 4, w.late to w.toBook)
        assertTrue(w.days[1].today); assertTrue(w.days[0].past)
        assertTrue(w.before); assertTrue(w.after)
    }

    @Test fun weeksBeforeAndAfter() {
        val open = listOf(o(5, "LATEX", exp = "2026-12-10"), o(7, "SAIS", b = bk("2027-01-14")))
        val recent = listOf(gone(o(10, "METALTEX"), "2026-12-23"))
        val last = Orders.week(open, recent, today, -1)
        assertEquals("Settimana scorsa" to "21 – 27 dic", last.title to last.range)
        assertEquals(listOf("Metaltex" to "Arrivato"), last.at(23))
        assertTrue(last.before)
        assertFalse("the platform sends 14 days", Orders.week(open, recent, today, -2).before)
        val next = Orders.week(open, recent, today, 1)
        assertEquals("Prossima settimana" to "4 – 10 gen", next.title to next.range)
        assertTrue("an order in two weeks", next.after)
        val two = Orders.week(open, recent, today, 2)
        assertEquals("11 – 17 gen" to "", two.title to two.range)
        assertFalse("nothing after the last order", two.after)
        assertTrue("next week can always be seen", Orders.week(emptyList(), emptyList(), today, 0).after)
    }

    // ---- the week of «Prenota scarico» (2027-01-02)
    private fun cal(vararg free: Pair<String, Int?>) = free.map { (d, n) -> CalDay(d, if (n == null) emptyList() else listOf(CalSlot("day", "09:00", "18:00", 5, n))) }

    @Test fun bookingWeekAddsUp() {
        val open = listOf(o(1, "VILEDA", b = bk("2027-01-04", 61).copy(pallets = 1)), o(2, "FACCO", b = bk("2027-01-04", 62), store = 0), o(3, "HENKEL", exp = "2027-01-05"),
            o(4, "CUKI", b = bk("2027-01-05", 63).copy(pallets = 2)), o(5, "CUKI", b = bk("2027-01-05", 63).copy(pallets = 2)), o(6, "GICOS", b = bk("2026-12-28", 64).copy(parcels = 3)))
        val v = view(open)
        val c = cal("2026-12-29" to 5, "2027-01-04" to 2, "2027-01-05" to 4, "2027-01-06" to null, "2027-01-08" to 0, "2027-01-09" to 5, "2027-01-10" to null, "2027-01-12" to 5)
        val w = Orders.bookWeek(v, 3, c, 1)
        fun at(d: Int) = w.days.first { it.day == d }
        assertEquals("Prossima settimana" to "4 – 10 gen", w.head.title to w.head.range)
        assertEquals(listOf("Vileda" to "1 bancale"), at(4).entries.map { Orders.name(it.order.supplier) to it.sub })
        assertEquals("5 places: 2 free, ours, the BMS one, one nobody here knows", listOf("BMS" to "Facco", "Altri" to "1 prenotazione"), at(4).others)
        assertEquals("one truck = one row; what is only expected is not here", listOf("Cuki" to "2 bancali · 2 ordini"), at(5).entries.map { Orders.name(it.order.supplier) to it.sub })
        assertTrue(at(5).others.isEmpty())
        assertTrue("a closed weekday is a holiday", at(6).holiday)
        assertEquals("a day the calendar does not say", null to false, at(7).free to at(7).holiday)
        assertEquals(listOf(0, 5), listOf(at(8).free, at(9).free))
        assertEquals("a closed Sunday is not a holiday", null to false, at(10).free to at(10).holiday)
        assertTrue(w.head.before); assertTrue(w.head.after)
        val b = Orders.bookWeek(v, 0, c, 1).days[0]
        assertEquals(listOf("S. Filippo" to "Vileda", "Altri" to "1 prenotazione"), b.others)
        val now = Orders.bookWeek(v, 3, c, 0)
        assertFalse("nothing to book in the past", now.head.before)
        assertEquals("Non arrivato · 3 colli", now.days[0].entries.single().sub); assertNull(now.days[0].free)
        assertFalse("the calendar ends there", Orders.bookWeek(v, 3, c, 2).head.after)
    }

    @Test fun choosingForADay() {
        val l = listOf(o(1, exp = "2026-12-27"), o(2, "VILEDA", b = bk("2026-12-30")), o(3, "SAPI"))
        assertEquals(listOf("In ritardo", "Da prenotare"), Orders.toPick(l, today, "").map { it.title })
        assertEquals("a booked one only when it is looked for", listOf("Già prenotati" to listOf(2)), Orders.toPick(l, today, "vil").map { s -> s.title to s.orders.map { it.id } })
        val c = cal("2027-01-04" to 2, "2027-01-05" to 4)
        fun free(x: List<CalDay>) = x.map { Dock.places(it)!!.first }
        assertEquals("moved: the old day has its place back", listOf(3, 3), free(Orders.booked(c, "2027-01-05", "2027-01-04")))
        assertEquals(listOf(2, 4), free(Orders.booked(c, "2027-01-05", "2027-01-05")))
        assertEquals("cancelled: only the place back", listOf(3, 4), free(Orders.booked(c, null, "2027-01-04")))
        assertEquals("Saturday is never proposed", "2027-01-04", Orders.firstFree(cal("2027-01-02" to 5, "2027-01-04" to 2), today))
    }

    @Test fun twoOrdersOfOneSupplierOnADay() {
        val w = Orders.week(listOf(o(1, "GICOS", on = "2026-12-09", b = bk("2026-12-30", 1)), o(2, "GICOS", on = "2026-12-11", b = bk("2026-12-30", 2))), emptyList(), today, 0)
        assertEquals(listOf("Prenotato · ordine 9 dic", "Prenotato · ordine 11 dic"), w.at(30).map { it.second })
        // registered but still open («manca qualcosa»): once, among those to come
        val x = o(3, "SAPI", b = bk("2026-12-30"), res = "partial")
        assertEquals(1, Orders.week(listOf(x), listOf(x), today, 0).days.sumOf { it.entries.size })
        // the rest not booked: what came stays on the day it came
        val y = o(4, "SAPI", res = "partial").copy(lastAt = java.time.Instant.parse("2026-12-28T09:00:00Z").toEpochMilli())
        val z = Orders.week(listOf(y), listOf(y), today, 0)
        assertEquals(listOf("Sapi" to "Manca qualcosa") to 1, z.at(28) to z.toBook)
    }
}
