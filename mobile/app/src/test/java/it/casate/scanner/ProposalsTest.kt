package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposalsTest {
    private val day = 86_400_000L
    private fun item(e: String) = SItem(e, "ART $e", 12.0, 10.0, 0, 0.0, 0.0, 0.0, 0.0, null, 0.0)
    private val plans = listOf(
        SPlan("LA BRIANTINA SRL", "LA BRIANTINA SRL", 2, null, listOf(item("80001"))),
        SPlan("SAIS SPA", "SAIS SPA", 1, null, listOf(item("5"))))
    private val v = SView("", "", plans, emptyList(), emptyList())
    private fun req(note: String, status: String = "answered", kind: String = "direct", boxes: Int? = 2, seen: Long = 0, at: Long = 10 * day, ean: String = "80001", id: Int = 1) =
        ProductRequest(id, ean, "ART", "off", "other", boxes, note, false, status, kind, "", "", "", null, false, "", seen, 0, 0, at)
    private val mine = Proposals.note(Proposals.Tag("LA BRIANTINA SRL", true))

    @Test fun theNoteSaysTheSupplier() {
        assertEquals("Da aggiungere in Griglia · fornitore: LA BRIANTINA SRL", mine)
        assertEquals(Proposals.Tag("LA BRIANTINA SRL", true), Proposals.parse(mine))
        assertEquals(Proposals.Tag("MASIDEF", false), Proposals.parse(Proposals.note(Proposals.Tag("MASIDEF", false))))
        assertNull(Proposals.parse("Lo chiedono in tanti"))
        assertNull(Proposals.parse("Ciao, Da aggiungere in Griglia · fornitore: X"))
    }

    @Test fun whoseItIsHoweverItIsWritten() {
        assertEquals("SAIS SPA", Proposals.plan(plans, "SAIS")?.key)
        assertEquals("LA BRIANTINA SRL", Proposals.plan(plans, "La Briantina S.p.A.")?.key)
        assertNull(Proposals.plan(plans, "MASIDEF SRL"))
        assertNull(Proposals.plan(plans, ""))
        assertEquals(Proposals.Proof.SAME, Proposals.proof(plans, "SAIS SPA", "SAIS S.P.A."))
        assertEquals(Proposals.Proof.OTHER, Proposals.proof(plans, "SAIS SPA", "LA BRIANTINA SRL"))
        assertEquals(Proposals.Proof.OTHER, Proposals.proof(plans, "SAIS SPA", "MASIDEF SRL"))
        assertEquals(Proposals.Proof.NONE, Proposals.proof(plans, "SAIS SPA", ""))
    }

    @Test fun approvedBoxesGoInTheListOnce() {
        fun go(r: ProductRequest, done: Boolean = false, now: Long = 11 * day) = Proposals.toPlace(listOf(r), v, { done }, now).map { it.key to it.item.ean }
        assertEquals(listOf("LA BRIANTINA SRL" to "80001"), go(req(mine)))
        assertEquals(emptyList<Any>(), go(req(mine), done = true))                       // already sent this week: the next list
        assertEquals(emptyList<Any>(), go(req(mine, seen = 5)))
        assertEquals(emptyList<Any>(), go(req(mine, boxes = null)))
        assertEquals(emptyList<Any>(), go(req(mine, kind = "no")))
        assertEquals(emptyList<Any>(), go(req(mine, status = "open", kind = "")))
        assertEquals(emptyList<Any>(), go(req("Lo chiedono in tanti")))
        assertEquals(emptyList<Any>(), go(req(mine), now = 60 * day))
        assertEquals(emptyList<Any>(), go(req(mine, ean = "80009")))                      // not published yet
        assertEquals(listOf("SAIS SPA" to "5"), go(req(mine, ean = "05")))                // the office put it under another supplier
    }

    @Test fun noDotForWhatStillHasToGoInTheList() {
        assertFalse(req(mine).unseen)
        assertTrue(req(mine, boxes = null).unseen)
        assertTrue(req(mine, kind = "no").unseen)
        assertEquals("Aggiunto in Griglia", Requests.title(req(mine)))
        assertEquals("Si ordina dal fornitore diretto", Requests.title(req("Da ordinare senza Griglia · fornitore: MASIDEF")))
        assertTrue(Proposals.refused(req(mine, kind = "no")))
    }
}
