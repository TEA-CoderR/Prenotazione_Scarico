package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** «Arrivi e vendite» (2027-01-01). */
class InStoreTest {
    private val today = "2027-01-01"
    private fun order(id: Int, sup: String, on: String, expected: String?, boxes: Double = 3.0, ent: Int = 2, booked: String? = null, open: Boolean = true) =
        AOrder(id, sup, on, expected, "ordered", open, false, 3, 1, null, null, null, 0L, entityCode = ent,
            booking = booked?.let { ABooking(it, "day", "09:00", "18:00", "confirmed") }, items = listOf(ALine("8001", "X", boxes, 12.0), ALine("9", "Y", 1.0)))
    private fun view(open: List<AOrder>, recent: List<AOrder> = emptyList()) = ArrivalsView(today, open, recent, dock = listOf(2 to "MARLIA"))

    @Test fun anOrderIsThereOnceWithTheStoresOwnBooking() {
        val info = StoreInfo(transitBoxes = 4.0, coming = listOf(Coming("2026-12-22", "ALFA DI ROSSI MARIO S.P.A", 3.0, null, "2027-01-08", false),
            Coming("2026-12-28", "Trasferimento da MARLIA", null, 12.0, null, false)))
        val d = InStore.due(info, view(listOf(order(1, "ALFA DI ROSSI MARIO S.P.A", "2026-12-22", "2027-01-08", booked = "2027-01-04"))), "08001", 12.0, today)
        assertEquals(listOf("2027-01-04", null), d.map { it.day })
        assertEquals(true, d[0].booked); assertEquals(36.0, d[0].pcs!!, 0.0); assertEquals(12.0, d[1].pcs!!, 0.0)
    }

    @Test fun whatTheStoreAlreadyReceivedIsNotOnItsWay() {
        val info = StoreInfo(transitBoxes = 3.0, coming = listOf(Coming("2026-12-22", "ALFA", 3.0, null, "2026-12-30", false)))
        assertEquals(emptyList<InStore.Due>(), InStore.due(info, view(emptyList(), listOf(order(1, "ALFA SRL", "2026-12-22", null, open = false))), "8001", 12.0, today))
        assertEquals(true, InStore.due(info, null, "8001", 12.0, today).single().late)
    }

    @Test fun anotherStoresOrderDoesNotCount() =
        assertEquals(0, InStore.due(StoreInfo(), view(listOf(order(1, "ALFA", "2026-12-22", null, ent = 0))), "8001", 12.0, today).size)

    @Test fun anOlderOfficeProgramSaysOnlyTheBoxes() {
        val d = InStore.due(StoreInfo(transitBoxes = 2.0), null, "8001", 12.0, today).single()
        assertNull(d.day); assertEquals(24.0, d.pcs!!, 0.0)
        assertEquals(0, InStore.due(StoreInfo(transitBoxes = 0.0), null, "8001", 12.0, today).size)
    }

    @Test fun deliveriesSayHowOftenAndWhatWasSoldAfter() {
        // made-up numbers
        val a = listOf(Arrival(20261230, 40.0, false, "ALFA", 0.0), Arrival(20261210, 20.0, false, "ALFA", 22.0), Arrival(20261120, 10.0, false, "ALFA", 9.0),
            Arrival(20261031, 20.0, false, "ALFA", 7.0), Arrival(20261011, 10.0, false, "ALFA"))
        assertEquals(20 to 20, InStore.rhythm(a))
        assertNull(InStore.rhythm(a.take(2)))
        assertEquals(0.0 to 2, InStore.after(a, 0, LocalDate.parse(today)))
        assertEquals(22.0 to 20, InStore.after(a, 1, LocalDate.parse(today)))
        assertNull(InStore.after(a, 4, LocalDate.parse(today)).first)                // an older office program: only the last delivery
        assertEquals(-5, InStore.gap(InStore.since(StoreInfo(stock = 35.0, arrivals = a))!!))
    }

    @Test fun bmsFirstThenWhoHasMost() {
        val o = InStore.ordered(listOf("FOIANO" to 1.0, "S.FILIPPO" to 2.0, "BMS" to 0.0))
        assertEquals(listOf("BMS", "S. FILIPPO", "FOIANO"), o.map { InStore.shortStore(it.first) })
        assertEquals("S. CONC.", InStore.shortStore("SAN CONCORDIO")); assertEquals("S. CONC.", InStore.shortStore("S.CONCORDIO"))
    }
}
