package it.casate.scanner

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The catalog published by the purchasing program (CASA&TE 采购系统) and what a scan means for the store.
 * Pure Kotlin (no Android classes) so it can be unit-tested.
 */
data class Item(
    val ean: String,
    val name: String,
    /** 0 = not in the DETERSIVO Griglia, 1 = in the Griglia, 2 = Griglia, discontinued */
    val griglia: Int,
    /** Wholesalers that list it this week (names). */
    val wholesalers: List<String>,
    val substituteEan: String,
    val substituteName: String,
    /** Direct supplier (SCHEDA) that sells it, or "". */
    val direct: String,
    /** Pieces per box (Griglia / wholesaler list), cheapest wholesaler piece price this week and who. */
    val pack: Double? = null,
    val bestPrice: Double? = null,
    val bestSource: String = "",
    /** The company's category, «CAPELLI|SHAMPOO» (2027-01-02); "" = none / not published yet. */
    val cat: String = "",
)

/** This store's numbers for an item (from the purchasing program; any of them may be missing). */
data class StoreInfo(
    val stock: Double? = null,
    val sold30: Double? = null,
    val transitBoxes: Double? = null,
    val suggestBoxes: Int? = null,
    val cost: Double? = null,
    val price: Double? = null,
    val promoPrice: Double? = null,
    val promoEnd: String = "",
    val pack: Double? = null,
    /** Days since the last sale (null = unknown / no sale this year). */
    val lastSaleDays: Int? = null,
    /** The purchasing program thinks the stock may not be real (it should sell, but nothing sold for a long time). */
    val suspect: Boolean = false,
    /** Deliveries of the last 12 months, newest first (only from 08/01/2025: older records are wrong). */
    val arrivals: List<Arrival> = emptyList(),
    /** Pieces sold each month, oldest → this month (12 values; null = nothing sold or not published). */
    val months: List<Double>? = null,
    /** Stock in the other stores (name, pieces); empty = none of them has it. */
    val others: List<Pair<String, Double>> = emptyList(),
    /** This item in the next VOLANTINO (null = not in it / no VOLANTINO published). */
    val vol: VolItem? = null,
    /** Pieces sold in the last 60 / 90 days (null = not published yet: estimated from [months]). */
    val sold60: Double? = null,
    val sold90: Double? = null,
    /** The same 12 months one year earlier (pairs with [months]; null = nothing sold then / not published). */
    val prev: List<Double>? = null,
    /**
     * Pieces sold each week (Monday–Sunday), oldest → the week starting [weeksFrom] (the publishing day's week, not
     * finished); only DETERSIVO items, ordered once a week (2026-12-12); null = not published / not a weekly item.
     */
    val weeks: List<Double>? = null,
    /** Monday (yyyy-mm-dd) of the last value of [weeks]. */
    val weeksFrom: String = "",
    /**
     * Every item (2026-12-12, the chart month → week → day): pieces sold each week, oldest → the week starting
     * [salesFrom] (53 weeks: every week of the 12 months), and each day from the Monday 12 weeks before [salesFrom] to
     * the publishing day ([salesDays], up to 91). null = not published (older office program).
     */
    val salesWeeks: List<Double>? = null,
    val salesDays: List<Double>? = null,
    /** The orders on their way (2027-01-01); empty = none, or an older office program ([transitBoxes] still says how many boxes). */
    val coming: List<Coming> = emptyList(),
    val salesFrom: String = "",
) {
    /**
     * [weeks] moved so the last one is [today]'s week (data a week or two old: the newest weeks count 0), with the Monday
     * of each week; null = no weekly data / data too old.
     */
    fun weeksNow(today: java.time.LocalDate = java.time.LocalDate.now()): Pair<List<Double>, List<java.time.LocalDate>>? {
        val w = weeks?.takeIf { it.isNotEmpty() } ?: return null
        val from = runCatching { java.time.LocalDate.parse(weeksFrom) }.getOrNull() ?: return null
        val monday = today.with(java.time.DayOfWeek.MONDAY)
        val gap = java.time.temporal.ChronoUnit.WEEKS.between(from, monday).toInt()
        if (gap < 0 || gap > 2) return null
        val all = (w + List(gap) { 0.0 }).takeLast(w.size)
        return all to all.indices.map { monday.minusWeeks((all.size - 1 - it).toLong()) }
    }

    /**
     * Pieces sold in the last [days] (30, 60 or 90) and whether it is only an estimate («circa»): before the office
     * publishes the 60 / 90 days, they are taken from the monthly sales (this month so far + whole earlier months +
     * the needed part of the oldest one).
     */
    fun sold(days: Int, today: java.time.LocalDate = java.time.LocalDate.now()): Pair<Double?, Boolean> {
        val exact = when (days) { 60 -> sold60; 90 -> sold90; else -> return sold30 to false }
        if (exact != null) return exact to false
        val m = months?.takeIf { it.size == 12 } ?: return null to false
        var left = days.toDouble()
        var sum = 0.0
        var d = today
        for (k in 11 downTo 0) {
            val inMonth = if (k == 11) today.dayOfMonth.toDouble() else d.lengthOfMonth().toDouble()
            val take = minOf(left, inMonth)
            sum += m[k] * take / inMonth
            left -= take
            if (left <= 0) break
            d = d.withDayOfMonth(1).minusDays(1)
        }
        val s = sold30
        return (if (s != null) maxOf(sum, s) else sum) to true
    }

    /** Days the stock lasts at the last 30 days' sales (null = no sales). */
    fun coverDays(extraPieces: Double = 0.0): Int? {
        val s = sold30 ?: return null
        if (s <= 0) return null
        return (((stock ?: 0.0).coerceAtLeast(0.0) + extraPieces) / (s / 30.0)).roundToInt()
    }
}

/** One delivery: day (yyyymmdd), pieces, from a supplier or moved from another store / the BMS warehouse. */
/** An order on its way with this item, as the office published it: ordered on, supplier, boxes (null for a transfer: [pcs]), the day, booked. */
data class Coming(val ordered: String?, val from: String, val boxes: Double?, val pcs: Double?, val day: String?, val booked: Boolean)

data class Arrival(val day: Int, val qty: Double, val transfer: Boolean, val from: String, val soldSince: Double? = null) {
    val dayText get() = "%02d/%02d/%02d".format(day % 100, day / 100 % 100, day / 10000 % 100)
}

/**
 * An item of the next VOLANTINO for this store: offer price, pieces it should sell in the whole promotion
 * (from the past promotions; `basis` 0 = it was in past VOLANTINO, 1 = estimate from the normal sales, 2 = no sales),
 * the last promotion it was in and how many it sold there, and whether the office's checks flagged it.
 */
data class VolItem(val price: Double?, val expected: Double, val basis: Int, val lastName: String, val lastSold: Int?, val warn: Boolean,
                   /** the shop department (reparto: «BUCATO», «CAPELLI»…), "" = not published / unknown */
                   val cat: String = "")

/** The VOLANTINO the office published with the catalog (dates yyyy-mm-dd). */
data class VolantinoInfo(val name: String, val start: String, val end: String, val days: Int, val items: Int)

enum class Kind {
    /** In Griglia, a wholesaler has it this week. */
    ORDER,
    /** Replaced: order the substitute instead. */
    SUBSTITUTE,
    /** In Griglia but no wholesaler has it this week. */
    NOT_AVAILABLE,
    /** Not in Griglia (or taken out), a direct supplier sells it and a wholesaler has it: only for emergencies. */
    URGENT_ONLY,
    /** Not in Griglia, no wholesaler: only from the direct supplier. */
    DIRECT_ONLY,
    /**
     * Fuori assortimento (2026-12-17): not in the DETERSIVO Griglia (or taken out of it), no direct supplier (SCHEDA) and
     * no substitute: an item the company dropped. Never ordered from the list (even if a wholesaler still has it): sell
     * what is left and take the shelf label away, or ask the office to take it back. The office also publishes the old
     * DETERSIVO items the stores still have / bought this year (before: «Sconosciuto» with no numbers).
     */
    OUT,
    /** Not in the catalog at all. */
    UNKNOWN,
}

data class Verdict(val kind: Kind, val item: Item?, val substitute: Item?)

/** The system's suggestion: boxes (null = cannot say), whether it is the app's own estimate, and why in one line. */
data class Advice(val boxes: Int?, val estimated: Boolean, val reason: String)

class Catalog(
    val id: Int,
    val week: String,
    val publishedAt: String,
    private val items: Map<String, Item>,
    private val store: Map<String, StoreInfo> = emptyMap(),
    val imageUrl: String = "",
    /** Backup photo address when the main one is missing; null = not sent (older program: default), "" = off. */
    val imageBackupUrl: String? = null,
    /** Days the advice covers (data day → next delivery after the deadline), from the purchasing program. */
    val horizon: Int = 14,
    /** Day the store numbers are from (yyyy-mm-dd), "" = unknown. */
    val dataDate: String = "",
    /** The next VOLANTINO, if the office published one with this catalog. */
    val volantino: VolantinoInfo? = null,
    /** Sentences the stores write most to the office (quick phrases of «Chiedi all'ufficio»). */
    val phrases: List<String> = emptyList(),
    /**
     * Other barcodes of Griglia items (the one printed on the pack is often not the main one in the database) → main
     * barcode (2026-12-19). Scanning one shows the Griglia item; the list is written with the main barcode.
     */
    private val alt: Map<String, String> = emptyMap(),
) {
    init { Companion.horizon = horizon.coerceIn(7, 28) }
    val size get() = items.size
    /** The wholesalers and the direct suppliers of the head office and of the stores, as this catalog writes them. */
    val supplierNames: List<String> by lazy { items.values.flatMapTo(HashSet()) { it.wholesalers + it.direct }.filter { it.isNotEmpty() }.sorted() }
    val hasStoreData get() = store.isNotEmpty()

    fun find(scan: String): Item? {
        val ks = keys(scan)
        for (k in ks) items[k]?.let { return it }
        for (k in ks) alt[k]?.let { m -> items[m] }?.let { return it }
        return null
    }

    fun info(ean: String): StoreInfo? {
        for (k in keys(ean)) store[k]?.let { return it }
        return null
    }

    fun judge(scan: String): Verdict = judgeItem(find(scan)) { find(it) }

    /** Items of the VOLANTINO with this store's numbers (ean, info). */
    fun volantinoItems(): List<Pair<String, StoreInfo>> = store.entries.filter { it.value.vol != null }.map { it.key to it.value }

    /** Items whose name has all the words (or whose barcode contains the digits): Griglia first. */
    fun search(q: String, limit: Int = 30): List<Item> {
        val t = q.trim()
        if (t.isEmpty()) return emptyList()
        val digits = t.all { it.isDigit() }
        val words = t.uppercase().split(' ').filter { it.isNotBlank() }
        val key = t.trimStart('0')
        val out = items.values.filter { if (digits) it.ean.contains(key) else it.name.uppercase().let { n -> words.all { w -> n.contains(w) } } }
        return out.sortedWith(compareBy<Item>({ if (it.griglia == 1) 0 else if (it.griglia == 2) 1 else 2 }, { it.name })).take(limit)
    }

    companion object {
        /** Ways the same barcode may be written: as scanned, without leading zeros (how the catalog stores it). */
        fun keys(scan: String): List<String> {
            val digits = scan.trim().filter { it.isDigit() }
            if (digits.isEmpty()) return emptyList()
            val noZeros = digits.trimStart('0')
            return listOf(noZeros, digits).filter { it.isNotEmpty() }.distinct()
        }

        fun judgeItem(item: Item?, lookup: (String) -> Item? = { null }): Verdict {
            if (item == null) return Verdict(Kind.UNKNOWN, null, null)
            val sub = if (item.substituteEan.isNotEmpty() && item.griglia != 0)
                lookup(item.substituteEan) ?: Item(item.substituteEan, item.substituteName, 1, emptyList(), "", "", "")
            else null
            return when {
                item.griglia == 1 && item.wholesalers.isNotEmpty() -> Verdict(Kind.ORDER, item, null)
                sub != null -> Verdict(Kind.SUBSTITUTE, item, sub)
                item.griglia == 1 -> Verdict(Kind.NOT_AVAILABLE, item, null)
                item.direct.isEmpty() -> Verdict(Kind.OUT, item, null)
                item.wholesalers.isNotEmpty() -> Verdict(Kind.URGENT_ONLY, item, null)
                else -> Verdict(Kind.DIRECT_ONLY, item, null)
            }
        }

        /** Boxes to start with: what is already in the list, else the suggestion, else 1. */
        fun startBoxes(inList: Int?, info: StoreInfo?, pack: Double? = null): Int {
            if (inList != null && inList > 0) return inList
            val a = advise(info, pack).boxes ?: 0
            return if (a > 0) a else 1
        }

        /**
         * What the system suggests for this store (always something to show the person ordering):
         * the purchasing program's number when it computed one (Griglia items and substitutes), else an
         * estimate from the last 30 days (one month of sales − stock − what is coming), else nothing.
         */
        /** Days the estimate covers (set by the last catalog loaded; see the purchasing program's store_advice). */
        @Volatile var horizon: Int = 14

        fun advise(info: StoreInfo?, pack: Double?): Advice {
            info ?: return Advice(null, false, "Dati del negozio non ancora pubblicati")
            val pk = (info.pack ?: pack)?.takeIf { it > 0 }
            val transit = info.transitBoxes ?: 0.0
            val transitPcs = transit * (pk ?: 0.0)
            val stock = (info.stock ?: 0.0).coerceAtLeast(0.0)
            val sold = info.sold30 ?: 0.0
            val cover = info.coverDays(transitPcs)
            val sys = info.suggestBoxes
            val boxes: Int?
            val estimated: Boolean
            if (sys != null) {
                boxes = sys.coerceAtLeast(0); estimated = false
            } else if (pk != null && sold > 0) {
                // until the next delivery (weekly order), not a whole month
                boxes = ceil((sold / 30.0 * horizon - stock - transitPcs) / pk - 1e-9).toInt().coerceAtLeast(0); estimated = true
            } else if (sold <= 0 && stock > 0) {
                boxes = 0; estimated = true
            } else return Advice(null, false, if (pk == null) "Senza pezzi per collo: decidi tu" else "Nessuna vendita negli ultimi 30 giorni")
            val reason = when {
                boxes > 0 && stock <= 0 -> "Scaffale vuoto · vendi ${fmt(sold)} pz al mese"
                boxes > 0 && cover != null -> "Ti bastano ${cover} giorni · vendi ${fmt(sold)} pz al mese"
                boxes > 0 -> "Vendi ${fmt(sold)} pz al mese"
                transit > 0 && cover != null -> "${fmt(transit)} ${if (transit == 1.0) "collo" else "colli"} già in arrivo: bastano ${months(cover)}"
                transit > 0 -> "${fmt(transit)} ${if (transit == 1.0) "collo" else "colli"} già in arrivo"
                cover != null -> "Hai ${fmt(stock)} pz: bastano ${months(cover)}"
                else -> "Hai ${fmt(stock)} pz e non si vende da 30 giorni"
            }
            return Advice(boxes, estimated, reason)
        }

        private fun fmt(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.ITALY, "%.1f", v)

        /** After ordering `boxes`, how many days the stock lasts (null = unknown). */
        fun coverAfter(info: StoreInfo?, boxes: Int): Int? {
            info ?: return null
            val pack = info.pack ?: return info.coverDays()
            val transit = (info.transitBoxes ?: 0.0) * pack
            return info.coverDays(boxes * pack + transit)
        }

        /** Already well stocked: what is in the shop (and coming) lasts more than `days` without this order. */
        fun overstocked(info: StoreInfo?, days: Int = 90): Boolean {
            info ?: return false
            val transit = (info.transitBoxes ?: 0.0) * (info.pack ?: 0.0)
            val c = info.coverDays(transit) ?: return (info.stock ?: 0.0) > 0 && (info.sold30 ?: -1.0) == 0.0
            return c > days
        }

        fun months(days: Int): String = when {
            days < 45 -> "$days giorni"
            else -> "${ceil(days / 30.0).toInt()} mesi"
        }
    }
}

/** A read-only List<Double> over a DoubleArray: same use as a normal list, a third of the memory (see Api.doubles). */
class DoubleList(private val a: DoubleArray) : AbstractList<Double>(), RandomAccess {
    override val size: Int get() = a.size
    override fun get(index: Int): Double = a[index]
}
