package it.casate.scanner

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ArrivalsTest {
    private val json = """{"today":"2026-12-07",
      "open":[{"id":1,"supplier":"MELONI","orderedOn":"2026-12-02","expected":"2026-12-07","status":"confirmed","isOpen":true,"late":false,
               "amount":120.5,"boxes":12,"note":null,"lines":[{"ean":"1"},{"ean":"2"}],"receipts":[]},
              {"id":2,"supplier":"PETRILLO","orderedOn":"2026-11-30","expected":"2026-12-04","status":"shipped","isOpen":true,"late":true,
               "amount":null,"boxes":6,"note":null,"lines":[{"ean":"3"}],"receipts":[]}],
      "recent":[{"id":3,"supplier":"NEW GRIECO","orderedOn":"2026-11-28","expected":"2026-12-03","status":"partial","isOpen":false,"late":false,
               "amount":null,"boxes":4,"note":null,"lines":[],"receipts":[{"id":9,"result":"partial","byName":"Marco (negozio)","at":"2026-12-03T09:12:00.000Z"}]}]}"""
    private val v = Arrivals.parseView(JSONObject(json))

    @Test
    fun parsesTheOrdersAndCountsTodayAndLate() {
        assertEquals(2, v.open.size)
        assertEquals(1, v.todayCount)
        assertEquals(1, v.lateCount)
        assertEquals(2, v.open[0].lines)
        assertEquals("Marco (negozio)", v.recent[0].lastBy)
    }

    @Test
    fun stepsAndChips() {
        assertEquals(2, v.open[0].step)
        assertEquals(3, v.open[1].step)
        assertEquals(4, v.recent[0].step)
        assertEquals("Previsto oggi" to 1, Arrivals.chip(v.open[0], v.today))
        assertEquals(3, Arrivals.chip(v.open[1], v.today).second)
        assertEquals("Arrivato in parte" to 2, Arrivals.chip(v.recent[0], v.today))
        assertEquals("mer 9/12", Arrivals.day("2026-12-09"))
    }

    @Test
    fun packAndPieces() {
        val o = Arrivals.parse(JSONObject("""{"id":1,"supplier":"FACCO","lines":[{"ean":"8000000000017","name":"A","boxes":5,"pack":6},
            {"ean":"8000000000024","name":"B","boxes":2,"pack":null},{"ean":"8000000000031","name":"C","boxes":3,"pack":1},{"ean":"8000000000048","name":"D","boxes":7,"pack":270}]}"""))
        assertEquals(listOf(6.0, 0.0, 0.0, 270.0), o.items.map { it.pack })
        assertEquals("6 pz/collo", Arrivals.packText(6.0))
        assertEquals("30 pz", Arrivals.piecesText(5.0, 6.0))
        assertEquals("1.890 pz", Arrivals.piecesText(7.0, 270.0))
        assertEquals("", Arrivals.packText(o.items[2].pack))
        assertEquals("", Arrivals.piecesText(2.0, 0.0))
    }

    @Test
    fun tilesKeepTheOrderOfTheScanner() {
        val all = listOf("pre", "arr", "det", "for", "tra", "con")
        assertEquals(all, TileOrder.apply("", all))
        assertEquals(listOf("tra", "pre", "arr", "det", "for", "con"), TileOrder.apply("tra,old,pre,tra", all))
        assertEquals(listOf("arr", "det", "pre", "for"), TileOrder.move(listOf("pre", "arr", "det", "for"), "pre", 2))
        assertEquals(listOf("for", "pre", "arr", "det"), TileOrder.move(listOf("pre", "arr", "det", "for"), "for", 0))
    }
}
