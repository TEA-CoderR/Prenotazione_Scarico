package it.casate.scanner

import java.text.Normalizer
import java.time.LocalDate

/**
 * «Prenota scarico» and «Merce arrivata» made quick (2026-12-20, the user: «预约卸货和确认收货一定要非常简单快捷 …
 * BOLLA 必须扫描一遍，要能识别出清晰的文字，不合格就必须重拍»). The logic without the screens (DockScreen.kt):
 *
 *   · who is on the phone: the open orders grouped by supplier, found by a few letters or the order number;
 *   · when: the next working days with their mornings and afternoons, no month calendar to open first;
 *   · the delivery note: what the on-device text recognition read, whether it is readable, why not, and what it says
 *     (DDT number, date, the supplier's name).
 *
 * SAN FILIPPO (3) and BMS (0) share one dock: store 3 sees and handles the BMS orders too (the platform sends them).
 */

/** The open orders of one supplier (one phone call / one truck). */
data class DockGroup(val supplier: String, val orders: List<AOrder>) {
    val toBook get() = orders.count { it.booking == null }
    val boxes get() = orders.sumOf { it.boxes }
    /** The booking all of them share (one truck), if any. */
    val booking get() = orders.mapNotNull { it.booking }.firstOrNull()
}

/** A line of the supplier drop-down: a supplier with its open orders, or (group null) one without. */
data class DockPick(val name: String, val group: DockGroup?)

/** One line of the bolla as the text recognition gives it: the text and its box on the photo. */
data class OcrLine(val text: String, val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

/** How the photo looks: mean brightness (0..255), part of the pixels burnt white (glare), sharpness (Laplacian variance). */
data class PhotoLook(val brightness: Double, val glare: Double, val sharpness: Double)

/** What the scanner found on a photo of the delivery note. */
data class BollaRead(
    val readable: Boolean,
    /** Why not (Italian, for the store), the most likely first. Empty when readable. */
    val reasons: List<String>,
    /** Lines with real words, all the letters and digits read. */
    val lines: Int,
    val chars: Int,
    val ddtNo: String?,
    val ddtDate: String?,
    /** The supplier's name is on it (null = nothing to compare). */
    val supplierMatch: Boolean?,
    /** «fattura» when the note is an invoice, else «ddt». */
    val docType: String,
    val text: String,
)

object Dock {
    /** At least this many lines with words on page 1 (a DDT has the sender, the receiver, the items…); later pages fewer. */
    const val MIN_LINES = 8
    const val MIN_LINES_NEXT = 4
    const val MIN_CHARS = 120
    /** After this many photos that cannot be read the page says to register the delivery on the site (user 2026-12-21: no «Bolla rovinata»). */
    const val TRIES_FOR_SITE = 3
    const val MAX_PAGES = 3
    /** How many working days the booking page lists before «Altra data». */
    const val QUICK_DAYS = 10

    // ------------------------------------------------------------ who is on the phone
    fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").uppercase()
        .replace(Regex("[^A-Z0-9]+"), " ").trim()

    /** Open orders by supplier: to book first, then the soonest expected. */
    fun groups(open: List<AOrder>): List<DockGroup> =
        open.filter { it.isOpen }.groupBy { norm(it.supplier) }.values
            .map { os -> DockGroup(os.first().supplier, os.sortedWith(compareBy({ it.entityCode != os.first().entityCode }, { it.id }))) }
            .sortedWith(compareBy<DockGroup>({ it.toBook == 0 }, { it.orders.minOf { o -> o.expected ?: "9999" } }, { it.supplier }))

    /**
     * One line per open order (2026-12-26: «把几个订单都放一块去选择预约时间这个设计太sb了，很容易选错！»): a booking is
     * always for one order; the same order as [groups].
     */
    fun singles(open: List<AOrder>): List<DockGroup> = groups(open).flatMap { g -> g.orders.map { DockGroup(g.supplier, listOf(it)) } }

    /**
     * The groups matching what the cashier typed: a name that starts with it first, then a word that starts with it,
     * then anywhere in the name or in an order number. Empty query = all.
     */
    fun find(groups: List<DockGroup>, q: String): List<DockGroup> {
        val k = norm(q)
        if (k.isEmpty()) return groups
        val squash = k.replace(" ", "")
        fun rank(g: DockGroup): Int {
            val n = norm(g.supplier)
            return when {
                n.startsWith(k) || n.replace(" ", "").startsWith(squash) -> 0
                n.split(' ').any { it.startsWith(k) } -> 1
                n.contains(k) || n.replace(" ", "").contains(squash) -> 2
                g.orders.any { o -> o.orderNo?.let { norm(it).replace(" ", "").contains(squash) } == true } -> 3
                else -> 9
            }
        }
        return groups.map { it to rank(it) }.filter { it.second < 9 }.sortedBy { it.second }.map { it.first }
    }

    /** Suppliers known to the platform without an open order here that match (to book without an order). */
    fun otherSuppliers(all: List<String>, groups: List<DockGroup>, q: String, max: Int = 6): List<String> {
        if (norm(q).length < 2) return emptyList()
        val have = groups.map { norm(it.supplier) }.toSet()
        return suggest(all.filter { norm(it) !in have }, q, max)
    }

    /**
     * Names to offer while someone types (2026-12-21: «SAI» → SAIS…, «RONA» → RONALDO…): a name that starts with
     * the letters first, then a word inside that starts with them, then the letters anywhere (spaces, dots and
     * accents do not count). Empty query = the first [max] names as they are.
     */
    fun suggest(all: List<String>, q: String, max: Int = 6): List<String> {
        val k = norm(q)
        if (k.isEmpty()) return all.distinctBy { norm(it) }.take(max)
        val squash = k.replace(" ", "")
        fun rank(n0: String): Int {
            val n = norm(n0)
            return when {
                n.startsWith(k) || n.replace(" ", "").startsWith(squash) -> 0
                n.split(' ').any { it.startsWith(k) } -> 1
                n.contains(k) || n.replace(" ", "").contains(squash) -> 2
                else -> 9
            }
        }
        return all.distinctBy { norm(it) }.map { it to rank(it) }.filter { it.second < 9 }
            .sortedWith(compareBy({ it.second }, { it.first.length }, { it.first })).take(max).map { it.first }
    }

    /** The typed text is exactly one of the names (case and spaces do not count): no list needed under the field. */
    fun isExact(all: List<String>, q: String): Boolean = norm(q).let { k -> k.isNotEmpty() && all.any { norm(it) == k } }

    /** The positions of the typed letters in a name (to mark them), or null. */
    fun hit(name: String, q: String): IntRange? {
        val k = q.trim()
        if (k.isEmpty()) return null
        val i = name.indexOf(k, ignoreCase = true)
        return if (i < 0) null else i until i + k.length
    }

    // ------------------------------------------------------------ when
    /**
     * The drop-down under «Fornitore» (2026-12-26): the suppliers with open orders that fit first (nothing typed: all of
     * them, to book first), then the other suppliers of the full list. `group` null = no open order.
     */
    fun picks(groups: List<DockGroup>, all: List<String>, q: String, max: Int = 8): List<DockPick> {
        val own = find(groups, q).take(max).map { DockPick(it.supplier, it) }
        return own + otherSuppliers(all, groups, q, max - own.size).map { DockPick(it, null) }
    }

    /** Free places and capacity of a day (older half-day data: summed); null = closed. */
    fun places(d: CalDay?): Pair<Int, Int>? = d?.slots?.takeIf { it.isNotEmpty() }?.let { s -> s.sumOf { it.free } to s.sumOf { it.capacity } }

    /** «dalle 9:00 alle 18:00» */
    fun sayHours(time: String, end: String): String = "dalle " + time.removePrefix("0") + " alle " + end.removePrefix("0")

    /** The next [n] days with a half day open (weekends and holidays are left out). */
    fun quickDays(days: List<CalDay>, n: Int = QUICK_DAYS): List<CalDay> = days.filter { it.slots.isNotEmpty() }.take(n)

    /** «lunedì 22 dicembre» with a capital letter, for the page to read out to the supplier. */
    fun sayDay(iso: String): String = Arrivals.longDay(iso).replaceFirstChar { it.uppercase() }

    /** «Mattina · 9:00 – 13:00» */
    fun sayHalf(slot: String?, time: String, end: String): String =
        (Arrivals.HALF[slot] ?: "") + " · " + time.removePrefix("0") + " – " + end.removePrefix("0")

    // ------------------------------------------------------------ the delivery note
    private val WORD = Regex("[A-Za-zÀ-ÿ0-9]{3,}")
    private val KEYS = listOf("DDT", "D D T", "DOCUMENTO", "TRASPORTO", "BOLLA", "FATTURA", "DESTINATARIO", "DESTINAZIONE", "CAUSALE",
        "COLLI", "VETTORE", "MITTENTE", "PARTITA IVA", "P IVA", "PIVA", "CODICE FISCALE", "QUANTITA", "DESCRIZIONE", "ARTICOLO", "IMPORTO", "SPETT")
    private val DATE = Regex("(?<!\\d)(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{4}|\\d{2})(?!\\d)")
    private val DOC_KEY = Regex("(D\\s?\\.?\\s?D\\s?\\.?\\s?T|DOCUMENTO DI TRASPORTO|DOC\\.? TRASPORTO|BOLLA|FATTURA( ACCOMPAGNATORIA)?|DOCUMENTO|DOC\\.?)", RegexOption.IGNORE_CASE)
    private val NUM_KEY = Regex("\\b(N\\s?[°º.:]|N\\b|NR\\.?|NUM(ERO)?\\.?|NO\\.)", RegexOption.IGNORE_CASE)
    private val NUM = Regex("(?<![A-Za-z0-9])([A-Z]{0,3}[-/ ]?\\d{2,9}(?:[-/][A-Z0-9]{1,6})?)(?![0-9])")
    private val CORP = setOf("SPA", "S", "P", "A", "SRL", "SNC", "SAS", "SRLS", "DI", "E", "C", "DEL", "DELLA", "THE", "AND", "CO", "COMPANY", "GROUP", "ITALIA", "ITALY", "INDUSTRIA", "INDUSTRIE")

    fun isWordLine(s: String) = WORD.findAll(s).count() >= 2 || Regex("\\d{4,}").containsMatchIn(s) && WORD.containsMatchIn(s.replace(Regex("\\d"), ""))

    /**
     * Reads the recognised lines of a photo. Readable = enough lines with words ([MIN_LINES] on page 1, [MIN_LINES_NEXT]
     * after), enough characters, and it looks like a delivery note or an invoice (page 1). When not readable, the
     * reasons say what to do (the look of the photo explains a blur, a dark or burnt picture, a note too far).
     */
    fun read(lines: List<OcrLine>, supplier: String, look: PhotoLook? = null, width: Int = 0, height: Int = 0, page: Int = 1,
             today: LocalDate = LocalDate.now()): BollaRead {
        val good = lines.filter { isWordLine(it.text) }
        val chars = good.sumOf { l -> l.text.count { it.isLetterOrDigit() } }
        val all = lines.joinToString("\n") { it.text.trim() }.trim()
        val up = norm(all)
        val keys = KEYS.count { k -> Regex("(^| )" + Regex.escape(k) + "( |$)").containsMatchIn(up) }
        val minLines = if (page <= 1) MIN_LINES else MIN_LINES_NEXT
        val looksLike = page > 1 || keys >= 1
        val readable = good.size >= minLines && chars >= (if (page <= 1) MIN_CHARS else MIN_CHARS / 2) && looksLike

        val reasons = mutableListOf<String>()
        if (!readable) {
            if (look != null && look.brightness < 70) reasons += "Foto troppo scura: accendi il flash o vai dove c'è più luce"
            if (look != null && look.glare > 0.08) reasons += "Riflesso sulla carta: inclina un po' la bolla o spegni il flash"
            if (look != null && look.sharpness < 40 && look.brightness >= 70) reasons += "Foto mossa o sfocata: tieni lo scanner fermo"
            val area = if (width > 0 && height > 0 && good.isNotEmpty()) {
                val l = good.minOf { it.left }; val t = good.minOf { it.top }; val r = good.maxOf { it.right }; val b = good.maxOf { it.bottom }
                (r - l).toDouble() * (b - t) / (width.toDouble() * height)
            } else 1.0
            if (good.isNotEmpty() && area < 0.15) reasons += "La bolla è troppo piccola nella foto: avvicinati"
            if (good.size < minLines) reasons += "Si leggono solo ${good.size} " + (if (good.size == 1) "riga" else "righe") + " (servono almeno $minLines)"
            else if (!looksLike) reasons += "Non sembra una bolla (DDT o fattura): fotografa il documento del fornitore"
            else reasons += "Si legge poco testo: avvicinati e tieni fermo"
        }
        return BollaRead(readable, reasons.distinct(), good.size, chars, if (readable || good.size > 2) ddtNumber(lines) else null,
            ddtDate(lines, today), supplierOn(supplier, up), if (Regex("\\bFATTURA\\b").containsMatchIn(up) && !Regex("\\bD ?D ?T\\b|TRASPORTO").containsMatchIn(up)) "fattura" else "ddt",
            all.take(8000))
    }

    /** The document number: after «DDT / Documento di trasporto / Bolla / Fattura» and «N.», on the same line or the next. */
    fun ddtNumber(lines: List<OcrLine>): String? {
        val ts = lines.map { it.text.trim() }
        fun pick(s: String): String? {
            for (m in NUM.findAll(s.uppercase())) {
                val v = m.groupValues[1].trim()
                val digits = v.count { it.isDigit() }
                if (digits < 2 || digits == 11) continue                        // 11 digits = a partita IVA
                if (DATE.matches(v) || Regex("\\d{1,2}[/.\\-]\\d{1,2}").matches(v)) continue
                val after = s.uppercase().substring(m.range.last + 1).trimStart()
                if (Regex("^[/.\\-]\\d").containsMatchIn(after)) continue        // the start of a date
                return v.replace(' ', '-').trim('-', '/')
            }
            return null
        }
        for ((i, s) in ts.withIndex()) {
            val d = DOC_KEY.find(s) ?: continue
            val rest = s.substring(d.range.last + 1)
            val n = NUM_KEY.find(rest)
            val tail = if (n != null) rest.substring(n.range.last + 1) else rest
            pick(DATE.replace(tail, " "))?.let { return it }
            // «DDT» alone on a line, the number under it
            if (i + 1 < ts.size) {
                val next = ts[i + 1]
                val nn = NUM_KEY.find(next)
                pick(DATE.replace(if (nn != null) next.substring(nn.range.last + 1) else next, " "))?.let { if (next.length <= 30 || nn != null) return it }
            }
        }
        // «N. 4471 del 19/12/2026» without the word DDT on the line
        for (s in ts) {
            val n = NUM_KEY.find(s) ?: continue
            if (!Regex("\\bDEL\\b|\\bDATA\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)) continue
            pick(DATE.replace(s.substring(n.range.last + 1), " "))?.let { return it }
        }
        return null
    }

    /** The first real date (dd/mm/yyyy), the one next to the document number first; «19/12/2026». */
    fun ddtDate(lines: List<OcrLine>, today: LocalDate = LocalDate.now()): String? {
        fun ok(m: MatchResult): String? {
            val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt()
            var y = m.groupValues[3].toInt(); if (y < 100) y += 2000
            val date = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return null
            if (date.isAfter(today.plusDays(7)) || date.isBefore(today.minusDays(400))) return null
            return "%02d/%02d/%04d".format(d, mo, y)
        }
        val ts = lines.map { it.text }
        val first = ts.filter { DOC_KEY.containsMatchIn(it) || Regex("\\bDEL\\b|\\bDATA\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) } + ts
        for (s in first) for (m in DATE.findAll(s)) ok(m)?.let { return it }
        return null
    }

    /**
     * Whether the supplier's name is on the note: a word of the name (4+ letters, not «S.P.A.», «SRL»…) found as a word,
     * or with one letter read wrong. null = the name has no such word.
     */
    fun supplierOn(supplier: String, upText: String): Boolean? {
        val words = norm(supplier).split(' ').filter { it.length >= 4 && it !in CORP && !it.all { c -> c.isDigit() } }
        if (words.isEmpty()) return null
        val seen = upText.split(' ').filter { it.length >= 3 }.toSet()
        val squash = upText.replace(" ", "")
        return words.any { w -> w in seen || (w.length >= 6 && squash.contains(w)) || (w.length >= 5 && seen.any { s -> kotlin.math.abs(s.length - w.length) <= 1 && edits(s, w) <= 1 }) }
    }

    private fun edits(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return d[b.length]
    }

    /** The «Ricevuto da» name this scanner used last, if it is still in the store's list (first otherwise). */
    fun receiver(last: String?, names: List<String>): String? = names.firstOrNull { it.equals(last, ignoreCase = true) }

    /**
     * The drop-down under «Nota» (2026-12-26: «备注里一般都是写3 EPAL…写了个3，下拉框写3 EPAL»): a number (or «3 E», «3 ep»…)
     * → «3 EPAL»; nothing typed yet with some bancali counted → «n EPAL». Nothing when the note says it already.
     */
    fun noteHints(typed: String, pallets: Int): List<String> {
        val q = typed.trim()
        if (q.isEmpty()) return if (pallets > 0) listOf("$pallets EPAL") else emptyList()
        val m = Regex("^(\\d{1,3})\\s*([a-zA-Z]{0,4})$").find(q) ?: return emptyList()
        val n = m.groupValues[1].toInt()
        val w = m.groupValues[2].uppercase()
        if (n == 0 || !"EPAL".startsWith(w)) return emptyList()
        val s = "$n EPAL"
        return if (q == s) emptyList() else listOf(s)
    }

    /** The parts of the «Merce arrivata» list, in this order. */
    enum class Part(val title: String) { TODAY("Oggi"), LATE("In ritardo"), NEXT("Prossimi giorni"), NONE("Senza data") }

    /** The day a supplier is coming: its booking, else the expected day of its first order. */
    fun dayOf(g: DockGroup): String? = g.booking?.date ?: g.orders.mapNotNull { it.expected }.minOrNull()

    /** Today's (booked or expected today), late (an earlier day), the next days (by day) and those without a day. */
    fun receiveParts(groups: List<DockGroup>, todayKeys: Set<String>, today: String): List<Pair<Part, List<DockGroup>>> {
        val part = { g: DockGroup ->
            val d = dayOf(g)
            when {
                norm(g.supplier) in todayKeys || d == today -> Part.TODAY
                d == null -> Part.NONE
                d < today -> Part.LATE
                else -> Part.NEXT
            }
        }
        return Part.values().map { p -> p to groups.filter { part(it) == p }.sortedBy { dayOf(it) ?: "9" } }
    }
}
