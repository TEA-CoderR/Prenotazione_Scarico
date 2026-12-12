package it.casate.scanner

import org.json.JSONObject

/**
 * «Nuovo trasferimento» (2026-12-12, the store sorting its warehouse): the store scans its own goods and divides
 * them among the other stores. The draft is on the server, one per store (any of its scanners continues it);
 * «Registra» writes one transfer per receiving store, already prepared, whose list goes to the ERP for the DDT.
 */
data class NLine(val ean: String, val code: String, val name: String, val dept: String, val alloc: Map<Int, Int>,
                 val by: String?, val stock: Double?) {
    val pieces get() = alloc.values.sum()
    /** What stays in this store after the transfer (null = stock unknown). */
    val left get() = stock?.let { it - pieces }
}

/** A registration («Registra»): when, who prepared, which stores, how many pieces. */
data class NReg(val at: Long, val by: String?, val stores: List<Int>, val pieces: Int)

/**
 * `editing` = the registration put back in the draft by «Continua» (registering again updates those transfers);
 * `last` = the last registration that can still be continued (nothing received, no DDT yet).
 */
data class NDraft(val store: Int, val lines: List<NLine>, val updatedBy: String?,
                  val editing: NReg? = null, val last: NReg? = null) {
    val pieces get() = lines.sumOf { it.pieces }
    /** Per receiving store: (products, pieces), only stores that get something, in store order. */
    fun perStore(): List<Triple<Int, Int, Int>> = NewTransfer.SHOPS.filter { it != store }.mapNotNull { s ->
        val ls = lines.filter { (it.alloc[s] ?: 0) > 0 }
        if (ls.isEmpty()) null else Triple(s, ls.size, ls.sumOf { it.alloc[s] ?: 0 })
    }
    fun find(ean: String): NLine? = Catalog.keys(ean).firstOrNull()?.let { k -> lines.firstOrNull { Catalog.keys(it.ean).firstOrNull() == k } }
}

object NewTransfer {
    val SHOPS = listOf(1, 2, 3, 4, 5)
    /** Most pieces on one line (as the server: MAX_LINE_QTY). */
    const val MAX = 5000

    /** Every store keeps its colour (ink, soft fill, strong). */
    fun colors(s: Int): Triple<Int, Int, Int> = when (s) {
        1 -> Triple(C.BLUE_INK, C.BLUE_SOFT, C.BLUE)
        2 -> Triple(C.ORANGE, C.ORANGE_SOFT, C.ORANGE)
        3 -> Triple(C.BROWN, C.BROWN_SOFT, C.BROWN)
        4 -> Triple(C.VIOLET_INK, C.VIOLET_SOFT, C.VIOLET)
        else -> Triple(C.TEAL, C.TEAL_SOFT, C.TEAL)
    }
    fun short(s: Int) = Bms.short(s.toString())

    private fun str(o: JSONObject, k: String): String? = if (!o.has(k) || o.isNull(k)) null else o.optString(k).ifEmpty { null }

    fun parse(o: JSONObject): NDraft {
        val a = o.optJSONArray("lines")
        val lines = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map { x ->
            val al = x.optJSONObject("alloc")
            val alloc = al?.keys()?.asSequence()?.mapNotNull { k -> k.toIntOrNull()?.let { it to al.optInt(k) } }?.filter { it.second > 0 }?.toMap().orEmpty()
            NLine(x.optString("ean"), x.optString("code"), x.optString("name"), x.optString("dept"), alloc, str(x, "by"),
                if (x.isNull("stock") || !x.has("stock")) null else x.optDouble("stock").takeIf { !it.isNaN() })
        }
        return NDraft(o.optInt("store"), lines, str(o, "updatedBy"), reg(o.optJSONObject("editing")), reg(o.optJSONObject("last")))
    }

    private fun reg(o: JSONObject?): NReg? {
        if (o == null) return null
        val a = o.optJSONArray("stores")
        val at = runCatching { java.time.Instant.parse(o.optString("at")).toEpochMilli() }.getOrDefault(0L)
        return NReg(at, str(o, "by"), (0 until (a?.length() ?: 0)).map { a!!.optInt(it) }, o.optInt("pieces"))
    }

    /** The PUT body of one product (all zero = the product leaves the draft). */
    fun lineBody(ean: String, code: String, name: String, dept: String, alloc: Map<Int, Int>, by: String): JSONObject {
        val a = JSONObject()
        for ((s, n) in alloc) if (n > 0) a.put(s.toString(), n)
        return JSONObject().put("ean", ean).put("code", code.take(40)).put("name", name.take(200)).put("dept", dept.take(80))
            .put("alloc", a).put("by", by)
    }

    /** A warning before saving: more than the stock (stock data of yesterday) or an absurd number. null = fine. */
    fun check(stock: Double?, alloc: Map<Int, Int>): String? {
        val sum = alloc.values.sum()
        return when {
            alloc.values.any { it > MAX } -> "Al massimo $MAX pezzi per negozio"
            stock != null && sum > stock -> "Dai $sum pz ma in giacenza ne risultano ${n(stock)} (dati di ieri)"
            else -> null
        }
    }

    private fun n(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(d)
}
