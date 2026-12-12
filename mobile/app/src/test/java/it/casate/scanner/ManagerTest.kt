package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

class ManagerTest {
    private fun line(store: Int, status: String = "draft", items: Int = 0, at: Long = 0, pick: Int = 0, recv: Int = 0, open: Int = 0) =
        StoreLine(store, status, items, items * 2, at, pick, recv, open, 0)

    @Test fun namesAndLetters() {
        assertEquals("MARLIA", Api.STORES[2])
        assertEquals("BMS · Magazzino", ManagerState.name(0))
        assertEquals("BMS", ManagerState.short(0))
        assertEquals("SC", ManagerState.short(5))
    }

    @Test fun oneLinePerStore() {
        val day = { _: Long -> "ven 15:02" }
        assertEquals("Lista vuota", ManagerState.summary(line(3), 0, day))
        assertEquals("Lista: 1 articolo · 2 da preparare · 1 da ricevere", ManagerState.summary(line(2, items = 1, pick = 2, recv = 1), 0, day))
        assertEquals("Lista inviata ven 15:02", ManagerState.summary(line(4, "submitted", 12, at = 1L), 0, day))
        assertEquals("Lista: 4 articoli · 5 non inviate", ManagerState.summary(line(5, items = 4), 5, day))
        assertEquals("3 ordini da distribuire", ManagerState.summary(line(0, open = 3), 0, day))
        assertEquals("Nessun ordine da distribuire", ManagerState.summary(line(0), 0, day))
        // no connection yet: only what the scanner knows
        assertEquals("2 modifiche non inviate", ManagerState.summary(null, 2, day))
        assertEquals("", ManagerState.summary(null, 0, day))
    }
}
