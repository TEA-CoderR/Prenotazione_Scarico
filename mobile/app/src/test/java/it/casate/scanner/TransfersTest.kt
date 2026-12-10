package it.casate.scanner

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransfersTest {
    private val json = """{"store":3,"out":[{"id":7,"from":3,"to":5,"status":"approved","due":"2026-12-10","note":null,"ddt":null,
        "lines":[{"ean":"8001090213465","code":"198486","name":"VIT BOBINA","dept":"CARTA","qty":3,"stock":40},
                 {"ean":"08001480000017","code":"59047","name":"DOTS BICCH.","dept":"CASA","qty":2},
                 {"ean":"123","code":"9","name":"ALFA","dept":"","qty":1}],
        "picked":null,"colli":null,"pickedBy":null,"pickedAt":null,"received":null,"receivedBy":null,"receivedAt":null}],
        "in":[],"done":[]}"""
    private val t = Transfers.parseView(JSONObject(json)).out.single()

    @Test
    fun parsesAndWalksByDepartment() {
        assertEquals(6, t.pieces)
        assertEquals(40.0, t.lines[0].stock!!, 0.0)       // this store's stock next to the barcode
        assertNull(t.lines[1].stock)                       // not published = not shown
        assertNull(t.picked)
        // CASA, CARTA… alphabetically by department, no department last
        assertEquals(listOf(0, 1, 2), Transfers.route(t.lines))
        assertEquals(1, Transfers.lineOf(t.lines, "8001480000017"))   // leading zeros do not matter
        assertEquals(-1, Transfers.lineOf(t.lines, "999"))
    }

    @Test
    fun scansCountUpNeverPastWhatIsAskedAndShortLinesNeedAReason() {
        val d = PickDraft(t, "key-12345")
        assertEquals(3, d.left(t))
        assertTrue(d.add(t, 0)); assertTrue(d.add(t, 0)); assertTrue(d.add(t, 0))
        assertFalse(d.add(t, 0))                       // the 4th: put it back
        assertEquals(3, d.qty[0])
        d.set(t, 1, 1)
        assertFalse(d.ok(t, 1))                        // 1 of 2, no reason yet
        d.short(t, 1, "not_found")
        assertTrue(d.ok(t, 1))
        assertEquals(1, d.qty[1])                       // the one found stays
        assertEquals("Mancano 1 articoli: preparali o scegli il motivo", d.missing(t, 1, "Marco"))
        d.all(t, 2)
        assertEquals("Quanti colli o bancali?", d.missing(t, 0, "Marco"))
        assertNull(d.missing(t, 0, "Marco", pallets = 1))
        assertEquals("Scrivi chi ha preparato", d.missing(t, 1, " "))
        assertNull(d.missing(t, 1, "Marco"))
        val b = d.body("Marco ", 1)
        assertEquals("Marco", b.getString("by"))
        assertEquals("not_found", b.getJSONArray("lines").getJSONObject(1).getString("reason"))
        assertTrue(b.getJSONArray("lines").getJSONObject(0).isNull("reason"))
        // kept on the scanner and read back
        val again = PickDraft.load(d.save(), t)!!
        assertEquals(listOf(3, 1, 1), again.qty.toList())
        assertEquals("key-12345", again.key)
        assertNull(PickDraft.load(d.save(), t.copy(id = 8)))
    }

    @Test
    fun nothingFoundNeedsNoBoxesAndReceivingCountsOnlyDifferences() {
        val d = PickDraft(t, "key-12345")
        for (i in t.lines.indices) d.short(t, i, "not_found")
        assertNull(d.missing(t, 0, "Marco"))
        assertEquals(0, d.body("Marco", 3).getInt("colli"))

        val sent = t.copy(status = "shipped", picked = listOf(TPicked(0, 3, null), TPicked(1, 1, "not_found"), TPicked(2, 0, "damaged")))
        assertEquals(listOf(0, 1), sent.shipped.map { it.i })
        assertEquals(listOf("198486" to 3, "59047" to 1), Transfers.ddtRows(sent).map { it.first.code to it.second })
        val r = ReceiveDraft(sent.id, "recv-1234")
        assertEquals(0, r.differs(sent))
        r.got[0] = 2
        r.damaged[1] = 1
        assertEquals(2, r.differs(sent))
        val lines = r.body(sent, "Anna").getJSONArray("lines")
        assertEquals(2, lines.length())
        assertEquals(1, lines.getJSONObject(1).getInt("got"))     // not recounted = as sent
        assertEquals(1, lines.getJSONObject(1).getInt("damaged"))
    }
}
