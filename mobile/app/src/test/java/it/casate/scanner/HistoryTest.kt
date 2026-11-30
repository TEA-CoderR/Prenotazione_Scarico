package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private fun week(fb: Feedback?, vararg lines: Line) =
        History.week(ListState(id = 1, week = "2026-11-22", status = "ordered", lines = lines.toList(), feedback = fb))

    @Test
    fun outcomesFromCheckAndComparison() {
        val fb = Feedback(
            boxes = mapOf("1" to 2, "2" to 1, "3" to 0, "4" to 1, "5" to 2, "6" to 1),
            notes = mapOf("2" to "Ridotto da 3 a 1: già in arrivo 2 colli", "3" to "Non ordinato: scorta per ~90 giorni"),
            deliveries = emptyList(),
            results = mapOf(
                "1" to Feedback.Result("ordered", "MELONI", pieces = 12.0),
                "2" to Feedback.Result("ordered", "PETRILLO", pieces = 6.0),
                "3" to Feedback.Result("skipped"),
                "4" to Feedback.Result("ordered", "MELONI", subEan = "900", subName = "SVELTO NUOVO"),
                "5" to Feedback.Result("missing", why = "Nessun grossista lo aveva questa settimana"),
                "6" to Feedback.Result("transfer", why = "Arriva da MARLIA (trasferimento tra negozi)"),
            ),
            orderedAt = 1000,
        )
        val w = week(fb, Line("1", "A", 2), Line("2", "B", 3), Line("3", "C", 1), Line("4", "D", 1), Line("5", "E", 2),
            Line("6", "F", 1), Line("7", "G", 0, "remind"), Line("0008", "H", 1))
        val by = w.items.associateBy { it.ean }
        assertEquals(History.Outcome.OK, by["1"]!!.outcome)
        assertEquals("Ordinato da MELONI · 12 pz", by["1"]!!.detail)
        assertEquals(History.Outcome.LESS, by["2"]!!.outcome)
        assertEquals("Ridotto da 3 a 1: già in arrivo 2 colli", by["2"]!!.detail)
        assertEquals(History.Outcome.NOT, by["3"]!!.outcome)
        assertEquals("Non ordinato: scorta per ~90 giorni", by["3"]!!.detail)
        assertEquals(History.Outcome.SUB, by["4"]!!.outcome)
        assertEquals("Al suo posto: SVELTO NUOVO · da MELONI", by["4"]!!.detail)
        assertEquals(History.Outcome.NOT, by["5"]!!.outcome)          // decided 2 boxes, but no wholesaler had it
        assertEquals("Nessun grossista lo aveva questa settimana", by["5"]!!.detail)
        assertEquals(History.Outcome.OK, by["6"]!!.outcome)
        assertEquals(History.Outcome.WAIT, by["0008"]!!.outcome)      // not in the feedback
        assertFalse(by.containsKey("7"))                              // reminders are not orders
        // not ordered first, then substituted, reduced, ordered
        assertEquals(listOf("C", "E", "D", "B", "A", "F", "H"), w.items.map { it.name })
        assertEquals(listOf(3, 1, 2, 1), listOf(w.ordered, w.substituted, w.notOrdered, w.reduced))
        assertTrue(w.placed)
        assertEquals("Ordinato", w.state)
        assertEquals(listOf("MELONI" to 2, "PETRILLO" to 1), w.suppliers)
        assertEquals(History.Filter.NOT, History.firstFilter(w))
        assertEquals(listOf("A", "B", "F"), w.page(History.Filter.OK).map { it.name }.sorted())
        assertEquals(Feedbacks.Summary(2, 1, 2, 1), Feedbacks.summary(w.list))
        // tap a wholesaler: only what was ordered from it (also the substitute it sent)
        assertEquals(listOf("D", "A"), w.page(History.Filter.ALL, "MELONI").map { it.name })
        assertEquals(1, w.count(History.Filter.SUB, "MELONI"))
        assertEquals(0, w.count(History.Filter.NOT, "MELONI"))
        assertEquals(listOf("B"), w.of("PETRILLO").map { it.name })
        assertEquals(w.items, w.of(null))
    }

    @Test
    fun storeSubstituteAndOldFeedbackWithoutComparison() {
        val fb = Feedback(mapOf("1" to 2, "2" to 1), emptyMap(), emptyList())
        val w = week(fb, Line("1", "A", 2), Line("2", "NUOVO", 1, "sub", origEan = "77", origName = "VECCHIO"))
        assertEquals("Ordinato", w.items.first { it.ean == "1" }.detail)
        assertEquals("Al posto di VECCHIO", w.items.first { it.ean == "2" }.detail)
        assertFalse(w.placed)
        assertEquals("Deciso dall'ufficio", w.state)
        assertEquals(History.Filter.ALL, History.firstFilter(w))
    }

    @Test
    fun waitingLists() {
        val w = History.week(ListState(week = "2026-11-29", submittedAt = 5, lines = listOf(Line("1", "A", 2))))
        assertEquals(History.Outcome.WAIT, w.items.single().outcome)
        assertEquals("Inviata", w.state)
        assertEquals("In lavorazione", History.week(w.list.copy(receivedAt = 6)).state)
    }
}
