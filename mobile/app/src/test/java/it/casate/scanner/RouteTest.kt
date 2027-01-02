package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where an item scanned in a module goes, and what the message at the bottom says (2027-01-01). */
class RouteTest {
    @Test fun scannedInDetersivi() {
        fun to(k: Kind, weekly: Boolean = false, office: Boolean = false, open: Boolean = false) = Route.fromDet(k, weekly, office, open)
        assertEquals(Route.To.WEEKLY, to(Kind.DIRECT_ONLY, weekly = true))
        assertEquals(Route.To.WEEKLY, to(Kind.UNKNOWN, weekly = true, office = true))
        assertEquals(Route.To.OFFICE, to(Kind.DIRECT_ONLY, office = true))
        // the module on screen wins; «solo urgenze» stays as it was
        for (k in listOf(Kind.ORDER, Kind.SUBSTITUTE, Kind.NOT_AVAILABLE, Kind.URGENT_ONLY)) assertEquals(Route.To.HERE, to(k, weekly = true, office = true))
        // in the list or asked to the office already: the card that shows it
        assertEquals(Route.To.HERE, to(Kind.DIRECT_ONLY, weekly = true, open = true))
        assertEquals(Route.To.HERE, to(Kind.OUT))
    }

    @Test fun scannedInWeekly() {
        for (k in listOf(Kind.ORDER, Kind.SUBSTITUTE, Kind.NOT_AVAILABLE)) assertEquals(Route.To.DETERSIVI, Route.fromWeekly(k, office = true, open = false))
        assertEquals(Route.To.OFFICE, Route.fromWeekly(Kind.DIRECT_ONLY, office = true, open = false))
        assertEquals(Route.To.HERE, Route.fromWeekly(Kind.DIRECT_ONLY, office = true, open = true))
        assertEquals(Route.To.HERE, Route.fromWeekly(Kind.DIRECT_ONLY, office = false, open = false))
        assertEquals(Route.To.HERE, Route.fromWeekly(null, office = false, open = false))
    }

    /** In no list: «Fuori assortimento» in both modules, whoever it was bought from. */
    @Test fun outOfTheLists() {
        assertEquals(Route.To.HERE, Route.fromDet(Kind.OUT, weekly = false, office = false, open = false))
        assertEquals(Route.To.OUT, Route.fromWeekly(Kind.OUT, office = false, open = false))
        assertEquals(Route.To.OUT, Route.fromWeekly(Kind.OUT, office = false, open = true))
        assertEquals(Route.To.HERE, Route.fromWeekly(Kind.OUT, office = false, open = true, proposed = true))
        val names = listOf("F.LLI PETRILLO", "L'OREAL ITALIA spa", "LA BRIANTINA", "MELONI")
        val plans = listOf(SPlan("LABRIANTINA", "LA BRIANTINA DI POLI GIOVANNI S.P.A", 2, null, emptyList()))
        for (s in listOf("F.LLI PETRILLO & C. S.R.L.", "L'OREAL ITALIA SPA - SOC. A SOCIO U", "MELONI WALTER SPA")) assertTrue(s, Route.dropped(s, names, plans))
        // the store can propose it for that list; nobody knows this one; no lists yet
        assertFalse(Route.dropped("LA BRIANTINA DI POLI GIOVANNI S.P.A", names, plans))
        assertFalse(Route.dropped("MASIDEF S.R.L.", names, plans))
        assertFalse(Route.dropped("", names, plans))
        assertFalse(Route.dropped("MELONI WALTER SPA", names, emptyList()))
    }

    /** Before the lists of the suppliers arrive nobody knows who orders what. */
    @Test fun officeNeedsTheLists() {
        assertFalse(Route.office(null, emptyList()))
        assertFalse(Route.office(Item("1", "X", 0, emptyList(), "", "", "HENKEL"), emptyList()))
    }

    @Test fun message() {
        assertEquals(Said("Aggiunto alla lista La Briantina", "3 colli · PANNO"), Said.put("La Briantina", "PANNO", 3, 0))
        assertEquals("1 collo · PANNO", Said.put("DETERSIVI", "PANNO", 1, 0).sub)
        assertEquals("Lista DETERSIVI aggiornata", Said.put("DETERSIVI", "PANNO", 2, 1).title)
        assertEquals("Già nella lista DETERSIVI", Said.put("DETERSIVI", "PANNO", 2, 2).title)
        assertEquals("Tolto dalla lista DETERSIVI", Said.put("DETERSIVI", "PANNO", 0, 2).title)
    }

    /** An item of another list says whose it is and where it is added before anything is pressed. */
    @Test fun strip() {
        assertEquals("È un articolo di La Briantina" to "Lo aggiungi a La Briantina, non a DETERSIVI", Route.strip("La Briantina", "DETERSIVI", 0))
        assertEquals("È un articolo DETERSIVI" to "Lo aggiungi a DETERSIVI, non a La Briantina", Route.strip("DETERSIVI", "La Briantina", 0))
        assertEquals("Già in lista DETERSIVI: 3 colli", Route.strip("DETERSIVI", "GICOS", 3).second)
        assertEquals("Già in lista GICOS: 1 collo", Route.strip("GICOS", "DETERSIVI", 1).second)
    }

    @Test fun button() {
        assertEquals("Aggiungi a La Briantina", Route.button("La Briantina"))
        assertEquals("Aggiungi in lista", Route.button("Un Fornitore Lunghissimo"))
    }
}
