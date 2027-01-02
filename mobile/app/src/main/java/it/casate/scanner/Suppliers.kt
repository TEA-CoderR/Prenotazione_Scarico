package it.casate.scanner

/**
 * The list under «Fornitore», one row per supplier (2026-12-29, on the real scanner: «供应商列表里面会有很多重复的供应商名»).
 * The platform sends every spelling it knows: the ERP names («MELONI WALTER SPA») and the ones typed on orders and bookings
 * («MELONI WALTER», «Meloni», «MELONI PROMO»). They are put together as the office program does (supplier_official.py):
 *   1. same name without the company form, spaces and dots;
 *   2. a typed name that begins the name of ONE ERP supplier («GICOS» → GICOS IMPORT EXPORT), also without «F.LLI» / «LA»;
 *   3. an ERP name followed by a note («SAIS INVERNALE» → SAIS);
 *   4. one or two wrong letters («CINQUI NOVE SETTE» → CINQUENOVESETTE).
 * More than one that fits («HD» → HD GROUP, HD STAR…) = not decided here: it keeps its own row.
 */
internal object Suppliers {
    /** name = what is sent (the ERP name when known) · spellings = all of them (the search looks at these too). */
    class Entry(val name: String, val spellings: List<String>)

    private class Group(val key: String, var erp: String?, val names: MutableList<String>) {
        /** What people may write for an ERP name: all of it, its first words («CENTURY» ITALIA), without «F.LLI» / «LA». */
        val starts by lazy {
            val w = words(erp ?: names[0])
            listOf(w, if (w.size > 1 && w[0] in setOf("FLLI", "LA")) w.drop(1) else w).flatMap { l -> (1..l.size).map { l.take(it).joinToString("") } }.distinct()
        }
    }

    private val NOTES = setOf("PROMO", "PROMOZIONE", "INVERNALE", "ESTIVO", "ESTATE", "NATALE", "CARNEVALE", "AGGIORNATO", "AGGIUNGERE",
        "VENTILATORE", "LETTIERA", "BORMIOLI", "LEGO", "VILEDA", "GIMI")
    /** Short names and brands (the same list as the office program). */
    private val ALIAS = mapOf("597" to "CINQUENOVESETTE", "PURINA" to "NESTLEPURINA", "OREAL" to "LOREAL", "MELONI" to "MELONIWALTER",
        "EUROMARKETING" to "EUROMARKETING90", "INDUSTAUMBRA" to "INDUSTRIAUMBRA", "STAR" to "STAR")
    /** Suppliers of their own though their name begins another one's (NEW VISION MILANO). */
    private val OWN = setOf("NEWVISION")

    private fun short(n: String) = shortSupplier(n.replace('_', ' '))
    private fun words(n: String) = Dock.norm(short(n).uppercase().replace(Regex("F\\.? ?LL?I\\b\\.?"), "FLLI ")).split(' ').filter { it.isNotEmpty() }
    fun key(n: String) = words(n).joinToString("")
    /** «… SRL»: written as in the ERP. */
    private fun formal(n: String) = short(n) != n.trim().replace(Regex("\\s+"), " ")

    private var last: Pair<List<String>, List<Entry>>? = null
    fun list(names: List<String>): List<Entry> {
        last?.let { if (it.first == names) return it.second }
        return build(names).also { last = names to it }
    }

    /** The same without keeping the answer (a few names, not the page's list). */
    fun together(names: List<String>): List<Entry> = build(names)

    private fun build(names: List<String>): List<Entry> {
        val by = LinkedHashMap<String, Group>()
        for (raw in names) {
            val n = raw.trim()
            val k = key(n)
            if (k.isEmpty()) continue
            val g = by.getOrPut(k) { Group(k, null, ArrayList()) }
            g.names += n
            if (g.erp == null && formal(n)) g.erp = n
        }
        // ERP names one letter apart are one name with a typing mistake: the shorter stays
        val erp = by.values.filter { it.erp != null }.sortedWith(compareBy({ g -> ALIAS.values.none { g.key.startsWith(it) } }, { it.key.length }))
        val gone = HashMap<String, Group>()
        for (i in erp.indices) for (j in 0 until i) {
            val a = erp[j]; val b = erp[i]
            if (b.key in gone || a.key in gone) continue
            if (a.key.length >= 5 && b.key == a.key + "ITALIA") { gone[b.key] = a; continue }      // HENKEL SRL, HENKEL ITALIA SRL
            if (a.key.length < 8 || a.key[0] != b.key[0] || a.key.any { it.isDigit() } || !near(a.key, b.key, 1)) continue
            gone[b.key] = a
        }
        val sure = erp.filter { it.key !in gone }
        for (g in by.values) if (g.erp == null) one(g, sure)?.let { gone[g.key] = it }
        for ((k, to) in gone) to.names += by.getValue(k).names
        return by.values.filter { it.key !in gone }.map { g -> Entry(g.erp ?: g.names.minByOrNull { it.length }!!, g.names.distinct()) }
    }

    /** The only ERP supplier a typed name can be, or null. */
    private fun one(g: Group, erp: List<Group>): Group? {
        val w = words(g.names[0]).toMutableList()
        while (w.size > 1 && w.last() in NOTES) w.removeAt(w.size - 1)
        val k = w.joinToString("")
        if (k in OWN) return null
        if (k != g.key) erp.firstOrNull { it.key == k }?.let { return it }
        ALIAS[k]?.let { a -> erp.filter { it.key.startsWith(a) }.singleOrNull()?.let { return it } }
        if (k.length >= 3) {
            val hits = erp.filter { it.key.startsWith(k) || (k.length >= 4 && (it.key.startsWith("FLLI$k") || it.key.startsWith("LA$k"))) }
            if (hits.size == 1) return hits[0]
            if (hits.size > 1) return null
        }
        for (i in w.size - 1 downTo 1) {
            val s = w.take(i).joinToString("")
            if (s.length >= 4) erp.firstOrNull { it.key == s }?.let { return it }
        }
        if (k.length < 6) return null
        val far = if (k.length >= 9) 2 else 1
        return erp.filter { e -> e.starts.any { it.isNotEmpty() && it[0] == k[0] && near(it, k, far) } }.singleOrNull()
    }

    /** At most [max] letters wrong, missing or too many (or two swapped). */
    fun near(a: String, b: String, max: Int): Boolean {
        if (kotlin.math.abs(a.length - b.length) > max) return false
        var pp = IntArray(0)
        var p = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val c = IntArray(b.length + 1)
            c[0] = i
            for (j in 1..b.length) {
                c[j] = minOf(p[j] + 1, c[j - 1] + 1, p[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) c[j] = minOf(c[j], pp[j - 2] + 1)
            }
            if (c.min() > max) return false
            pp = p
            p = c
        }
        return p[b.length] <= max
    }

    /** The suppliers that fit what is typed, looking at every spelling. */
    fun find(all: List<Entry>, q: String): List<Entry> {
        val of = HashMap<String, Entry>()
        for (e in all) for (s in e.spellings + e.name) of.putIfAbsent(Dock.norm(s), e)
        return Dock.suggest(all.flatMap { it.spellings + it.name }, q, 400).mapNotNull { of[Dock.norm(it)] }.distinct().take(60)
    }
}
