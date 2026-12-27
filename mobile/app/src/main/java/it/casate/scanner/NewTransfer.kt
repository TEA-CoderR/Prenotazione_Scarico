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

/** The registration a «Modifica» draft changes: when, who prepared, stores, pieces; locked = why it can no longer change. */
data class NEdit(val at: Long, val by: String?, val stores: List<Int>, val pieces: Int, val locked: String?, val listed: Boolean)

/**
 * A draft (2026-12-13: every scanner its own; `mine` = this scanner's, else it joined it). `editing` = the registration
 * it changes («Modifica»): «Aggiorna» rewrites those same transfers.
 */
data class NDraft(val store: Int, val lines: List<NLine>, val updatedBy: String?,
                  val id: Int? = null, val name: String = "", val owner: String? = null, val mine: Boolean = true,
                  val editing: NEdit? = null, val bms: Boolean = false) {
    val pieces get() = lines.sumOf { it.pieces }
    /** Where this store can send: the other stores and, last, the BMS warehouse (`bms`: the platform takes it). */
    val targets: List<Int> get() = NewTransfer.SHOPS.filter { it != store } + if (bms && store != Bms.STORE) listOf(Bms.STORE) else emptyList()
    /** Per receiving store: (products, pieces), only stores that get something, in store order (BMS last). */
    fun perStore(): List<Triple<Int, Int, Int>> = targets.mapNotNull { s ->
        val ls = lines.filter { (it.alloc[s] ?: 0) > 0 }
        if (ls.isEmpty()) null else Triple(s, ls.size, ls.sumOf { it.alloc[s] ?: 0 })
    }
    fun find(ean: String): NLine? = Catalog.keys(ean).firstOrNull()?.let { k -> lines.firstOrNull { Catalog.keys(it.ean).firstOrNull() == k } }
}

/** A draft in the list: whose, how big; edits = the registration it changes; deletedAt = thrown away (restorable). */
data class NDraftSum(val id: Int, val name: String, val owner: String, val mine: Boolean, val joined: Boolean, val free: Boolean,
                     val edits: String?, val articles: Int, val pieces: Int, val stores: List<Int>, val updatedAt: Long, val deletedAt: Long?)

/** One store's transfer of a registration: step ddt / shipped / received / cancelled; stale = list to download again. */
data class NMadeStore(val id: Int, val to: Int, val step: String, val articles: Int, val pieces: Int, val ddt: String?, val stale: Boolean)
data class NMadeEdit(val draft: Int, val owner: String, val mine: Boolean)

/** A registration («Registra»): its transfers, one per store; locked = why it can no longer change (null = it can). */
data class NMade(val key: String, val name: String, val by: String?, val at: Long, val changedAt: Long?, val pieces: Int,
                 val stores: List<NMadeStore>, val locked: String?, val editing: NMadeEdit?)

data class NMadeView(val store: Int, val drafts: List<NDraftSum>, val made: List<NMade>, val deleted: List<NDraftSum>)

object NewTransfer {
    /** A whole barcode typed by hand (EAN-8, UPC, EAN-13, ITF-14), not only some of its digits. */
    fun fullCode(q: String): Boolean = q.length in setOf(8, 12, 13, 14) && q.all { it.isDigit() }

    /**
     * «Cerca» pressed with a code typed because the label does not read (2026-12-23): the product to open, null = keep
     * the list. [found] = the barcodes the search answered: the one typed, or the only one with those digits; a whole
     * barcode is opened also without an answer (the server knows the other barcodes of a product, or says it is unknown).
     */
    fun typedCode(q: String, found: List<String>): String? {
        if (q.length < 4 || !q.all { it.isDigit() }) return null
        found.firstOrNull { it.trimStart('0') == q.trimStart('0') }?.let { return it }
        return found.singleOrNull() ?: q.takeIf { fullCode(it) }
    }

    val SHOPS = listOf(1, 2, 3, 4, 5)
    /** Most pieces on one line (as the server: MAX_LINE_QTY). */
    const val MAX = 5000

    /** Every store keeps its colour (ink, soft fill, strong); the BMS warehouse is dark grey. */
    fun colors(s: Int): Triple<Int, Int, Int> = when (s) {
        Bms.STORE -> Triple(C.INK, C.BMS_SOFT, C.INK)
        1 -> Triple(C.BLUE_INK, C.BLUE_SOFT, C.BLUE)
        2 -> Triple(C.ORANGE, C.ORANGE_SOFT, C.ORANGE)
        3 -> Triple(C.BROWN, C.BROWN_SOFT, C.BROWN)
        4 -> Triple(C.VIOLET_INK, C.VIOLET_SOFT, C.VIOLET)
        else -> Triple(C.TEAL, C.TEAL_SOFT, C.TEAL)
    }
    fun short(s: Int) = if (s == Bms.STORE) "BMS" else Bms.short(s.toString())

    /** «2 negozi», «2 negozi + BMS», «BMS»: who gets something, on the «Registra» button. */
    fun whoGets(stores: List<Int>): String {
        val n = stores.count { it != Bms.STORE }
        val shops = if (n == 1) "1 negozio" else "$n negozi"
        return if (Bms.STORE !in stores) shops else if (n == 0) "BMS" else "$shops + BMS"
    }

    private fun str(o: JSONObject, k: String): String? = if (!o.has(k) || o.isNull(k)) null else o.optString(k).ifEmpty { null }

    fun parse(o: JSONObject): NDraft {
        val a = o.optJSONArray("lines")
        val lines = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map { x ->
            val al = x.optJSONObject("alloc")
            val alloc = al?.keys()?.asSequence()?.mapNotNull { k -> k.toIntOrNull()?.let { it to al.optInt(k) } }?.filter { it.second > 0 }?.toMap().orEmpty()
            NLine(x.optString("ean"), x.optString("code"), x.optString("name"), x.optString("dept"), alloc, str(x, "by"),
                if (x.isNull("stock") || !x.has("stock")) null else x.optDouble("stock").takeIf { !it.isNaN() })
        }
        return NDraft(o.optInt("store"), lines, str(o, "updatedBy"), if (o.isNull("id") || !o.has("id")) null else o.optInt("id"),
            o.optString("name"), str(o, "owner"), o.optBoolean("mine", true), edit(o.optJSONObject("editing")), o.optBoolean("bms"))
    }

    private fun time(s: String?): Long = if (s.isNullOrEmpty()) 0 else runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrDefault(0L)
    private fun ints(o: JSONObject, k: String): List<Int> { val a = o.optJSONArray(k); return (0 until (a?.length() ?: 0)).map { a!!.optInt(it) } }

    private fun edit(o: JSONObject?): NEdit? = o?.let {
        NEdit(time(str(it, "at")), str(it, "by"), ints(it, "stores"), it.optInt("pieces"), str(it, "locked"), it.optBoolean("listed"))
    }

    private fun sum(o: JSONObject) = NDraftSum(o.optInt("id"), o.optString("name"), o.optString("owner"), o.optBoolean("mine"),
        o.optBoolean("joined"), o.optBoolean("free"), str(o, "edits"), o.optInt("articles"), o.optInt("pieces"), ints(o, "stores"),
        time(str(o, "updatedAt")), time(str(o, "deletedAt")).takeIf { it > 0 })

    /** «I miei trasferimenti» (GET /api/scanner/transfers/made). */
    fun parseMade(o: JSONObject): NMadeView {
        fun objs(k: String) = o.optJSONArray(k).let { a -> (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) } }
        val made = objs("made").map { m ->
            val st = m.optJSONArray("stores").let { a -> (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) } }.map {
                NMadeStore(it.optInt("id"), it.optInt("to"), it.optString("step"), it.optInt("articles"), it.optInt("pieces"), str(it, "ddt"), it.optBoolean("stale"))
            }
            val ed = m.optJSONObject("editing")?.let { NMadeEdit(it.optInt("draft"), it.optString("owner"), it.optBoolean("mine")) }
            NMade(m.optString("key"), m.optString("name"), str(m, "by"), time(str(m, "at")), time(str(m, "changedAt")).takeIf { it > 0 },
                m.optInt("pieces"), st, str(m, "locked"), ed)
        }
        return NMadeView(o.optInt("store"), objs("drafts").map { sum(it) }, made, objs("deleted").map { sum(it) })
    }

    /**
     * The PUT body of one product (all zero = the product leaves the draft). `at` = when it was changed here: sent again
     * later (no Wi-Fi), the server keeps a newer change of somebody else.
     */
    fun lineBody(ean: String, code: String, name: String, dept: String, alloc: Map<Int, Int>, by: String,
                 draft: Int? = null, at: Long = System.currentTimeMillis()): JSONObject {
        val a = JSONObject()
        // BMS is written also when it is 0: without it the platform keeps what was going to BMS (a scanner of before)
        for ((s, n) in alloc) if (n > 0 || s == Bms.STORE) a.put(s.toString(), n)
        val o = JSONObject().put("ean", ean).put("code", code.take(40)).put("name", name.take(200)).put("dept", dept.take(80))
            .put("alloc", a).put("by", by).put("at", at)
        if (draft != null) o.put("draft", draft)
        return o
    }

    /** Where a store's transfer of a registration is: label, ink, soft fill. */
    fun step(s: NMadeStore): Triple<String, Int, Int> = when {
        s.stale -> Triple("Lista da riscaricare", C.RED_INK, C.RED_SOFT)
        s.step == "ddt" -> Triple("Da fare DDT", C.AMBER_INK, C.AMBER_SOFT)
        s.step == "shipped" -> Triple("Partito", C.BLUE_INK, C.BLUE_SOFT)
        s.step == "received" -> Triple("Ricevuto", C.GREEN_INK, C.GREEN_SOFT)
        else -> Triple("Annullato", C.MUTED, C.CANVAS)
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

    /**
     * «Colli» (2026-12-19, the store: «I transfer by the box and count box × pack by hand»): the pieces after `d` boxes
     * more / less. Not a whole box (8 pz, 6 per box): up = the next whole box (12), down = the box below (6).
     */
    fun boxStep(pcs: Int, pack: Int, d: Int): Int {
        if (pack <= 1) return (pcs + d).coerceAtLeast(0)
        val whole = pcs / pack
        val base = if (d < 0 && pcs % pack != 0) whole + 1 else whole
        return ((base + d) * pack).coerceIn(0, MAX)
    }

    /** The boxes of `pcs` as the stepper shows them: «2», «1+2» (1 box and 2 pieces), «0+3». */
    fun boxLabel(pcs: Int, pack: Int): String = when {
        pack <= 1 -> "$pcs"
        pcs % pack == 0 -> "${pcs / pack}"
        else -> "${pcs / pack}+${pcs % pack}"
    }

    /** The box size the «Colli» switch works with: a whole number of pieces above 1, else null (no switch). */
    fun wholePack(pack: Double?): Int? = pack?.takeIf { it > 1 && it == Math.floor(it) && it <= 1000 }?.toInt()

    private fun n(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(d)
}
