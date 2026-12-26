package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DockTest {
    private fun o(id: Int, sup: String, booking: ABooking? = null, expected: String? = "2026-12-22", store: Int = 3, no: String? = null) =
        AOrder(id, sup, "2026-12-15", expected, "confirmed", true, false, 10, 3, null, null, null, 0, orderNo = no, booking = booking,
            entityCode = store, store = if (store == 0) "BMS" else "SAN FILIPPO")

    private val today = LocalDate.of(2026, 12, 20)
    private fun lines(vararg s: String) = s.map { OcrLine(it, 100, 100, 900, 1300) }

    /** What the text recognition reads on a typical DDT. */
    private val ddt = lines(
        "COLZANI S.P.A.", "Via Industria 12 - 20030 Seveso (MB)", "P.IVA 01234567890 Cod. Fisc. 01234567890",
        "DOCUMENTO DI TRASPORTO", "N. 4471 del 19/12/2026", "Destinatario: CASA&TE BMS San Filippo",
        "Causale: VENDITA Colli 44 Bancali 2", "ART. DESCRIZIONE Q.TA", "18234 STENDINO ALLUM. 18M 12",
        "18240 ASSE DA STIRO PRO 8", "18311 CESTO BIANCHERIA 10", "Firma vettore")

    @Test fun groupsBySupplierToBookFirstAndFindsByLettersOrOrderNumber() {
        val bk = ABooking("2026-12-22", "am", "09:00", "13:00", "confirmed")
        val g = Dock.groups(listOf(o(1, "COLZANI S.P.A", store = 0, no = "1612"), o(2, "Colzani S.p.A.", no = "1712"), o(3, "MERCURY", bk), o(4, "COLOMBO SRL", expected = "2026-12-21")))
        assertEquals(listOf("COLOMBO SRL", "COLZANI S.P.A", "MERCURY"), g.map { it.supplier })
        assertEquals(2, g[1].orders.size)
        assertEquals(listOf("COLOMBO SRL", "COLZANI S.P.A"), Dock.find(g, "col").map { it.supplier })
        assertEquals(listOf("COLZANI S.P.A"), Dock.find(g, "zani").map { it.supplier })
        assertEquals(listOf("COLZANI S.P.A"), Dock.find(g, "1712").map { it.supplier })
        assertEquals(listOf("MERCURY"), Dock.find(g, "mèrc").map { it.supplier })
        assertEquals(listOf("COLZANI BIS"), Dock.otherSuppliers(listOf("COLZANI S.P.A", "COLZANI BIS", "ZAMBETTI"), g, "colz"))
        assertEquals(0..2, Dock.hit("COLZANI", "col"))
    }

    @Test fun suggestsNamesStartingWithTheLettersFirst() {
        val sup = listOf("MASAI", "CASA SAINT", "SAI ENERGIA SRL", "SAIS", "ZAMBETTI", "sais")
        // «SAI» → the names that start with it (shortest first), then a word inside, then anywhere; one per name
        assertEquals(listOf("SAIS", "SAI ENERGIA SRL", "CASA SAINT", "MASAI"), Dock.suggest(sup, "SAI"))
        assertEquals(listOf("SAIS", "SAI ENERGIA SRL"), Dock.suggest(sup, "sai", max = 2))
        val names = listOf("Ronaldo", "Lucas", "Marco Ronaldi", "Rosanna")
        assertEquals(listOf("Ronaldo", "Marco Ronaldi"), Dock.suggest(names, "RONA"))
        assertEquals(listOf("Ronaldo", "Rosanna"), Dock.suggest(names, "ro", max = 2))
        assertEquals(listOf("Ronaldo", "Lucas"), Dock.suggest(names, "", max = 2))
        assertTrue(Dock.isExact(names, " ronaldo "))
        assertFalse(Dock.isExact(names, "RONA"))
        // a supplier with an open order is not offered again under «no order»
        val g = Dock.groups(listOf(o(1, "SAIS")))
        assertEquals(listOf("SAI ENERGIA SRL", "CASA SAINT", "MASAI"), Dock.otherSuppliers(sup, g, "SAI"))
        assertEquals(emptyList<String>(), Dock.otherSuppliers(sup, g, "S"))
    }

    @Test fun quickDaysSkipClosedDays() {
        val days = (0 until 10).map { k -> CalDay(LocalDate.of(2026, 12, 20).plusDays(k.toLong()).toString(),
            if (k % 7 == 0 || k == 5) emptyList() else listOf(CalSlot("am", "09:00", "13:00", 5, 2))) }
        val q = Dock.quickDays(days)
        assertEquals(7, q.size)                                   // ten days ahead, three closed
        assertFalse(q.any { it.date == "2026-12-25" })
        assertEquals("Mattina · 9:00 – 13:00", Dock.sayHalf("am", "09:00", "13:00"))
    }

    @Test fun aDayHasFivePlacesAndTheDropDownPutsOrdersFirst() {
        // 2026-12-26: one booking holds the whole day; older half-day data is summed
        assertEquals(3 to 5, Dock.places(CalDay("2026-12-28", listOf(CalSlot("day", "09:00", "18:00", 5, 3)))))
        assertEquals(6 to 10, Dock.places(CalDay("2026-12-28", listOf(CalSlot("am", "09:00", "13:00", 5, 4), CalSlot("pm", "13:00", "18:00", 5, 2)))))
        assertEquals(null, Dock.places(CalDay("2026-12-27", emptyList())))
        assertEquals("dalle 9:00 alle 18:00", Dock.sayHours("09:00", "18:00"))
        val o = AOrder(1, "SAIS", null, null, "ordered", true, false, 54, 0, null, null, null, 0)
        val g = Dock.groups(listOf(o))
        val p = Dock.picks(g, listOf("SAI ENERGIA SRL", "CASA SAINT", "SAIS", "COLZANI"), "SAI")
        assertEquals(listOf("SAIS", "SAI ENERGIA SRL", "CASA SAINT"), p.map { it.name })
        assertEquals(listOf(true, false, false), p.map { it.group != null })
    }

    @Test fun aClearDeliveryNoteIsReadableWithItsNumberDateAndSupplier() {
        val r = Dock.read(ddt, "COLZANI S.P.A", today = today)
        assertTrue(r.reasons.toString(), r.readable)
        assertEquals("4471", r.ddtNo)
        assertEquals("19/12/2026", r.ddtDate)
        assertEquals(true, r.supplierMatch)
        assertEquals("ddt", r.docType)
        // another supplier: the name is not on it
        assertEquals(false, Dock.read(ddt, "ZAMBETTI SRL", today = today).supplierMatch)
        // one letter read wrong is still the name
        assertEquals(true, Dock.supplierOn("WOLSEN", Dock.norm("DITTA W0LSEN SRL")))
        assertNull(Dock.supplierOn("S.P.A.", "X"))
    }

    @Test fun aBlurredOrPartPhotoIsNotReadableAndSaysWhy() {
        val r = Dock.read(lines("COLZANI S.P.A.", "DOCUMENTO", "N. 44"), "COLZANI", PhotoLook(140.0, 0.01, 12.0), today = today)
        assertFalse(r.readable)
        assertTrue(r.reasons.any { it.startsWith("Foto mossa") })
        assertTrue(r.reasons.any { it.startsWith("Si leggono solo") })
        val dark = Dock.read(emptyList(), "X", PhotoLook(40.0, 0.0, 5.0), today = today)
        assertTrue(dark.reasons.first().startsWith("Foto troppo scura"))
        // lots of text that is not a delivery note (a box, a poster)
        val box = lines(*Array(10) { "INGREDIENTI ACQUA SAPONE PROFUMO $it" })
        val b = Dock.read(box, "COLZANI", today = today)
        assertFalse(b.readable)
        assertTrue(b.reasons.last().startsWith("Non sembra una bolla"))
        // a far away note: few lines in a small corner
        val far = listOf(OcrLine("DDT N. 12 del 1/12/2026 COLZANI", 10, 10, 200, 60), OcrLine("Destinatario CASA TE", 10, 70, 200, 90))
        assertTrue(Dock.read(far, "COLZANI", width = 1600, height = 1200, today = today).reasons.any { it.contains("avvicinati") })
        // page 2: the list of items goes on, fewer lines are enough and no «DDT» needed
        assertTrue(Dock.read(lines("18322 SCOPA PALETTA 14", "18323 SECCHIO TONDO 6", "18324 MOCIO COTONE 10", "18325 PANNO MICROFIBRA 20", "TOTALE COLLI 44"), "X", page = 2, today = today).readable)
    }

    @Test fun findsTheDocumentNumberInTheUsualWritings() {
        fun n(vararg s: String) = Dock.ddtNumber(lines(*s))
        assertEquals("4471", n("DOCUMENTO DI TRASPORTO", "N. 4471 del 19/12/2026"))
        assertEquals("2026-1234", n("D.D.T. N° 2026/1234 del 18.12.2026").let { it?.replace('/', '-') })
        assertEquals("A-88", n("DDT nr. A-88 data 02/12/26"))
        assertEquals("5512", n("Bolla 5512"))
        assertEquals("FT812", n("FATTURA N. FT812 DEL 01/12/2026").let { it?.replace("-", "") })
        assertEquals("9001", n("DDT", "9001"))
        assertNull(n("Spett.le CASA TE", "P.IVA 01234567890"))
        assertEquals("19/12/2026", Dock.ddtDate(lines("del 19.12.26"), today))
        assertNull(Dock.ddtDate(lines("scadenza 31/12/2029"), today))
    }

    @Test fun lastReceiverOnlyWhenStillInTheList() {
        assertEquals("Anna", Dock.receiver("anna", listOf("Marco", "Anna")))
        assertNull(Dock.receiver("Lucia", listOf("Marco")))
    }

    /** Icons.parse reads only M L H V C A Z: an «s» / «q» in a new icon crashed the app at start (2026-12-26) */
    @Test fun iconPathsUseOnlyTheCommandsTheReaderKnows() {
        val src = listOf("src/main/java/it/casate/scanner/Icons.kt", "app/src/main/java/it/casate/scanner/Icons.kt")
            .map { java.io.File(it) }.firstOrNull { it.exists() } ?: return
        val paths = Regex("spec\\(\"([^\"]*)\"").findAll(src.readText()).map { it.groupValues[1] }.toList()
        assertTrue(paths.size > 10)
        for (d in paths) assertTrue("unsupported command in $d", d.none { it.isLetter() && it !in "MmLlHhVvCcAaZz" })
    }
}
