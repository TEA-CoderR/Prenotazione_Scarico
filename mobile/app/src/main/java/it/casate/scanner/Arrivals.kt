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
) {
    /** 1 ordered · 2 confirmed · 3 on the way · 4 arrived (the dots of the progress line). */
    val step get() = when (status) {
        "ordered" -> 1
        "confirmed" -> 2
        "shipped", "stuck" -> 3
        else -> if (isOpen && lastResult == null) 3 else 4
    }
}

data class ArrivalsView(val today: String, val open: List<AOrder>, val recent: List<AOrder>) {
    val todayCount get() = open.count { it.expected == today }
    val lateCount get() = open.count { it.late }
}

object Arrivals {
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
        )
    }

    private fun list(a: JSONArray?): List<AOrder> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let(::parse) }

    fun parseView(o: JSONObject) = ArrivalsView(o.optString("today"), list(o.optJSONArray("open")), list(o.optJSONArray("recent")))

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
