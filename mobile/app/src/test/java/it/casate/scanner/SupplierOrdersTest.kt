package it.casate.scanner

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SupplierOrdersTest {
    private val tue = LocalDate.parse("2026-12-29")
    private val none: (String) -> Int? = { null }
    private val json = """{"planAt":"2026-12-29T06:00:00.000Z","plan":{"date":"2026-12-29","suppliers":[
        {"key":"ALFA","name":"ALFA SRL","day":2,"min":{"unit":"eur","value":650},"items":[
          ["1","LUMINO ROSSO",30,34,1,20,0.5,-31,0,2,45],["2","SCATOLA",15,20,4,60,2,0,0,3,180],["3","MOPPEX",6,10,1,8,0.2,4,0,105,18],["4","SECCHIO",12,15,0,10,1,67,0,1,90]]},
        {"key":"BETA","name":"Beta","day":1,"min":{"unit":"colli","value":10},"items":[["9","PIATTI",1,900,2,3,1,0,0,1,90]]},
        {"key":"GAMMA","name":"Gamma","day":2,"min":null,"items":[["7","CERA",6,5,0,3,0,9,0,null,0]]}]},
      "lists":[],"toCount":[{"ean":"4","name":"SECCHIO","by":"x","at":"2026-12-29T07:00:00.000Z"}]}"""
    private val v = SupplierOrders.parse(JSONObject(json))
    private val alfa = v.plans[0]
    private fun sent(status: String, at: String, lines: String = "") = SupplierOrders.parse(JSONObject("""{"planAt":"2026-12-29T06:00:00.000Z","lists":[
        {"id":5,"supplier":"ALFA","status":"$status","sentAt":"$at","sent":[{"ean":"2","name":"SCATOLA","boxes":4,"reason":null}],"lines":[$lines],
         "office":{"reason":"Chiuso","via":"bms","lines":{"2":{"boxes":2,"note":"Ridotto"}}}}],"toCount":[]}"""), v)

    @Test fun thePlanStaysWhenTheServerSaysItDidNotChange() {
        val n = sent("sent", "2026-12-29T15:00:00.000Z")
        assertEquals(3, n.plans.size)
        assertEquals("2026-12-29", n.date)
        assertEquals(2 to "Ridotto", n.lists[0].changes["2"])
        assertTrue(n.lists[0].bms)
        assertEquals(0, SupplierOrders.parse(JSONObject("""{"planAt":"other","lists":[]}"""), v).plans.size)
    }

    @Test fun rowsGroupsAndTotals() {
        val r = SupplierOrders.rows(alfa, emptyMap(), none)
        assertEquals(listOf("Giacenza sotto zero", "Non si vende da tempo", "Finiti"), SupplierOrders.groups(r).map { it.title })
        assertEquals("Consigliato €124 · min €650" to false, SupplierOrders.head(alfa, r))
        val l = mapOf("2" to SLine("2", "SCATOLA", 40, true), "4" to SLine("4", "SECCHIO", 1, false))
        val r2 = SupplierOrders.rows(alfa, l, none)
        assertEquals("In lista €800 · minimo ok" to true, SupplierOrders.head(alfa, r2))
        // below the minimum nothing can be sent (2026-12-30)
        assertEquals("€526", SupplierOrders.missing(alfa, r))
        assertEquals(null, SupplierOrders.missing(alfa, SupplierOrders.toSend(r2)))
        assertEquals("8 colli", SupplierOrders.missing(v.plans[1], SupplierOrders.rows(v.plans[1], emptyMap(), none)))
        assertEquals(null, SupplierOrders.missing(alfa.copy(min = null), r))
        assertEquals("Aggiunti dal negozio", SupplierOrders.groups(r2)[0].title)
        assertEquals("A sistema -31 pz" to true, SupplierOrders.note(r[0], tue))
        assertEquals("Hai 4 · fermo dal 15/09", SupplierOrders.note(r[2], tue).first)
        assertEquals("Consigliato 2 colli · min 10 colli", SupplierOrders.head(v.plans[1], SupplierOrders.rows(v.plans[1], emptyMap(), none)).first)
    }

    @Test fun countedPiecesChangeTheSuggestion() {
        assertEquals(1, SupplierOrders.suggest(alfa.items[0], null))
        assertEquals(0, SupplierOrders.suggest(alfa.items[0], 24))
        assertEquals(4, SupplierOrders.suggest(alfa.items[1], 12))         // 60 − 12 = 48 pieces, 15 a box
        // counted enough: the item leaves the suggestions, unless the store already put it in
        assertEquals(2, SupplierOrders.rows(alfa, emptyMap()) { if (it == "1") 24 else null }.size)
        assertEquals("Contati 24, sistema -31", SupplierOrders.note(SupplierOrders.row(alfa, "1", emptyMap()) { 24 }!!, tue).first)
    }

    @Test fun notWantedStaysAsCheckedAndIsNotSent() {
        val r = SupplierOrders.rows(alfa, mapOf("1" to SLine("1", "", 0, true), "2" to SLine("2", "", 4, true)), none)
        assertEquals(3, r.size)
        assertEquals(2, r.count { it.ok })
        assertEquals(listOf("2"), SupplierOrders.toSend(r).map { it.item.ean })
    }

    @Test fun theDaysAndWhatIsLeft() {
        val all = SupplierOrders.cards(v, emptyMap(), none, tue)
        val s = SupplierOrders.sections(all, 2, tue)
        assertEquals(listOf("Rimasti da lunedì", "Da ordinare", "Altri fornitori"), s.map { it.title })
        assertEquals(2, SupplierOrders.toDo(all, tue))
        assertEquals(listOf("Da ordinare"), SupplierOrders.sections(all, 1, tue).map { it.title })
        assertEquals(3, SupplierOrders.sections(all, 0, tue).sumOf { it.cards.size })
        assertEquals(1, SupplierOrders.dayOf(LocalDate.parse("2027-01-02")))                       // Saturday → next Monday
        assertEquals(LocalDate.parse("2027-01-04"), SupplierOrders.dateOf(1, LocalDate.parse("2027-01-02")))
        assertEquals(listOf("BETA"), SupplierOrders.find(all, "bet").map { it.plan.key })
    }

    @Test fun statesOfASupplier() {
        fun st(x: SView, p: Map<String, SChange> = emptyMap(), day: LocalDate = tue) = SupplierOrders.card(x.plans[0], x, p, none, day).state
        assertEquals(SState.NEW, st(v))
        assertEquals(SState.DRAFT, st(v, mapOf("ALFA" to SupplierOrders.put(null, SLine("2", "", 4, true), "2", 1))))
        assertEquals(SState.OFFLINE, st(v, mapOf("ALFA" to SChange(emptyMap(), "send", 1))))
        assertEquals(SState.SENT, st(sent("sent", "2026-12-20T15:00:00.000Z")))                // waits until the office answers
        assertEquals(SState.ORDERED, st(sent("ordered", "2026-12-29T15:00:00.000Z")))
        assertEquals(SState.NEW, st(sent("ordered", "2026-12-22T15:00:00.000Z")))              // last week's order
        assertEquals(SState.NEW, st(sent("none", "2026-12-22T15:00:00.000Z")))
        assertEquals(SState.REFUSED, st(sent("refused", "2026-12-28T15:00:00.000Z")))
    }

    @Test fun changedAfterSending() {
        val x = sent("sent", "2026-12-29T15:00:00.000Z", """{"ean":"2","name":"SCATOLA","boxes":4,"ok":true,"reason":null}""")
        fun ch(p: SChange?) = SupplierOrders.changed(SupplierOrders.rows(alfa, SupplierOrders.lines(x.lists[0], p), none), x.lists[0].sent)
        assertFalse(ch(null))
        assertTrue(ch(SupplierOrders.put(null, SLine("2", "", 5, true), "2", 1)))
        assertTrue(ch(SupplierOrders.put(null, null, "2", 1)))
    }

    @Test fun changesWaitForTheWifi() {
        val a = SLine("2", "SCATOLA", 4, true, "Altro")
        val p = linkedMapOf("ALFA" to SChange(mapOf("2" to a, "3" to null), "send", 9))
        val back = SupplierOrders.load(SupplierOrders.save(p))
        assertEquals(p["ALFA"]!!.lines, back["ALFA"]!!.lines)
        assertEquals("send", back["ALFA"]!!.action)
        assertNull(SupplierOrders.rest(p["ALFA"], p["ALFA"]!!))
        val more = SupplierOrders.put(p["ALFA"], a.copy(boxes = 6), "2", 10)
        // changed while it was being sent: the new number still has to go (and with it the sending)
        assertEquals(6, SupplierOrders.rest(more, p["ALFA"]!!)!!.lines["2"]!!.boxes)
        assertEquals(1, SupplierOrders.rest(more, p["ALFA"]!!)!!.lines.size)
        assertTrue(SupplierOrders.load("broken").isEmpty())
    }

    @Test fun toCountIsSharedWithoutLosingAnything() {
        fun i(e: String) = ToCount.Item(e, e, 1)
        assertEquals(listOf("3"), CountSync.added(listOf("1", "2"), listOf("1", "3")))
        assertEquals(listOf("2"), CountSync.removed(listOf("1", "2"), listOf("1", "3")))
        // while asking: 4 was added and 1 counted here
        assertEquals(listOf("2", "4"), CountSync.merge(listOf(i("1"), i("2")), listOf("1", "3"), listOf(i("3"), i("4"))).map { it.ean })
    }
}
