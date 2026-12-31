package it.casate.scanner

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * «Fornitori settimanali» (2026-12-29, until 2026-12-31 «Altri fornitori»): the suppliers the store orders from itself, one list each, by the day of the week.
 * The office's program publishes what it suggests every morning ([SPlan]); the store checks the items, sends the checked
 * ones, the office answers. All the scanners of a store share the same lists. Pure Kotlin (no Android) for the tests.
 */

/** One item of a supplier with this store's numbers (pieces). price = a box, only used for the supplier's total, never shown. */
data class SItem(
    val ean: String, val name: String, val pack: Double, val price: Double,
    /** boxes the program suggests · stock the store should have · pieces sold a day · stock in the system (may be below zero) · on their way */
    val sugg: Int, val target: Double, val daily: Double, val stock: Double, val transit: Double,
    val lastDays: Int?, val sold90: Double,
    /** new and never sold here: since when it is in the Griglia («2026-12-28»), "" = the day is not known, null = not new */
    val newSince: String? = null,
)
data class SMin(val eur: Boolean, val value: Double)
/** day: 1 Monday … 5 Friday. */
data class SPlan(val key: String, val name: String, val day: Int, val min: SMin?, val items: List<SItem>) {
    private val byEan = HashMap<String, SItem>().apply { items.forEach { put(it.ean, it) } }
    fun item(ean: String): SItem? = byEan[ean]
}
/** What the store decided for an item: ok = checked, 0 boxes and ok = not wanted this time. */
data class SLine(val ean: String, val name: String, val boxes: Int, val ok: Boolean, val reason: String? = null, val by: String? = null, val at: Long = 0)
/** status: draft · sent · none («Non serve niente») · waiting (for the minimum) · refused · ordered (closed). */
data class SList(
    val id: Int, val supplier: String, val status: String, val lines: List<SLine>,
    val sent: List<SLine>, val sentAt: Long, val sentBy: String,
    /** the office: why · through the BMS · how much is missing · boxes changed (ean → boxes, note) */
    val why: String, val bms: Boolean, val missing: String, val changes: Map<String, Pair<Int, String>>, val officeAt: Long,
)
data class SView(val planAt: String, val date: String, val plans: List<SPlan>, val lists: List<SList>, val toCount: List<ToCount.Item>)

/** Changes of one supplier not on the server yet (no Wi-Fi): lines (null = taken out) and what to do with them. */
data class SChange(val lines: Map<String, SLine?> = emptyMap(), val action: String? = null, val at: Long = 0)

/** A row of the supplier's page. */
data class SRow(val item: SItem, val boxes: Int, val sugg: Int, val line: SLine?, val counted: Int?,
                /** this list ticks what is suggested by itself (not once it was sent) */
                val auto: Boolean = true) {
    /** The stock may be wrong and nobody counted it: the store looks at the shelf and ticks it itself (RONALDO, 2026-12-30). */
    val doubt get() = sugg > 0 && counted == null && (item.stock < 0 || SupplierOrders.still(item))
    /** Ticked before the store touches it. */
    val preset get() = auto && sugg > 0 && !doubt
    val ok get() = line?.ok ?: preset
    /** Goes in the order. */
    val inList get() = ok && boxes > 0
    /** Still to look at: neither ticked nor taken out. */
    val toLook get() = doubt && line == null
    /** Suggested, taken out by the store. */
    val removed get() = sugg > 0 && line != null && !inList
    /** put in by the store, not suggested */
    val added get() = sugg <= 0 && line != null && line.boxes > 0
    val stock get() = counted?.toDouble() ?: item.stock
    val value get() = boxes * item.price
}
data class SGroup(val title: String, val red: Boolean, val rows: List<SRow>, val hint: String = "")

enum class SState(val label: String) { NEW(""), DRAFT(""), OFFLINE("In attesa di rete"), SENT("Inviato"), NONE("Non serve niente"), WAITING("In attesa del minimo"), REFUSED("Non ordinato"), ORDERED("Ordinato") }

/** A supplier as shown on the day's page. */
data class SCard(val plan: SPlan, val state: SState, val list: SList?, val rows: List<SRow>) {
    val done get() = state != SState.NEW && state != SState.DRAFT
    val inList get() = rows.count { it.inList }
    val toLook get() = rows.filter { it.toLook }
    val toDo get() = rows.isNotEmpty()
}
data class SSection(val title: String, val cards: List<SCard>)

object SupplierOrders {
    const val MAX = 999
    /** A single line of this much is asked about once more (€42,404 must never happen again). */
    const val BIG_LINE = 1000.0
    /** Lines the server takes in one call. */
    const val CALL = 400
    private val ROME: ZoneId = ZoneId.of("Europe/Rome")
    val DAYS = listOf("Lunedì", "Martedì", "Mercoledì", "Giovedì", "Venerdì")
    const val WHY_MIN = "Per arrivare al minimo"

    // ------------------------------------------------------------ reading
    private fun ms(o: JSONObject, k: String): Long = o.optString(k).takeIf { it.isNotEmpty() && it != "null" }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)
    private fun <T> list(a: JSONArray?, f: (JSONObject) -> T): List<T> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map(f)

    private fun line(o: JSONObject) = SLine(o.optString("ean"), str(o, "name"), o.optInt("boxes"), o.optBoolean("ok", true), str(o, "reason").ifEmpty { null },
        str(o, "by").ifEmpty { null }, ms(o, "at"))

    fun parsePlans(o: JSONObject?): List<SPlan> = list(o?.optJSONArray("suppliers")) { s ->
        val m = s.optJSONObject("min")
        val a = s.optJSONArray("items") ?: JSONArray()
        SPlan(s.optString("key"), s.optString("name"), s.optInt("day", 1).coerceIn(1, 5), m?.let { SMin(it.optString("unit") == "eur", it.optDouble("value", 0.0)) }?.takeIf { it.value > 0 },
            (0 until a.length()).mapNotNull { a.optJSONArray(it) }.map { r ->
                fun d(i: Int) = r.optDouble(i, 0.0).let { if (it.isNaN()) 0.0 else it }
                SItem(r.optString(0), r.optString(1), d(2).let { if (it > 0) it else 1.0 }, d(3), r.optInt(4), d(5), d(6), d(7), d(8), if (r.isNull(9)) null else r.optInt(9), d(10), if (r.length() > 11 && !r.isNull(11)) r.optString(11) else null)
            })
    }

    /** old = what the scanner already has: its plan stays when the server says it did not change. */
    fun parse(o: JSONObject, old: SView? = null): SView {
        val at = str(o, "planAt")
        val p = o.optJSONObject("plan")
        val lists = list(o.optJSONArray("lists")) { l ->
            val f = l.optJSONObject("office")
            val ch = LinkedHashMap<String, Pair<Int, String>>()
            f?.optJSONObject("lines")?.let { c -> for (k in c.keys()) c.optJSONObject(k)?.let { ch[k] = it.optInt("boxes") to str(it, "note") } }
            SList(l.optInt("id"), l.optString("supplier"), l.optString("status"), list(l.optJSONArray("lines"), ::line), list(l.optJSONArray("sent"), ::line), ms(l, "sentAt"), str(l, "sentBy"),
                f?.let { str(it, "reason") }.orEmpty(), f?.optString("via") == "bms", f?.let { str(it, "missing") }.orEmpty(), ch, ms(l, "officeAt"))
        }
        val count = list(o.optJSONArray("toCount")) { ToCount.Item(it.optString("ean"), str(it, "name"), ms(it, "at")) }
        val keep = p == null && old != null && old.planAt == at
        return SView(at, if (keep) old!!.date else str(p ?: JSONObject(), "date"), if (keep) old!!.plans else parsePlans(p), lists, count)
    }

    // ------------------------------------------------------------ changes waiting for the Wi-Fi
    /** A change after «Invia» without Wi-Fi takes the sending back: the store presses it again. */
    fun put(c: SChange?, l: SLine?, ean: String, now: Long): SChange = SChange(c?.lines.orEmpty() + (ean to l), null, now)

    fun lineJson(ean: String, l: SLine?): JSONObject =
        if (l == null) JSONObject().put("ean", ean).put("boxes", 0).put("ok", false).put("remove", true)
        else JSONObject().put("ean", ean).put("name", l.name.take(200)).put("boxes", l.boxes).put("ok", l.ok).put("reason", l.reason ?: JSONObject.NULL)

    fun changeJson(supplier: String, c: SChange): JSONObject = JSONObject().put("supplier", supplier)
        .put("lines", JSONArray().apply { for ((e, l) in c.lines) put(lineJson(e, l)) }).apply { c.action?.let { put("action", it) } }

    /** One call of at most [CALL] lines each; what to do with the list goes with the last one. */
    fun calls(c: SChange): List<SChange> {
        val l = c.lines.entries.chunked(CALL)
        return if (l.size <= 1) listOf(c) else l.mapIndexed { i, x -> SChange(x.associate { it.key to it.value }, if (i == l.size - 1) c.action else null, c.at) }
    }

    fun save(p: Map<String, SChange>): String = JSONArray().apply { for ((s, c) in p) put(changeJson(s, c).put("at", c.at)) }.toString()
    fun load(s: String?): LinkedHashMap<String, SChange> {
        val out = LinkedHashMap<String, SChange>()
        runCatching {
            val a = JSONArray(s ?: "[]")
            for (o in (0 until a.length()).map { a.getJSONObject(it) }) {
                val ls = LinkedHashMap<String, SLine?>()
                val x = o.getJSONArray("lines")
                for (i in 0 until x.length()) x.getJSONObject(i).let { l -> ls[l.getString("ean")] = if (l.optBoolean("remove")) null else line(l) }
                out[o.getString("supplier")] = SChange(ls, str(o, "action").ifEmpty { null }, o.optLong("at"))
            }
        }
        return out
    }

    /** After [sent] arrived: what was changed meanwhile is still waiting. */
    fun rest(now: SChange?, sent: SChange): SChange? {
        now ?: return null
        val l = now.lines.filter { (e, x) -> !(e in sent.lines && sent.lines[e] == x) }
        val a = now.action?.takeIf { now.action != sent.action || now.at != sent.at }
        return if (l.isEmpty() && a == null) null else SChange(l, a, now.at)
    }

    /** The lists with this scanner's changes in them (what the store sees at once). */
    fun lines(open: SList?, c: SChange?): Map<String, SLine> {
        val m = LinkedHashMap<String, SLine>()
        for (l in open?.lines.orEmpty()) m[l.ean] = l
        for ((e, l) in c?.lines.orEmpty()) if (l == null) m.remove(e) else m[e] = l
        return m
    }

    // ------------------------------------------------------------ one supplier
    /** What to order with the pieces counted on the shelf: target − counted − on their way; not counted = the program's number. */
    fun suggest(i: SItem, counted: Int?): Int =
        if (counted == null) i.sugg else ceil((i.target - counted - i.transit) / i.pack - 1e-9).toInt().coerceIn(0, MAX)

    fun rows(p: SPlan, lines: Map<String, SLine>, counted: (String) -> Int?, auto: Boolean = true): List<SRow> = p.items.mapNotNull { i ->
        val c = counted(i.ean)
        val s = suggest(i, c)
        val l = lines[i.ean]
        if (s <= 0 && l == null) null else SRow(i, l?.boxes ?: s, s, l, c, auto)
    }.filter { it.sugg > 0 || it.line!!.boxes > 0 || it.line.ok }

    fun row(p: SPlan, ean: String, lines: Map<String, SLine>, counted: (String) -> Int?, auto: Boolean = true): SRow? = p.item(ean)?.let { i ->
        val c = counted(ean); val s = suggest(i, c); val l = lines[ean]
        SRow(i, l?.boxes ?: s, s, l, c, auto)
    }

    /**
     * The suggested items are ticked by themselves until the list is sent. Afterwards what was not in it (new suggestions of the
     * next morning) waits for the store; also after «Non serve niente», and while this week's order is made: nothing is ordered twice.
     */
    fun auto(p: SPlan, v: SView, c: SChange?, today: LocalDate): Boolean {
        if (c?.action != null) return false
        val open = v.lists.firstOrNull { it.supplier == p.key && it.status != "ordered" }
        if (open != null && open.status != "draft") return open.status in setOf("none", "refused") && !fresh(open.sentAt, p.day, today)
        return v.lists.none { it.supplier == p.key && it.status == "ordered" && fresh(it.sentAt, p.day, today) }
    }

    /** The line to keep once the store sets [n] boxes on a row; null = as the program says (or taken out of what it never suggested). */
    fun set(r: SRow, n: Int): SLine? = when {
        n <= 0 -> if (r.sugg > 0 && r.preset) SLine(r.item.ean, r.item.name, r.sugg, false, r.line?.reason) else null
        r.preset && n == r.sugg && r.line?.reason == null -> null
        else -> SLine(r.item.ean, r.item.name, minOf(n, MAX), true, r.line?.reason)
    }
    /** − / + of a row: the first + puts in what is suggested (at least one box), then one box at a time. */
    fun step(r: SRow, now: Int, d: Int): Int = if (now <= 0 && d > 0) maxOf(1, r.sugg) else (now + d).coerceIn(0, MAX)
    /** A line of [BIG_LINE] or more is asked about when it gets there, and again when it doubles. */
    fun askBig(i: SItem, before: Int, now: Int): Boolean = now > before && i.price * now >= BIG_LINE && (i.price * before < BIG_LINE || now >= before * 2)
    /** The small text under − n +: the box size, from two boxes on how many pieces they are. */
    fun under(i: SItem, n: Int): String = when {
        i.pack <= 1 -> if (n == 1) "collo" else "colli"
        n > 1 -> "$n × ${num(i.pack)} = ${String.format(java.util.Locale.ITALY, "%,d", (n * i.pack).roundToInt())} pz"
        else -> Arrivals.packText(i.pack)
    }

    /** Before sending: the items ticked by themselves are written down, the server sends only what is written. */
    fun written(rows: List<SRow>): Map<String, SLine> =
        rows.filter { it.line == null && it.inList }.associate { it.item.ean to SLine(it.item.ean, it.item.name, it.boxes, true) }

    /** In stock on paper, but nothing sold for a long time although it used to sell: maybe it is not on the shelf. */
    fun still(i: SItem): Boolean = i.stock > 0 && i.lastDays != null && i.sold90 > 0 && i.lastDays >= maxOf(14.0, ceil(3 / (i.sold90 / 90)))

    /** What may be wrong on top (the store ticks it itself), then what the store added, what is finished, what is about to finish; the best sellers first. */
    fun groups(rows: List<SRow>): List<SGroup> {
        fun kind(r: SRow) = when {
            r.added -> 2
            r.item.stock < 0 -> 0
            still(r.item) -> 1
            r.item.stock <= 0 -> 3
            else -> 4
        }
        val by = rows.sortedByDescending { it.item.sold90 }.groupBy { kind(it) }
        val first = by.keys.minOrNull()
        return listOf("Giacenza sotto zero", "Non si vende da tempo", "Aggiunti dal negozio", "Finiti", "Quasi finiti")
            .mapIndexedNotNull { k, t -> by[k]?.let { l -> SGroup(t, k == 0, l, if (k == first && l.any { it.doubt }) "Guarda lo scaffale: se serve, premi +" else "") } }
    }

    /** «Tutti»: the new items the store never sold on top, then the rest by name. */
    fun news(p: SPlan): List<SItem> = p.items.filter { it.newSince != null && it.sold90 <= 0 && it.lastDays == null }.sortedWith(compareByDescending<SItem> { it.newSince }.thenBy { it.name })
    fun since(i: SItem): String = "Novità" + (i.newSince?.takeIf { it.length == 10 }?.let { " dal ${it.substring(8, 10)}/${it.substring(5, 7)}" } ?: "")
    /** The band of a scanned new item: whose it is and since when it is in the Griglia. */
    fun newBand(s: SPlan, i: SItem): String = Orders.name(s.name) + " · novità" + (i.newSince?.takeIf { it.length == 10 }?.let { " dal ${it.substring(8, 10)}/${it.substring(5, 7)}" } ?: "")

    /** The line under a row's barcode and whether it is red. */
    fun note(r: SRow, today: LocalDate): Pair<String, Boolean> {
        val i = r.item
        val month = (i.daily * 30).let { if (it > 0 && it < 1) "<1" else "${it.roundToInt()}" }
        return if (r.removed) "Tolto" to false else noteOf(r, today, month)
    }
    /** The same line in «Più venduti», «Tutti» and the search: what the store has and sells. */
    fun stockNote(r: SRow): Pair<String, Boolean> {
        val i = r.item
        val month = (i.daily * 30).let { if (it > 0 && it < 1) "<1" else "${it.roundToInt()}" }
        return if (r.removed) "Tolto" to false else (if (i.stock < 0) "A sistema ${num(i.stock)} · vendi $month/mese" else "Hai ${num(i.stock)} · vendi $month/mese") to (i.stock < 0)
    }
    /** The numbers of such a line that stand out: from, to, true = red (the stock is 0 or below). The words stay grey. */
    fun marks(s: String): List<Triple<Int, Int, Boolean>> = if (" · " !in s) emptyList() else
        Regex("(Hai|A sistema|vendi|in arrivo)[ \u00a0](<?-?[\\d.,]+)").findAll(s).map { m ->
            val g = m.groups[2]!!.range
            Triple(g.first, g.last + 1, m.groupValues[1] == "A sistema" || m.groupValues[1] == "Hai" && m.groupValues[2] == "0")
        }.toList()
    private fun noteOf(r: SRow, today: LocalDate, month: String): Pair<String, Boolean> {
        val i = r.item
        return when {
            r.counted != null -> "Contati ${r.counted}, sistema ${num(i.stock)}" to (i.stock < 0)
            i.stock < 0 -> "A sistema ${num(i.stock)}" to true
            still(i) -> today.minusDays(i.lastDays!!.toLong()).let { "Fermo dal %02d/%02d".format(it.dayOfMonth, it.monthValue) } to false
            i.transit > 0 -> "Hai ${num(i.stock)} · in arrivo ${num(i.transit)} pz" to false
            else -> "Hai ${num(i.stock)} · vendi $month/mese" to false
        }
    }

    fun num(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.ITALY, "%.1f", v)
    /** «€1.234» */
    fun euro(v: Double): String = "€" + String.format(java.util.Locale.ITALY, "%,d", v.roundToInt())
    fun total(rows: List<SRow>, eur: Boolean = true): Double = rows.sumOf { if (eur) it.value else it.boxes.toDouble() }
    fun reached(p: SPlan, rows: List<SRow>): Boolean = p.min == null || total(rows, p.min.eur) >= p.min.value - 0.005
    /** What is missing to the minimum order («€616», «3 colli»); null = reached or no minimum. Below it nothing can be sent (RONALDO, 2026-12-30). */
    fun missing(p: SPlan, rows: List<SRow>): String? {
        val m = p.min ?: return null
        if (reached(p, rows)) return null
        val v = ceil(m.value - total(rows, m.eur) - 1e-9)
        return if (m.eur) euro(v) else num(v) + if (v == 1.0) " collo" else " colli"
    }
    fun minText(m: SMin): String = if (m.eur) euro(m.value) else num(m.value) + if (m.value == 1.0) " collo" else " colli"

    /** «In lista €591 · minimo €650» / «In lista €652 · minimo ok» and whether it is reached. */
    fun head(p: SPlan, rows: List<SRow>): Pair<String, Boolean> {
        val now = toSend(rows)
        val v = if (p.min != null && !p.min.eur) boxes(total(now, false).roundToInt()) else euro(total(now))
        val good = p.min != null && now.isNotEmpty() && reached(p, now)
        return "In lista $v" + (if (p.min == null) "" else if (good) " · minimo ok" else " · minimo ${minText(p.min)}") to good
    }
    private fun boxes(n: Int) = "$n " + if (n == 1) "collo" else "colli"
    fun articles(n: Int) = if (n == 1) "1 articolo" else "$n articoli"

    /** The line over the buttons; true = something is missing to the minimum. */
    fun foot(p: SPlan, rows: List<SRow>): Pair<String, Boolean> {
        val send = toSend(rows)
        val look = rows.count { it.toLook }
        val out = rows.count { !it.inList && !it.toLook }
        if (send.isEmpty()) return (if (look > 0) "$look da guardare" else "Hai tolto tutto") to false
        val miss = missing(p, send)
        return articles(send.size) + (when {
            miss != null -> " · mancano $miss al minimo"
            look > 0 -> " · $look da guardare"
            out > 0 -> " · $out " + if (out == 1) "tolto" else "tolti"
            else -> ""
        }) to (miss != null)
    }

    // ------------------------------------------------------------ the days
    /** The day the page opens on: today, Monday at the weekend. */
    fun dayOf(today: LocalDate): Int = today.dayOfWeek.value.let { if (it > 5) 1 else it }
    /** The date of a supplier's day in the week being ordered (at the weekend: the next one). */
    fun dateOf(day: Int, today: LocalDate): LocalDate {
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong()).let { if (today.dayOfWeek.value > 5) it.plusDays(7) else it }
        return monday.plusDays((day - 1).toLong())
    }
    /** Sent for this week's order: up to three days before or after the supplier's day. */
    private fun fresh(at: Long, day: Int, today: LocalDate): Boolean =
        at > 0 && abs(ChronoUnit.DAYS.between(Instant.ofEpochMilli(at).atZone(ROME).toLocalDate(), dateOf(day, today))) <= 3

    fun card(p: SPlan, v: SView, pending: Map<String, SChange>, counted: (String) -> Int?, today: LocalDate): SCard {
        val open = v.lists.firstOrNull { it.supplier == p.key && it.status != "ordered" }
        val c = pending[p.key]
        val lines = lines(open, c)
        val rows = rows(p, lines, counted, auto(p, v, c, today))
        val last = v.lists.filter { it.supplier == p.key && it.status == "ordered" }.maxByOrNull { it.sentAt }
        return when {
            c?.action != null -> SCard(p, if (c.action == "none") SState.NONE else SState.OFFLINE, open, rows)
            open?.status == "sent" -> SCard(p, SState.SENT, open, rows)
            open?.status == "waiting" -> SCard(p, SState.WAITING, open, rows)
            open?.status == "none" && fresh(open.sentAt, p.day, today) && toSend(rows).isEmpty() -> SCard(p, SState.NONE, open, rows)
            open?.status == "refused" && fresh(open.sentAt, p.day, today) -> SCard(p, SState.REFUSED, open, rows)
            last != null && fresh(last.sentAt, p.day, today) && lines.isEmpty() -> SCard(p, SState.ORDERED, last, rows)
            else -> SCard(p, if (lines.isEmpty()) SState.NEW else SState.DRAFT, open, rows)
        }
    }

    fun cards(v: SView, pending: Map<String, SChange>, counted: (String) -> Int?, today: LocalDate): List<SCard> =
        v.plans.map { card(it, v, pending, counted, today) }

    /** The page of a day (0 = every day). What was not sent on the days before stays on top of today's page: no deadline. */
    fun sections(all: List<SCard>, day: Int, today: LocalDate): List<SSection> {
        val now = dayOf(today)
        val mine = all.filter { day == 0 || it.plan.day == day }
        val left = if (day == now) all.filter { it.plan.day < now && !it.done && it.toDo } else emptyList()
        val money = compareByDescending<SCard> { total(toSend(it.rows)) }
        fun by(l: List<SCard>) = if (day == 0) l.sortedWith(compareBy<SCard> { it.plan.day }.then(money)) else l.sortedWith(money)
        return (left.groupBy { it.plan.day }.toSortedMap().map { (d, l) -> SSection("Rimasti da ${DAYS[d - 1].lowercase()}", by(l)) } +
            SSection("Da ordinare", by(mine.filter { !it.done && it.toDo })) + SSection("Inviati", by(mine.filter { it.done })) +
            SSection("Gli altri", mine.filter { !it.done && !it.toDo }.sortedWith(compareBy({ if (day == 0) it.plan.day else 0 }, { it.plan.name })))).filter { it.cards.isNotEmpty() }
    }

    /** Suppliers still to do today (with what is left from the days before): the number on Oggi. */
    fun toDo(all: List<SCard>, today: LocalDate): Int = dayOf(today).let { d -> all.count { it.plan.day <= d && !it.done && it.toDo } }

    fun find(all: List<SCard>, q: String): List<SCard> {
        val k = Dock.norm(q).replace(" ", "")
        return all.filter { Dock.norm(it.plan.name).replace(" ", "").contains(k) }.sortedBy { it.plan.name }
    }

    fun items(p: SPlan, q: String): List<SItem> {
        val t = q.trim()
        if (t.isEmpty()) return p.items
        val words = Dock.norm(t).split(' ')
        return if (t.all { it.isDigit() }) p.items.filter { it.ean.contains(t.trimStart('0')) } else p.items.filter { i -> Dock.norm(i.name).let { n -> words.all { w -> n.contains(w) } } }
    }

    /** What would be sent now, and whether it is not what the office has. */
    fun toSend(rows: List<SRow>): List<SRow> = rows.filter { it.inList }
    fun changed(rows: List<SRow>, sent: List<SLine>): Boolean =
        toSend(rows).associate { it.item.ean to it.boxes } != sent.filter { it.boxes > 0 }.associate { it.ean to it.boxes }
}

/** «Da contare» on the store's scanners: base = the list the server gave last; both sides' additions and removals are kept. */
object CountSync {
    fun added(base: Collection<String>, now: Collection<String>) = now.filter { it !in base }
    fun removed(base: Collection<String>, now: Collection<String>) = base.filter { it !in now }
    /** The server's answer with what this scanner changed while it was being asked. */
    fun merge(server: List<ToCount.Item>, sent: Collection<String>, now: List<ToCount.Item>): List<ToCount.Item> {
        val here = now.map { it.ean }
        val gone = removed(sent, here).toSet()
        return server.filter { it.ean !in gone } + now.filter { n -> n.ean !in sent && server.none { it.ean == n.ean } }
    }
}
