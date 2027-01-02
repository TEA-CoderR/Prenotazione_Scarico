package it.casate.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentTest {
    @Test fun newestFirstNoDuplicatesMax() {
        val r = RecentSearches()
        r.add("8000000000031", "DASH", true, 1)
        r.add("123", "ALTRO", false, 2)
        r.add("08000000000031", "DASH", true, 3)          // same barcode with a leading zero: moved to the top, once
        assertEquals(listOf("08000000000031", "123"), r.list().map { it.ean })
        for (i in 0 until 20) r.add("9$i", "X$i", false, 10L + i)
        assertEquals(RecentSearches.MAX, r.list().size)
        assertEquals("919", r.list().first().ean)
    }

    @Test fun saveAndLoad() {
        val r = RecentSearches()
        r.add("1", "A\tB", true, 5)
        r.add("2", "C", false, 6)
        val back = RecentSearches(r.save())
        assertEquals(r.list(), back.list())
        assertEquals("A B", back.list()[1].name)
        assertTrue(back.list()[1].det)
        assertEquals(0, RecentSearches("").list().size)
        assertEquals(0, RecentSearches("rotto").list().size)
    }

    @Test fun closingSoon() {
        val h = 3600_000L
        assertTrue(Deadline.closingSoon(10 * h, 8 * h, sent = false))
        assertFalse(Deadline.closingSoon(10 * h, 8 * h, sent = true))
        assertFalse(Deadline.closingSoon(10 * h, 6 * h, sent = false))       // 4 h left: not yet
        assertFalse(Deadline.closingSoon(10 * h, 11 * h, sent = false))      // closed
        assertEquals("2h 10m", Deadline.left(10 * h, 10 * h - 130 * 60_000))
        assertEquals("45m", Deadline.left(h, h - 45 * 60_000))
    }

    @Test fun words() {
        val w = RecentWords()
        for (x in listOf("candela", "  panno   bagno ", "8000000000031", "a", "CANDELA")) w.add(x)
        assertEquals(listOf("CANDELA", "panno bagno"), w.list())
        assertEquals(w.list(), RecentWords(w.save()).list())
        for (i in 0 until 12) w.add("parola $i")
        assertEquals(RecentWords.MAX, w.list().size)
        assertEquals("parola 11", w.list().first())
        w.clear()
        assertEquals(0, RecentWords(w.save()).list().size)
    }
}
