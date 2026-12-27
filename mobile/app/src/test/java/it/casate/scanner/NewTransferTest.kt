package it.casate.scanner

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewTransferTest {
    private val json = """{"store":3,"updatedBy":"Marco","lines":[
        {"ean":"8001090213465","code":"198486","name":"VIT BOBINA","dept":"CARTA","alloc":{"2":10,"4":10},"by":"Marco","stock":36},
        {"ean":"08001480000017","code":"59047","name":"DOTS BICCH.","dept":"CASA","alloc":{"2":12,"5":0},"by":null,"stock":null}]}"""

    @Test
    fun readsTheDraftAndCountsPerStore() {
        val d = NewTransfer.parse(JSONObject(json))
        assertEquals(3, d.store)
        assertEquals("Marco", d.updatedBy)
        assertEquals(32, d.pieces)
        assertEquals(16.0, d.lines[0].left!!, 0.0)          // what stays in this store
        assertNull(d.lines[1].left)                          // stock not known
        assertEquals(mapOf(2 to 12), d.lines[1].alloc)       // zeros dropped
        assertEquals(listOf(Triple(2, 2, 22), Triple(4, 1, 10)), d.perStore())
        assertEquals("59047", d.find("8001480000017")!!.code) // leading zeros do not matter
        assertNull(d.find("999"))
        assertEquals(0, NewTransfer.parse(JSONObject("{}")).lines.size)
    }

    @Test
    fun readsADraftThatChangesARegistration() {
        val d = NewTransfer.parse(JSONObject("""{"store":3,"id":43,"name":"Scaffale candele","owner":"Anna","mine":false,"lines":[],
            "editing":{"at":"2026-12-12T16:04:00.000Z","by":"Ronaldo","stores":[1,2],"pieces":205,"locked":null,"listed":true}}"""))
        assertEquals(43, d.id)
        assertEquals(false, d.mine)
        assertEquals(NEdit(1797091440000L, "Ronaldo", listOf(1, 2), 205, null, true), d.editing)
        assertNull(NewTransfer.parse(JSONObject(json)).id)      // an older server: this scanner's draft
    }

    @Test
    fun readsMyTransfersWithEachStoresStep() {
        val v = NewTransfer.parseMade(JSONObject("""{"store":3,
            "drafts":[{"id":41,"name":"","owner":"Anna","mine":false,"joined":false,"free":false,"edits":null,"articles":5,"pieces":32,"stores":[1,5],
                       "updatedAt":"2026-12-12T16:04:00.000Z","deletedAt":null}],
            "made":[{"key":"APP-3-k1-","name":"Scaffale candele","by":"Ronaldo","at":"2026-12-12T16:04:00.000Z","changedAt":null,"pieces":205,
                     "stores":[{"id":51,"to":1,"step":"ddt","articles":23,"pieces":165,"ddt":null,"stale":true},
                               {"id":52,"to":2,"step":"received","articles":9,"pieces":40,"ddt":"2603/1","stale":false}],
                     "locked":"Il negozio 2 ha già il DDT o la merce","editing":{"draft":43,"owner":"Anna","mine":false}}],
            "deleted":[]}"""))
        assertEquals(listOf(1, 5), v.drafts[0].stores)
        val m = v.made[0]
        assertEquals("Lista da riscaricare", NewTransfer.step(m.stores[0]).first)
        assertEquals("Ricevuto", NewTransfer.step(m.stores[1]).first)
        assertEquals(NMadeEdit(43, "Anna", false), m.editing)
        assertTrue(m.locked!!.startsWith("Il negozio 2"))
    }

    @Test
    fun putBodyKeepsOnlyStoresThatGetSomething() {
        val b = NewTransfer.lineBody("8001090213465", "198486", "VIT", "CARTA", mapOf(1 to 0, 2 to 5), "Anna")
        assertEquals("{\"2\":5}", b.getJSONObject("alloc").toString())
        assertEquals("Anna", b.getString("by"))
    }

    @Test
    fun theBmsWarehouseIsTheLastPlaceAStoreSendsTo() {
        val old = NewTransfer.parse(JSONObject(json))
        assertEquals(listOf(1, 2, 4, 5), old.targets)            // a platform that does not take BMS yet: as before
        val d = NewTransfer.parse(JSONObject("""{"store":3,"bms":true,"lines":[{"ean":"8001090213465","alloc":{"0":24,"2":6},"stock":40}]}"""))
        assertEquals(listOf(1, 2, 4, 5, 0), d.targets)
        assertEquals(listOf(Triple(2, 1, 6), Triple(0, 1, 24)), d.perStore())
        assertEquals(10.0, d.lines[0].left!!, 0.0)
        assertEquals(listOf(1, 2, 3, 4, 5), NewTransfer.parse(JSONObject("""{"store":0,"bms":true}""")).targets)   // never to itself
        assertEquals("BMS", NewTransfer.short(0))
        assertEquals("2 negozi + BMS", NewTransfer.whoGets(listOf(2, 4, 0)))
        assertEquals("BMS", NewTransfer.whoGets(listOf(0)))
        assertEquals("1 negozio", NewTransfer.whoGets(listOf(2)))
        // BMS back to 0 is said (else the platform keeps it); «Togli dal trasferimento» sends nothing at all
        assertEquals("{\"0\":0}", NewTransfer.lineBody("8001090213465", "", "", "", mapOf(2 to 0, 0 to 0), "Anna").getJSONObject("alloc").toString())
        assertEquals("{}", NewTransfer.lineBody("8001090213465", "", "", "", emptyMap(), "Anna").getJSONObject("alloc").toString())
    }

    @Test
    fun warnsAboutMoreThanTheStockOrAbsurdNumbers() {
        assertNull(NewTransfer.check(36.0, mapOf(2 to 10, 4 to 10)))
        assertNull(NewTransfer.check(null, mapOf(2 to 100)))
        assertEquals("Dai 40 pz ma in giacenza ne risultano 36 (dati di ieri)", NewTransfer.check(36.0, mapOf(2 to 40)))
        assertTrue(NewTransfer.check(null, mapOf(2 to 6000))!!.startsWith("Al massimo"))
    }

    @Test
    fun boxesGoUpAndDownByWholeBoxes() {
        assertEquals(6, NewTransfer.boxStep(0, 6, 1))
        assertEquals(12, NewTransfer.boxStep(6, 6, 1))
        assertEquals(0, NewTransfer.boxStep(6, 6, -1))
        assertEquals(0, NewTransfer.boxStep(0, 6, -1))
        // 8 pieces, 6 per box: up = 2 boxes, down = 1 box
        assertEquals(12, NewTransfer.boxStep(8, 6, 1))
        assertEquals(6, NewTransfer.boxStep(8, 6, -1))
        assertEquals(0, NewTransfer.boxStep(3, 6, -1))
        // held down: 5 boxes at a time
        assertEquals(30, NewTransfer.boxStep(0, 6, 5))
        assertEquals(NewTransfer.MAX, NewTransfer.boxStep(4990, 6, 10))
        // no box size: one piece
        assertEquals(4, NewTransfer.boxStep(3, 1, 1))
    }

    @Test
    fun boxLabelsAndWhichBoxSizesGetTheSwitch() {
        assertEquals("2", NewTransfer.boxLabel(12, 6))
        assertEquals("1+2", NewTransfer.boxLabel(8, 6))
        assertEquals("0+3", NewTransfer.boxLabel(3, 6))
        assertEquals("0", NewTransfer.boxLabel(0, 6))
        assertEquals(6, NewTransfer.wholePack(6.0))
        assertNull(NewTransfer.wholePack(1.0))
        assertNull(NewTransfer.wholePack(2.5))
        assertNull(NewTransfer.wholePack(null))
    }

    @Test
    fun aCodeTypedByHandOpensOnlyWhatIsCertain() {
        val a = "8001090213465"; val b = "8001090000011"
        assertEquals(a, NewTransfer.typedCode("3465", listOf(a)))           // the only one with those digits
        assertNull(NewTransfer.typedCode("8001090", listOf(a, b)))          // more than one: choose from the list
        assertNull(NewTransfer.typedCode("3465", emptyList()))              // not a barcode: nothing to open
        assertEquals(b, NewTransfer.typedCode(b, listOf(a, b)))             // the whole code, exactly
        assertEquals("80012345", NewTransfer.typedCode("0080012345", listOf("80012345", a)))
        assertEquals("8000187083638", NewTransfer.typedCode("8000187083638", emptyList()))  // no answer yet / other barcode: the server decides
        assertEquals("8052464020225", NewTransfer.typedCode("8000187083638", listOf("8052464020225")))  // another barcode of that product
        assertNull(NewTransfer.typedCode("DASH", listOf(a)))                // a name: the list
        assertNull(NewTransfer.typedCode("346", listOf(a)))
    }
}
