package it.casate.scanner

/**
 * Products opened from the search page, newest first (2026-12-10, the store: the search page shows «Cercati di
 * recente» before anything is typed). Kept on this scanner only. Pure Kotlin, unit-tested.
 */
class RecentSearches(saved: String = "") {
    /** det = a DETERSIVI catalog item (opens its DETERSIVI card), otherwise the «Scheda prodotto». */
    data class Hit(val ean: String, val name: String, val det: Boolean, val at: Long)

    private val items = ArrayList<Hit>()

    init {
        for (l in saved.split('\n')) {
            val p = l.split('\t')
            if (p.size >= 4 && p[0].isNotEmpty() && items.none { it.ean == p[0] }) items += Hit(p[0], p[1], p[2] == "1", p[3].toLongOrNull() ?: 0)
        }
    }

    fun add(ean: String, name: String, det: Boolean, at: Long) {
        if (ean.isBlank()) return
        items.removeAll { it.ean.trimStart('0') == ean.trimStart('0') }
        items.add(0, Hit(ean, name.replace('\t', ' ').replace('\n', ' '), det, at))
        while (items.size > MAX) items.removeAt(items.size - 1)
    }

    fun list(): List<Hit> = items.toList()

    fun save(): String = items.joinToString("\n") { "${it.ean}\t${it.name}\t${if (it.det) 1 else 0}\t${it.at}" }

    companion object { const val MAX = 8 }
}

/** The words typed in the search page, newest first (RONALDO, 2027-01-01). A barcode is not a word. */
class RecentWords(saved: String = "") {
    private val items = ArrayList<String>()
    init { for (l in saved.split('\n').reversed()) add(l) }

    fun add(text: String) {
        val w = text.trim().replace(Regex("\\s+"), " ")
        if (w.length < 2 || w.all { it.isDigit() || it == ' ' }) return
        items.removeAll { it.equals(w, ignoreCase = true) }
        items.add(0, w)
        while (items.size > MAX) items.removeAt(items.size - 1)
    }

    fun clear() = items.clear()
    fun list(): List<String> = items.toList()
    fun save(): String = items.joinToString("\n")

    companion object { const val MAX = 8 }
}

/** The last hours before the list closes (2026-12-10: the yellow «Chiude tra …» banner of the list page). */
object Deadline {
    /** The banner shows only when the list is not sent and less than this is left. */
    const val SOON_MS = 3 * 3600_000L

    fun closingSoon(deadline: Long, now: Long, sent: Boolean): Boolean = !sent && deadline > now && deadline - now < SOON_MS

    /** «2h 10m» / «45m». */
    fun left(deadline: Long, now: Long): String {
        val m = ((deadline - now) / 60_000).coerceAtLeast(0)
        return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
    }
}
