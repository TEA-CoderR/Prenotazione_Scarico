package it.casate.scanner

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The pages of the BMS warehouse in the look of 2026-12-27: Oggi, Negozi, an order, a store. Data, sending and the
 * product's card (what a scan opens: it keeps its own look) are in BmsScreen.kt.
 */

/** Loading / no connection / changes waiting to be sent: one line at the top of the BMS pages. */
private fun MainActivity.status5(body: LinearLayout) {
    val q = bmsWaiting()
    val (s, color) = when {
        q > 0 -> "$q " + (if (q == 1) "modifica" else "modifiche") + " da inviare · " + (if (offline) "senza connessione" else "invio…") to K5.AMBER
        BmsState.err != null -> BmsState.err!! to K5.RED
        BmsState.view == null -> "Caricamento…" to K5.GREY
        else -> return
    }
    body.addView(v5.text(s, 13f, color, 600, line = 1.35f), ui.lp(top = 12).apply { marginStart = ui.dp(20); marginEnd = ui.dp(20) })
}

/** Small white tag of a store («FO»). */
private fun MainActivity.tag5(s: String): TextView = v5.text(s, 11.5f, K5.INK, 700).oneLine().apply {
    background = ui.bg(Color.WHITE, 7); setPadding(ui.dp(7), ui.dp(3), ui.dp(7), ui.dp(3))
}

/** «FO 10» of a line: white, green with its tick when put. */
private fun MainActivity.put5(s: String, n: Int, on: Boolean): View {
    val r = ui.row()
    r.background = ui.bg(if (on) 0xFFE3F5EC.toInt() else Color.WHITE, 8)
    r.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
    if (on) r.addView(v5.icon(I5.CHECK, 12, K5.GREEN, 3f))
    r.addView(v5.text("$s $n", 12f, if (on) K5.GREEN else K5.MUT, 600).oneLine(), ui.lp(w = ui.WRAP, start = if (on) 3 else 0))
    return r
}

// ---------------------------------------------------------------- Oggi
internal fun MainActivity.bmsHome(): View {
    BmsState.page = null
    loadBms()
    val body = ui.col()
    val now = Instant.now().atZone(rome)
    val who = ui.col()
    who.setPadding(ui.dp(22), ui.dp(14), ui.dp(12), 0)
    who.addView(v5.text(if (isManager) managerSubtitle(now.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN)))
        else now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN)).replaceFirstChar { it.uppercase() }, 14f, K5.GREY, 500).oneLine())
    val name = ui.row()
    name.addView(v5.text("BMS", 32f, K5.INK, 800, -0.03f).oneLine(), ui.lp(w = ui.WRAP))
    name.addView(v5.icon(I5.DOWN, 20, K5.FAINT, 2.4f), ui.fixed(20, 20, 6))
    who.addView(name)
    who.contentDescription = "Menu dello scanner"
    ui.tap(who, 12) { if (isManager) switchSheet() else menu() }
    body.addView(who)
    status5(body)
    updateBanner()?.let { body.addView(it, v5.grpLp(16)) }
    val v = BmsState.view
    if (v != null) {
        val sums = storeSums(v)
        val ready = sums.filter { it.ready == it.orders && it.ddt < it.orders }
        val top = box5()
        top.orientation = LinearLayout.HORIZONTAL
        fun number(n: Int, label: String, sub: String, onClick: (() -> Unit)?) {
            val c = ui.col()
            c.addView(v5.text("$n", 34f, K5.INK, 800, -0.03f).oneLine())
            c.addView(v5.text(label, 13.5f, K5.INK, 600).oneLine(), ui.lp(top = 8))
            c.addView(v5.text(sub, 12.5f, K5.GREY, 500).oneLine(), ui.lp(top = 1))
            c.contentDescription = label
            if (onClick != null) ui.tap(c, 12) { onClick() }
            if (top.childCount > 0) top.addView(View(this).apply { setBackgroundColor(K5.DIV) }, LinearLayout.LayoutParams(ui.dp(1), ui.MATCH).apply { marginEnd = ui.dp(16) })
            top.addView(c, ui.lp(w = 0, weight = 1f))
        }
        val open = v.open.count { it.todo > 0 }
        number(open, if (open == 1) "ordine da distribuire" else "ordini da distribuire",
            "${v.open.sumOf { it.pieces - it.placedPieces - it.lines.sumOf { l -> l.bms } }.coerceAtLeast(0)} pz da mettere", null)
        number(ready.size, if (ready.size == 1) "negozio pronto" else "negozi pronti",
            if (ready.isEmpty()) "per il DDT" else "per il DDT · " + ready.joinToString(" ") { Bms.short(it.store) }) { go(MainActivity.Tab.STORES) }
        body.addView(top, v5.grpLp(22))

        body.addView(v5.sec("Ordini arrivati", "${v.open.size}"))
        val g = v5.grp()
        for (t in v.open) g.addView(orderRow5(t))
        if (v.open.isEmpty()) g.addView(v5.empty("Niente da distribuire").apply { setPadding(ui.dp(16), ui.dp(22), ui.dp(16), ui.dp(22)) })
        body.addView(g, v5.grpLp())

        // goods leaving BMS for a store: the same page as a store's «Trasferimenti»
        body.addView(v5.sec("Anche qui"))
        val n = BmsState.toPick ?: 0
        val o = v5.grp()
        o.addView(v5.row(v5.icon(I5.SWAP, 24, K5.INK, 1.8f), "Trasferimenti dal BMS", "Nuovo trasferimento" + if (n > 0) " · $n da preparare" else " · merce ai negozi",
            size = 15f, trail = if (n > 0) v5.text("$n", 15f, K5.BLUE, 800) else null) { BmsState.page = null; showTransfers() })
        body.addView(o, v5.grpLp())

        if (v.done.isNotEmpty()) {
            body.addView(v5.sec("Ultimi 7 giorni"))
            val d = v5.grp()
            for (t in v.done) d.addView(v5.row(v5.mark(t.supplier, 36), t.supplier,
                listOfNotNull(bmsDay(t.arrivedOn)?.let { "Arrivato $it" }, "${t.lines.size} articoli", "${t.toStores} pz").joinToString(" · "),
                size = 15f, trail = v5.state("Chiuso")))
            body.addView(d, v5.grpLp())
        }
    }
    return v5.page(null, body, keep = "bms-home")
}

/** An order: logo · supplier · state · what it is · the stores · how much is put. */
private fun MainActivity.orderRow5(t: BSplit): View {
    val r = ui.row(Gravity.TOP)
    r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    val logo = v5.mark(t.supplier, 36)
    if (logo != null) r.addView(logo)
    val c = ui.col()
    val h = ui.row()
    h.addView(v5.text(t.supplier.ifEmpty { "Ordine" }, 15f, K5.INK, 600).oneLine(), ui.lp(w = 0, weight = 1f))
    val (label, color) = when {
        t.todo == 0 -> "Distribuito" to K5.GREEN
        t.placedPieces > 0 -> "In corso" to K5.AMBER
        else -> "Da iniziare" to K5.GREY
    }
    h.addView(v5.text(label, 12.5f, color, 600).oneLine(), ui.lp(w = ui.WRAP, start = 8))
    c.addView(h)
    c.addView(v5.text(listOfNotNull(bmsDay(t.arrivedOn)?.let { "Arrivato $it" }, "${t.lines.size} articoli", "${t.pieces} pz").joinToString(" · "), 13.5f, K5.MUT, 400).lines(2), ui.lp(top = 2))
    val tags = ui.row()
    for (s in t.stores.filter { it.pieces > 0 }) tags.addView(tag5(Bms.short(s.store)), ui.lp(w = ui.WRAP, start = if (tags.childCount == 0) 0 else 5))
    c.addView(tags, ui.lp(top = 7))
    val p = ui.row()
    p.addView(v5.bar(t.placedPieces, maxOf(1, t.toStores), if (t.todo == 0) K5.GREEN else K5.BLUE), ui.lp(w = 0, h = ui.dp(5), weight = 1f))
    p.addView(v5.text("${t.placedPieces} / ${t.toStores} pz distribuiti", 12f, K5.MUT, 600).oneLine(), ui.lp(w = ui.WRAP, start = 10))
    c.addView(p, ui.lp(top = 8))
    if (!t.note.isNullOrEmpty()) c.addView(v5.text("Nota dell'ufficio: ${t.note}", 12.5f, K5.AMBER, 600).lines(2), ui.lp(top = 6))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = if (logo != null) 14 else 0))
    r.addView(v5.chev(), ui.fixed(18, 18, 14).apply { topMargin = ui.dp(8) })
    r.contentDescription = t.supplier
    return ui.tap(r, 0) { showBmsOrder(t.id) }
}

// ---------------------------------------------------------------- Negozi
internal fun MainActivity.bmsStoresTab(): View {
    BmsState.page = null
    loadBms()
    val head = ui.col()
    head.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), 0)
    head.addView(v5.big("Negozi"))
    head.addView(v5.text("Cosa va a ogni negozio · per il DDT", 14f, K5.MUT, 500), ui.lp(top = 2))
    val body = ui.col()
    status5(body)
    updateBanner()?.let { body.addView(it, v5.grpLp(14)) }
    BmsState.view?.let { v ->
        val sums = storeSums(v)
        val g = v5.grp()
        for (s in sums) {
            val (label, color) = when {
                s.ddt == s.orders -> "DDT fatto" to K5.GREY
                s.ready == s.orders -> "Pronto per DDT" to K5.GREEN
                s.todo < s.products -> "Mancano ${s.todo} articoli" to K5.AMBER
                else -> "Da iniziare" to K5.GREY
            }
            g.addView(v5.row(v5.icon(I5.STORE, 24, K5.INK, 1.8f), Bms.name(s.store),
                "${s.products} articoli · ${s.pieces} pz" + if (s.orders > 1) " · ${s.orders} ordini" else "", size = 15f,
                trail = v5.text(label, 12.5f, color, 600).oneLine()) { showBmsStore(s.store) })
        }
        if (sums.isEmpty()) body.addView(v5.empty("Niente da distribuire\nNessun ordine aperto")) else body.addView(g, v5.grpLp(14))
    }
    return v5.page(head, body, keep = "bms-stores")
}

// ---------------------------------------------------------------- one order
/** A product of an order: photo · name · code · its stores (green = put) · put / total. `hl` = digits searched, marked in the code. */
private fun MainActivity.line5(t: BSplit, l: BLine, done: Boolean, hl: String?, onClick: () -> Unit): View {
    val r = ui.row(if (done) Gravity.CENTER_VERTICAL else Gravity.TOP)
    r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    r.addView(v5.photo(l.ean, l.name, 48))
    val c = ui.col()
    c.addView(v5.text(l.name.ifEmpty { l.ean }, 14.5f, if (done) K5.FAINT else K5.INK, 600, line = 1.25f).lines(3))
    if (l.ean.isNotEmpty()) {
        val code = android.text.SpannableString(l.ean)
        if (hl != null && Bms.endsWith(l, hl)) {
            val at = l.ean.length - hl.length
            code.setSpan(android.text.style.ForegroundColorSpan(K5.INK), at, l.ean.length, 0)
            code.setSpan(android.text.style.BackgroundColorSpan(0xFFFFE9B8.toInt()), at, l.ean.length, 0)
        }
        c.addView(v5.mono(code, 11.5f, 0xFFA0A6B1.toInt()), ui.lp(top = 2))
    }
    if (l.counted != null) c.addView(v5.text("Contati ${l.counted} su ${l.arrived}" + if (l.by.isNotEmpty()) " · ${l.by}" else "", 12f, K5.AMBER, 600).oneLine(), ui.lp(top = 2))
    if (!done) {
        val tags = FlowLayout(this, ui.dp(6), ui.dp(6))
        for ((s, n) in l.alloc) if (n > 0) tags.addView(put5(Bms.short(s), n, t.placed(l.key, s)))
        c.addView(tags, ui.lp(top = 7))
    }
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (done) r.addView(v5.icon(I5.CHECK, 22, K5.GREEN, 2.6f), ui.fixed(22, 22, 12))
    else {
        val put = l.alloc.entries.sumOf { (s, n) -> if (t.placed(l.key, s)) n else 0 }
        val s = android.text.SpannableString("$put / ${l.alloc.values.sum()}")
        s.setSpan(android.text.style.ForegroundColorSpan(0xFFA0A6B1.toInt()), "$put".length, s.length, 0)
        r.addView(v5.text(s, 16f, if (put > 0) K5.BLUE else K5.CHEV, 800).oneLine(), ui.lp(w = ui.WRAP, start = 12))
    }
    r.contentDescription = l.name
    return ui.tap(r, 0) { onClick() }
}

internal fun MainActivity.showBmsOrder(id: Int, openKey: String? = null) {
    val t = BmsState.view?.open?.firstOrNull { it.id == id } ?: run { BmsState.page = null; BmsState.q = null; go(MainActivity.Tab.HOME); return }
    if (BmsState.qOrder != id) { BmsState.q = null; BmsState.qOrder = id }
    val leave = { BmsState.page = null; BmsState.q = null; render() }
    val head = ui.col()
    head.addView(v5.hdr(t.supplier.ifEmpty { "Ordine" }) { leave() })
    val under = ui.col()
    under.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(6))
    under.addView(v5.text(listOfNotNull(bmsDay(t.arrivedOn)?.let { "Arrivato $it" }, "per " + t.stores.filter { it.pieces > 0 }.joinToString(" ") { Bms.short(it.store) }).joinToString(" · "),
        13.5f, K5.GREY, 500).oneLine())
    val pr = ui.row()
    pr.addView(v5.bar(t.lines.size - t.todo, t.lines.size), ui.lp(w = 0, h = ui.dp(6), weight = 1f))
    pr.addView(v5.text("${t.lines.size - t.todo} / ${t.lines.size}", 13f, K5.INK, 700), ui.lp(w = ui.WRAP, start = 10))
    under.addView(pr, ui.lp(top = 10))
    head.addView(under)

    val list = ui.col()
    status5(list)
    if (!t.note.isNullOrEmpty()) list.addView(v5.text("Nota dell'ufficio: ${t.note}", 13f, K5.AMBER, 600, line = 1.35f), ui.lp(top = 10).apply { marginStart = ui.dp(20); marginEnd = ui.dp(20) })
    val todo = t.lines.filter { !t.done(it) }
    val done = t.lines.filter { t.done(it) }
    fun part(title: String, lines: List<BLine>, ok: Boolean) {
        if (lines.isEmpty()) return
        list.addView(v5.sec(title, "${lines.size}"))
        val g = v5.grp()
        for (l in lines) g.addView(line5(t, l, ok, null) { bmsItem(t.id, l.key) })
        list.addView(g, v5.grpLp())
    }
    part("Da distribuire", todo, false)
    part("Fatti", done, true)
    // the search: the lines found, the barcode's end first; the list comes back when it is closed
    val found = ui.col()
    found.visibility = View.GONE
    val body = ui.col()
    body.addView(list)
    body.addView(found)
    fun show(q: String) {
        val text = q.trim()
        BmsState.q = q
        if (text.isEmpty()) { found.visibility = View.GONE; list.visibility = View.VISIBLE; return }
        val hits = Bms.search(t.lines, text)
        val digits = text.all { it.isDigit() }
        val ends = if (digits) hits.count { Bms.endsWith(it, text) } else 0
        val many = "${hits.size} " + (if (hits.size == 1) "articolo" else "articoli")
        found.removeAllViews()
        found.addView(v5.sec(when { hits.isEmpty() -> "Nessun articolo con «$text»"; ends > 0 -> "$many · il codice finisce con $text"; else -> many }, top = 14))
        if (hits.isNotEmpty()) {
            val g = v5.grp()
            for (l in hits) g.addView(line5(t, l, t.done(l), if (digits) text else null) { bmsItem(t.id, l.key) })
            found.addView(g, v5.grpLp())
        }
        list.visibility = View.GONE
        found.visibility = View.VISIBLE
    }
    lateinit var find: View
    val (strip, field) = search5(BmsState.q.orEmpty(), onClose = { show(""); BmsState.q = null; find.visibility = View.VISIBLE }, onChange = { show(it) }) {
        // «Cerca» with one product left: its card at once
        val hits = Bms.search(t.lines, BmsState.q.orEmpty())
        if (hits.size == 1) bmsItem(t.id, hits[0].key)
    }
    head.addView(strip)

    val row = ui.row()
    find = FrameLayout(this).apply {
        background = ui.bg(K5.CARD, 16)
        addView(v5.icon(I5.SEARCH, 22, K5.INK), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER))
        contentDescription = "Cerca un articolo: anche le ultime cifre del codice"
    }
    ui.tap(find, 16) {
        find.visibility = View.GONE
        strip.visibility = View.VISIBLE
        field.requestFocus()
        field.post { showKeyboard(field) }
    }
    row.addView(find, LinearLayout.LayoutParams(ui.dp(64), ui.dp(52)).apply { marginEnd = ui.dp(10) })
    row.addView(if (todo.isEmpty()) v5.btn("Tutto distribuito", K5.GREEN) { BmsState.page = null; BmsState.q = null; go(MainActivity.Tab.STORES) }
        else notYet(if (todo.size == 1) "Ancora 1 articolo" else "Ancora ${todo.size} articoli", "Scansiona o cerca un articolo per vedere dove metterlo"), ui.lp(w = 0, h = ui.dp(52), weight = 1f))
    val dock = v5.dock(row)
    if (BmsState.q != null) { strip.visibility = View.VISIBLE; find.visibility = View.GONE; show(BmsState.q.orEmpty()) } else strip.visibility = View.GONE

    BmsState.page = { showBmsOrder(id) }
    val root = v5.page(head, body, dock, keep = "bms-order-$id")
    v5.open(root) { leave() }
    restoreScrolls(root)
    scanHook = { raw -> bmsScan(raw, t.id); true }
    // typing in the search: the keyboard takes the room of the bottom bar (more lines found on the short screen)
    imeHook = { open -> dock.visibility = if (open) View.GONE else View.VISIBLE }
    if (openKey != null) main.postDelayed({ bmsItem(t.id, openKey) }, 300)
}

/**
 * The search field of an order, under its title. Digits first (a barcode's last digits, the usual case), «ABC» = letters
 * for the name; × clears and closes it. `onSearch` = the keyboard's «Cerca».
 */
private fun MainActivity.search5(start: String, onClose: () -> Unit, onChange: (String) -> Unit, onSearch: () -> Unit): Pair<View, EditText> {
    val digits = InputType.TYPE_CLASS_NUMBER
    val letters = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    val strip = ui.col()
    strip.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(4))
    val r = ui.row()
    r.background = ui.bg(K5.CARD, 14)
    r.setPadding(ui.dp(14), 0, ui.dp(5), 0)
    r.addView(v5.icon(I5.SEARCH, 20, K5.FAINT))
    val field = v5.edit("Ultime cifre del codice", start)
    field.inputType = if (start.isEmpty() || start.trim().all { it.isDigit() }) digits else letters
    field.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    field.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    field.setSelection(start.length)
    r.addView(field, ui.lp(w = 0, h = ui.dp(46), weight = 1f, start = 10))
    val abc = v5.text(if (field.inputType == digits) "ABC" else "123", 12f, K5.MUT, 700).apply {
        gravity = Gravity.CENTER; background = ui.bg(Color.WHITE, 8); setPadding(ui.dp(8), 0, ui.dp(8), 0); contentDescription = "Cambia tastiera"
    }
    ui.tap(abc, 8) {
        val toLetters = field.inputType == digits
        field.inputType = if (toLetters) letters else digits
        field.typeface = V5.face(this, 500)
        field.hint = if (toLetters) "Nome o codice" else "Ultime cifre del codice"
        abc.text = if (toLetters) "123" else "ABC"
        field.setSelection(field.text.length)
        field.requestFocus()
        showKeyboard(field)
    }
    r.addView(abc, LinearLayout.LayoutParams(ui.WRAP, ui.dp(28)).apply { marginStart = ui.dp(6) })
    val x = FrameLayout(this)
    x.addView(v5.icon(I5.X, 18, K5.FAINT), FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
    x.contentDescription = "Chiudi la ricerca"
    r.addView(x, ui.fixed(36, 36, 4))
    field.setOnEditorActionListener { v, _, _ -> hideKeyboard(v); v.clearFocus(); focusSink(); onSearch(); true }
    field.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(e: android.text.Editable?) { onChange(e?.toString().orEmpty()) }
    })
    ui.tap(x, 99) { field.setText(""); hideKeyboard(field); field.clearFocus(); focusSink(); strip.visibility = View.GONE; onClose() }
    strip.addView(r, ui.lp(h = ui.dp(46)))
    return strip to field
}

// ---------------------------------------------------------------- one store
internal fun MainActivity.showBmsStore(st: String) {
    val v = BmsState.view ?: return
    val leave = { BmsState.page = null; render() }
    val name = Bms.name(st)
    val orders = v.open.filter { (it.store(st)?.pieces ?: 0) > 0 }
    val products = orders.sumOf { it.store(st)!!.products }
    val pieces = orders.sumOf { it.store(st)!!.pieces }
    val todo = orders.sumOf { it.store(st)!!.todo }
    val body = ui.col()
    status5(body)
    if (orders.isEmpty()) body.addView(v5.empty("Niente per $name\nNessun ordine aperto per questo negozio"))
    else body.addView(v5.text("$products articoli · $pieces pz" + (if (orders.size > 1) " · ${orders.size} ordini" else "") + " · tocca un articolo quando è nella cassa",
        14f, K5.MUT, 500, line = 1.3f), ui.lp(top = 2).apply { marginStart = ui.dp(20); marginEnd = ui.dp(20) })
    for (t in orders) {
        val info = t.store(st)!!
        val state = when { info.ddt != null -> " · DDT fatto"; info.readyBy != null -> " · pronto"; else -> "" }
        body.addView(v5.sec(t.supplier + (bmsDay(t.arrivedOn)?.let { " · $it" } ?: "") + state))
        val g = v5.grp()
        for (l in t.lines.filter { it.to(st) > 0 }) {
            val on = t.placed(l.key, st)
            val n = l.to(st)
            val r = ui.row()
            r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
            r.addView(v5.photo(l.ean, l.name, 48))
            val c = ui.col()
            c.addView(v5.text(l.name.ifEmpty { l.ean }, 14.5f, if (on) K5.FAINT else K5.INK, 600, line = 1.25f).lines(3))
            c.addView(v5.text("$n pz" + (Bms.boxes(n, l.pack).takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""), 12.5f, K5.GREY, 500).oneLine(), ui.lp(top = 3))
            r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
            if (on) r.addView(v5.icon(I5.CHECK, 24, K5.GREEN, 2.6f), ui.fixed(24, 24, 12))
            r.contentDescription = l.name
            g.addView(ui.tap(r, 0) {
                if (info.ddt != null) { toast("Il DDT è già stato fatto"); return@tap }
                sendBms(t, JSONObject().put("kind", if (on) "unplaced" else "placed").put("line", l.key).put("stores", JSONArray(listOf(st))))
            })
        }
        body.addView(g, v5.grpLp())
    }

    val open = orders.filter { it.store(st)!!.ddt == null }
    val notReady = open.filter { it.store(st)!!.readyBy == null }
    val note = dockNote("Quando è tutto, l'ufficio vede subito che $name è pronto")
    val dock = when {
        orders.isEmpty() -> null
        open.isEmpty() -> v5.dock(notYet("DDT fatto dall'ufficio", "Il DDT è già stato fatto"))
        notReady.isEmpty() -> v5.dock(v5.btn("Pronto · l'ufficio fa il DDT", K5.GREEN) {
            v5.ask("Non ancora pronto?", "L'ufficio non prepara ancora il DDT per $name.", "Non ancora pronto", K5.RED) {
                for (t in open) sendBms(t, JSONObject().put("kind", "unready").put("stores", JSONArray(listOf(st))))
            }
        }, dockNote("Tocca se manca ancora qualcosa"))
        todo > 0 -> v5.dock(notYet(if (todo == 1) "Manca 1 articolo" else "Mancano $todo articoli", "Metti prima tutti gli articoli di $name"), note)
        else -> v5.dock(v5.btn("Pronto · fai il DDT", K5.GREEN) { askReady(st, notReady) }, note)
    }
    BmsState.page = { showBmsStore(st) }
    val root = v5.page(v5.hdr("Per $name") { leave() }, body, dock, keep = "bms-store-$st", bottom = 30)
    v5.open(root) { leave() }
    restoreScrolls(root)
    scanHook = { raw -> bmsScan(raw); true }
}

/** «Pronto»: who prepared it (remembered on the scanner), then the office makes the DDT. */
private fun MainActivity.askReady(st: String, orders: List<BSplit>) {
    v5.sheet("${Bms.name(st)} è pronto?", "Tutti gli articoli sono al loro posto. L'ufficio prepara la lista per il DDT.") { b, s ->
        val f = name5(b, "Chi ha preparato", api.counter, "Nome", 14)
        b.addView(v5.twoButtons("Annulla", { s.close() }, "Pronto", K5.GREEN, I5.CHECK) {
            val by = f.text.toString().trim()
            if (by.length < 2) { toast("Scrivi chi ha preparato"); return@twoButtons }
            api.counter = by
            hideKeyboard(f)
            s.close()
            for (t in orders) sendBms(t, JSONObject().put("kind", "ready").put("stores", JSONArray(listOf(st))))
        }, ui.lp(top = 16))
    }
}
