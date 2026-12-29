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

    /** Names that look alike but are different companies keep their rows. */
    @Test fun differentSuppliersStayApart() {
        val l = listOf("SUNLUX SRL", "SUN DISTRIBUZIONE SRL", "HD GROUP S.R.L.", "HD STAR S.R.L.", "HD", "CANTINI RAFFAELLO SRL",
            "CANTINI DISTRIBUTION SERVICE SRL", "CANTINI", "NEW VISION", "NEW VISION MILANO SRL", "GIMI", "VILEDA", "ROYAL OFFICE SRL", "ROYAL PET SRL")
        assertEquals(l, Suppliers.list(l).map { it.name })
    }
}
