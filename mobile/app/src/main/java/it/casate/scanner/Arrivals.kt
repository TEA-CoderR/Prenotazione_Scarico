package it.casate.scanner

import org.json.JSONArray
import org.json.JSONObject

/**
 * «Ordini e arrivi» (purchase-order tracking module): what is on its way to the store and what arrived in
 * the last 14 days. Read only on the scanner; the data is the order tracking of the purchasing program,
 * published on the platform (GET /api/scanner/arrivals). Screens in ModulesScreen.kt.
 */
data class AOrder(
    val id: Int, val supplier: String, val orderedOn: String?, val expected: String?, val status: String,
    val isOpen: Boolean, val late: Boolean, val boxes: Int, val lines: Int, val note: String?,
    /** Last receipt (newest first on the server): result full / partial / refused, who, when. */
    val lastResult: String?, val lastBy: String?, val lastAt: Long,
    val orderNo: String? = null, val manual: Boolean = false, val amount: Double? = null,
    /** The store's unloading booking (null = to book). */
    val booking: ABooking? = null,
    /** Lines (for «Manca qualcosa»): name, ean, boxes ordered. */
    val items: List<ALine> = emptyList(),
    /** What the ERP goods-in says arrived (the office reads it from the gestionale, 2026-12-19); null = not loaded yet. */
    val goodsIn: AGoods? = null,
    /** The store the order is for (SAN FILIPPO also sees the BMS orders: same dock, 2026-12-20) and its name. */
    val entityCode: Int = -1, val store: String = "",
    /** The last receipt's bolla check: «Bolla rovinata» (torn / faded note) is shown to the office. */
    val bollaDamaged: Boolean = false,
    /** The last receipt: number of the note, boxes counted, what is missing / why refused (2026-12-29, «Arrivati»). */
    val lastDdt: String? = null, val lastColli: Int = 0, val lastNote: String? = null, val lastReason: String? = null,
) {
    /** Lines loaded with fewer boxes than ordered (empty while the goods-in is still waiting). */
    val missing get() = goodsIn?.missing.orEmpty()
    /** 1 ordered · 2 confirmed · 3 on the way · 4 arrived (the dots of the progress line). */
    val step get() = when (status) {
        "ordered" -> 1
        "confirmed" -> 2
        "shipped", "stuck" -> 3
        else -> if (isOpen && lastResult == null) 3 else 4
    }
}

data class AGoodsLine(val ean: String, val name: String, val ordered: Double, val got: Double) {
    val missing get() = Math.max(0.0, ordered - got)
}

/** The ERP goods-in of an order: first day loaded, invoice / DDT numbers, state ok / diff / not_in / waiting. */
data class AGoods(val on: String?, val invoices: List<String>, val state: String, val lines: List<AGoodsLine>) {
    val missing get() = if (state == "waiting" || state == "not_in") emptyList() else lines.filter { it.got + 1e-9 < it.ordered }
}

/** «Non arrivati»: an order loaded in the last 14 days with lines short or missing. */
data class ANotArrived(val id: Int, val supplier: String, val orderNo: String?, val on: String?, val invoices: List<String>,
                       val lines: List<AGoodsLine>)

data class ABooking(val date: String, val slot: String?, val time: String, val endTime: String, val status: String,
                    val id: Int = 0, val code: String = "", val pallets: Int = 0, val parcels: Int = 0)
/** [pack] = pieces in a box; 0 = not known (the office writes 1 when the order has no pack: then no pieces are shown). */
data class ALine(val ean: String, val name: String, val boxes: Double, val pack: Double = 0.0)
data class CalSlot(val slot: String, val time: String, val endTime: String, val capacity: Int, val free: Int)
data class CalDay(val date: String, val slots: List<CalSlot>)

data class ArrivalsView(val today: String, val open: List<AOrder>, val recent: List<AOrder>,
                        val receivers: List<String> = emptyList(), val suppliers: List<String> = emptyList(),
                        val notArrived: List<ANotArrived> = emptyList(),
                        /** The stores of this dock (code to name): more than one at SAN FILIPPO (3 + BMS 0). */
                        val dock: List<Pair<Int, String>> = emptyList()) {
    /** The store's own code (the first of the dock). */
    val home get() = dock.firstOrNull()?.first ?: -1
    /** Orders arriving today: booked for today, or expected today without a booking. */
    val arrivingToday get() = open.filter { o -> o.booking?.date == today || (o.booking == null && o.expected == today) }
    val todayCount get() = open.count { it.expected == today }
    val lateCount get() = open.count { it.late }
}

object Arrivals {
    private fun packOf(o: JSONObject): Double = o.optDouble("pack", 0.0).takeIf { it > 1.0 && it <= 10_000 } ?: 0.0
    /** «6 pz/collo», empty when the pack is not known. */
    fun packText(pack: Double): String = if (pack > 1) "${n(pack)} pz/collo" else ""
    /** «30 pz», «1.890 pz»; empty when the pack or the boxes are not known. */
    fun piecesText(boxes: Double, pack: Double): String =
        if (pack > 1 && boxes > 0) String.format(java.util.Locale.ITALY, "%,d pz", Math.round(boxes * pack)) else ""

    private fun str(o: JSONObject, k: String): String? = if (o.isNull(k) || !o.has(k)) null else o.optString(k).ifEmpty { null }
    private fun time(s: String?): Long = if (s.isNullOrEmpty()) 0 else runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrDefault(0)

    fun parse(o: JSONObject): AOrder {
        val rec = o.optJSONArray("receipts")?.optJSONObject(0)
        return AOrder(
            id = o.optInt("id"), supplier = o.optString("supplier"), orderedOn = str(o, "orderedOn"), expected = str(o, "expected"),
            status = o.optString("status", "ordered"), isOpen = o.optBoolean("isOpen", true), late = o.optBoolean("late"),
            boxes = o.optDouble("boxes", 0.0).let { if (it.isNaN()) 0 else Math.round(it).toInt() },
            lines = o.optJSONArray("lines")?.length() ?: 0, note = str(o, "note"),
            lastResult = rec?.let { str(it, "result") }, lastBy = rec?.let { str(it, "byName") }, lastAt = time(rec?.let { str(it, "at") }),
            orderNo = str(o, "orderNo"), manual = o.optBoolean("manual"),
            amount = if (o.isNull("amount")) null else o.optDouble("amount").takeIf { !it.isNaN() },
            booking = o.optJSONObject("booking")?.let { b ->
                ABooking(b.optString("date"), str(b, "slot"), b.optString("time"), b.optString("endTime"), b.optString("status"),
                    b.optInt("id"), b.optString("code"), b.optInt("pallets"), b.optInt("parcels"))
            },
            items = o.optJSONArray("lines")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                ALine(it.optString("ean").ifEmpty { it.optString("code") }, it.optString("name"), it.optDouble("boxes", 0.0), packOf(it))
            } }.orEmpty(),
            goodsIn = o.optJSONObject("goodsIn")?.let(::parseGoods),
            entityCode = o.optInt("entityCode", -1), store = o.optString("store"),
            bollaDamaged = rec?.optJSONObject("bolla")?.optBoolean("damaged") == true,
            lastDdt = rec?.let { str(it, "ddt") }, lastColli = rec?.optInt("colli") ?: 0, lastNote = rec?.let { str(it, "note") },
            lastReason = rec?.let { str(it, "reason") },
        )
    }

    private fun goodsLines(a: JSONArray?): List<AGoodsLine> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
        AGoodsLine(it.optString("ean").ifEmpty { it.optString("code") }, it.optString("name"), it.optDouble("ordered", 0.0), it.optDouble("got", 0.0))
    }

    fun parseGoods(g: JSONObject) = AGoods(str(g, "on"), strings(g.optJSONArray("invoices")), g.optString("state", "diff"), goodsLines(g.optJSONArray("lines")))

    private fun notArrived(a: JSONArray?): List<ANotArrived> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
        ANotArrived(it.optInt("id"), it.optString("supplier"), str(it, "orderNo"), str(it, "on"), strings(it.optJSONArray("invoices")), goodsLines(it.optJSONArray("lines")))
    }

    /** «Caricato mer 30/11 · Fattura FT 812» (the ERP goods-in of an order). */
    fun loadedText(on: String?, invoices: List<String>): String =
        listOfNotNull(on?.let { "Caricato " + day(it) }, invoices.takeIf { it.isNotEmpty() }?.let { "Fattura " + it.joinToString(", ") }).joinToString(" · ")

    /** «Arrivati 2/4 · Mancano 2» (boxes, as on the delivery note). */
    fun lineText(l: AGoodsLine): String = "Arrivati ${n(l.got)}/${n(l.ordered)}" + if (l.missing > 0) " · Mancano ${n(l.missing)}" else ""

    private fun n(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.ITALY, "%.1f", v)

    private fun strings(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optString(it).ifEmpty { null } }

    fun parseCalendar(o: JSONObject): List<CalDay> {
        val a = o.optJSONArray("days") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { d ->
            val ss = d.optJSONArray("slots")
            CalDay(d.optString("date"), (0 until (ss?.length() ?: 0)).mapNotNull { ss!!.optJSONObject(it) }.map {
                CalSlot(it.optString("slot"), it.optString("time"), it.optString("endTime"), it.optInt("capacity"), it.optInt("free"))
            })
        }
    }

    val HALF = mapOf("am" to "Mattina", "pm" to "Pomeriggio")

    /** «gio 10/12» (a booking holds the whole day since 2026-12-26; older ones: «gio 10/12 · Mattina 09:00–13:00») */
    fun bookingText(b: ABooking): String = if (b.slot == "day") day(b.date) else day(b.date) + " · " + (HALF[b.slot]?.let { "$it ${b.time}–${b.endTime}" } ?: b.time)

    /** «giovedì 10 dicembre» */
    fun longDay(iso: String): String {
        val d = runCatching { java.time.LocalDate.parse(iso) }.getOrNull() ?: return iso
        return d.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.ITALIAN))
    }

    private fun list(a: JSONArray?): List<AOrder> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let(::parse) }

    fun parseView(o: JSONObject) = ArrivalsView(o.optString("today"), list(o.optJSONArray("open")), list(o.optJSONArray("recent")),
        strings(o.optJSONArray("receivers")), strings(o.optJSONArray("suppliers")), notArrived(o.optJSONArray("notArrived")),
        o.optJSONArray("dock")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optInt("code") to it.optString("name") } }.orEmpty())

    /** «2026-12-09» → «mer 9/12». */
    fun day(iso: String?): String {
        if (iso.isNullOrEmpty()) return "—"
        val d = runCatching { java.time.LocalDate.parse(iso) }.getOrNull() ?: return iso
        val names = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")
        return names[d.dayOfWeek.value - 1] + " " + d.dayOfMonth + "/" + d.monthValue
    }

    /** The chip of an order: text and colour level (0 neutral · 1 good · 2 look · 3 bad). */
    fun chip(o: AOrder, today: String): Pair<String, Int> = when {
        !o.isOpen && o.lastResult == "full" -> "Tutto arrivato" to 1
        !o.isOpen && o.lastResult == "partial" -> "Arrivato in parte" to 2
        o.lastResult == "refused" || o.status == "stuck" -> "Rifiutato" to 3
        o.lastResult == "partial" || o.status == "partial" -> "Arrivato in parte" to 2
        !o.isOpen -> "Chiuso" to 0
        o.late -> "In ritardo · previsto " + day(o.expected) to 3
        o.expected == today -> "Previsto oggi" to 1
        else -> "Previsto " + day(o.expected) to 0
    }
}
