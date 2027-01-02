package it.casate.scanner

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * «Ordini», «Prenota scarico» and «Merce arrivata» of 2026-12-29 (the user's design «扫码枪-新设计稿»): what goes in which
 * list and the words on every row, without the screens (OrdersPages.kt, BookPage.kt, ReceivePage.kt).
 *
 *   · one order = one row and one booking (two orders of the same supplier are never put together);
 *   · late = the day passed: the booked one, or the expected one when nothing is booked. The red «26 giorni» counts from
 *     the day of the order;
 *   · SAN FILIPPO and the BMS (same dock) are kept apart: one store at a time.
 */
internal object Orders {
    data class Section(val title: String, val late: Boolean, val orders: List<AOrder>)
    /** The words on the right of a row: red = late, grey = not booked yet. */
    data class Right(val text: String, val late: Boolean = false, val quiet: Boolean = false)

    private val IT = Locale.ITALIAN
    private val DAYS = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")
    private fun date(iso: String?): LocalDate? = iso?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
    fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    // ------------------------------------------------------------ names
    private val LOWER = setOf("DI", "E", "DEL", "DELLA", "DEI", "DA", "&")

    /** «COLZANI S.P.A» → «Colzani», «LA BRIANTINA» → «La Briantina»; short names without a vowel stay («BMS», «PTS»). */
    fun name(supplier: String): String = shortSupplier(supplier).split(' ').filter { it.isNotEmpty() }.mapIndexed { i, w ->
        val u = w.uppercase()
        when {
            i > 0 && u in LOWER -> w.lowercase()
            u.none { it in "AEIOUÀÈÉÌÒÙ" } && u.count { it.isLetter() } <= 3 -> u
            u.any { it.isDigit() } && u.any { it.isLetter() } -> u
            else -> w.lowercase().replaceFirstChar { it.uppercase() }
        }
    }.joinToString(" ")

    /** Two letters for a supplier without a logo. */
    fun letters(supplier: String): String {
        val w = Dock.norm(name(supplier)).split(' ').filter { it.isNotEmpty() }
        return if (w.size >= 2 && w[0].length <= 2) w[0].take(1) + w[1].take(1) else w.firstOrNull()?.take(2) ?: "?"
    }

    private val FORM = Regex("\\bS ?R ?L ?S?\\b.*$|\\bS ?P ?A\\b.*$|\\bS ?A ?S\\b.*$|\\bS ?N ?C\\b.*$")
    /** The name as [Logos] knows it: capitals, no accents, no dots, no company form. */
    fun logoKey(supplier: String): String = Dock.norm(supplier).let { n -> FORM.replace(n, "").trim().takeIf { it.length >= 3 } ?: n }

    /** «SAN FILIPPO» → «S. Filippo», «MARLIA» → «Marlia», «BMS» stays. */
    fun storeName(s: String): String {
        val u = s.trim().uppercase()
        return if (u.startsWith("SAN ")) "S. " + cap(u.drop(4).lowercase()) else if (u.length <= 3) u else cap(u.lowercase())
    }

    // ------------------------------------------------------------ stores
    /** The stores to switch between (SAN FILIPPO and BMS), empty for the others. */
    fun stores(av: ArrivalsView): List<Pair<Int, String>> = if (av.dock.size > 1) av.dock.map { it.first to storeName(it.second) } else emptyList()
    fun storeOf(o: AOrder, av: ArrivalsView): Int = if (o.entityCode < 0) av.home else o.entityCode
    /** The orders of one store (all of them where there is only one). */
    fun of(orders: List<AOrder>, av: ArrivalsView, store: Int): List<AOrder> =
        if (av.dock.size < 2) orders else orders.filter { storeOf(it, av) == store }

    /** Short lines loaded by the office, of one store; an order that is not in the lists any more is shown in both. */
    fun notArrived(av: ArrivalsView, store: Int): List<ANotArrived> = if (av.dock.size < 2) av.notArrived else av.notArrived.filter { n ->
        val o = (av.open + av.recent).firstOrNull { it.id == n.id }
        o == null || storeOf(o, av) == store
    }

    // ------------------------------------------------------------ late, days
    /** The day it comes: the booked one, else the expected one. */
    fun dayOf(o: AOrder): String? = o.booking?.date?.ifEmpty { null } ?: o.expected
    fun isLate(o: AOrder, today: String): Boolean = o.isOpen &&
        (if (o.booking != null) o.booking.date < today else o.late || (o.expected != null && o.expected < today))
    /** Has a booking that still counts (a day that passed must be booked again). */
    fun isBooked(o: AOrder, today: String): Boolean = o.booking != null && o.booking.date >= today
    fun toBook(orders: List<AOrder>, today: String) = orders.filter { it.isOpen && !isBooked(it, today) }
    fun comingToday(orders: List<AOrder>, today: String) = orders.filter { it.isOpen && !isLate(it, today) && dayOf(it) == today }

    /** «9 dic» */
    fun dayMonth(iso: String?): String? = date(iso)?.let { "${it.dayOfMonth} " + it.format(DateTimeFormatter.ofPattern("MMM", IT)).removeSuffix(".") }
    /** «oggi», «mar 29», in another month «gio 7 gen». */
    fun shortDay(iso: String, today: String): String {
        val d = date(iso) ?: return iso
        if (iso == today) return "oggi"
        val t = date(today)
        return DAYS[d.dayOfWeek.value - 1] + " " + if (t != null && d.month == t.month && d.year == t.year) "${d.dayOfMonth}" else dayMonth(iso)
    }

    /** «martedì 29»; in another month «giovedì 7 gennaio». */
    fun sayDay(iso: String, today: String): String {
        val d = date(iso) ?: return iso
        val t = date(today)
        return d.format(DateTimeFormatter.ofPattern(if (t != null && d.month == t.month && d.year == t.year) "EEEE d" else "EEEE d MMMM", IT))
    }

    fun right(o: AOrder, today: String): Right {
        val d = dayOf(o)
        if (isLate(o, today)) {
            val n = date(o.orderedOn)?.let { a -> date(today)?.let { ChronoUnit.DAYS.between(a, it) } } ?: 0
            if (n > 0) return Right(if (n == 1L) "1 giorno" else "$n giorni", late = true)
            return Right(d?.let { shortDay(it, today) } ?: "", late = true)
        }
        return Right(d?.let { shortDay(it, today) } ?: "", quiet = o.booking == null)
    }

    /**
     * «Ordine 9 dic · 74 articoli» (the articles only when the order has its lines). Two rows of the same supplier and the
     * same day also say the number of the order, or nobody could tell them apart.
     */
    fun sub(o: AOrder, among: List<AOrder> = emptyList()): String {
        val day = dayMonth(o.orderedOn)
        val twin = among.any { it.id != o.id && Dock.norm(it.supplier) == Dock.norm(o.supplier) && it.orderedOn == o.orderedOn && it.entityCode == o.entityCode }
        val no = o.orderNo?.takeIf { twin || day == null }
        return listOfNotNull(
            if (day != null) "Ordine $day" else if (no != null) "Ordine $no" else "Ordine",
            no?.takeIf { day != null }?.let { "n. $it" },
            o.lines.takeIf { it > 0 }?.let(::articles),
        ).joinToString(" · ")
    }

    fun articles(n: Int) = if (n == 1) "1 articolo" else "$n articoli"
    fun missing(n: Int) = if (n == 1) "Manca 1 articolo" else "Mancano $n articoli"
    fun boxes(n: Int) = if (n == 1) "1 collo" else "$n colli"

    /** «S. Filippo · Ordine 2 dic» (the store only where there are two). */
    fun line(o: AOrder, av: ArrivalsView?): String = listOfNotNull(
        av?.takeIf { it.dock.size > 1 }?.let { v -> storeOfName(o, v) },
        dayMonth(o.orderedOn)?.let { "Ordine $it" } ?: o.orderNo?.let { "Ordine $it" } ?: "Nuovo ordine").joinToString(" · ")
    fun storeOfName(o: AOrder, av: ArrivalsView): String? = stores(av).firstOrNull { it.first == storeOf(o, av) }?.second

    // ------------------------------------------------------------ lists
    /** Only the suppliers with the typed letters (or the order number); nothing typed = all. */
    fun find(orders: List<AOrder>, q: String): List<AOrder> {
        val k = Dock.norm(q).replace(" ", "")
        if (k.isEmpty()) return orders
        return orders.filter { Dock.norm(it.supplier).replace(" ", "").contains(k) || it.orderNo?.let { n -> Dock.norm(n).replace(" ", "").contains(k) } == true }
    }

    private fun oldest(l: List<AOrder>) = l.sortedWith(compareBy({ it.orderedOn ?: dayOf(it) ?: "9" }, { it.supplier }, { it.id }))
    private fun soonest(l: List<AOrder>) = l.sortedWith(compareBy({ dayOf(it) ?: "9" }, { it.supplier }, { it.id }))
    private fun sections(vararg s: Section) = s.filter { it.orders.isNotEmpty() }

    /** «Prenota scarico»: late · still to book · booked. */
    fun toBookList(orders: List<AOrder>, today: String): List<Section> {
        val open = orders.filter { it.isOpen }
        val late = open.filter { isLate(it, today) }
        val rest = open - late.toSet()
        return sections(Section("In ritardo", true, oldest(late)), Section("Da prenotare", false, soonest(rest.filter { !isBooked(it, today) })),
            Section("Già prenotati", false, soonest(rest.filter { isBooked(it, today) })))
    }

    /** «Merce arrivata» and «Ordini · In corso»: today · late · the next days · without a day. */
    fun comingList(orders: List<AOrder>, today: String): List<Section> {
        val open = orders.filter { it.isOpen }
        val late = open.filter { isLate(it, today) }
        val now = comingToday(open, today)
        val rest = open - late.toSet() - now.toSet()
        return sections(Section("Oggi", false, soonest(now)), Section("In ritardo", true, oldest(late)),
            Section("Prossimi giorni", false, soonest(rest.filter { dayOf(it) != null })), Section("Senza data", false, soonest(rest.filter { dayOf(it) == null })))
    }

    private val ROME: ZoneId = ZoneId.of("Europe/Rome")
    /** The day an order was registered (or loaded by the office). */
    fun arrivedOn(o: AOrder): String? =
        if (o.lastAt > 0) Instant.ofEpochMilli(o.lastAt).atZone(ROME).toLocalDate().toString() else o.goodsIn?.on ?: dayOf(o)

    /** «Arrivati»: by day, the last first: «Oggi», «Mercoledì 23», «Lunedì 30 nov». */
    fun arrivedList(orders: List<AOrder>, today: String): List<Section> =
        orders.groupBy { arrivedOn(it) ?: "" }.toSortedMap(compareByDescending { it }).map { (d, l) ->
            val x = date(d); val t = date(today)
            val title = when {
                x == null -> "Senza data"
                d == today -> "Oggi"
                else -> cap(x.format(DateTimeFormatter.ofPattern(if (t != null && x.month == t.month) "EEEE d" else "EEEE d MMM", IT))).removeSuffix(".")
            }
            Section(title, false, l.sortedByDescending { it.lastAt })
        }

    /** The line of an arrived order and its colour (0 grey · 2 amber · 3 red): «Bolla 2093 · Luca», «Mancano 2 articoli». */
    fun arrivedSub(o: AOrder): Pair<String, Int> = when {
        o.lastResult == "refused" -> "Merce respinta" to 3
        o.missing.isNotEmpty() -> missing(o.missing.size) to 2
        o.lastResult == "partial" -> "Manca qualcosa" to 2
        else -> (listOfNotNull(o.lastDdt?.let { "Bolla $it" }, who(o)).joinToString(" · ").ifEmpty { sub(o) }) to 0
    }
    fun who(o: AOrder): String? = o.lastBy?.substringBefore(" (")?.trim()?.ifEmpty { null }

    // ------------------------------------------------------------ the week («Merce arrivata», 2026-12-31)
    /** Of an order on its day: late (booked, did not come) · booked · arrived (short, refused). */
    enum class Due(val done: Boolean) { LATE(false), BOOKED(false), SHORT(true), REFUSED(true), ARRIVED(true) }
    data class WeekEntry(val order: AOrder, val state: Due, val sub: String)
    data class WeekDay(val iso: String, val name: String, val day: Int, val today: Boolean, val past: Boolean, val entries: List<WeekEntry>)
    /** [before] / [after]: whether there is a week to go to. [late] · [toBook] = open orders, on whatever week. */
    data class Week(val title: String, val range: String, val days: List<WeekDay>, val late: Int, val toBook: Int, val before: Boolean, val after: Boolean)
    /** The arrived ones the platform still sends (RECENT_DAYS of src/lib/store/arrivals.ts). */
    private const val BACK_DAYS = 14L

    fun pallets(n: Int) = if (n == 1) "1 bancale" else "$n bancali"

    /** The week [at] weeks from this one, of the orders of one store: booked ones on their day, arrived ones on the day they came.
     * What is only expected is on no day (2027-01-02, the user: the office's guess filled the week): it is counted in [Week.toBook]. */
    fun week(open: List<AOrder>, recent: List<AOrder>, today: String, at: Int): Week {
        val t = date(today) ?: LocalDate.now(ROME)
        val monday = t.minusDays(t.dayOfWeek.value - 1L)
        val from = monday.plusWeeks(at.toLong())
        val live = open.filter { it.isOpen }
        val booked = live.filter { it.booking != null }
        val ids = booked.map { it.id }.toSet()
        // registered but still open and the rest is booked: only once, on the day it is booked
        val done = recent.filter { it.id !in ids }
        val days = (0L..6L).map { k ->
            val d = from.plusDays(k); val iso = d.toString()
            val l = booked.filter { it.booking!!.date.take(10) == iso }.map { it to if (isLate(it, today)) Due.LATE else Due.BOOKED } +
                done.filter { arrivedOn(it) == iso }.map { it to cameAs(it) }
            WeekDay(iso, DAYS[k.toInt()].uppercase(), d.dayOfMonth, d == t, d < t, l.map { (o, s) ->
                WeekEntry(o, s, weekSub(o, s, l.any { (x, z) -> x.id != o.id && z == s && Dock.norm(x.supplier) == Dock.norm(o.supplier) }))
            }.sortedWith(compareBy({ it.state.done }, { it.state }, { name(it.order.supplier) }, { it.order.id })))
        }
        val last = booked.mapNotNull { date(dayOf(it)) }.maxOrNull()
        val to = from.plusDays(6)
        val (title, range) = weekTitle(from, at)
        return Week(title, range, days, missed(live, today).size, onlyToBook(live).size,
            before = from > t.minusDays(BACK_DAYS), after = at < 1 || (last != null && last > to))
    }

    /** «Prossima settimana» and «4 – 10 gen»; further away only the days. */
    private fun weekTitle(from: LocalDate, at: Int): Pair<String, String> {
        val to = from.plusDays(6)
        val range = (if (from.month == to.month) "${from.dayOfMonth}" else dayMonth(from.toString())) + " – " + dayMonth(to.toString())
        return when (at) { 0 -> "Questa settimana"; 1 -> "Prossima settimana"; -1 -> "Settimana scorsa"; else -> range } to if (at in -1..1) range else ""
    }

    // ------------------------------------------------------------ the week of «Prenota scarico» (2027-01-02)
    /** One supplier on its day; orders of the same supplier on one truck are one row ([n] orders, the first is opened). */
    data class BookEntry(val order: AOrder, val n: Int, val sub: String, val late: Boolean)
    /**
     * [free] = places left (null = not to be booked: past, closed, not known yet). [others] = who else comes to this dock that day:
     * the other store's suppliers («BMS» to «Facco, Geko») and the bookings no order is linked to, or the places would not add up.
     */
    data class BookDay(val iso: String, val name: String, val day: Int, val today: Boolean, val past: Boolean, val free: Int?, val holiday: Boolean,
                       val entries: List<BookEntry>, val others: List<Pair<String, String>>)
    data class BookWeek(val head: Week, val days: List<BookDay>)

    fun places(n: Int) = when (n) { 0 -> "pieno"; 1 -> "1 libero"; else -> "$n liberi" }
    fun placesLong(n: Int) = when (n) { 0 -> "nessun posto libero"; 1 -> "1 posto libero"; else -> "$n posti liberi" }

    fun bookWeek(av: ArrivalsView, store: Int, cal: List<CalDay>, at: Int): BookWeek {
        val t = date(av.today) ?: LocalDate.now(ROME)
        val from = t.minusDays(t.dayOfWeek.value - 1L).plusWeeks(at.toLong())
        val by = cal.associateBy { it.date }
        val ids = av.open.map { it.id }.toSet()
        // what came today still holds its place
        val all = (av.open + av.recent.filter { it.id !in ids }).filter { it.booking != null }
        val days = (0L..6L).map { k ->
            val d = from.plusDays(k); val iso = d.toString()
            val here = all.filter { it.booking!!.date == iso }
            val places = Dock.places(by[iso])
            val entries = of(here, av, store).groupBy { o -> o.booking!!.id.takeIf { it > 0 }?.let { "$it " + Dock.norm(o.supplier) } ?: "o${o.id}" }.values.map { l ->
                val o = l.first(); val b = o.booking!!
                val load = if (b.pallets > 0) pallets(b.pallets) else if (b.parcels > 0) boxes(b.parcels) else null
                val late = d < t && o.isOpen
                BookEntry(o, l.size, listOfNotNull(if (!o.isOpen) "Arrivato" else if (late) "Non arrivato" else null, load, if (l.size > 1) "${l.size} ordini" else null)
                    .ifEmpty { listOf(line(o, null)) }.joinToString(" · "), late)
            }.sortedWith(compareBy({ name(it.order.supplier) }, { it.order.id }))
            val others = stores(av).filter { it.first != store }.mapNotNull { (code, n) ->
                of(here, av, code).map { name(it.supplier) }.distinct().sorted().takeIf { it.isNotEmpty() }?.let { n to it.joinToString(", ") }
            }
            val seen = here.map { o -> o.booking!!.id.takeIf { it > 0 } ?: -o.id }.distinct().size
            val rest = if (places == null || d < t) 0 else places.second - places.first - seen
            BookDay(iso, DAYS[k.toInt()].uppercase(), d.dayOfMonth, d == t, d < t, if (d < t) null else places?.first,
                holiday = d > t && k < 5 && by[iso]?.slots?.isEmpty() == true, entries = entries,
                others = if (rest > 0) others + ("Altri" to if (rest == 1) "1 prenotazione" else "$rest prenotazioni") else others)
        }
        val (title, range) = weekTitle(from, at)
        val last = cal.mapNotNull { date(it.date) }.maxOrNull()
        return BookWeek(Week(title, range, emptyList(), 0, 0, before = at > 0, after = if (last == null) at < 1 else last > from.plusDays(6)), days)
    }

    /** The suppliers to choose for a day: late · still to book; the booked ones only when they are searched (to move them). */
    fun toPick(orders: List<AOrder>, today: String, q: String): List<Section> =
        toBookList(find(orders, q), today).filter { q.isNotBlank() || it.title != "Già prenotati" }

    /** The calendar after a booking ([day] null = cancelled), until the server sends the new one. */
    fun booked(cal: List<CalDay>, day: String?, was: String?): List<CalDay> = if (day == was) cal else cal.map { d ->
        val n = when (d.date) { day -> -1; was -> 1; else -> 0 }
        if (n == 0) d else d.copy(slots = d.slots.map { it.copy(free = (it.free + n).coerceIn(0, it.capacity)) })
    }

    /** Never booked: «Da prenotare» under the week (past the day the office guessed = red, first in its list). */
    fun onlyToBook(orders: List<AOrder>): List<AOrder> = orders.filter { it.isOpen && it.booking == null }
    /** Booked and did not come: «In ritardo, non arrivati» of the week (2027-01-02, the user: a guess that passed is not a delay). */
    fun missed(orders: List<AOrder>, today: String): List<AOrder> = orders.filter { it.booking != null && isLate(it, today) }

    private fun cameAs(o: AOrder): Due = when {
        o.lastResult == "refused" -> Due.REFUSED
        o.missing.isNotEmpty() || o.lastResult == "partial" -> Due.SHORT
        else -> Due.ARRIVED
    }

    /** «2 bancali» (booked: everything still to come is, 2027-01-02, so the word is not repeated), «Non arrivato · 2 bancali»; two of the same supplier on one day also say the day of the order. */
    private fun weekSub(o: AOrder, s: Due, twin: Boolean): String {
        val load = o.booking?.let { b -> if (b.pallets > 0) pallets(b.pallets) else if (b.parcels > 0) boxes(b.parcels) else null }
        val order = if (twin) dayMonth(o.orderedOn)?.let { "ordine $it" } ?: o.orderNo?.let { "n. $it" } else null
        return when (s) {
            Due.LATE -> listOfNotNull("Non arrivato", order, load)
            Due.BOOKED -> listOfNotNull(load, order).ifEmpty { listOf("Prenotato") }
            Due.ARRIVED -> listOfNotNull("Arrivato", order, load)
            else -> listOfNotNull(arrivedSub(o).first, order)
        }.joinToString(" · ")
    }

    /** Whether a booking of the same truck holds other orders too: they move with it (the server keeps one booking). */
    fun sameTruck(o: AOrder, open: List<AOrder>): List<AOrder> =
        if (o.booking == null || o.booking.id <= 0) emptyList() else open.filter { it.id != o.id && it.booking?.id == o.booking.id }

    // ------------------------------------------------------------ the calendar
    /** One cell of the month: free = places left (null = closed: past, weekend, holiday). */
    data class Cell(val day: Int, val iso: String, val free: Int?, val today: Boolean) {
        val open get() = free != null && free > 0
        val sub get() = when { free == null -> if (today) "oggi" else ""; free == 0 -> "pieno"; free == 1 -> "1 posto"; else -> "$free posti" }
    }

    /** The months to turn through: from today's to the last one with a day to book. */
    fun months(days: List<CalDay>, today: String): List<LocalDate> {
        val a = (date(today) ?: LocalDate.now()).withDayOfMonth(1)
        val b = days.mapNotNull { date(it.date) }.maxOrNull()?.withDayOfMonth(1) ?: a
        return generateSequence(a) { it.plusMonths(1) }.takeWhile { !it.isAfter(b) }.take(14).toList().ifEmpty { listOf(a) }
    }

    /** The cells of a month, Monday first; null = an empty place before the 1st / after the last. */
    fun month(first: LocalDate, days: List<CalDay>, today: String): List<Cell?> {
        val by = days.associateBy { it.date }
        val out = ArrayList<Cell?>()
        repeat(first.dayOfWeek.value - 1) { out.add(null) }
        for (k in 1..first.lengthOfMonth()) {
            val iso = first.withDayOfMonth(k).toString()
            out.add(Cell(k, iso, if (iso < today) null else Dock.places(by[iso])?.first, iso == today))
        }
        while (out.size % 7 != 0) out.add(null)
        return out
    }

    /** The day proposed: Saturday and Sunday can be chosen (2027-01-02) but are never proposed. */
    fun firstFree(days: List<CalDay>, today: String): String? =
        days.filter { d -> d.date >= today && (Dock.places(d)?.first ?: 0) > 0 && date(d.date)?.let { it.dayOfWeek.value < 6 } == true }.minOfOrNull { it.date }

    /** «dalle 9 alle 18» */
    fun hours(d: CalDay?): String = d?.slots?.takeIf { it.isNotEmpty() }?.let { Dock.sayHours(it.first().time, it.last().endTime).replace(":00", "") } ?: "dalle 9 alle 18"

    // ------------------------------------------------------------ receiving
    val REASONS = listOf("damaged" to "Imballo danneggiato", "wrong_goods" to "Merce sbagliata", "wrong_qty" to "Quantità sbagliata",
        "no_ddt" to "Senza bolla", "other" to "Altro motivo")
    fun reason(key: String?) = REASONS.firstOrNull { it.first == key }?.second

    /** What is written on «Merce arrivata». */
    data class Receipt(val result: String = "full", val photo: Boolean = false, val number: String = "", val colli: Int = 0, val who: String = "",
                       val missing: String = "", val reason: String = "", val note: String = "", val amount: String = "")

    /** The first thing still to do before «Conferma» (null = all there). */
    fun todo(r: Receipt): String? {
        val refused = r.result == "refused"
        val noNote = refused && r.reason == "no_ddt"
        return when {
            refused && r.reason.isEmpty() -> "Scegli perché"
            !r.photo && !noNote -> "Fotografa la bolla"
            r.number.isBlank() && !noNote -> "Scrivi il numero della bolla"
            r.result == "partial" && r.missing.isBlank() -> "Scrivi cosa manca"
            !refused && r.colli <= 0 -> "Scrivi quanti colli sono arrivati"
            r.who.trim().length < 2 -> "Scegli chi ha ricevuto la merce"
            refused && r.reason == "other" && r.note.isBlank() -> "Scrivi il motivo nella nota"
            !refused && r.amount.isNotBlank() && amount(r.amount) == null -> "Controlla l'importo"
            else -> null
        }
    }

    /** «1.234,50» or «1234.5» → 1234.5; null = not an amount. */
    fun amount(s: String): Double? {
        val t = s.trim().replace(" ", "")
        if (t.isEmpty()) return null
        val c = if (t.contains(',')) t.replace(".", "").replace(',', '.') else t
        return c.toDoubleOrNull()?.takeIf { it >= 0 && it < 1_000_000 }
    }

    /** «Arrivati 30 colli su 33» */
    fun arrivedText(colli: Int, ordered: Int): String =
        (if (colli == 1) "Arrivato 1 collo" else "Arrivati $colli colli") + if (ordered > 0 && ordered != colli) " su $ordered" else ""
}
