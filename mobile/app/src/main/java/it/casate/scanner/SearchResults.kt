package it.casate.scanner

/**
 * What a search finds, as the store uses it (RONALDO, 2027-01-02: the stores look here for what they can order): what goes in a list
 * now, what the wholesalers have and the company does not (asked to the office), what cannot be ordered. By the company's own product
 * categories, in each one first what is new for this store. Pure Kotlin (no Android) for the tests.
 */
internal object SearchResults {
    enum class Group { ORDER, ASK, NO }

    /** [supplier] = key of the weekly supplier whose list it goes in, null = DETERSIVI. [list] = that list as the store calls it. */
    data class Row(val ean: String, val name: String, val pack: Double?, val cat: String, val group: Group, val supplier: String?, val list: String,
                   val fresh: Boolean, val stock: Double?, val item: Item?)

    data class Section(val title: String, val rows: List<Row>)
    data class Found(val order: List<Row>, val ask: List<Row>, val no: List<Row>)

    private const val MANY = 12
    const val OTHER = "Altri articoli"

    /** Never here: no stock, never sold, never arrived, nothing on its way. No store numbers at all in this catalog = nobody knows. */
    fun fresh(info: StoreInfo?, known: Boolean): Boolean {
        if (!known) return false
        val i = info ?: return true
        return (i.stock ?: 0.0) == 0.0 && (i.transitBoxes ?: 0.0) <= 0 && i.coming.isEmpty() && i.arrivals.isEmpty() && i.lastSaleDays == null &&
            listOf(i.sold30, i.sold60, i.sold90).all { (it ?: 0.0) <= 0 } && listOf(i.months, i.prev).all { m -> m.orEmpty().none { it > 0 } }
    }
    fun fresh(i: SItem, info: StoreInfo?): Boolean =
        i.stock == 0.0 && i.transit <= 0 && i.sold90 <= 0 && i.lastDays == null && (info == null || fresh(info, true))

    private fun matcher(q: String): ((String, String) -> Boolean)? {
        val t = q.trim()
        if (t.isEmpty()) return null
        if (t.all { it.isDigit() }) return t.trimStart('0').let { k -> { ean, _ -> ean.contains(k) } }
        val words = t.uppercase().split(' ').filter { it.isNotBlank() }
        return { _, name -> name.uppercase().let { n -> words.all { w -> n.contains(w) } } }
    }

    /** Everything, no limit. In both lists: DETERSIVI, unless it already is in the supplier's ([inWeekly]). */
    fun find(q: String, catalog: Catalog?, plans: List<SPlan>, inWeekly: (String, String) -> Boolean = { _, _ -> false }): Found {
        val ok = matcher(q) ?: return Found(emptyList(), emptyList(), emptyList())
        val rows = LinkedHashMap<String, Row>()
        val known = catalog?.hasStoreData == true
        for (it in catalog?.search(q, Int.MAX_VALUE).orEmpty()) {
            val k = Catalog.judgeItem(it).kind
            val g = when {
                k == Kind.ORDER -> Group.ORDER
                // the company took it out itself (2): «Fuori assortimento», not something new to ask for
                k == Kind.OUT && it.griglia == 0 && it.wholesalers.isNotEmpty() -> Group.ASK
                else -> Group.NO
            }
            val info = catalog?.info(it.ean)
            rows[it.ean] = Row(it.ean, it.name, info?.pack?.takeIf { p -> p > 0 } ?: it.pack, it.cat, g, null, "DETERSIVI", g == Group.ORDER && fresh(info, known), info?.stock, it)
        }
        for (p in plans) for (i in p.items) {
            if (!ok(i.ean, i.name)) continue
            val was = rows[i.ean]
            if (was?.supplier != null || was?.group == Group.ORDER && !inWeekly(p.key, i.ean)) continue
            rows[i.ean] = Row(i.ean, i.name.ifEmpty { was?.name ?: i.ean }, i.pack, i.cat.ifEmpty { was?.cat.orEmpty() }, Group.ORDER, p.key, Orders.name(p.name),
                fresh(i, catalog?.info(i.ean)), i.stock, null)
        }
        fun of(g: Group) = rows.values.filter { it.group == g }.sortedWith(compareByDescending<Row> { it.fresh }.thenBy { it.name })
        return Found(of(Group.ORDER), of(Group.ASK), of(Group.NO))
    }

    private val SHORT = Regex("\\b(wc|tv|pc|led)\\b")
    private fun nice(s: String) = s.trim().lowercase().replace(SHORT) { it.value.uppercase() }.replaceFirstChar { it.uppercase() }

    /**
     * «Shampoo 21» · «Shampoo secco 8»: the smallest category; too many of them = the one above. Without a category: last. When the office
     * has not published the categories yet: by the list they go in. [weeklyLast] = opened from DETERSIVI: the weekly suppliers' items apart.
     */
    fun sections(rows: List<Row>, weeklyLast: Boolean = false): List<Section> {
        if (rows.isEmpty()) return emptyList()
        val (here, away) = if (weeklyLast) rows.partition { it.supplier == null } else rows to emptyList()
        return group(here) + (if (away.isEmpty()) emptyList() else listOf(Section("Fornitori settimanali", away)))
    }

    private fun group(rows: List<Row>): List<Section> {
        if (rows.isEmpty()) return emptyList()
        if (rows.all { it.cat.isBlank() }) return if (rows[0].group != Group.ORDER) listOf(Section("Articoli", rows)) else bySize(rows.groupBy { it.list })
        val small = rows.map { it.cat }.filter { it.isNotBlank() }.distinct()
        val up = small.size > MANY
        // the same small name in two categories («Altro»): with the category in front
        val twice = small.groupingBy { nice(it.substringAfterLast('|')) }.eachCount().filterValues { it > 1 }.keys
        return bySize(rows.groupBy {
            val s = nice(it.cat.substringAfterLast('|'))
            when {
                it.cat.isBlank() -> OTHER
                up -> nice(it.cat.substringBefore('|'))
                s in twice && '|' in it.cat -> nice(it.cat.substringBefore('|')) + " · " + s
                else -> s
            }
        })
    }
    private fun bySize(m: Map<String, List<Row>>) = m.map { Section(it.key, it.value) }
        .sortedWith(compareBy<Section> { it.title == OTHER }.thenByDescending { it.rows.size }.thenBy { it.title })
}
