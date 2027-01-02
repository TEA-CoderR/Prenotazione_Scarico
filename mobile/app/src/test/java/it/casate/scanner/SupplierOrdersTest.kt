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

    private val put = mapOf("2" to SLine("2", "SCATOLA", 4, true))

    @Test fun rowsAndTotals() {
        // nothing is in the list until the store puts it there; the amount says what is suggested
        val r = SupplierOrders.rows(alfa, emptyMap(), none)
        assertEquals(listOf(false, false, false), r.map { it.inList })
        fun goal(p: SPlan, l: List<SRow>) = SupplierOrders.goal(SCard(p, SState.DRAFT, null, l)).let { listOf(it.now, it.min, it.note, it.ok) }
        assertEquals(listOf("€0", "€650", "consigliati €124", false), goal(alfa, r))
        // the card: what is suggested against the minimum, until something is in the list
        fun offer(p: SPlan, l: List<SRow>) = SupplierOrders.goal(SCard(p, SState.DRAFT, null, l)).let { it.offer to it.can }
        assertEquals("€124 · min €650" to false, offer(alfa, r))
        assertEquals("€124 · min €100" to true, offer(alfa.copy(min = SMin(true, 100.0)), r))
        assertEquals("€124 · min €124" to true, offer(alfa.copy(min = SMin(true, SupplierOrders.total(r.filter { it.proposed }))), r))
        assertEquals("€124 · senza minimo" to true, offer(alfa.copy(min = null), r))
        assertEquals("2 · min 10 colli" to false, offer(v.plans[1], SupplierOrders.rows(v.plans[1], emptyMap(), none)))
        assertEquals(null, offer(alfa, SupplierOrders.rows(alfa, put, none)).first)
        assertEquals(listOf("€80", "€650", "mancano €570", false), goal(alfa, SupplierOrders.rows(alfa, put, none)))
        val r2 = SupplierOrders.rows(alfa, mapOf("2" to SLine("2", "SCATOLA", 40, true), "4" to SLine("4", "SECCHIO", 1, true)), none)
        assertEquals(listOf("€815", "€650", "raggiunto", true), goal(alfa, r2))
        // below the minimum nothing can be sent (2026-12-30)
        assertEquals("€570", SupplierOrders.missing(alfa.min, SupplierOrders.toSend(SupplierOrders.rows(alfa, put, none))))
        assertEquals(null, SupplierOrders.missing(alfa.min, SupplierOrders.toSend(r2)))
        assertEquals("8 colli", SupplierOrders.missing(v.plans[1].min, SupplierOrders.rows(v.plans[1], emptyMap(), none)))
        assertEquals(null, SupplierOrders.missing(null, r))
        assertEquals(listOf("0", "10 colli", "consigliati 2", false), goal(v.plans[1], SupplierOrders.rows(v.plans[1], emptyMap(), none)))
        assertEquals(listOf("€0", "", "senza minimo", false), goal(v.plans[2], emptyList()))
    }

    @Test fun oneTapAddsOnlyWhatIsSure() {
        val i = alfa.items[1]                                            // 0 in stock, 4 × 15 suggested, 2 a day
        fun why(x: SItem, counted: Int? = null) = SupplierOrders.why(SRow(x, x.sugg, x.sugg, null, counted), tue)?.text
        assertNull(why(i))
        assertEquals("Sotto zero: -31", why(alfa.items[0]))
        assertNull(why(i.copy(stock = -3.0), counted = 0))               // counted: the stock is known
        assertEquals("Fermo dal 15/09", why(alfa.items[2]))
        assertNull(why(i.copy(lastDays = 30)))
        assertEquals("Fermo dal 28/11", why(i.copy(lastDays = 31)))
        assertEquals("Fermo dal 29/12/25", why(i.copy(lastDays = 365, sold90 = 0.0)))
        assertEquals("Nessuna vendita", why(i.copy(lastDays = null, sold90 = 0.0)))
        assertEquals("Nessuna vendita", why(i.copy(sold90 = 0.0)))
        // two months, with what is in stock and on its way
        assertNull(why(i.copy(stock = 60.0)))
        assertEquals("Basta per 61 giorni", why(i.copy(stock = 61.0)))
        assertEquals("Basta per 61 giorni", why(i.copy(transit = 61.0)))
        assertEquals("Basta per 6 mesi", why(i.copy(sold90 = 30.0)))
        assertEquals("Sono €1.200", why(i.copy(price = 300.0)))
        val r = SupplierOrders.rows(alfa, emptyMap(), none)
        assertEquals(listOf("2"), SupplierOrders.ready(r, tue).map { it.item.ean })
        val (a, b) = SupplierOrders.proposals(r, emptySet(), tue)
        assertEquals(listOf("2") to listOf("1", "3"), a.map { it.item.ean } to b.map { it.item.ean })
        // in the list: gone from here, unless it was added just now
        val r2 = SupplierOrders.rows(alfa, put, none)
        assertEquals(0, SupplierOrders.proposals(r2, emptySet(), tue).first.size)
        assertEquals(1, SupplierOrders.proposals(r2, setOf("2"), tue).first.size)
        assertEquals(0, SupplierOrders.ready(r2, tue).size)
    }

    @Test fun countedPiecesChangeTheSuggestion() {
        assertEquals(1, SupplierOrders.suggest(alfa.items[0], null))
        assertEquals(0, SupplierOrders.suggest(alfa.items[0], 24))
        assertEquals(4, SupplierOrders.suggest(alfa.items[1], 12))         // 60 − 12 = 48 pieces, 15 a box
        // counted enough: the item leaves the suggestions, unless the store already put it in
        assertEquals(2, SupplierOrders.rows(alfa, emptyMap(), counted = { if (it == "1") 24 else null }).size)
        assertEquals("Contati 24, sistema -31", SupplierOrders.stockNote(SupplierOrders.row(alfa, "1", emptyMap(), counted = { 24 })!!).first)
    }

    @Test fun addingAndTakingOut() {
        val r = SupplierOrders.rows(alfa, emptyMap(), none)
        val on = SupplierOrders.set(r[0], SupplierOrders.step(r[0], 0, 1))!!
        assertEquals(1 to true, on.boxes to on.ok)
        val r2 = SupplierOrders.rows(alfa, mapOf("1" to on), none)
        assertNull(SupplierOrders.set(r2[0], 0))
        assertEquals(1, SupplierOrders.step(SupplierOrders.row(alfa, "4", emptyMap(), none)!!, 0, 1))      // not suggested: one box
        // taken out with an older version of the app: suggested again
        val old = SupplierOrders.rows(alfa, mapOf("2" to SLine("2", "SCATOLA", 0, false)), none).first { it.item.ean == "2" }
        assertEquals(Triple(true, false, 4), Triple(old.proposed, old.inList, old.boxes))
    }

    @Test fun aLongListGoesInParts() {
        val c = SChange((1..900).associate { "$it" to SLine("$it", "", 1, true) }, "send", 3)
        val k = SupplierOrders.calls(c)
        assertEquals(listOf(400, 400, 100), k.map { it.lines.size })
        assertEquals(listOf(null, null, "send"), k.map { it.action })
        assertEquals(1, SupplierOrders.calls(SChange(emptyMap(), "none", 1)).size)
    }

    @Test fun alreadyOrderedThisWeek() {
        fun on(x: SView) = SupplierOrders.ordered(alfa, x, tue)
        assertFalse(on(v))
        assertFalse(on(sent("sent", "2026-12-29T15:00:00.000Z")))
        assertTrue(on(sent("ordered", "2026-12-29T15:00:00.000Z")))
        assertFalse(on(sent("ordered", "2026-12-22T15:00:00.000Z")))
    }

    @Test fun newItemsAreOnlyInTutti() {
        val p = SupplierOrders.parsePlans(JSONObject("""{"suppliers":[{"key":"A","name":"A","day":2,"min":null,"items":[
            ["1","VECCHIO",6,5,0,3,0,9,0,3,4,null],["2","NUOVO",6,5,0,3,0,0,0,null,0,"2026-12-28"],["3","NUOVO BIS",6,5,0,3,0,0,0,null,0,""],["4","VENDUTO",6,5,0,3,0,0,0,1,2,"2026-12-28"]]}]}"""))[0]
        assertEquals(listOf("2", "3"), SupplierOrders.news(p).map { it.ean })
        assertEquals("Novità dal 28/12", SupplierOrders.since(p.items[1]))
        assertEquals("Novità", SupplierOrders.since(p.items[2]))
        assertEquals("A · novità dal 28/12", SupplierOrders.newBand(p, p.items[1]))
        assertEquals("A · novità", SupplierOrders.newBand(p, p.items[2]))
        assertEquals(0, SupplierOrders.rows(p, emptyMap(), none).size)
    }

    @Test fun boxesOfARow() {
        val r = SupplierOrders.rows(alfa, emptyMap(), none)
        assertEquals(4, SupplierOrders.step(r[1], 0, 1))                  // the first + = what is suggested
        assertEquals(5, SupplierOrders.step(r[1], 4, 1))
        assertEquals(0, SupplierOrders.step(r[1], 1, -2))
        assertEquals(7 to true, SupplierOrders.set(r[1], 7)!!.let { it.boxes to it.ok })
        assertEquals(SupplierOrders.MAX, SupplierOrders.set(r[1], 5000)!!.boxes)
        // never suggested: at 0 nothing is kept
        assertNull(SupplierOrders.set(SupplierOrders.row(alfa, "4", emptyMap(), none)!!, 0))
        val i = r[1].item.copy(pack = 36.0, price = 400.0)
        assertEquals("36 pz/collo", SupplierOrders.under(i, 0))
        assertEquals("36 pz/collo", SupplierOrders.under(i, 1))
        assertEquals("2 × 36 = 72 pz", SupplierOrders.under(i, 2))
        for (n in 0..2) assertEquals("1 pz/collo", SupplierOrders.under(i.copy(pack = 1.0), n))
        for (n in 0..2) assertEquals("pz/collo?", SupplierOrders.under(i.copy(pack = 1.0, packKnown = false), n))
        // 0 pieces in what the office publishes = nobody has written the box size
        val got = SupplierOrders.parsePlans(org.json.JSONObject("""{"suppliers":[{"key":"A","name":"A","day":1,"items":[["1","X",0,2,1,0,0,0,0,null,0],["2","Y",1,2,1,0,0,0,0,null,0]]}]}"""))[0].items
        assertEquals(listOf(1.0 to false, 1.0 to true), got.map { it.pack to it.packKnown })
        // €1.000: asked when it gets there and when it doubles, not at every +
        assertEquals(listOf(false, true, false, true, false), listOf(1 to 2, 2 to 3, 3 to 4, 3 to 6, 6 to 5).map { (a, b) -> SupplierOrders.askBig(i, a, b) })
    }

    @Test fun missingAddsUpWithWhatIsOnTheScreen() {
        val r = SupplierOrders.rows(alfa, emptyMap(), none)[1]
        fun miss(v: Double) = SupplierOrders.missing(SMin(true, 360.0), listOf(r.copy(item = r.item.copy(price = v), boxes = 1)))
        assertEquals(listOf("€186", "€187", "€1", null), listOf(173.6, 173.4, 359.8, 360.0).map { miss(it) })
    }

    @Test fun theNumbersOfARowStandOut() {
        fun m(s: String) = SupplierOrders.marks(s).map { (a, b, red) -> s.substring(a, b) to red }
        assertEquals(listOf("0" to true, "42" to false), m("Hai 0 · vendi 42/mese"))
        assertEquals(listOf("4" to false, "<1" to false), m("Hai 4 · vendi\u00a0<1/\u2060mese"))
        assertEquals(listOf("-4" to true, "96" to false), m("A sistema -4 · vendi 96/mese"))
        assertEquals(listOf("3" to false, "24" to false), m("Hai 3 · in arrivo 24 pz"))
        assertEquals(emptyList<Any>(), m("A sistema -31") + m("Tolto") + m("Fermo dal 15/09"))
    }

    @Test fun notWantedIsNotSent() {
        val r = SupplierOrders.rows(alfa, mapOf("1" to SLine("1", "", 0, false), "2" to SLine("2", "", 4, true)), none)
        assertEquals(3, r.size)
        assertEquals(listOf("2"), SupplierOrders.toSend(r).map { it.item.ean })
        assertEquals(1, SupplierOrders.set(r[0], 1)?.boxes ?: r[0].sugg)
    }

    @Test fun theDaysAndWhatIsLeft() {
        val all = SupplierOrders.cards(v, emptyMap(), none, tue)
        val s = SupplierOrders.sections(all, 2, tue)
        assertEquals(listOf("Rimasti da lunedì", "Da ordinare", "Gli altri"), s.map { it.title })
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

    /** A scanner used for months may have hundreds of them, and a code that is no barcode: the server refuses both in one call. */
    @Test fun toCountGoesInStepsTheServerTakes() {
        val add = (1..450).map { ToCount.Item("$it", "", 1) }
        val s = CountSync.steps(add, listOf("7"))
        assertEquals(listOf(200 to 1, 200 to 0, 50 to 0), s.map { it.first.size to it.second.size })
        assertEquals(add, s.flatMap { it.first })
        assertEquals(1, CountSync.steps(emptyList(), listOf("7")).size)
        assertTrue(CountSync.shared("8001234567890"))
        assertFalse(CountSync.shared("ABC12") || CountSync.shared("") || CountSync.shared("1".repeat(21)))
        // what stays on this scanner only is not lost when the server answers
        assertEquals(listOf("1", "ABC12"), CountSync.merge(listOf(ToCount.Item("1", "", 1)), listOf("1"), listOf(ToCount.Item("1", "", 1), ToCount.Item("ABC12", "", 1))).map { it.ean })
    }

    // ---- ordering together through BMS (2027-01-02)
    private val together = SupplierOrders.parsePlans(JSONObject(json.replace(""""day":2,"min":{"unit":"eur","value":650}""", """"day":2,"how":"bms","share":100,"group":[2,3],"min":{"unit":"eur","value":650}""")).getJSONObject("plan"))[0]

    @Test fun theShareIsTheMinimumUnlessTheStoreWantsItsOwnOrder() {
        assertEquals("", alfa.how); assertFalse(alfa.bms)
        assertEquals(Triple(true, 100.0, listOf(2, 3)), Triple(together.bms, together.goal(false)!!.value, together.group))
        assertEquals(650.0, together.goal(true)!!.value, 0.0)
        assertEquals(650.0, together.copy(share = 900.0).goal(false)!!.value, 0.0)          // never more than an order of its own
        val x = v.copy(plans = listOf(together))
        fun c(day: LocalDate, d: Set<String>) = SupplierOrders.card(together, x, emptyMap(), none, day, d)
        val key = SupplierOrders.directKey(together, tue)
        assertEquals("ALFA|2026-12-29", key)
        assertEquals(true to false, c(tue, emptySet()).bms to c(tue, setOf(key)).bms)
        assertTrue(c(tue.plusDays(1), setOf(key)).bms)                                       // next week it starts again
        val rows = SupplierOrders.rows(together, mapOf("2" to SLine("2", "SCATOLA", 6, true)), none)
        assertEquals("raggiunto", SupplierOrders.goal(SCard(together, SState.DRAFT, null, rows)).note)
        assertEquals("mancano €530", SupplierOrders.goal(SCard(together, SState.DRAFT, null, rows, direct = true)).note)
    }

    @Test fun notEnoughThisWeekStaysApart() {
        val w = v.copy(plans = listOf(alfa.copy(how = "wait"), v.plans[2].copy(items = alfa.items)))
        val all = SupplierOrders.cards(w, emptyMap(), none, tue)
        assertEquals(listOf("Da ordinare", "Non questa settimana"), SupplierOrders.sections(all, 2, tue).map { it.title })
        assertEquals(1, SupplierOrders.toDo(all, tue))
        // it reaches the minimum after all: to send like any other
        val big = SupplierOrders.card(w.plans[0], w, mapOf("ALFA" to SChange(mapOf("2" to SLine("2", "SCATOLA", 40, true)))), none, tue)
        assertFalse(big.notNow)
    }

    @Test fun whatTheOfficeDidNotOrderMovesToNextWeek() {
        val l = sent("sent", "2026-12-28T15:00:00.000Z").lists[0].copy(via = "bms")
        fun on(d: String, x: SList = l) = SupplierOrders.movedTo(together, x, LocalDate.parse(d))?.toString()
        assertNull(on("2026-12-28")); assertNull(on("2026-12-29"))                          // the order day itself: the office may still make it up
        assertEquals("2027-01-05", on("2026-12-30"))
        assertNull(on("2027-01-05"))
        assertEquals("2027-01-12", on("2027-01-06"))
        assertNull(on("2026-12-30", l.copy(status = "ordered"))); assertNull(on("2026-12-30", l.copy(via = "direct"))); assertNull(on("2026-12-30", l.copy(status = "waiting")))
        assertNull(on("2027-01-04", l.copy(sentAt = java.time.Instant.parse("2026-12-30T09:00:00Z").toEpochMilli())))     // sent after the day: next week's from the start
    }

    @Test fun theWayIsSentAndKeptWithoutWiFi() {
        val c = SChange(mapOf("2" to SLine("2", "SCATOLA", 6, true)), "send", 9, "bms")
        assertEquals("bms", SupplierOrders.changeJson("ALFA", c).getString("via"))
        assertEquals("bms", SupplierOrders.load(SupplierOrders.save(mapOf("ALFA" to c)))["ALFA"]!!.via)
        assertNull(SupplierOrders.put(c, null, "2", 10).via)
        assertEquals(listOf(null, "bms"), SupplierOrders.calls(c.copy(lines = (1..500).associate { "$it" to SLine("$it", "", 1, true) })).map { it.via })
    }
}
