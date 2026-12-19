package it.casate.scanner

import org.json.JSONArray
import org.json.JSONObject

/**
 * «Distribuzione BMS» (only on the scanners of the BMS warehouse, store 0): the data and the rules, without screens
 * (BmsScreen.kt).
 *
 * The purchasing office checks in the program how many pieces of each arrived product go to each store and sends the
 * order here. In the warehouse: scan a product → where it goes (one tile per store) → put it there and tick it.
 * Different quantities are changed here and count at once (2026-12-11, the office: «non fare due volte la stessa
 * cosa»). When everything of a store is put, «Pronto»: the office makes its list for the ERP DDT.
 *
 * Every change is shown at once and sent in the background (queue kept on the scanner, so bad Wi-Fi loses nothing);
 * the server's answer replaces the local copy.
 */
data class BLine(
    val key: String, val ean: String, val code: String, val name: String, val pack: Int, val arrived: Int, val counted: Int?,
    val alloc: Map<String, Int>, val bms: Int, val by: String,
) {
    /** The pieces the warehouse has (counted, else arrived). */
    val have get() = counted ?: arrived
    fun to(s: String) = alloc[s] ?: 0
}

data class BStore(val store: String, val pieces: Int, val products: Int, val todo: Int, val readyBy: String?, val ddt: String?)

data class BSplit(
    val id: Int, val extId: String, val supplier: String, val orderDate: String?, val arrivedOn: String?, val note: String?,
    val state: String, val lines: List<BLine>, val placed: Map<String, Set<String>>, val stores: List<BStore>, val sentBy: String?,
) {
    fun placed(key: String, s: String) = placed[key]?.contains(s) == true
    /** Every store of this line put (nothing left to put). */
    fun done(l: BLine) = l.alloc.all { (s, n) -> n <= 0 || placed(l.key, s) }
    val todo get() = lines.count { !done(it) }
    val pieces get() = lines.sumOf { it.have }
    val placedPieces get() = lines.sumOf { l -> l.alloc.entries.sumOf { (s, n) -> if (placed(l.key, s)) n else 0 } }
    val toStores get() = lines.sumOf { l -> l.alloc.values.sum() }
    fun store(s: String) = stores.firstOrNull { it.store == s }
}

data class BmsView(val names: Map<String, String>, val open: List<BSplit>, val done: List<BSplit>)

object Bms {
    const val STORE = 0
    val SHORT = mapOf("1" to "FO", "2" to "MA", "3" to "FI", "4" to "SM", "5" to "SC")
    private val NAMES = mapOf("1" to "FOIANO", "2" to "MARLIA", "3" to "S.FILIPPO", "4" to "S.MARCO", "5" to "S.CONCORDIO")
    fun name(s: String) = NAMES[s] ?: "Negozio $s"
    fun short(s: String) = SHORT[s] ?: s

    // ---------------------------------------------------------------- JSON
    private fun str(o: JSONObject, k: String): String? = if (!o.has(k) || o.isNull(k)) null else o.optString(k).ifEmpty { null }

    private fun ints(o: JSONObject?): Map<String, Int> {
        if (o == null) return emptyMap()
        val m = LinkedHashMap<String, Int>()
        for (k in o.keys()) m[k] = o.optInt(k)
        return m.toSortedMap()
    }

    fun parseLine(o: JSONObject) = BLine(
        o.optString("key"), o.optString("ean"), o.optString("code"), o.optString("name"), o.optInt("pack"), o.optInt("arrived"),
        if (!o.has("counted") || o.isNull("counted")) null else o.optInt("counted"), ints(o.optJSONObject("alloc")), o.optInt("bms"),
        o.optString("by"),
    )

    fun parse(o: JSONObject): BSplit {
        val lines = o.optJSONArray("lines")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::parseLine) }.orEmpty()
        val placed = HashMap<String, Set<String>>()
        o.optJSONObject("placed")?.let { p -> for (k in p.keys()) p.optJSONArray(k)?.let { a -> placed[k] = (0 until a.length()).map { a.optString(it) }.toSet() } }
        val stores = o.optJSONArray("stores")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                BStore(it.optString("store"), it.optInt("pieces"), it.optInt("products"), it.optInt("todo"),
                    it.optJSONObject("ready")?.optString("by")?.ifEmpty { "?" }, str(it, "ddt"))
            }
        }.orEmpty()
        return BSplit(o.optInt("id"), o.optString("extId"), o.optString("supplier"), str(o, "orderDate"), str(o, "arrivedOn"), str(o, "note"),
            o.optString("state"), lines, placed, stores, str(o, "sentBy"))
    }

    fun parseView(o: JSONObject): BmsView {
        fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::parse) }.orEmpty()
        val names = HashMap<String, String>()
        o.optJSONObject("names")?.let { n -> for (k in n.keys()) names[k] = n.optString(k) }
        return BmsView(names, list("open"), list("done"))
    }

    /** The lines of a scanned code in the open orders (leading zeros do not matter): (order, line). */
    fun find(v: BmsView, scan: String): List<Pair<BSplit, BLine>> {
        val keys = Catalog.keys(scan)
        if (keys.isEmpty()) return emptyList()
        return v.open.flatMap { t -> t.lines.filter { l -> Catalog.keys(l.ean).any { it in keys } || (l.code.isNotEmpty() && l.code == scan.trim()) }.map { t to it } }
    }

    /**
     * The search of an order's list (2026-12-19, BMS: «a barcode that does not scan: I type its last four digits»).
     * Only digits: the lines whose barcode ENDS with them first, then the ones with them anywhere (barcode, code);
     * words: every word in the name / barcode / code. The order of the list is kept within each group.
     */
    fun search(lines: List<BLine>, q: String): List<BLine> {
        val t = q.trim()
        if (t.isEmpty()) return lines
        val hit = lines.filter { ListSearch.matches(ListSearch.hay(it.name, it.ean, it.code), t) }
        if (!t.all { it.isDigit() }) return hit
        val ends = lines.filter { endsWith(it, t) }
        return ends + hit.filter { it !in ends }
    }

    /** The barcode ends with these digits (the end of the code printed under the bars). */
    fun endsWith(l: BLine, digits: String): Boolean = digits.isNotEmpty() && digits.all { it.isDigit() } && l.ean.endsWith(digits)

    /** «1 collo», «2 colli», «½ collo», «1 collo + 2 pz»; "" when the box size is not known. */
    fun boxes(pcs: Int, pack: Int): String {
        if (pack <= 1 || pcs <= 0) return ""
        if (pcs % pack == 0) return "${pcs / pack} " + if (pcs / pack == 1) "collo" else "colli"
        if (pcs * 2 == pack) return "½ collo"
        val k = pcs / pack
        return if (k == 0) "" else "$k " + (if (k == 1) "collo" else "colli") + " + ${pcs - k * pack} pz"
    }

    // ---------------------------------------------------------------- the same rules as the server, on the local copy
    /** The order after an event (shown at once, before the server answers). Null = the event makes no sense here. */
    fun apply(t: BSplit, e: JSONObject, by: String): BSplit? {
        val kind = e.optString("kind")
        val line = t.lines.firstOrNull { it.key == e.optString("line") }
        val stores = e.optJSONArray("stores")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        fun withStores(placed: Map<String, Set<String>>, ready: Map<String, String?>? = null): List<BStore> = t.stores.map { s ->
            val mine = t.lines.filter { it.to(s.store) > 0 }
            s.copy(todo = mine.count { !(placed[it.key]?.contains(s.store) ?: false) }, readyBy = if (ready != null && ready.containsKey(s.store)) ready[s.store] else s.readyBy)
        }
        return when (kind) {
            "placed", "unplaced" -> {
                line ?: return null
                val cur = (t.placed[line.key] ?: emptySet()).toMutableSet()
                if (kind == "placed") cur.addAll(stores.filter { line.to(it) > 0 }) else cur.removeAll(stores.toSet())
                val p = t.placed.toMutableMap().apply { if (cur.isEmpty()) remove(line.key) else put(line.key, cur) }
                t.copy(placed = p, stores = withStores(p, if (kind == "unplaced") stores.associateWith { null } else null))
            }
            "qty" -> {
                line ?: return null
                val alloc = ints(e.optJSONObject("alloc")).filterValues { it > 0 }
                val bms = e.optInt("bms")
                val counted = alloc.values.sum() + bms
                val changed = Api.STORES.keys.map { "$it" }.filter { line.to(it) != (alloc[it] ?: 0) }
                val nl = line.copy(alloc = alloc, bms = bms, counted = if (counted == line.arrived) null else counted, by = by)
                val left = (t.placed[line.key] ?: emptySet()) - changed.toSet()
                val p = t.placed.toMutableMap().apply { if (left.isEmpty()) remove(line.key) else put(line.key, left) }
                val lines = t.lines.map { if (it.key == line.key) nl else it }
                t.copy(lines = lines, placed = p).let { u ->
                    u.copy(stores = t.stores.map { s ->
                        val mine = lines.filter { it.to(s.store) > 0 }
                        s.copy(pieces = mine.sumOf { it.to(s.store) }, products = mine.size,
                            todo = mine.count { !(p[it.key]?.contains(s.store) ?: false) }, readyBy = if (s.store in changed) null else s.readyBy)
                    })
                }
            }
            "ready" -> t.copy(stores = t.stores.map { if (it.store in stores) it.copy(readyBy = by) else it })
            "unready" -> t.copy(stores = t.stores.map { if (it.store in stores) it.copy(readyBy = null) else it })
            else -> t
        }
    }
}

/** Events not sent yet (no Wi-Fi), oldest first: (order id, event). Kept on the scanner until the server took them. */
class BmsQueue(private val load: () -> String, private val save: (String) -> Unit) {
    val items = ArrayList<Pair<Int, JSONObject>>()

    init {
        runCatching {
            val a = JSONArray(load().ifEmpty { "[]" })
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { items.add(it.optInt("id") to it.getJSONObject("e")) }
        }
    }

    fun add(id: Int, e: JSONObject) { items.add(id to e); store() }
    fun drop() { if (items.isNotEmpty()) items.removeAt(0); store() }
    fun store() = save(JSONArray(items.map { (id, e) -> JSONObject().put("id", id).put("e", e) }).toString())
    val size get() = items.size
}
