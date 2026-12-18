package it.casate.scanner

import org.json.JSONArray
import org.json.JSONObject

/**
 * Transfers between stores («Trasferimenti»): the data and the rules, without screens (TransfersScreen.kt).
 *
 * The purchasing office approves a transfer (from → to, pieces per item). The sending store picks it on the
 * scanner: scan an item → its pieces count up (never more than asked); fewer than asked needs a reason;
 * then the boxes and who picked. With the DDT the transfer is done (2026-12-18): the receiving store only
 * reports what is missing or broken («Segnala»), within REPORT_DAYS days of the DDT.
 * A pick in progress is kept on the scanner (draft), so leaving the page or a restart loses nothing.
 */
/** Days after the DDT the receiving store can still report a difference (the platform's REPORT_DAYS). */
const val REPORT_DAYS = 7

/** stock = this store's pieces (from the product table the office publishes each day; null = not known). */
data class TLine(val ean: String, val code: String, val name: String, val dept: String, val qty: Int, val stock: Double? = null)
data class TPicked(val i: Int, val qty: Int, val reason: String?)
data class TGot(val i: Int, val got: Int, val damaged: Int)

data class Transfer(
    val id: Int, val from: Int, val to: Int, val status: String, val due: String?, val note: String?, val ddt: String?,
    val lines: List<TLine>, val picked: List<TPicked>?, val colli: Int?, val pickedBy: String?, val pickedAt: Long,
    val pallets: Int? = null,
    val received: List<TGot>?, val receivedBy: String?, val receivedAt: Long,
) {
    val pieces get() = lines.sumOf { it.qty }
    val pickedPieces get() = picked.orEmpty().sumOf { it.qty }
    /** Lines that left the sending store (what the receiving store should find). */
    val shipped get() = picked.orEmpty().filter { it.qty > 0 }
}

data class TransferView(val store: Int, val out: List<Transfer>, val inc: List<Transfer>, val done: List<Transfer>)

object Transfers {
    val REASONS = linkedMapOf("not_found" to "Non c'è sullo scaffale", "damaged" to "Rotto / non vendibile")
    val NAMES = mapOf(0 to "BMS", 1 to "FOIANO", 2 to "MARLIA", 3 to "S.FILIPPO", 4 to "S.MARCO", 5 to "S.CONCORDIO")
    fun store(code: Int) = NAMES[code] ?: "Negozio $code"

    // ---------------------------------------------------------------- JSON
    private fun str(o: JSONObject, k: String): String? = if (o.isNull(k) || !o.has(k)) null else o.optString(k).ifEmpty { null }
    private fun time(s: String?): Long = if (s.isNullOrEmpty()) 0 else runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrDefault(0)

    fun parse(o: JSONObject): Transfer {
        val lines = ArrayList<TLine>()
        o.optJSONArray("lines")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let {
                lines.add(TLine(it.optString("ean"), it.optString("code"), it.optString("name"), it.optString("dept"), it.optInt("qty"),
                    if (it.has("stock") && !it.isNull("stock")) it.optDouble("stock").takeIf { v -> !v.isNaN() } else null))
            }
        }
        val picked = o.optJSONArray("picked")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { TPicked(it.optInt("i"), it.optInt("qty"), str(it, "reason")) }
        }
        val got = o.optJSONArray("received")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { TGot(it.optInt("i"), it.optInt("got"), it.optInt("damaged")) }
        }
        return Transfer(
            id = o.optInt("id"), from = o.optInt("from"), to = o.optInt("to"), status = o.optString("status"), due = str(o, "due"),
            note = str(o, "note"), ddt = str(o, "ddt"), lines = lines, picked = picked,
            colli = if (o.isNull("colli") || !o.has("colli")) null else o.optInt("colli"), pickedBy = str(o, "pickedBy"),
            pallets = if (o.isNull("pallets") || !o.has("pallets")) null else o.optInt("pallets"),
            pickedAt = time(str(o, "pickedAt")), received = got, receivedBy = str(o, "receivedBy"), receivedAt = time(str(o, "receivedAt")),
        )
    }

    fun parseView(o: JSONObject): TransferView {
        fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::parse) }.orEmpty()
        return TransferView(o.optInt("store"), list("out"), list("in"), list("done"))
    }

    /** The order to walk the store: by department, then by name (indexes into the lines). */
    fun route(lines: List<TLine>): List<Int> =
        lines.indices.sortedWith(compareBy<Int>({ lines[it].dept.ifEmpty { "~" } }, { lines[it].name }))

    /** The line of a scanned code (leading zeros do not matter), or -1. */
    fun lineOf(lines: List<TLine>, scan: String): Int {
        val keys = Catalog.keys(scan)
        if (keys.isEmpty()) return -1
        return lines.indexOfFirst { l -> Catalog.keys(l.ean).any { it in keys } }
    }

    /** What to type in the ERP DDT: code and pieces of every line that left, in the order of the transfer. */
    fun ddtRows(t: Transfer): List<Pair<TLine, Int>> = t.shipped.map { t.lines[it.i] to it.qty }
}

/**
 * A pick in progress. `qty[i]` = pieces put in the boxes so far; `reason[i]` = why fewer than asked.
 * Checked = the store looked at the line (scanned it, or said why it is short).
 */
class PickDraft(val id: Int, val key: String, val qty: IntArray, val reason: Array<String?>, val checked: BooleanArray) {
    constructor(t: Transfer, key: String) : this(t.id, key, IntArray(t.lines.size), arrayOfNulls(t.lines.size), BooleanArray(t.lines.size))

    /** One more piece of line i (a scan). False = already all of it: put it back. */
    fun add(t: Transfer, i: Int, n: Int = 1): Boolean {
        val ask = t.lines[i].qty
        if (qty[i] >= ask) { checked[i] = true; return false }
        qty[i] = minOf(ask, qty[i] + n)
        checked[i] = true
        if (qty[i] >= ask) reason[i] = null
        return true
    }

    fun set(t: Transfer, i: Int, n: Int) {
        qty[i] = n.coerceIn(0, t.lines[i].qty)
        checked[i] = true
        if (qty[i] >= t.lines[i].qty) reason[i] = null
    }

    fun all(t: Transfer, i: Int) = set(t, i, t.lines[i].qty)

    fun short(t: Transfer, i: Int, why: String) { checked[i] = true; reason[i] = why; if (qty[i] >= t.lines[i].qty) qty[i] = 0 }

    fun complete(t: Transfer, i: Int) = qty[i] >= t.lines[i].qty
    /** Line done: all of it, or fewer with a reason. */
    fun ok(t: Transfer, i: Int) = complete(t, i) || (checked[i] && reason[i] != null)
    fun left(t: Transfer) = t.lines.indices.count { !ok(t, it) }
    fun pieces() = qty.sum()

    /** The first thing missing before sending, or null. */
    fun missing(t: Transfer, colli: Int, by: String, pallets: Int = 0): String? = when {
        left(t) > 0 -> "Mancano ${left(t)} articoli: preparali o scegli il motivo"
        pieces() > 0 && colli < 1 && pallets < 1 -> "Quanti colli o bancali?"
        by.trim().length < 2 -> "Scrivi chi ha preparato"
        else -> null
    }

    fun body(by: String, colli: Int, pallets: Int = 0): JSONObject {
        val a = JSONArray()
        for (i in qty.indices) a.put(JSONObject().put("i", i).put("qty", qty[i]).put("reason", reason[i] ?: JSONObject.NULL))
        return JSONObject().put("key", key).put("by", by.trim()).put("colli", if (pieces() > 0) colli else 0)
            .put("pallets", if (pieces() > 0) pallets else 0).put("lines", a)
    }

    fun save(): String = JSONObject().put("id", id).put("key", key)
        .put("qty", JSONArray(qty.toList())).put("reason", JSONArray(reason.map { it ?: JSONObject.NULL }))
        .put("checked", JSONArray(checked.toList())).toString()

    companion object {
        /** The saved draft of this transfer, if it still fits (same number of lines). */
        fun load(s: String?, t: Transfer): PickDraft? = runCatching {
            val o = JSONObject(s ?: return null)
            if (o.optInt("id") != t.id) return null
            val q = o.getJSONArray("qty")
            if (q.length() != t.lines.size) return null
            val r = o.getJSONArray("reason")
            val c = o.getJSONArray("checked")
            PickDraft(t.id, o.getString("key"), IntArray(q.length()) { q.getInt(it).coerceIn(0, t.lines[it].qty) },
                Array(q.length()) { if (r.isNull(it)) null else r.getString(it) }, BooleanArray(q.length()) { c.getBoolean(it) })
        }.getOrNull()
    }
}

/** What the receiving store counted, only for the lines that differ (the rest arrived as sent). */
class ReceiveDraft(val id: Int, val key: String) {
    val got = LinkedHashMap<Int, Int>()
    val damaged = LinkedHashMap<Int, Int>()

    fun gotOf(t: Transfer, i: Int) = got[i] ?: (t.picked?.getOrNull(i)?.qty ?: 0)
    fun damagedOf(i: Int) = damaged[i] ?: 0
    fun differs(t: Transfer) = t.shipped.count { gotOf(t, it.i) != it.qty || damagedOf(it.i) > 0 }

    fun body(t: Transfer, by: String): JSONObject {
        val a = JSONArray()
        for (i in (got.keys + damaged.keys).toSortedSet()) a.put(JSONObject().put("i", i).put("got", gotOf(t, i)).put("damaged", damagedOf(i)))
        return JSONObject().put("key", key).put("by", by.trim()).put("lines", a)
    }
}
