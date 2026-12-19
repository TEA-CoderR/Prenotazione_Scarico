package it.casate.scanner

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * «Distribuzione BMS» screens (data and rules in Bms.kt), the whole app of a BMS warehouse scanner (design
 * «scanner-bms-分货设计稿», 2026-12-11):
 *
 *   Oggi     the orders the office sent (how far each one is) + how many stores are ready for the DDT
 *   Negozi   per store: what goes there, «Pronto per DDT» / «Mancano n articoli»
 *   Scan a product (anywhere) → one tile per store with its pieces: put them there, tap the tile (or «Messo tutto»)
 *   «Quantità diversa» changes the pieces at once · «Chiedi all'ufficio» writes to the office
 *   A store page: every product for it, ticked; «Pronto · fai il DDT» when all is put
 */
internal object BmsState {
    var view: BmsView? = null
    var at = 0L
    var busy = false
    var err: String? = null
    var flushing = false
    /** Redraws the BMS page on screen (order / store), null = a tab. */
    var page: (() -> Unit)? = null
    var queue: BmsQueue? = null
    /** The search on an order's page (null = closed) and the order it belongs to. */
    var q: String? = null
    var qOrder: Int? = null
    /** Transfers out of BMS the office decided, still to prepare (null = not known / older server). */
    var toPick: Int? = null
}

internal val MainActivity.isBms get() = api.store == Bms.STORE

private fun MainActivity.queue(): BmsQueue =
    BmsState.queue ?: BmsQueue({ api.bmsQueue }, { api.bmsQueue = it }).also { BmsState.queue = it }

/** Who did it: the name written on this scanner, else the scanner's name. */
private fun MainActivity.who(): String = api.counter.trim().ifEmpty { api.deviceName }.ifEmpty { "BMS" }.padEnd(2, '.')

private fun MainActivity.redraw() {
    if (sheet.isOpen) return
    val p = BmsState.page
    if (p != null) { if (BmsState.q.isNullOrBlank()) p() } else if (!fullScreen && !typing) render()
}

// ---------------------------------------------------------------- data
internal fun MainActivity.loadBms(force: Boolean = false) {
    if (BmsState.busy) return
    if (!force && System.currentTimeMillis() - BmsState.at < 30_000) return
    if (queue().size > 0) return flush()
    BmsState.busy = true
    io.execute {
        val r = runCatching { api.fetchBms() }
        // «Trasferimenti dal BMS» (2026-12-19): how many to prepare, for the line on Oggi
        val tp = if (r.isSuccess) runCatching { api.fetchTransfers().out.count { it.status == "approved" } }.getOrNull() else null
        main.post {
            if (r.isSuccess) BmsState.toPick = tp
            BmsState.busy = false
            BmsState.at = System.currentTimeMillis()
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e == null) { BmsState.view = r.getOrNull(); BmsState.err = null; offline = false }
            else BmsState.err = when {
                e is ApiError && e.status == 404 -> "Il server non ha ancora la distribuzione BMS: va aggiornato"
                e is ApiError -> e.message ?: e.code
                else -> "Serve la connessione: riprova con il Wi-Fi"
            }
            redraw()
        }
    }
}

/** Shows the change at once and sends it (in order, also after a restart without Wi-Fi). */
private fun MainActivity.sendBms(t: BSplit, e: JSONObject) {
    val by = who()
    e.put("key", UUID.randomUUID().toString()).put("by", by)
    val next = Bms.apply(t, e, by) ?: return
    replace(next)
    queue().add(t.id, e)
    redraw()
    flush()
}

private fun replace(t: BSplit) {
    val v = BmsState.view ?: return
    BmsState.view = v.copy(open = v.open.map { if (it.id == t.id) t else it })
}

private fun MainActivity.flush() {
    val q = queue()
    if (BmsState.flushing || q.size == 0) return
    BmsState.flushing = true
    val (id, e) = q.items[0]
    io.execute {
        val r = runCatching { api.postBms(id, e) }
        main.post {
            BmsState.flushing = false
            val err = r.exceptionOrNull()
            if (err is ApiError && err.status == 401) return@post unpaired()
            if (err != null && err !is ApiError) { offline = true; return@post }          // no Wi-Fi: kept, sent later
            q.drop()
            offline = false
            if (err != null) {
                // the server said no (the office closed the order, a DDT made meanwhile…): its copy wins
                beep(Kind.UNKNOWN)
                ui.notice("Modifica non salvata", err.message ?: "Errore")
                BmsState.at = 0
                if (q.size == 0) loadBms(true) else flush()
                return@post
            }
            // the server's copy, once nothing else of this order is waiting
            r.getOrNull()?.let { s -> if (q.items.none { it.first == s.id }) { replace(s); redraw() } }
            if (q.size > 0) flush() else BmsState.at = System.currentTimeMillis()
        }
    }
}

// ---------------------------------------------------------------- pieces
private fun MainActivity.dockBar(): LinearLayout {
    val d = ui.col()
    d.background = android.graphics.drawable.GradientDrawable().apply {
        setColor(Color.WHITE)
        val r = ui.dpf(24f)
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }
    d.elevation = ui.dpf(12f)
    d.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(16))
    return d
}

private fun MainActivity.progress(done: Int, total: Int, fg: Int = C.BLUE): View {
    val r = ui.row()
    r.background = ui.bg(0xFFE6EAF2.toInt(), 4)
    val k = done.coerceIn(0, maxOf(1, total))
    if (k > 0) r.addView(View(this).apply { background = ui.bg(fg, 4) }, ui.lp(w = 0, h = ui.dp(7), weight = k.toFloat()))
    if (total - k > 0) r.addView(View(this), ui.lp(w = 0, h = ui.dp(7), weight = (total - k).toFloat()))
    return r
}

private fun day(s: String?) = s?.let { runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("dd/MM")) }.getOrNull() }

private fun wrapLp() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)

/** «FI 6» chips of a line: green with ✓ when put. */
private fun MainActivity.storeChips(t: BSplit, l: BLine, only: String? = null): View {
    val r = ui.row()
    for ((s, n) in l.alloc) {
        if (n <= 0 || (only != null && s != only)) continue
        val on = t.placed(l.key, s)
        val box = Bms.boxes(n, l.pack)
        val label = (if (on) "✓ " else "") + (if (only == null) "${Bms.short(s)} $n" else "$n pz" + if (box.isNotEmpty()) " · $box" else "")
        r.addView(ui.chip(label, if (on) C.GREEN_INK else C.INK, if (on) C.GREEN_SOFT else 0xFFEEF1F6.toInt(), 12f).apply { typeface = ui.mono },
            wrapLp().apply { marginEnd = ui.dp(6) })
    }
    return r
}

private fun MainActivity.emptyNote(title: String, sub: String): View {
    val e = ui.col(24)
    e.gravity = Gravity.CENTER_HORIZONTAL
    e.addView(ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN_INK, 64, 30, 2.6f), LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)).apply { gravity = Gravity.CENTER_HORIZONTAL })
    e.addView(ui.text(title, 18f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    e.addView(ui.text(sub, 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
    return e
}

/** Loading / no connection / changes waiting to be sent: one line at the top of the BMS pages. */
private fun MainActivity.statusLine(body: LinearLayout) {
    val q = queue().size
    when {
        q > 0 -> body.addView(ui.text("$q " + (if (q == 1) "modifica" else "modifiche") + " da inviare · " + (if (offline) "senza connessione" else "invio…"), 13f, C.AMBER_INK, ui.bold), ui.lp(top = 8))
        BmsState.err != null -> body.addView(ui.text(BmsState.err!!, 13f, C.RED_INK), ui.lp(top = 8))
        BmsState.view == null -> body.addView(ui.text("Caricamento…", 14f, C.MUTED), ui.lp(top = 12))
    }
}

/** Per store, every open order: pieces, products, to put, ready, DDT made. */
private data class StoreSum(val store: String, val pieces: Int, val products: Int, val todo: Int, val orders: Int, val ready: Int, val ddt: Int)

private fun storeSums(v: BmsView): List<StoreSum> = listOf("1", "2", "3", "4", "5").mapNotNull { s ->
    val mine = v.open.mapNotNull { t -> t.store(s)?.takeIf { it.pieces > 0 } }
    if (mine.isEmpty()) null else StoreSum(s, mine.sumOf { it.pieces }, mine.sumOf { it.products }, mine.sumOf { it.todo }, mine.size,
        mine.count { it.readyBy != null || it.ddt != null }, mine.count { it.ddt != null })
}

private fun MainActivity.stateChip(s: StoreSum): View = when {
    s.ddt == s.orders -> ui.chip("DDT fatto", C.MUTED, 0xFFF1F4F8.toInt(), 11f)
    s.ready == s.orders -> ui.chip("Pronto per DDT", C.GREEN_INK, C.GREEN_SOFT, 11f)
    s.todo < s.products -> ui.chip("Mancano ${s.todo} articoli", C.AMBER_INK, C.AMBER_SOFT, 11f)
    else -> ui.chip("Da iniziare", C.BLUE_INK, C.BLUE_SOFT, 11f)
}

// ---------------------------------------------------------------- Oggi
internal fun MainActivity.bmsHome(): View {
    BmsState.page = null
    loadBms()
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(NAV_RAISE + 24))
    val top = ui.row()
    top.addView(ui.text("BMS", 15f, C.BLUE_INK, ui.bold).apply { gravity = Gravity.CENTER; background = ui.bg(C.BLUE_SOFT, 14) }, ui.fixed(48, 48))
    val who = ui.col()
    who.addView(ui.text("BMS · Magazzino" + (if (isManager) " ▾" else ""), 22f, C.INK, ui.bold).oneLine())
    val today = Instant.now().atZone(rome).format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN))
    if (isManager) who.addView(ui.text(managerSubtitle(Instant.now().atZone(rome).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN))), 13f, C.MUTED).oneLine(), ui.lp(top = 1))
    else who.addView(ui.text(today.replaceFirstChar { it.uppercase() }, 13f, C.MUTED).oneLine(), ui.lp(top = 1))
    top.addView(who, ui.lp(w = 0, weight = 1f, start = 12))
    if (isTest) top.addView(ui.chip("PROVA", C.BROWN, C.BROWN_SOFT, 11f), wrapLp())
    ui.tap(top, 14) { if (isManager) switchSheet() else menu() }
    body.addView(top)
    statusLine(body)
    updateBanner()?.let { body.addView(it, ui.lp(top = 14)) }
    val v = BmsState.view
    if (v != null) {
        val sums = storeSums(v)
        val ready = sums.filter { it.ready == it.orders && it.ddt < it.orders }
        val tiles = ui.row(Gravity.TOP)
        fun tile(icon: Icons.Spec, fg: Int, fill: Int, label: String, value: String, unit: String, sub: String, onClick: () -> Unit) {
            val c = ui.card(20)
            c.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
            c.addView(ui.iconBadge(icon, fill, fg, 36, 18, 2.2f), ui.fixed(36, 36))
            c.addView(ui.text(label.uppercase(), 11f, fg, ui.bold).apply { letterSpacing = 0.06f }.oneLine(), ui.lp(top = 10))
            val r = ui.row(Gravity.BOTTOM)
            r.addView(ui.text(value, 26f, C.INK, ui.bold))
            r.addView(ui.text(" $unit", 14f, C.MUTED), wrapLp())
            c.addView(r, ui.lp(top = 2))
            c.addView(ui.text(sub, 12f, C.MUTED).oneLine(), ui.lp(top = 2))
            ui.tap(c, 20) { onClick() }
            tiles.addView(c, ui.lp(w = 0, weight = 1f, start = if (tiles.childCount == 0) 0 else 10))
        }
        tile(Icons.BOX, C.BLUE_INK, C.BLUE_SOFT, "Da distribuire", "${v.open.count { it.todo > 0 }}", "ordini",
            "${v.open.sumOf { it.pieces - it.placedPieces - it.lines.sumOf { l -> l.bms } }.coerceAtLeast(0)} pz da mettere") {}
        tile(Icons.CHECK, C.GREEN_INK, C.GREEN_SOFT, "Pronti per DDT", "${ready.size}", "negozi",
            ready.joinToString(" · ") { Bms.short(it.store) }.ifEmpty { "–" }) { go(MainActivity.Tab.STORES) }
        body.addView(tiles, ui.lp(top = 16))
        body.addView(bmsTransfersCard(), ui.lp(top = 12))

        body.addView(ui.text("Ordini arrivati", 18f, C.INK, ui.bold), ui.lp(top = 22))
        for (t in v.open) body.addView(orderCard(t), ui.lp(top = 10))
        if (v.open.isEmpty()) body.addView(emptyNote("Niente da distribuire", "Qui compaiono gli ordini che l'ufficio manda allo scanner"), ui.lp(top = 24))
        if (v.done.isNotEmpty()) {
            body.addView(ui.caption("Ultimi 7 giorni"), ui.lp(top = 22))
            val card = ui.card(18)
            card.setPadding(ui.dp(12), ui.dp(2), ui.dp(10), ui.dp(2))
            for ((k, t) in v.done.withIndex()) {
                if (k > 0) card.addView(ui.divider())
                card.addView(ui.listRow(null, t.supplier, listOfNotNull(day(t.arrivedOn)?.let { "Arrivato $it" }, "${t.lines.size} articoli", "${t.toStores} pz").joinToString(" · "),
                    C.MUTED, ui.chip("Chiuso", C.MUTED, 0xFFF1F4F8.toInt(), 11f)) {})
            }
            body.addView(card, ui.lp(top = 8))
        }
    }
    return ScrollView(this).apply { addView(body) }.keep("bms-home")
}

/**
 * «Trasferimenti dal BMS» (2026-12-19, the office: «sometimes goods leave BMS for a store»): the same page as a store's
 * «Trasferimenti», sending from BMS — «Nuovo trasferimento», «I miei trasferimenti», what the office decided to prepare.
 */
private fun MainActivity.bmsTransfersCard(): View {
    val n = BmsState.toPick ?: 0
    val r = ui.row()
    r.background = ui.bg(if (n > 0) C.BLUE_SOFT else C.CARD, 16, if (n > 0) 0xFFC6D5FF.toInt() else C.LINE)
    r.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10))
    r.addView(ui.iconBadge(Icons.SWAP, if (n > 0) C.CARD else C.BLUE_SOFT, C.BLUE_INK, 34, 18, 2.2f))
    val t = ui.col()
    t.addView(ui.text("Trasferimenti dal BMS", 14f, C.INK, ui.bold).oneLine())
    t.addView(ui.text("Nuovo trasferimento" + if (n > 0) " · $n da preparare" else " · merce ai negozi", 12f, C.BLUE_INK).oneLine(), ui.lp(top = 1))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
    if (n > 0) r.addView(ui.num("$n", 15f, C.BLUE_INK))
    r.addView(ui.icon(Icons.NEXT, C.FAINT, 16, 2.2f), LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)).apply { marginStart = ui.dp(6) })
    r.contentDescription = "Trasferimenti dal BMS"
    ui.tap(r, 16) { BmsState.page = null; showTransfers() }
    return r
}

private fun MainActivity.orderCard(t: BSplit): View {
    val c = ui.card(18)
    c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
    val r = ui.row()
    val tc = ui.col()
    tc.addView(ui.text(t.supplier.ifEmpty { "Ordine" }, 16f, C.INK, ui.bold).oneLine())
    tc.addView(ui.text(listOfNotNull(day(t.arrivedOn)?.let { "Arrivato $it" }, "${t.lines.size} articoli", "${t.pieces} pz").joinToString(" · "), 12f, C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(tc, ui.lp(w = 0, weight = 1f))
    val (lbl, fg, fill) = when {
        t.todo == 0 -> Triple("Distribuito", C.GREEN_INK, C.GREEN_SOFT)
        t.placedPieces > 0 -> Triple("In corso", C.AMBER_INK, C.AMBER_SOFT)
        else -> Triple("Da iniziare", C.BLUE_INK, C.BLUE_SOFT)
    }
    r.addView(ui.chip(lbl, fg, fill, 11f), wrapLp())
    r.addView(ui.icon(Icons.NEXT, C.FAINT, 16, 2.2f), ui.fixed(16, 16, 6))
    c.addView(r)
    c.addView(progress(t.placedPieces, maxOf(1, t.toStores), if (t.todo == 0) C.GREEN else C.BLUE), ui.lp(top = 10))
    c.addView(ui.text("${t.placedPieces} / ${t.toStores} pz distribuiti · " + t.stores.filter { it.pieces > 0 }.joinToString(" · ") { Bms.short(it.store) }, 12f, C.MUTED).oneLine(), ui.lp(top = 6))
    if (!t.note.isNullOrEmpty()) c.addView(ui.text("Nota dell'ufficio: ${t.note}", 12f, C.AMBER_INK).lines(2), ui.lp(top = 4))
    ui.tap(c, 18) { showBmsOrder(t.id) }
    return c
}

// ---------------------------------------------------------------- Negozi
internal fun MainActivity.bmsStoresTab(): View {
    BmsState.page = null
    loadBms()
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(NAV_RAISE + 24))
    body.addView(ui.text("Negozi", 28f, C.INK, ui.bold))
    body.addView(ui.text("Cosa va a ogni negozio · per il DDT", 14f, C.MUTED), ui.lp(top = 2))
    statusLine(body)
    updateBanner()?.let { body.addView(it, ui.lp(top = 14)) }
    val v = BmsState.view
    if (v != null) {
        val sums = storeSums(v)
        for (s in sums) {
            val c = ui.card(18)
            c.setPadding(ui.dp(12), ui.dp(12), ui.dp(10), ui.dp(12))
            val r = ui.row()
            r.addView(ui.initials(Bms.short(s.store), C.BLUE_INK, C.BLUE_SOFT, 44))
            val tc = ui.col()
            tc.addView(ui.text(Bms.name(s.store), 16f, C.INK, ui.bold).oneLine())
            tc.addView(ui.text("${s.products} articoli · ${s.pieces} pz" + if (s.orders > 1) " · ${s.orders} ordini" else "", 12f, C.MUTED).oneLine(), ui.lp(top = 2))
            r.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
            r.addView(stateChip(s), wrapLp())
            r.addView(ui.icon(Icons.NEXT, C.FAINT, 16, 2.2f), ui.fixed(16, 16, 6))
            c.addView(r)
            ui.tap(c, 18) { showBmsStore(s.store) }
            body.addView(c, ui.lp(top = 10))
        }
        if (sums.isEmpty()) body.addView(emptyNote("Niente da distribuire", "Nessun ordine aperto"), ui.lp(top = 24))
    }
    return ScrollView(this).apply { addView(body) }.keep("bms-stores")
}

// ---------------------------------------------------------------- one order
private fun MainActivity.pageHead(title: String, sub: String, onBack: () -> Unit): LinearLayout {
    val head = ui.col()
    head.setBackgroundColor(Color.WHITE)
    head.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    val hr = ui.row()
    hr.addView(roundBack { onBack() }, ui.fixed(40, 40))
    val hc = ui.col()
    hc.addView(ui.text(title, 19f, C.INK, ui.bold).oneLine())
    hc.addView(ui.text(sub, 12f, C.MUTED).oneLine(), ui.lp(top = 1))
    hr.addView(hc, ui.lp(w = 0, weight = 1f, start = 12))
    head.addView(hr)
    return head
}

/**
 * A line of an order (2026-12-19, BMS: «the list has layout problems»): with 4–5 stores the chips did not fit in one
 * row and were cut off. Now name (two lines) · barcode · put/total on top, and under them the five stores, always in
 * the same place (FO MA FI SM SC), aligned from line to line; green ✓ = put. `hl` = digits of the search: the end of
 * the barcode that matches is marked.
 */
private fun MainActivity.orderLine(t: BSplit, l: BLine, done: Boolean, hl: String?, onClick: () -> Unit): View {
    val box = ui.col()
    box.background = ui.bg(C.CARD, 16, C.LINE, 1)
    box.setPadding(ui.dp(10), ui.dp(8), ui.dp(12), ui.dp(9))
    val top = ui.row(Gravity.TOP)
    top.addView(ui.photo(l.ean, l.name, 48, C.MUTED), ui.fixed(48, 48))
    val c = ui.col()
    c.addView(ui.text(l.name.ifEmpty { l.ean }, 15f, C.INK, ui.bold).lines(2))
    if (l.ean.isNotEmpty()) {
        val code = android.text.SpannableString(l.ean)
        if (hl != null && Bms.endsWith(l, hl)) {
            val at = l.ean.length - hl.length
            code.setSpan(android.text.style.ForegroundColorSpan(C.INK), at, l.ean.length, 0)
            code.setSpan(android.text.style.BackgroundColorSpan(C.AMBER_SOFT), at, l.ean.length, 0)
            code.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, l.ean.length, 0)
        }
        c.addView(ui.codeText(code), ui.lp(top = 1))
    }
    if (l.counted != null) c.addView(ui.text("Contati ${l.counted} su ${l.arrived}" + if (l.by.isNotEmpty()) " · ${l.by}" else "", 12f, C.AMBER_INK).oneLine(), ui.lp(top = 2))
    top.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (done) top.addView(ui.icon(Icons.CHECK, C.GREEN, 20, 2.6f), ui.fixed(20, 20, 8))
    else {
        val put = l.alloc.entries.sumOf { (s, n) -> if (t.placed(l.key, s)) n else 0 }
        top.addView(ui.text("$put/${l.alloc.values.sum()}", 16f, C.MUTED, ui.bold), wrapLp().apply { marginStart = ui.dp(8) })
    }
    box.addView(top)
    val cells = ui.row()
    for ((k, st) in listOf("1", "2", "3", "4", "5").withIndex()) {
        val n = l.to(st)
        val cell: View = if (n <= 0) View(this) else {
            val on = t.placed(l.key, st)
            ui.text((if (on) "✓" else "") + "${Bms.short(st)} $n", 11.5f, if (on) C.GREEN_INK else C.INK, ui.mono).apply {
                gravity = Gravity.CENTER
                background = ui.bg(if (on) C.GREEN_SOFT else 0xFFEEF1F6.toInt(), 7)
                maxLines = 1
            }
        }
        cells.addView(cell, ui.lp(w = 0, h = ui.dp(24), weight = 1f, start = if (k == 0) 0 else 5))
    }
    box.addView(cells, ui.lp(top = 7))
    box.contentDescription = l.name
    ui.tap(box, 16) { onClick() }
    return box
}

private fun MainActivity.lineRow(t: BSplit, l: BLine, done: Boolean, only: String?, onClick: () -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 16, C.LINE, 1)
    r.setPadding(ui.dp(10), ui.dp(8), ui.dp(12), ui.dp(8))
    r.minimumHeight = ui.dp(76)
    r.addView(ui.photo(l.ean, l.name, 56, C.MUTED), ui.fixed(56, 56))
    val c = ui.col()
    c.addView(ui.text(l.name.ifEmpty { l.ean }, 15f, C.INK, ui.bold).lines(2))
    if (l.ean.isNotEmpty()) c.addView(ui.codeText(l.ean), ui.lp(top = 1))
    c.addView(storeChips(t, l, only), ui.lp(top = 5))
    if (l.counted != null && only == null) c.addView(ui.text("Contati ${l.counted} su ${l.arrived}" + if (l.by.isNotEmpty()) " · ${l.by}" else "", 12f, C.AMBER_INK).oneLine(), ui.lp(top = 3))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (done) r.addView(ui.icon(Icons.CHECK, C.GREEN, 20, 2.6f), ui.fixed(20, 20, 8))
    else if (only == null) {
        val put = l.alloc.entries.sumOf { (s, n) -> if (t.placed(l.key, s)) n else 0 }
        r.addView(ui.text("$put/${l.alloc.values.sum()}", 16f, C.MUTED, ui.bold), wrapLp().apply { marginStart = ui.dp(8) })
    }
    ui.tap(r, 16) { onClick() }
    return r
}

internal fun MainActivity.showBmsOrder(id: Int, openKey: String? = null) {
    val t = BmsState.view?.open?.firstOrNull { it.id == id } ?: run { BmsState.page = null; BmsState.q = null; go(MainActivity.Tab.HOME); return }
    if (BmsState.qOrder != id) { BmsState.q = null; BmsState.qOrder = id }
    val leave = { BmsState.page = null; BmsState.q = null; render() }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val stores = t.stores.filter { it.pieces > 0 }.joinToString(" · ") { Bms.short(it.store) }
    val head = pageHead(t.supplier.ifEmpty { "Ordine" }, listOfNotNull(day(t.arrivedOn)?.let { "Arrivato $it" }, "per $stores").joinToString(" · ")) { leave() }
    val pr = ui.row()
    pr.addView(progress(t.lines.size - t.todo, t.lines.size), ui.lp(w = 0, weight = 1f))
    pr.addView(ui.text("${t.lines.size - t.todo} / ${t.lines.size}", 13f, C.INK, ui.bold), wrapLp().apply { marginStart = ui.dp(10) })
    head.addView(pr, ui.lp(top = 12))
    root.addView(head)
    root.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1))

    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(16 + 64))
    val list = ui.col()
    statusLine(list)
    if (!t.note.isNullOrEmpty()) list.addView(ui.text("Nota dell'ufficio: ${t.note}", 13f, C.AMBER_INK), ui.lp(top = 8))
    val todo = t.lines.filter { !t.done(it) }
    val done = t.lines.filter { t.done(it) }
    if (todo.isNotEmpty()) list.addView(ui.caption("Da distribuire · ${todo.size}"), ui.lp(top = 12))
    for (l in todo) list.addView(orderLine(t, l, false, null) { bmsItem(t.id, l.key) }, ui.lp(top = 8))
    if (done.isNotEmpty()) list.addView(ui.caption("Fatti · ${done.size}"), ui.lp(top = 16))
    for (l in done) list.addView(orderLine(t, l, true, null) { bmsItem(t.id, l.key) }, ui.lp(top = 8))
    body.addView(list)
    // the search (2026-12-19): the lines found, the barcode's end first; the list comes back when it is closed
    val found = ui.col()
    found.visibility = View.GONE
    body.addView(found)
    fun show(q: String) {
        val text = q.trim()
        BmsState.q = q
        if (text.isEmpty()) { found.visibility = View.GONE; list.visibility = View.VISIBLE; return }
        val hits = Bms.search(t.lines, text)
        val digits = text.all { it.isDigit() }
        val ends = if (digits) hits.count { Bms.endsWith(it, text) } else 0
        found.removeAllViews()
        found.addView(ui.text(when {
            hits.isEmpty() -> "Nessun articolo con «$text»"
            ends > 0 -> "${hits.size} " + (if (hits.size == 1) "articolo" else "articoli") + " · il codice finisce con $text"
            else -> "${hits.size} " + (if (hits.size == 1) "articolo" else "articoli")
        }, 13f, C.MUTED), ui.lp(top = 12))
        for (l in hits) found.addView(orderLine(t, l, t.done(l), if (digits) text else null) { bmsItem(t.id, l.key) }, ui.lp(top = 8))
        list.visibility = View.GONE
        found.visibility = View.VISIBLE
    }
    val scroll = ScrollView(this).apply { addView(body) }.keep("bms-order-$id")
    val stage = FrameLayout(this)
    stage.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    lateinit var fab: View
    val (strip, field) = bmsSearch(BmsState.q.orEmpty(), onClose = { show(""); BmsState.q = null; fab.visibility = View.VISIBLE }, onChange = { show(it) }) {
        // «Cerca» with one product left: its card at once
        val hits = Bms.search(t.lines, BmsState.q.orEmpty())
        if (hits.size == 1) bmsItem(t.id, hits[0].key)
    }
    fab = searchButton("Cerca un articolo: anche le ultime cifre del codice") {
        fab.visibility = View.GONE
        strip.visibility = View.VISIBLE
        field.requestFocus()
        field.post { showKeyboard(field) }
    }
    stage.addView(fab, FrameLayout.LayoutParams(ui.dp(Finder.SIZE), ui.dp(Finder.SIZE), Gravity.BOTTOM or Gravity.END).apply {
        setMargins(0, 0, ui.dp(Finder.MARGIN), ui.dp(Finder.MARGIN))
    })
    root.addView(strip)
    root.addView(stage, ui.lp(h = 0, weight = 1f))
    if (BmsState.q != null) { strip.visibility = View.VISIBLE; fab.visibility = View.GONE; show(BmsState.q.orEmpty()) } else strip.visibility = View.GONE

    val dock = dockBar()
    dock.addView(ui.primary(if (todo.isEmpty()) "Tutto distribuito" else "Ancora ${todo.size} articoli", C.GREEN, todo.isEmpty(),
        whyDisabled = { toast("Scansiona o cerca un articolo per vedere dove metterlo") }) { BmsState.page = null; BmsState.q = null; go(MainActivity.Tab.STORES) })
    dock.addView(ui.text("Scansiona o cerca un articolo", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
    root.addView(dock)

    BmsState.page = { showBmsOrder(id) }
    showFull(root, dark = false) { leave() }
    restoreScrolls(root)
    pageBack = { leave() }
    scanHook = { raw -> bmsScan(raw, t.id); true }
    // typing in the search: the keyboard takes the room of the bottom bar (more lines found on the short screen)
    imeHook = { open -> dock.visibility = if (open) View.GONE else View.VISIBLE }
    if (openKey != null) main.postDelayed({ bmsItem(t.id, openKey) }, 300)
}

/**
 * The search field of a BMS order: a strip under the header. Digits first (a barcode's last digits, the usual case),
 * «ABC» = letters for the name; × clears and closes it. `onSearch` = the keyboard's «Cerca».
 */
private fun MainActivity.bmsSearch(start: String, onClose: () -> Unit, onChange: (String) -> Unit, onSearch: () -> Unit): Pair<View, EditText> {
    val strip = ui.col()
    strip.setBackgroundColor(C.CANVAS)
    strip.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), 0)
    val box = FrameLayout(this)
    box.background = ui.bg(C.CARD, 14, C.LINE)
    box.addView(ui.icon(Icons.SEARCH, C.MUTED, 20, 2.2f),
        FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
    val digits = InputType.TYPE_CLASS_NUMBER
    val letters = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    val field = EditText(this).apply {
        hint = "Ultime cifre del codice"
        setHintTextColor(C.FAINT); setTextColor(C.INK); textSize = 16f; background = null; setSingleLine()
        typeface = ui.mono
        inputType = if (start.isEmpty() || start.trim().all { it.isDigit() }) digits else letters
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setPadding(0, 0, 0, 0)
        setText(start)
        setSelection(start.length)
    }
    val abc = ui.text(if (field.inputType == digits) "ABC" else "123", 12f, C.MUTED, ui.bold).apply {
        gravity = Gravity.CENTER; background = ui.bg(C.CANVAS, 8); setPadding(ui.dp(8), 0, ui.dp(8), 0)
        contentDescription = "Cambia tastiera"
    }
    ui.tap(abc, 8) {
        val toLetters = field.inputType == digits
        field.inputType = if (toLetters) letters else digits
        field.hint = if (toLetters) "Nome o codice" else "Ultime cifre del codice"
        abc.text = if (toLetters) "123" else "ABC"
        field.setSelection(field.text.length)
        field.requestFocus()
        showKeyboard(field)
    }
    val clear = ui.icon(Icons.CLOSE, C.MUTED, 36, 2.2f).apply {
        setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)); contentDescription = "Chiudi la ricerca"
    }
    field.setOnFocusChangeListener { _, has -> box.background = if (has) ui.bg(C.CARD, 14, C.BLUE, 2) else ui.bg(C.CARD, 14, C.LINE) }
    field.setOnEditorActionListener { v, _, _ -> hideKeyboard(v); v.clearFocus(); focusSink(); onSearch(); true }
    field.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(e: android.text.Editable?) { onChange(e?.toString().orEmpty()) }
    })
    ui.tap(clear, 999) { field.setText(""); hideKeyboard(field); field.clearFocus(); focusSink(); strip.visibility = View.GONE; onClose() }
    box.addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
        marginStart = ui.dp(44); marginEnd = ui.dp(96)
    })
    box.addView(abc, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, ui.dp(28), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(46) })
    box.addView(clear, FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(6) })
    box.setOnClickListener { field.requestFocus(); showKeyboard(field) }
    strip.addView(box, ui.lp(h = ui.dp(48)))
    return strip to field
}

// ---------------------------------------------------------------- scan → where it goes
/** A scan on any BMS page: the product's card (in this order first). */
internal fun MainActivity.bmsScan(raw: String, prefer: Int? = null) {
    val v = BmsState.view ?: run { beep(Kind.UNKNOWN); toast("Aspetta: sto caricando gli ordini"); loadBms(true); return }
    val hits = Bms.find(v, raw).sortedBy { if (it.first.id == prefer) 0 else 1 }
    if (hits.isEmpty()) { beep(Kind.UNKNOWN); toast("Non è in nessun ordine da distribuire"); return }
    beep(Kind.ORDER)
    val still = hits.filter { !it.first.done(it.second) }
    val pick = when {
        hits.size == 1 -> hits[0]
        still.size == 1 -> still[0]
        prefer != null && still.count { it.first.id == prefer } == 1 -> still.first { it.first.id == prefer }
        else -> null
    }
    if (pick != null) {
        if (pick.first.id == prefer) bmsItem(pick.first.id, pick.second.key) else showBmsOrder(pick.first.id, pick.second.key)
        return
    }
    val l0 = hits[0].second
    ui.choose("In più ordini", "Quale ordine?", ui.leadPhoto(l0.ean, l0.name), hits.map { (t, l) ->
        Opt(t.supplier, listOfNotNull(day(t.arrivedOn)?.let { "Arrivato $it" }, "${l.have} pz", if (t.done(l)) "già messo" else null).joinToString(" · "),
            Icons.BOX, C.BLUE, C.BLUE_SOFT) { showBmsOrder(t.id, l.key) }
    })
}

/** The product's card: one tile per store (tap = put there / not yet), «Resta in BMS», the two actions, «Messo tutto». */
private fun MainActivity.bmsItem(id: Int, key: String) {
    val t0 = BmsState.view?.open?.firstOrNull { it.id == id } ?: return
    val l0 = t0.lines.firstOrNull { it.key == key } ?: return
    val sub = listOfNotNull(l0.ean.ifEmpty { null }, if (l0.pack > 1) "${l0.pack} pz/collo" else null).joinToString(" · ")
    val s = Sheet(ui, l0.name.ifEmpty { l0.ean }, sub, ui.leadPhoto(l0.ean, l0.name))
    val grid = ui.col()
    val foot = ui.col()
    fun cur() = BmsState.view?.open?.firstOrNull { it.id == id }
    lateinit var paint: () -> Unit
    paint = {
        val t = cur()
        val l = t?.lines?.firstOrNull { it.key == key }
        grid.removeAllViews()
        foot.removeAllViews()
        if (t != null && l != null) {
            grid.addView(ui.text("Arrivati ${l.arrived} pz" + (Bms.boxes(l.arrived, l.pack).takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") +
                (l.counted?.let { " · contati $it" } ?: ""), 14f, if (l.counted != null) C.AMBER_INK else C.INK, ui.bold))
            grid.addView(ui.caption("Metti nei negozi"), ui.lp(top = 12))
            val cells = ArrayList<View>()
            for ((st, n) in l.alloc) {
                if (n <= 0) continue
                val on = t.placed(l.key, st)
                val locked = t.store(st)?.ddt != null
                val c = ui.col()
                c.background = ui.bg(if (on) 0xFFEFFAF4.toInt() else C.CARD, 18, if (on) C.GREEN else C.LINE, if (on) 2 else 1)
                c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
                val hr = ui.row()
                hr.addView(ui.text(Bms.name(st), 13f, if (on) C.GREEN_INK else C.MUTED, ui.bold).apply { letterSpacing = 0.04f }.oneLine(), ui.lp(w = 0, weight = 1f))
                hr.addView(if (on) ui.iconBadge(Icons.CHECK, C.GREEN, Color.WHITE, 26, 15, 2.6f) else View(this).apply { background = ui.bg(Color.TRANSPARENT, 999, C.LINE2, 2) }, ui.fixed(26, 26))
                c.addView(hr)
                val nr = ui.row(Gravity.BOTTOM)
                nr.addView(ui.text("$n", 32f, C.INK, ui.bold).apply { includeFontPadding = false })
                nr.addView(ui.text(" pz", 15f, C.MUTED, ui.bold), wrapLp())
                c.addView(nr, ui.lp(top = 4))
                c.addView(ui.text(if (locked) "DDT già fatto" else Bms.boxes(n, l.pack).ifEmpty { " " }, 12f, C.MUTED).oneLine(), ui.lp(top = 2))
                c.contentDescription = Bms.name(st)
                ui.tap(c, 18) {
                    if (locked) { toast("${Bms.name(st)}: il DDT è già stato fatto"); return@tap }
                    c.haptic()
                    sendBms(t, JSONObject().put("kind", if (on) "unplaced" else "placed").put("line", l.key).put("stores", JSONArray(listOf(st))))
                    paint()
                }
                cells.add(c)
            }
            val bms = ui.col()
            bms.background = ui.bg(0xFFF6F7FA.toInt(), 18, C.LINE)
            bms.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
            bms.addView(ui.text("RESTA IN BMS", 13f, C.FAINT, ui.bold).apply { letterSpacing = 0.04f }.oneLine())
            val br = ui.row(Gravity.BOTTOM)
            br.addView(ui.text("${l.bms}", 32f, if (l.bms > 0) C.INK else C.FAINT, ui.bold).apply { includeFontPadding = false })
            br.addView(ui.text(" pz", 15f, C.FAINT, ui.bold), wrapLp())
            bms.addView(br, ui.lp(top = 4))
            bms.addView(ui.text(Bms.boxes(l.bms, l.pack).ifEmpty { " " }, 12f, C.MUTED).oneLine(), ui.lp(top = 2))
            cells.add(bms)
            for (k in cells.indices step 2) {
                val r = ui.row(Gravity.TOP)
                r.addView(cells[k], ui.lp(w = 0, weight = 1f))
                if (k + 1 < cells.size) r.addView(cells[k + 1], ui.lp(w = 0, weight = 1f, start = 10)) else r.addView(View(this), ui.lp(w = 0, h = 1, weight = 1f, start = 10))
                grid.addView(r, ui.lp(top = if (k == 0) 8 else 10))
            }
            val acts = ui.row()
            acts.addView(ui.iconButton("Quantità diversa", Icons.ALERT, C.CARD, C.INK, outline = C.LINE2, size = 14f) { s.close(); bmsQty(id, key) }, ui.lp(w = 0, h = ui.dp(48), weight = 1f))
            acts.addView(ui.iconButton("Chiedi all'ufficio", Icons.CHAT, C.CARD, C.INK, outline = C.LINE2, size = 14f) { s.close(); bmsAsk(id, key) }, ui.lp(w = 0, h = ui.dp(48), weight = 1f, start = 10))
            grid.addView(acts, ui.lp(top = 14))
            val left = l.alloc.filter { (st, n) -> n > 0 && !t.placed(l.key, st) && t.store(st)?.ddt == null }.keys.toList()
            val pcs = l.alloc.filterKeys { it in left }.values.sum()
            if (left.isNotEmpty()) {
                foot.addView(ui.primary("Messo tutto · $pcs pz", C.GREEN, true, Icons.CHECK) {
                    sendBms(t, JSONObject().put("kind", "placed").put("line", l.key).put("stores", JSONArray(left)))
                    s.close()
                }, ui.lp(top = 12))
                foot.addView(ui.text("Tocca un negozio per segnarlo uno alla volta", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
            } else foot.addView(ui.primary("Fatto", C.NAVY, true, Icons.CHECK) { s.close() }, ui.lp(top = 12))
        }
    }
    s.body.addView(grid)
    s.foot.addView(foot)
    paint()
    s.dialog.setOnDismissListener { BmsState.page?.invoke() }
    s.show()
    if (TestHook.open == "qty") { TestHook.open = null; main.postDelayed({ s.close(); bmsQty(id, key) }, 500) }
}

/** «Quantità diversa»: the pieces of every store and of BMS, changed here; they count at once. */
private fun MainActivity.bmsQty(id: Int, key: String) {
    val t = BmsState.view?.open?.firstOrNull { it.id == id } ?: return
    val l = t.lines.firstOrNull { it.key == key } ?: return
    val s = Sheet(ui, "Quantità diversa", "${l.name.ifEmpty { l.ean }} · arrivati ${l.arrived} pz", ui.leadPhoto(l.ean, l.name))
    val stores = t.stores.map { it.store }.filter { t.store(it)?.ddt == null || l.to(it) > 0 }
    val vals = LinkedHashMap<String, Int>().apply { for (st in stores) put(st, l.to(st)); put("bms", l.bms) }
    val total = ui.text("", 15f, C.INK, ui.bold)
    val warn = ui.text("", 13f, C.AMBER_INK)
    fun sum() = vals.values.sum()
    fun refresh() {
        total.text = "Contati ${sum()} pz"
        warn.text = if (sum() != l.arrived) "Il programma ne aspetta ${l.arrived}: l'ufficio vede la differenza" else "Stesso totale: cambia solo dove vanno"
        warn.setTextColor(if (sum() != l.arrived) C.AMBER_INK else C.MUTED)
    }
    s.body.addView(total)
    s.body.addView(warn, ui.lp(top = 2))
    for ((k, _) in vals) {
        val r = ui.row()
        r.setPadding(0, ui.dp(6), 0, ui.dp(6))
        val locked = k != "bms" && t.store(k)?.ddt != null
        val name = if (k == "bms") "Resta in BMS" else Bms.name(k)
        val lc = ui.col()
        lc.addView(ui.text(name, 15f, C.INK, ui.bold).oneLine())
        lc.addView(ui.text(if (locked) "DDT già fatto" else if (k == "bms") "in magazzino" else "il programma: ${l.to(k)} pz", 12f, C.MUTED).oneLine())
        r.addView(lc, ui.lp(w = 0, weight = 1f))
        if (locked) r.addView(ui.text("${vals[k]} pz", 16f, C.MUTED, ui.bold), wrapLp())
        else {
            val st = Stepper(ui, { vals[k] ?: 0 }, { n -> vals[k] = n }, 0, 40, 18f, name, { refresh() }, {})
            r.addView(st.view, LinearLayout.LayoutParams(ui.dp(132), ui.dp(40)))
        }
        s.body.addView(r, ui.lp(top = 6))
    }
    refresh()
    s.body.addView(ui.text("Vale subito: non serve la conferma dell'ufficio", 12f, C.MUTED), ui.lp(top = 10))
    s.buttons("Salva", C.BLUE, Icons.CHECK) {
        val max = maxOf(l.arrived * 2, l.arrived + 10)
        if (sum() > max) { toast("${sum()} pz: ne sono arrivati ${l.arrived}. Controlla il numero"); return@buttons }
        val a = JSONObject()
        for ((k, n) in vals) if (k != "bms") a.put(k, n)
        s.close()
        sendBms(t, JSONObject().put("kind", "qty").put("line", l.key).put("alloc", a).put("bms", vals["bms"] ?: 0))
    }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.dialog.setOnDismissListener { BmsState.page?.invoke() }
    s.show()
}

private fun MainActivity.textField(value: String, hint: String, multi: Boolean = false): EditText = EditText(this).apply {
    setText(value)
    this.hint = hint
    if (multi) { minLines = 2; maxLines = 4 } else setSingleLine()
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
    textSize = 16f
    setTextColor(C.INK)
    background = ui.bg(C.CARD, 14, C.LINE2)
    setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
}

/** «Chiedi all'ufficio»: one line to the office about this product (it arrives in the program). */
private fun MainActivity.bmsAsk(id: Int, key: String) {
    val t = BmsState.view?.open?.firstOrNull { it.id == id } ?: return
    val l = t.lines.firstOrNull { it.key == key } ?: return
    val s = Sheet(ui, "Chiedi all'ufficio", l.name.ifEmpty { l.ean }, ui.leadPhoto(l.ean, l.name))
    val f = textField("", "Cosa c'è? (es. scatola rotta, colore diverso)", true)
    s.body.addView(f)
    s.buttons("Invia", C.BLUE, Icons.SEND) {
        val txt = f.text.toString().trim()
        if (txt.isEmpty()) { toast("Scrivi cosa c'è"); return@buttons }
        hideKeyboard(f)
        s.close()
        sendBms(t, JSONObject().put("kind", "note").put("line", l.key).put("text", txt.take(500)))
        toast("Inviato all'ufficio")
    }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.dialog.setOnDismissListener { BmsState.page?.invoke() }
    s.show()
    f.requestFocus()
    f.post { showKeyboard(f) }
}

// ---------------------------------------------------------------- one store
internal fun MainActivity.showBmsStore(st: String) {
    val v = BmsState.view ?: return
    val orders = v.open.filter { (it.store(st)?.pieces ?: 0) > 0 }
    val products = orders.sumOf { it.store(st)!!.products }
    val pieces = orders.sumOf { it.store(st)!!.pieces }
    val todo = orders.sumOf { it.store(st)!!.todo }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(pageHead("Per ${Bms.name(st)}", "$products articoli · $pieces pz" + if (orders.size > 1) " · ${orders.size} ordini" else "") { BmsState.page = null; render() })
    root.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1))
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(16))
    statusLine(body)
    for (t in orders) {
        val info = t.store(st)!!
        val state = when { info.ddt != null -> " · DDT fatto"; info.readyBy != null -> " · pronto"; else -> "" }
        body.addView(ui.caption(t.supplier + (day(t.arrivedOn)?.let { " · $it" } ?: "") + state), ui.lp(top = 14))
        for (l in t.lines.filter { it.to(st) > 0 }) {
            val on = t.placed(l.key, st)
            body.addView(lineRow(t, l, on, st) {
                if (info.ddt != null) { toast("Il DDT è già stato fatto"); return@lineRow }
                sendBms(t, JSONObject().put("kind", if (on) "unplaced" else "placed").put("line", l.key).put("stores", JSONArray(listOf(st))))
            }, ui.lp(top = 8))
        }
    }
    if (orders.isEmpty()) body.addView(emptyNote("Niente per ${Bms.name(st)}", "Nessun ordine aperto per questo negozio"), ui.lp(top = 24))
    root.addView(ScrollView(this).apply { addView(body) }.keep("bms-store-$st"), ui.lp(h = 0, weight = 1f))

    val dock = dockBar()
    val open = orders.filter { it.store(st)!!.ddt == null }
    val notReady = open.filter { it.store(st)!!.readyBy == null }
    when {
        orders.isEmpty() -> {}
        open.isEmpty() -> dock.addView(ui.primary("DDT fatto dall'ufficio", C.GREEN, false) {}, ui.lp())
        notReady.isEmpty() -> {
            dock.addView(ui.primary("Pronto · l'ufficio fa il DDT", C.GREEN, false) {})
            dock.addView(ui.ghost("Non ancora pronto", C.RED_INK) {
                for (t in open) sendBms(t, JSONObject().put("kind", "unready").put("stores", JSONArray(listOf(st))))
            }, ui.lp(top = 4))
        }
        else -> {
            dock.addView(ui.primary(if (todo > 0) "Mancano $todo articoli" else "Pronto · fai il DDT", C.GREEN, todo == 0,
                whyDisabled = { toast("Metti prima tutti gli articoli di ${Bms.name(st)}") }) { askReady(st, notReady) })
            dock.addView(ui.text("L'ufficio vede subito che ${Bms.name(st)} è pronto", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
        }
    }
    root.addView(dock)
    BmsState.page = { showBmsStore(st) }
    showFull(root, dark = false) { BmsState.page = null; render() }
    restoreScrolls(root)
    pageBack = { BmsState.page = null; render() }
    scanHook = { raw -> bmsScan(raw); true }
}

/** «Pronto»: who prepared it (remembered on the scanner), then the office makes the DDT. */
private fun MainActivity.askReady(st: String, orders: List<BSplit>) {
    val s = Sheet(ui, "${Bms.name(st)} è pronto?", "Tutti gli articoli sono al loro posto. L'ufficio prepara la lista per il DDT.")
    val f = textField(api.counter, "Chi ha preparato")
    s.body.addView(f)
    s.buttons("Pronto", C.GREEN, Icons.CHECK) {
        val by = f.text.toString().trim()
        if (by.length < 2) { toast("Scrivi chi ha preparato"); return@buttons }
        api.counter = by
        hideKeyboard(f)
        s.close()
        for (t in orders) sendBms(t, JSONObject().put("kind", "ready").put("stores", JSONArray(listOf(st))))
    }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.show()
}
