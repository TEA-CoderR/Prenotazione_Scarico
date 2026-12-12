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
    fun readsTheRegistrationToContinue() {
        val d = NewTransfer.parse(JSONObject("""{"store":3,"lines":[],"editing":null,
            "last":{"at":"2026-12-12T16:04:00.000Z","by":"Ronaldo","stores":[1,2],"pieces":165}}"""))
        assertNull(d.editing)
        assertEquals(NReg(1797091440000L, "Ronaldo", listOf(1, 2), 165), d.last)
        assertNull(NewTransfer.parse(JSONObject(json)).last)   // an older server: nothing to continue
    }

    @Test
    fun putBodyKeepsOnlyStoresThatGetSomething() {
        val b = NewTransfer.lineBody("8001090213465", "198486", "VIT", "CARTA", mapOf(1 to 0, 2 to 5), "Anna")
        assertEquals("{\"2\":5}", b.getJSONObject("alloc").toString())
        assertEquals("Anna", b.getString("by"))
    }

    @Test
    fun warnsAboutMoreThanTheStockOrAbsurdNumbers() {
        assertNull(NewTransfer.check(36.0, mapOf(2 to 10, 4 to 10)))
        assertNull(NewTransfer.check(null, mapOf(2 to 100)))
        assertEquals("Dai 40 pz ma in giacenza ne risultano 36 (dati di ieri)", NewTransfer.check(36.0, mapOf(2 to 40)))
        assertTrue(NewTransfer.check(null, mapOf(2 to 6000))!!.startsWith("Al massimo"))
    }
}
