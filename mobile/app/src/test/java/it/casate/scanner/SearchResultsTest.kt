package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultsTest {
    private fun item(ean: String, name: String, g: Int, w: List<String>, cat: String = "", direct: String = "") = Item(ean, name, g, w, "", "", direct, 6.0, cat = cat)
    private fun cat(l: List<Item>, store: Map<String, StoreInfo>) = Catalog(1, "", "", l.associateBy { it.ean }, store)
    private fun s(ean: String, name: String, stock: Double = 0.0, sold: Double = 0.0, cat: String = "") = SItem(ean, name, 12.0, 20.0, 0, 0.0, 0.0, stock, 0.0, if (sold > 0) 3 else null, sold, null, cat)
    private val m = listOf("MELONI")

    @Test fun whereEachItemGoes() {
        val c = cat(listOf(item("1", "CLEAR SHAMPOO", 1, m), item("2", "VENUS SHAMPOO", 0, m), item("3", "OLD SHAMPOO", 2, m), item("4", "SHAMPOO X", 1, emptyList()),
            item("5", "SHAMPOO DIRETTO", 0, m, direct = "HENKEL"), item("6", "SHAMPOO CANE", 0, m)), mapOf("1" to StoreInfo(stock = 7.0, sold30 = 3.0)))
        val p = SPlan("MORANDO", "MORANDO", 1, null, listOf(s("6", "SHAMPOO CANE"), s("1", "CLEAR SHAMPOO"), s("9", "CROCCHETTE")))
        val f = SearchResults.find("shampo", c, listOf(p))
        assertEquals(listOf("6", "1"), f.order.map { it.ean })                        // new first
        assertEquals(listOf("MORANDO", null), f.order.map { it.supplier })             // in both lists: DETERSIVI
        assertEquals(listOf("2"), f.ask.map { it.ean })                              // taken out by the company (3) is not asked
        assertEquals(setOf("3", "4", "5"), f.no.map { it.ean }.toSet())
        // already in the supplier's list: there
        assertEquals("MORANDO", SearchResults.find("SHAMPO", c, listOf(p)) { _, e -> e == "1" }.order.first { it.ean == "1" }.supplier)
        assertEquals(listOf("9"), SearchResults.find("crocc", null, listOf(p)).order.map { it.ean })
        assertEquals(0, SearchResults.find(" ", c, listOf(p)).order.size)
    }

    @Test fun noLimit() {
        val l = (1..400).map { item("80$it", "PIATTO $it", 1, m) }
        assertEquals(400, SearchResults.find("PIATTO", cat(l, emptyMap()), emptyList()).order.size)
    }

    @Test fun newForThisStore() {
        assertTrue(SearchResults.fresh(null, true))
        assertFalse(SearchResults.fresh(null, false))                                  // no store numbers published: nobody knows
        assertTrue(SearchResults.fresh(StoreInfo(stock = 0.0, months = List(12) { 0.0 }), true))
        assertFalse(SearchResults.fresh(StoreInfo(stock = 2.0), true))
        assertFalse(SearchResults.fresh(StoreInfo(stock = -1.0), true))
        assertFalse(SearchResults.fresh(StoreInfo(stock = 0.0, prev = List(12) { if (it == 2) 1.0 else 0.0 }), true))
        assertFalse(SearchResults.fresh(StoreInfo(stock = 0.0, transitBoxes = 1.0), true))
        assertTrue(SearchResults.fresh(s("1", "A"), null))
        assertFalse(SearchResults.fresh(s("1", "A", sold = 2.0), null))
        assertFalse(SearchResults.fresh(s("1", "A"), StoreInfo(stock = 0.0, lastSaleDays = 300)))
    }

    private fun sec(vararg c: String, weekly: Boolean = false) = SearchResults.sections(
        SearchResults.find("X", null, listOf(SPlan("A", "LA BRIANTINA", 1, null, c.mapIndexed { i, k -> s("$i", "X$i", cat = k) }))).order, weekly).map { it.title to it.rows.size }

    @Test fun categories() {
        assertEquals(listOf("Shampoo" to 2, "Balsamo" to 1, "Altri articoli" to 1), sec("CAPELLI|BALSAMO", "", "CAPELLI|SHAMPOO", "CAPELLI|SHAMPOO"))
        assertEquals(listOf("Casa · Altro" to 1, "Viso · Altro" to 1), sec("CASA|ALTRO", "VISO|ALTRO"))
        assertEquals(listOf("Capelli" to 13), sec(*Array(13) { "CAPELLI|T$it" }))                 // too many small ones
        assertEquals(listOf("WC e disgorganti" to 1), sec("SGRASSATORI E DETERGENTE|WC E DISGORGANTI"))
        assertEquals(listOf("La Briantina" to 2), sec("", ""))                               // not published yet: by list
        assertEquals(listOf("Fornitori settimanali" to 1), sec("CAPELLI|SHAMPOO", weekly = true))
    }

    @Test fun categoryIsRead() {
        val o = org.json.JSONObject("""{"suppliers":[{"key":"A","name":"A","day":1,"items":[["1","X",6,1,0,0,0,0,0,null,0,null,"FESTE|CANDELE"],["2","Y",6,1,0,0,0,0,0,null,0]]}]}""")
        assertEquals(listOf("FESTE|CANDELE", ""), SupplierOrders.parsePlans(o)[0].items.map { it.cat })
        val c = Api.parse(org.json.JSONObject("""{"items":[["1","X",1,[],"","",-1,6,null,-1,"CASA|PIATTI"],["2","Y",1,[],"","",-1,6,null,-1]]}"""))
        assertEquals("CASA|PIATTI", c.find("1")!!.cat); assertEquals("", c.find("2")!!.cat)
    }
}
