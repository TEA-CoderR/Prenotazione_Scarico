package it.casate.scanner

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.YearMonth

class ProductsTest {
    private val json = """{"ean":"8001","code":"77","name":"SVELTO","dept":"","supplier":"","price":1.5,"promo":null,"promoEnd":null,
        "stock":[{"code":3,"name":"SAN FILIPPO","qty":4,"mine":true},{"code":1,"name":"MARLIA","qty":9,"mine":false}],
        "sales":[{"code":3,"name":"SAN FILIPPO","months":[${(1..24).joinToString(",")}],"d30":20,"mine":true},
                 {"code":1,"name":"MARLIA","months":[${List(24) { 0 }.joinToString(",")}],"d30":2,"mine":false}],
        "salesMonth":"2026-12","dataDate":"2026-12-09"}"""

    @Test
    fun salesOfEveryStoreAreRead() {
        val c = Products.parse(JSONObject(json))
        assertEquals(2, c.sales.size)
        assertEquals(24.0, c.sales[0].months.last(), 0.0)
        assertEquals(2.0, c.sales[1].d30, 0.0)
        assertEquals("2026-12", c.salesMonth)
        // an older platform: no sales at all
        val old = Products.parse(JSONObject("""{"ean":"1","stock":[]}"""))
        assertEquals(0, old.sales.size)
        assertNull(old.salesMonth)
    }

    @Test
    fun piecesPerBoxAreReadAndZeroIsUnknown() {
        assertEquals(12.0, Products.parse(JSONObject("""{"ean":"1","stock":[],"pack":12}""")).pack!!, 0.0)
        assertNull(Products.parse(JSONObject("""{"ean":"1","stock":[],"pack":0}""")).pack)
        assertNull(Products.parse(JSONObject("""{"ean":"1","stock":[],"pack":null}""")).pack)
        assertNull(Products.parse(JSONObject("""{"ean":"1","stock":[]}""")).pack)
    }

    @Test
    fun thisStoreInfoFromTheSales() {
        val c = Products.parse(JSONObject(json))
        val i = Products.storeInfo(c, YearMonth.of(2026, 12))!!
        assertEquals((13..24).map { it.toDouble() }, i.months)
        assertEquals((1..12).map { it.toDouble() }, i.prev)
        assertEquals(20.0, i.sold30!!, 0.0)
        assertEquals(4.0, i.stock!!, 0.0)
        assertEquals(listOf("MARLIA" to 9.0), i.others)
        // data one month old: the last month is 0, the 30 days are not known
        val late = Products.storeInfo(c, YearMonth.of(2027, 1))!!
        assertEquals(0.0, late.months!!.last(), 0.0)
        assertEquals(24.0, late.months!![10], 0.0)
        assertNull(late.sold30)
        // too old, or this store sold nothing
        assertNull(Products.storeInfo(c, YearMonth.of(2027, 4)))
        assertNull(Products.storeInfo(c.copy(sales = c.sales.drop(1))))
    }

    @Test
    fun purchasePriceOnlyWhenSent() {
        assertEquals(5.865, Products.parse(JSONObject("""{"ean":"1","stock":[],"cost":5.865}""")).cost!!, 0.0)
        assertNull(Products.parse(JSONObject("""{"ean":"1","stock":[],"cost":0}""")).cost)
        assertNull(Products.parse(JSONObject("""{"ean":"1","stock":[],"cost":null}""")).cost)
        assertNull(Products.parse(JSONObject("""{"ean":"1","stock":[]}""")).cost)
        assertEquals("€ 5,00", costText(5.0))
        assertEquals("€ 1,25", costText(1.25))
        assertEquals("€ 5,865", costText(5.865))
    }

    @Test
    fun supplierWithoutCompanyForm() {
        assertEquals("SACAR DISTRIBUZIONE", shortSupplier("SACAR DISTRIBUZIONE S.A.S.DI CARDUCCI DANIELE, ANDREA & C."))
        assertEquals("S.N.COMMERCIALE", shortSupplier("S.N.COMMERCIALE DI NOEMI FUSCHILO E C. SAS"))
        assertEquals("COLORIFICIO COFORT", shortSupplier("COLORIFICIO COFORT DI BARBERI GIUSEPPE E ANTONIO DI BARBERI ANTONIO & C. S.N.C"))
        assertEquals("BINNEY & SMITH (EUROPE)", shortSupplier("BINNEY & SMITH (EUROPE) LIMITED SOCIETA' LIMITATA PER AZIONI"))
        assertEquals("ITALKALI", shortSupplier("ITALKALI SOCIETA' ITALIANA SALI ALCALINI S.P.A."))
        assertEquals("MAGIC MACCIONI", shortSupplier("MAGIC MACCIONI SAS DI VERRILLI ANTONELLA & C."))
        assertEquals("AMAZON BUSINESS EU", shortSupplier("AMAZON BUSINESS EU S.A.R.L SEDE SECONDARIA"))
        assertEquals("LIT GAS LIGHTER COLLECTION", shortSupplier("LIT   GAS   LIGHTER   COLLECTION   S.R.L."))
        assertEquals("VARTA CONSUMER BATTERIES ITALIA", shortSupplier("VARTA CONSUMER BATTERIES ITALIA S.R.L."))
        assertEquals("STEFANPLAST", shortSupplier("STEFANPLAST S.P.A. SOCIETÀ UNIPERSONALE"))
        assertEquals("GD PETSHOP", shortSupplier("GD PETSHOP SRL"))
        assertEquals("DOPLA", shortSupplier("DOPLA"))
        assertEquals("MEGA CASH", shortSupplier("MEGA CASH"))
        // «DI» of the owner only from a long name
        assertEquals("PUNTO DI PARTENZA", shortSupplier("PUNTO DI PARTENZA"))
        assertEquals("CERERIA DI GIORGIO", shortSupplier("CERERIA DI GIORGIO SPA"))
        assertEquals("ALKA DI VERDIANI A", shortSupplier("ALKA DI VERDIANI A. & C. S.N.C."))
        assertEquals("AZ.AGRARIA GIROMAGI", shortSupplier("AZ.AGRARIA GIROMAGI DI PIPPARELLI ROMANO"))
        assertEquals("SODASTREAM INTERNATIONAL", shortSupplier("SODASTREAM INTERNATIONAL BV ITALIAN BRANCH"))
        assertEquals("YUNIX", shortSupplier("YUNIX SNC DI MANENTI M. E BELTRAMI P."))
        assertEquals("MEGA CASH & CARRY", shortSupplier("MEGA CASH & CARRY SRL"))
        assertEquals("MONGE", shortSupplier("MONGE & C.S.P.A."))
        assertEquals("COLZANI", shortSupplier("COLZANI S.P.A. A SOCIO UNICO"))
        assertEquals("ORGANICA", shortSupplier("ORGANICA S.R.L.  -  CON SOCIO UNICO"))
        assertEquals("L'OREAL ITALIA", shortSupplier("L'OREAL ITALIA SPA - SOC. A SOCIO U"))
        assertEquals("AMBROSIO VETRI", shortSupplier("AMBROSIO VETRI SOC.COOP."))
        assertEquals("ITEM INTERNATIONAL", shortSupplier("ITEM INTERNATIONAL,S.A."))
        assertEquals("S.L.TRADING", shortSupplier("S.L.TRADING S.R.L.S."))
        assertEquals("IPAE-PROGARDEN", shortSupplier("IPAE-PROGARDEN S.P.A."))
        assertEquals("FLORICOLTURA LUCA MAFFUCCI", shortSupplier("FLORICOLTURA LUCA MAFFUCCI\r"))
        // nothing would be left: the name as it is
        assertEquals("SRL", shortSupplier("SRL"))
    }
}
