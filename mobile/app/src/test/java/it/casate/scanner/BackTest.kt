package it.casate.scanner

import it.casate.scanner.Back.Action
import it.casate.scanner.MainActivity.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The back key's order (Back.kt): the table agreed with the store on 2026-12-12. */
class BackTest {
    @Test fun windowsAndPagesComeFirst() {
        // the item card closes before anything else, even on a full page
        assertEquals(Action.CLOSE_SHEET, Back.resolve(Tab.HOME, sheetOpen = true, pageBack = true))
        // a full page goes back where it came from, whatever tab is under it (Oggi included: it used to close the app)
        for (t in Tab.values()) assertEquals(Action.PAGE_BACK, Back.resolve(t, pageBack = true))
        assertEquals(Action.PAGE_BACK, Back.resolve(Tab.HOME, pageBack = true, finderOpen = true))
    }

    @Test fun searchClosesBeforeLeavingThePage() {
        assertEquals(Action.FINDER, Back.resolve(Tab.LIST, finderOpen = true))
        assertEquals(Action.SEARCH_EXIT, Back.resolve(Tab.SCAN, searchExit = true))
    }

    @Test fun bottomBarPages() {
        assertEquals(Action.TO_BUYING, Back.resolve(Tab.LIST))
        assertEquals(Action.TO_BUYING, Back.resolve(Tab.TASKS))
        assertEquals(Action.TO_BUYING, Back.resolve(Tab.VOLANTINO))
        assertEquals(Action.HISTORY_BACK, Back.resolve(Tab.HISTORY))
        // Acquisti (both halves), Ordini, Ufficio, Negozi (BMS): Oggi
        for (t in listOf(Tab.SCAN, Tab.SUPPLIERS, Tab.ORDERS, Tab.REQUESTS, Tab.STORES)) assertEquals(t.name, Action.TO_HOME, Back.resolve(t))
    }

    @Test fun oggiAsksBeforeLeaving() {
        assertEquals(Action.ASK_EXIT, Back.resolve(Tab.HOME))
        assertEquals(Action.LEAVE, Back.resolve(Tab.HOME, paired = false))
    }

    @Test fun exitNeedsTwoPressesClose() {
        var now = 1_000_000L
        val g = ExitGuard { now }
        assertFalse(g.press())
        now += 1_500
        assertTrue(g.press())
        // too slow: the second press only shows the hint again
        now += 10_000
        assertFalse(g.press())
        now += ExitGuard.WINDOW_MS + 1
        assertFalse(g.press())
        now += 200
        assertTrue(g.press())
    }
}
