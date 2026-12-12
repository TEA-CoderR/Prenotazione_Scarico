package it.casate.scanner

import kotlin.math.ceil

/*
 * Pure logic of the store tools (no Android classes, unit-tested):
 *  · Phrases   — quick sentences to ask the office, learned from what this scanner writes most
 *  · Volantino — the next VOLANTINO: what the store still needs, ready to add to the DETERSIVO list
 *  · Sections  — the list page grouped by what each line is
 *  · InStore   — the «In negozio» page: stock check from the last delivery
 */

object Phrases {
    /** Shown when nothing better is known yet: what the stores ask about the items they cannot order. */
    val DEFAULTS = listOf("C'è un articolo che lo sostituisce o tolgo questo prodotto dallo scaffale?")
    const val SHOWN = 6
    private val SPLIT = Regex("[.;!?\\n]+|,\\s+")

    /** The sentences of a message worth remembering (3–60 characters). */
    fun pieces(text: String): List<String> =
        text.split(SPLIT).map { it.trim().trimEnd(',', ':').replace(Regex("\\s+"), " ") }.filter { it.length in 3..60 }

    private fun key(s: String) = s.lowercase()

    /** Remembers a sent message: each sentence counts one more use. `stored` = sentence → uses. */
    fun learn(stored: Map<String, Int>, text: String): Map<String, Int> {
        val out = LinkedHashMap(stored)
        for (p in pieces(text).distinctBy(::key)) {
            val k = out.keys.firstOrNull { key(it) == key(p) } ?: p
            out[k] = (out[k] ?: 0) + 1
        }
        // keep it small: the 60 most used
        return out.entries.sortedByDescending { it.value }.take(60).associate { it.key to it.value }
    }

    /**
     * What to show: what this scanner wrote at least twice (most used first), then what all the stores write most
     * to the office (`common`, published with the catalog), then the defaults.
     */
    fun shown(stored: Map<String, Int>, common: List<String> = emptyList()): List<String> {
        // 28/11: only the one sentence for now (what this scanner / the stores write is not shown)
        if (ONLY_DEFAULTS) return DEFAULTS
        val mine = stored.entries.filter { it.value >= 2 }.sortedByDescending { it.value }.map { it.key }
        val out = ArrayList<String>()
        for (p in mine + common + DEFAULTS) if (out.none { key(it) == key(p) }) out.add(p)
        return out.take(SHOWN)
    }

    /** true = show just DEFAULTS (the office asked to keep a single quick sentence). */
    var ONLY_DEFAULTS = true

    /** Tapping a sentence: added at the end of what is written. */
    fun append(text: String, phrase: String): String {
        val t = text.trimEnd()
        if (t.isEmpty()) return phrase
        if (key(t).contains(key(phrase))) return text
        return if (t.endsWith(".") || t.endsWith(",")) "$t $phrase" else "$t, ${phrase.replaceFirstChar { it.lowercase() }}"
    }
}

object Volantino {
    enum class Filter(val label: String) { TODO("Da preparare"), COVERED("Coperti"), DONE("In lista") }

    /** Boxes still to order: (pieces it should sell − stock − on the way) ÷ pieces per box, rounded up; null = no pack. */
    fun boxes(v: VolItem, info: StoreInfo, pack: Double?): Int? {
        val pk = (info.pack ?: pack)?.takeIf { it > 0 } ?: return null
        val have = (info.stock ?: 0.0).coerceAtLeast(0.0) + (info.transitBoxes ?: 0.0) * pk
        val need = v.expected - have
        return if (need <= 0.0) 0 else ceil(need / pk - 1e-9).toInt()
    }

    data class Row(val ean: String, val info: StoreInfo, val vol: VolItem, val boxes: Int?, val inList: Line?) {
        val filter get() = when {
            inList != null && inList.boxes > 0 -> Filter.DONE
            (boxes ?: 0) > 0 -> Filter.TODO
            else -> Filter.COVERED
        }
    }

    fun rows(items: List<Pair<String, StoreInfo>>, line: (String) -> Line?, pack: (String) -> Double?): List<Row> =
        items.mapNotNull { (e, i) -> i.vol?.let { Row(e, i, it, boxes(it, i, pack(e)), line(e)) } }

    fun page(rows: List<Row>, f: Filter, name: (String) -> String): List<Row> =
        rows.filter { it.filter == f }.sortedWith(compareBy<Row>({ -(it.boxes ?: 0) }, { -it.vol.expected }, { name(it.ean) }))

    fun counts(rows: List<Row>): Map<Filter, Int> = Filter.values().associateWith { f -> rows.count { it.filter == f } }

    /** Name of the department as the store reads it: «DEO AMBIENTE E INSETTICIDI» → «Deo ambiente e insetticidi»; "" → «Altro». */
    fun catLabel(cat: String): String {
        val t = cat.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return OTHER
        return t.lowercase(java.util.Locale.ITALIAN).replaceFirstChar { it.titlecase(java.util.Locale.ITALIAN) }
    }

    const val OTHER = "Altro"

    /** Departments of these rows with how many items each, A→Z («Altro» last); empty when none is known. */
    fun cats(rows: List<Row>): List<Pair<String, Int>> {
        if (rows.all { it.vol.cat.isBlank() }) return emptyList()
        return rows.groupingBy { catLabel(it.vol.cat) }.eachCount().entries
            .sortedWith(compareBy({ it.key == OTHER }, { it.key })).map { it.key to it.value }
    }

    /** The page split by department, in the order of [cats] (one group with no title when no department is known). */
    fun groups(page: List<Row>): List<Pair<String?, List<Row>>> {
        val cs = cats(page)
        if (cs.isEmpty()) return if (page.isEmpty()) emptyList() else listOf(null to page)
        val by = page.groupBy { catLabel(it.vol.cat) }
        return cs.map { (c, _) -> c to by.getValue(c) }
    }

    /**
     * The «next VOLANTINO» label of an item card, or null: before it starts «dal 03/12», while it runs «fino 14/12»
     * (unless the till already has the offer price: then the red OFFERTA says it), nothing once it is over.
     * Returns (date part, whether it has started).
     */
    fun cardTag(v: VolantinoInfo, onOfferNow: Boolean, today: java.time.LocalDate): Pair<String, Boolean>? {
        val end = daysTo(v.end, today) ?: return null
        if (end < 0) return null
        val d = daysTo(v.start, today) ?: return null
        return when {
            d > 0 -> "dal ${dm(v.start)}" to false
            onOfferNow -> null
            else -> "fino ${dm(v.end)}" to true
        }
    }

    /** Only the rows of one department (null = all). */
    fun inCat(rows: List<Row>, cat: String?): List<Row> = if (cat == null) rows else rows.filter { catLabel(it.vol.cat) == cat }

    /** Reason written on the list line: the purchasing program recognises it (no "too many", transit already counted). */
    fun reason(v: VolantinoInfo): String = "VOLANTINO ${dm(v.start)}-${dm(v.end)} · IN ARRIVO DEDOTTO"

    fun dm(iso: String) = if (iso.length >= 10) "${iso.substring(8, 10)}/${iso.substring(5, 7)}" else iso

    /** Days from `today` (yyyy-mm-dd) to the start (negative = already started). */
    fun daysTo(start: String, today: java.time.LocalDate): Long? =
        runCatching { java.time.temporal.ChronoUnit.DAYS.between(today, java.time.LocalDate.parse(start.take(10))) }.getOrNull()

    /** Can «Aggiungi tutti» add this row without someone looking at it? (flagged by the office's checks: no) */
    fun bulk(r: Row) = r.filter == Filter.TODO && !r.vol.warn && (r.boxes ?: 0) in 1..20
}

object Sections {
    /** The list page, top to bottom: what needs a look first, then the Griglia, the rest last. */
    enum class Kind(val title: String, val folded: Boolean) {
        CHECK("Da controllare", false), GRIGLIA("Griglia", false), URGENT("Non in Griglia", false),
        SUB("Sostituti", false), REMIND("Avvisi", true)
    }

    fun kindOf(l: Line, check: Boolean): Kind = when {
        check -> Kind.CHECK
        l.kind == "remind" -> Kind.REMIND
        l.kind == "urgent" -> Kind.URGENT
        l.kind == "sub" -> Kind.SUB
        else -> Kind.GRIGLIA
    }

    /** Lines grouped (sections without lines left out), each section A→Z. */
    fun group(lines: List<Line>, checked: Set<String>): List<Pair<Kind, List<Line>>> {
        val by = lines.filter { it.boxes > 0 || it.kind == "remind" }.groupBy { kindOf(it, it.ean in checked) }
        return Kind.values().mapNotNull { k -> by[k]?.let { k to it.sortedBy { l -> l.name.ifEmpty { l.ean } } } }
    }
}

object InStore {
    /** «Since the last delivery»: arrived n, sold m since then, the system says s. null = no delivery known. */
    data class Since(val day: String, val arrived: Double, val sold: Double, val system: Double, val from: String)

    fun since(info: StoreInfo): Since? {
        val a = info.arrivals.firstOrNull() ?: return null
        return Since(a.dayText, a.qty, a.soldSince ?: 0.0, info.stock ?: 0.0, a.from)
    }

    /** Average pieces a month over the months with data (this month left out: not finished). */
    fun monthAvg(months: List<Double>?): Double? {
        val m = months?.dropLast(1)?.takeIf { it.isNotEmpty() } ?: return null
        return m.sum() / m.size
    }

    /**
     * Average pieces a week: the finished weeks from the first one with a sale (a product that came in two months ago
     * is not averaged over half a year of zeros); this week left out (not finished). null = no finished week sold.
     */
    /** An average for the header: one decimal under 10 (a week sells «0,7», not «1»), whole above. */
    fun avgText(v: Double): String =
        if (v >= 10 || Math.round(v * 10) % 10 == 0L) Math.round(v).toString() else String.format(java.util.Locale.ITALY, "%.1f", v)

    fun weekAvg(weeks: List<Double>?): Double? {
        val w = weeks?.dropLast(1) ?: return null
        val first = w.indexOfFirst { it > 0 }.takeIf { it >= 0 } ?: return null
        val used = w.drop(first)
        return used.sum() / used.size
    }
}

/** The search of a list page (Volantino, Lista, Ordini passati, Richieste): what a line is found by. */
object ListSearch {
    private val MARKS = Regex("\\p{M}+")

    /** Upper case without accents, spaces squeezed: «Più  spazio» → «PIU SPAZIO». */
    fun norm(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "").uppercase(java.util.Locale.ITALIAN)
            .replace(Regex("\\s+"), " ").trim()

    /** The text a line is searched in (name, barcode, reason…), already normalised. */
    fun hay(vararg parts: String?): String = norm(parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · "))

    /** All the words of the search are in the line (any order, a piece of a word is enough); digits also find the barcode. */
    fun matches(hay: String, q: String): Boolean {
        val words = norm(q).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        return words.all { w -> hay.contains(w) || (w.all { it.isDigit() } && hay.contains(w.trimStart('0').ifEmpty { w })) }
    }
}
