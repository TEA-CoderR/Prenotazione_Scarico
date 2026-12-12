package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreToolsTest {
    @Test
    fun phrasesLearnedFromWhatTheStoreWritesReplaceTheDefaults() {
        // for now (28/11) only the one sentence, whatever this scanner or the stores write
        assertEquals(listOf("C'è un articolo che lo sostituisce o tolgo questo prodotto dallo scaffale?"),
            Phrases.shown(mapOf("Finito da 2 settimane" to 5), listOf("Mandate il sostituto")))
        Phrases.ONLY_DEFAULTS = false
        assertEquals(Phrases.DEFAULTS, Phrases.shown(emptyMap()))
        var m = Phrases.learn(emptyMap(), "Finito da 2 settimane. Lo chiedono i clienti, ne vendevamo tanti")
        assertEquals(Phrases.DEFAULTS, Phrases.shown(m))                       // once: not yet
        m = Phrases.learn(m, "finito da 2 settimane, ne servono 2 colli")
        val common = listOf("Mandate il sostituto", "lo chiedono i clienti, ne vendevamo tanti")
        val shown = Phrases.shown(m, common)
        assertEquals("Finito da 2 settimane", shown[0])                         // this scanner, written twice → first
        assertEquals("Mandate il sostituto", shown[1])                          // then what all the stores write
        assertEquals(4, shown.size)                                             // + the default
        assertEquals(1, shown.count { it.equals("Lo chiedono i clienti, ne vendevamo tanti", ignoreCase = true) })
        Phrases.ONLY_DEFAULTS = true
        assertEquals("Finito", Phrases.append("", "Finito"))
        assertEquals("Finito, i clienti lo chiedono", Phrases.append("Finito", "I clienti lo chiedono"))
        assertEquals("Finito, i clienti lo chiedono", Phrases.append("Finito, i clienti lo chiedono", "I clienti lo chiedono"))
    }

    @Test
    fun volantinoBoxesFromExpectedMinusStockAndTransit() {
        val v = VolItem(1.49, 54.0, 0, "OTT 26", 48, false)
        assertEquals(2, Volantino.boxes(v, StoreInfo(stock = 6.0, pack = 24.0), null))         // 48 → 2 boxes
        assertEquals(1, Volantino.boxes(v, StoreInfo(stock = 6.0, transitBoxes = 1.0, pack = 24.0), null))
        assertEquals(0, Volantino.boxes(v, StoreInfo(stock = 60.0, pack = 24.0), null))
        assertEquals(3, Volantino.boxes(v, StoreInfo(stock = -10.0), 24.0))                     // negative stock = 0
        assertNull(Volantino.boxes(v, StoreInfo(stock = 1.0), null))
        val items = listOf("1" to StoreInfo(stock = 0.0, pack = 6.0, vol = v), "2" to StoreInfo(stock = 99.0, pack = 6.0, vol = v),
            "3" to StoreInfo(stock = 0.0, pack = 6.0, vol = v.copy(warn = true)), "4" to StoreInfo(stock = 1.0))
        val rows = Volantino.rows(items, { e -> if (e == "1") Line("1", "A", 3) else null }, { null })
        assertEquals(3, rows.size)
        val c = Volantino.counts(rows)
        assertEquals(1, c[Volantino.Filter.DONE]); assertEquals(1, c[Volantino.Filter.COVERED]); assertEquals(1, c[Volantino.Filter.TODO])
        assertFalse(Volantino.bulk(rows.first { it.ean == "3" }))                                // flagged: one by one
        assertEquals("VOLANTINO 03/12-20/12 · IN ARRIVO DEDOTTO", Volantino.reason(VolantinoInfo("DIC", "2026-12-03", "2026-12-20", 18, 3)))
        assertEquals(6L, Volantino.daysTo("2026-12-03", java.time.LocalDate.of(2026, 11, 27)))
    }

    @Test
    fun volantinoDepartmentsChipsAndGroups() {
        val v = VolItem(1.49, 54.0, 0, "OTT 26", 48, false)
        val items = listOf("1" to StoreInfo(vol = v.copy(cat = "BUCATO")), "2" to StoreInfo(vol = v.copy(cat = "IGIENE  CORPO")),
            "3" to StoreInfo(vol = v.copy(cat = "BUCATO")), "4" to StoreInfo(vol = v))
        val rows = Volantino.rows(items, { null }, { 6.0 })
        assertEquals(listOf("Bucato" to 2, "Igiene corpo" to 1, "Altro" to 1), Volantino.cats(rows))     // A→Z, «Altro» last
        assertEquals(listOf("Bucato", "Igiene corpo", "Altro"), Volantino.groups(rows).map { it.first })
        assertEquals(listOf("1", "3"), Volantino.inCat(rows, "Bucato").map { it.ean })
        assertEquals(4, Volantino.inCat(rows, null).size)
        // catalog published before departments: no chips, one group without title
        val old = Volantino.rows(listOf("1" to StoreInfo(vol = v), "2" to StoreInfo(vol = v)), { null }, { 6.0 })
        assertTrue(Volantino.cats(old).isEmpty())
        assertEquals(listOf<String?>(null), Volantino.groups(old).map { it.first })
        assertTrue(Volantino.groups(emptyList()).isEmpty())
    }

    @Test
    fun nextVolantinoTagOnTheCard() {
        val v = VolantinoInfo("DIC", "2026-12-03", "2026-12-20", 18, 3)
        val d = { m: Int, day: Int -> java.time.LocalDate.of(2026, m, day) }
        assertEquals("dal 03/12" to false, Volantino.cardTag(v, false, d(11, 30)))
        assertEquals("dal 03/12" to false, Volantino.cardTag(v, true, d(11, 30)))       // another offer now: both shown
        assertEquals("fino 20/12" to true, Volantino.cardTag(v, false, d(12, 5)))
        assertNull(Volantino.cardTag(v, true, d(12, 5)))                                // running and the till has it: red OFFERTA
        assertNull(Volantino.cardTag(v, false, d(12, 21)))                              // over
    }

    @Test
    fun listSectionsCheckFirstThenGrigliaRestLast() {
        val lines = listOf(Line("1", "Zeta", 2), Line("2", "Alfa", 1), Line("3", "Nicky", 1, "urgent"),
            Line("4", "Sost", 1, "sub"), Line("5", "Avviso", 0, "remind"), Line("6", "Tolto", 0))
        val g = Sections.group(lines, setOf("1"))
        assertEquals(listOf(Sections.Kind.CHECK, Sections.Kind.GRIGLIA, Sections.Kind.URGENT, Sections.Kind.SUB, Sections.Kind.REMIND), g.map { it.first })
        assertEquals(listOf("1"), g[0].second.map { it.ean })
        assertEquals(listOf("2"), g[1].second.map { it.ean })                                     // 0 boxes not shown
    }

    @Test
    fun inStoreSinceLastDeliveryAndMonthAverage() {
        val info = StoreInfo(stock = 6.0, arrivals = listOf(Arrival(20261112, 24.0, false, "MELONI", 18.0), Arrival(20261015, 6.0, true, "S.MARCO")))
        val s = InStore.since(info)!!
        assertEquals("12/11/26", s.day); assertEquals(24.0, s.arrived, 1e-9); assertEquals(18.0, s.sold, 1e-9); assertEquals("MELONI", s.from)
        assertNull(InStore.since(StoreInfo(stock = 1.0)))
        assertEquals(20.0, InStore.monthAvg(listOf(10.0, 30.0, 99.0))!!, 1e-9)                    // this month left out
    }

    @Test
    fun weeklySalesMovedToThisWeekAndAveragedFromTheFirstSale() {
        val info = StoreInfo(weeks = listOf(0.0, 0.0, 2.0, 1.0, 3.0, 1.0), weeksFrom = "2026-12-07")
        val today = java.time.LocalDate.of(2026, 12, 12)                                           // Saturday, same week
        val (w, mondays) = info.weeksNow(today)!!
        assertEquals(listOf(0.0, 0.0, 2.0, 1.0, 3.0, 1.0), w)
        assertEquals(java.time.LocalDate.of(2026, 12, 7), mondays.last())
        assertEquals(java.time.LocalDate.of(2026, 11, 2), mondays.first())
        // published last week: the newest week (this one) counts 0, the oldest one drops out
        val (w2, m2) = info.weeksNow(java.time.LocalDate.of(2026, 12, 15))!!
        assertEquals(listOf(0.0, 2.0, 1.0, 3.0, 1.0, 0.0), w2)
        assertEquals(java.time.LocalDate.of(2026, 12, 14), m2.last())
        assertNull(info.weeksNow(java.time.LocalDate.of(2027, 1, 4)))                               // 4 weeks old: not shown
        assertNull(StoreInfo(weeks = listOf(1.0)).weeksNow(today))                                  // no Monday: not shown
        // the finished weeks from the first sale: (2 + 1 + 3) / 3; this week left out
        assertEquals(2.0, InStore.weekAvg(w)!!, 1e-9)
        assertNull(InStore.weekAvg(listOf(0.0, 0.0, 4.0)))                                          // only this week sold
        assertEquals("0,7", InStore.avgText(0.67))
        assertEquals("2", InStore.avgText(2.0))
        assertEquals("12", InStore.avgText(12.4))
        // as the purchasing program sends it: store row [18] = [monday, weeks]; older programs: no [18]
        val c = Api.parse(org.json.JSONObject("""{"items":[["8001","X",1,[],"","",-1]],
            "store":[["8001",5,2,0,1,null,null,null,null,12,1,0,null,null,null,null,null,null,["2026-12-07",[1,0,3]]],
                     ["8002",1,0]]}"""))
        assertEquals(listOf(1.0, 0.0, 3.0), c.info("8001")!!.weeks)
        assertEquals("2026-12-07", c.info("8001")!!.weeksFrom)
        assertNull(c.info("8002")!!.weeks)
    }

    @Test
    fun oldRequestsStillShowAConversation() {
        val r = ProductRequest(1, "8001", "X", "unknown", "customers", 2, "Finito", false, "answered", "no", "Non lo trattiamo", "", "",
            null, false, "È nuovo", 0, 1000, 3000, 2000)
        val t = r.thread()
        assertEquals(listOf(true, true, false), t.map { it.mine })
        assertEquals("Finito · I clienti lo chiedono", t[0].text)
        assertEquals("no", t[2].kind)
        val m = r.copy(messages = listOf(RequestMessage(true, "Ciao", 1, null, false, "")))
        assertEquals(1, m.thread().size)
    }

    @Test
    fun listSearchFindsWordsInAnyOrderAndBarcodes() {
        val hay = ListSearch.hay("CHILLY INTIMO 200 ML.GELpH5 FRESCH.NATUR", "8002410034659", "Cura persone", null)
        assertTrue(ListSearch.matches(hay, "chilly gel"))
        assertTrue(ListSearch.matches(hay, "  gel   chilly "))
        assertTrue(ListSearch.matches(hay, "034659"))
        assertTrue(ListSearch.matches(hay, ""))
        assertFalse(ListSearch.matches(hay, "chilly dash"))
        assertTrue(ListSearch.matches(ListSearch.hay("Più spazio a scaffale"), "piu spaz"))
    }
}
