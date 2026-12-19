package it.casate.scanner

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BmsTest {
    private val json = """{"names":{"3":"S.FILIPPO"},"open":[{"id":11,"extId":"g1","supplier":"GLOBO SPA","orderDate":"2026-11-20",
        "arrivedOn":"2026-12-10","note":null,"state":"open","sentBy":"A",
        "lines":[{"key":"c1","ean":"8001234500017","code":"1001","name":"BORSETTA","pack":6,"arrived":18,"counted":null,"alloc":{"3":6,"4":6,"5":6},"bms":0,"by":""},
                 {"key":"c2","ean":"08001234500024","code":"1002","name":"ZAINO","pack":4,"arrived":10,"counted":null,"alloc":{"3":4,"4":4},"bms":2,"by":""}],
        "placed":{"c1":["3"]},
        "stores":[{"store":"3","pieces":10,"products":2,"todo":1,"ready":null,"ddt":null},
                  {"store":"4","pieces":10,"products":2,"todo":2,"ready":null,"ddt":null},
                  {"store":"5","pieces":6,"products":1,"todo":1,"ready":null,"ddt":null}]}],"done":[]}"""
    private val v = Bms.parseView(JSONObject(json))
    private val t = v.open.single()

    @Test
    fun parsesAndFinds() {
        assertEquals(28, t.pieces)
        assertEquals(6, t.placedPieces)
        assertEquals(2, t.todo)
        assertTrue(t.placed("c1", "3"))
        assertEquals("c2", Bms.find(v, "8001234500024").single().second.key)     // leading zeros do not matter
        assertTrue(Bms.find(v, "999").isEmpty())
        assertEquals("1 collo", Bms.boxes(6, 6))
        assertEquals("½ collo", Bms.boxes(3, 6))
        assertEquals("1 collo + 2 pz", Bms.boxes(8, 6))
        assertEquals("", Bms.boxes(4, 0))
    }

    @Test
    fun placesAndChangesLikeTheServer() {
        val all = Bms.apply(t, JSONObject().put("kind", "placed").put("line", "c1").put("stores", JSONArray(listOf("4", "5"))), "Luca")!!
        assertTrue(all.done(all.lines[0]))
        assertEquals(0, all.store("5")!!.todo)
        // counted 12, not 18: S.CONCORDIO gets nothing, its tick goes; the others keep theirs
        val q = Bms.apply(all, JSONObject().put("kind", "qty").put("line", "c1").put("alloc", JSONObject().put("3", 6).put("4", 6).put("5", 0)).put("bms", 0), "Luca")!!
        val l = q.lines[0]
        assertEquals(12, l.counted)
        assertEquals(12, l.have)
        assertEquals(mapOf("3" to 6, "4" to 6), l.alloc)
        assertEquals(setOf("3", "4"), q.placed["c1"])
        assertEquals(0, q.store("5")!!.pieces)
        val r = Bms.apply(q, JSONObject().put("kind", "ready").put("stores", JSONArray(listOf("3"))), "Luca")!!
        assertEquals("Luca", r.store("3")!!.readyBy)
        val un = Bms.apply(r, JSONObject().put("kind", "unplaced").put("line", "c1").put("stores", JSONArray(listOf("3"))), "Luca")!!
        assertNull(un.store("3")!!.readyBy)
        assertFalse(un.placed("c1", "3"))
    }

    @Test
    fun queueKeepsOrder() {
        var saved = ""
        val q = BmsQueue({ saved }, { saved = it })
        q.add(1, JSONObject().put("kind", "placed"))
        q.add(2, JSONObject().put("kind", "ready"))
        val again = BmsQueue({ saved }, { saved = it })
        assertEquals(listOf(1, 2), again.items.map { it.first })
        again.drop()
        assertEquals(listOf(2), BmsQueue({ saved }, { saved = it }).items.map { it.first })
    }

    @Test
    fun searchFindsTheEndOfTheBarcodeFirst() {
        fun line(key: String, ean: String, name: String) = BLine(key, ean, "", name, 1, 1, null, mapOf("1" to 1), 0, "")
        val lines = listOf(
            line("a", "8050878947350", "TELECOMANDO UNIVERSALE 5 IN 1"),
            line("b", "8007350000012", "SVEGLIA ANALOGICA"),            // 7350 in the middle: after
            line("c", "8388777480112", "LUCE NOTTURNA A LED"),
            line("d", "8050878943871", "LUCE NOTTURNA A LED"),
        )
        assertEquals(listOf("a", "b"), Bms.search(lines, "7350").map { it.key })
        assertEquals(listOf("c", "d"), Bms.search(lines, "luce").map { it.key })
        assertEquals(listOf("d"), Bms.search(lines, "luce 3871").map { it.key })
        assertEquals(4, Bms.search(lines, " ").size)
        assertTrue(Bms.search(lines, "9999").isEmpty())
        assertTrue(Bms.endsWith(lines[0], "7350"))
        assertFalse(Bms.endsWith(lines[1], "7350"))
    }
}
