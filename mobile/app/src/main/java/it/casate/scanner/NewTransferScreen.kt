package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.UUID

/**
 * «Nuovo trasferimento» (NewTransfer.kt): the page with the draft — what each store gets, the scanned products —
 * scanning opens the product (stock and sales of every store) with a stepper per store; «Registra» writes the
 * transfers, which then wait in «Pronti · manca il DDT» like the ones from the office.
 */
private object NtState {
    var draft: NDraft? = null
    /** The barcode of the last scan: only its product is opened (older answers are dropped). */
    var want: String? = null
    /** The product page on screen: saves what is not saved yet (before a new scan or going back). */
    var leave: (() -> Unit)? = null
}

private fun MainActivity.who(): String = api.counter.trim()

/** The card on «Trasferimenti»: start one, or continue the store's draft. */
internal fun MainActivity.newTransferCard(d: NDraft?): View {
    val box = ui.col()
    box.addView(ui.primary("Nuovo trasferimento", C.VIOLET, icon = Icons.PLUS) { showNewTransfer() })
    if (d != null && d.lines.isNotEmpty()) {
        val c = ui.card(22, C.CARD, C.AMBER_LINE)
        c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
        val r = ui.row()
        r.addView(ui.iconBadge(Icons.BOX, C.AMBER_SOFT, C.AMBER_INK, 46, 22, 2.2f), ui.fixed(46, 46))
        val tc = ui.col()
        tc.addView(ui.text("Bozza · ${d.perStore().size} negozi", 16f, C.INK, ui.bold).oneLine())
        tc.addView(ui.text(listOfNotNull("${d.lines.size} articoli", "${d.pieces} pz", d.updatedBy).joinToString(" · "), 13f, C.MUTED).oneLine(), ui.lp(top = 2))
        r.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
        c.addView(r)
        ui.tap(c, 22) { showNewTransfer() }
        box.addView(c, ui.lp(top = 10))
    } else if (d?.last != null) {
        // the last «Registra» can still be changed (nothing received, no DDT yet): go on with the same transfers
        val g = d.last
        val c = ui.card(22, C.CARD, C.LINE)
        c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
        val r = ui.row()
        r.addView(ui.iconBadge(Icons.BOX, C.VIOLET_SOFT, C.VIOLET_INK, 46, 22, 2.2f), ui.fixed(46, 46))
        val tc = ui.col()
        tc.addView(ui.text("Ultimo registrato · ${dayTime(g.at)}", 16f, C.INK, ui.bold).oneLine())
        tc.addView(ui.text(listOfNotNull(g.stores.joinToString(" · ") { Transfers.store(it) }, "${g.pieces} pz").joinToString(" · "), 13f, C.MUTED).oneLine(), ui.lp(top = 2))
        r.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
        r.addView(ui.outline("Continua", C.VIOLET_INK) { askContinue(g) }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
        c.addView(r)
        box.addView(c, ui.lp(top = 10))
    }
    return box
}

/** «Continua»: the last registration goes back into the draft; «Registra» then updates the same transfers. */
private fun MainActivity.askContinue(g: NReg) {
    val s = Sheet(ui, "Continua l'ultimo trasferimento", "Registrato ${dayTime(g.at)} · ${g.pieces} pz")
    s.body.addView(ui.text("Gli articoli tornano nella bozza: puoi cambiare i pezzi e scansionarne altri. " +
        "Poi «Registra» aggiorna gli stessi trasferimenti. Se la lista è già in ITO, riscaricala dopo.", 14f, C.INK))
    s.body.addView(ui.caption("Chi continua"), ui.lp(top = 14))
    val who = field(api.counter, "Nome")
    s.body.addView(who, ui.lp(top = 6))
    s.buttons("Continua", C.VIOLET, Icons.CHECK) {
        val by = who.text.toString().trim()
        if (by.length < 2) return@buttons toast("Scrivi chi continua")
        api.counter = by
        s.close()
        io.execute {
            val r = runCatching { api.reopenNewDraft(by) }
            main.post {
                val e = r.exceptionOrNull()
                when {
                    e == null -> { NtState.draft = null; showNewTransfer() }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> ui.notice("Non si può continuare", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
                }
            }
        }
    }
    s.show()
}

internal fun MainActivity.showNewTransfer() {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val head = ui.col()
    head.setBackgroundColor(Color.WHITE)
    head.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    val hr = ui.row()
    hr.addView(roundBack { showTransfers() }, ui.fixed(40, 40))
    val hc = ui.col()
    hc.addView(ui.text("Nuovo trasferimento", 18f, C.INK, ui.bold).oneLine())
    val sub = ui.text("Da $store · scansiona un articolo", 12f, C.MUTED).oneLine()
    hc.addView(sub, ui.lp(top = 1))
    hr.addView(hc, ui.lp(w = 0, weight = 1f, start = 12))
    head.addView(hr)
    root.addView(head)
    root.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1))
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val bottom = dock()
    val bar = ui.row()
    bottom.addView(bar)
    root.addView(bottom)

    fun paint(d: NDraft?, err: String?) {
        body.removeAllViews()
        bar.removeAllViews()
        if (d == null) {
            body.addView(ui.text(err ?: "Caricamento…", 14f, if (err != null) C.RED_INK else C.MUTED), ui.lp(top = 20))
            if (err != null) body.addView(ui.outline("Riprova", C.BLUE_INK) { showNewTransfer() }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
            return
        }
        sub.text = when {
            d.editing != null -> "Modifica del ${dayTime(d.editing.at)} · ${d.lines.size} articoli · ${d.pieces} pz"
            d.lines.isEmpty() -> "Da $store · scansiona un articolo"
            else -> "Da $store · ${d.lines.size} articoli · ${d.pieces} pz"
        }
        // what each store gets
        body.addView(ui.caption("Per negozio"), ui.lp(top = 14))
        val grid = ui.col()
        val others = NewTransfer.SHOPS.filter { it != d.store }
        val per = d.perStore().associateBy { it.first }
        for (pair in others.chunked(2)) {
            val r = ui.row(Gravity.TOP)
            for ((k, s) in pair.withIndex()) {
                val (ink, soft, strong) = NewTransfer.colors(s)
                val got = per[s]
                val c = ui.card(16, if (got != null) soft else C.CARD, if (got != null) strong else C.LINE)
                c.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                c.addView(ui.text(Transfers.store(s), 14f, ink, ui.bold).oneLine())
                c.addView(ui.text(if (got != null) "${got.second} articoli · ${got.third} pz" else "niente", 13f, if (got != null) C.INK else C.FAINT).oneLine(), ui.lp(top = 2))
                r.addView(c, ui.lp(w = 0, weight = 1f, start = if (k > 0) 8 else 0))
            }
            if (pair.size == 1) r.addView(View(this), ui.lp(w = 0, weight = 1f, start = 8))
            grid.addView(r, ui.lp(top = if (grid.childCount > 0) 8 else 0))
        }
        body.addView(grid, ui.lp(top = 8))
        // the products
        if (d.lines.isEmpty()) {
            val e = ui.col(24)
            e.gravity = Gravity.CENTER_HORIZONTAL
            e.addView(ui.iconBadge(Icons.SCAN, C.VIOLET_SOFT, C.VIOLET, 72, 36, 2.4f), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            e.addView(ui.text("Scansiona un articolo", 18f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
            e.addView(ui.text("Poi scegli quanti pezzi dare a ogni negozio", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
            body.addView(e, ui.lp(top = 24))
        } else {
            val h = ui.row()
            h.addView(ui.caption("Articoli · ${d.lines.size}"), ui.lp(w = 0, weight = 1f))
            h.addView(ui.text("resta qui", 12f, C.MUTED))
            body.addView(h, ui.lp(top = 20))
            val card = ui.card(20)
            card.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(2))
            // the last scanned on top
            for ((k, l) in d.lines.asReversed().withIndex()) {
                if (k > 0) card.addView(ui.divider(64))
                card.addView(lineRow(d, l))
            }
            body.addView(card, ui.lp(top = 8))
            body.addView(ui.ghost(if (d.editing != null) "Annulla le modifiche" else "Butta via la bozza", C.RED_INK) {
                val (q, m, b) = if (d.editing != null)
                    Triple("Annullare le modifiche?", "I trasferimenti tornano come registrati ${dayTime(d.editing.at)}.", "Annulla modifiche")
                else Triple("Buttare via la bozza?", "Si cancellano ${d.lines.size} articoli per tutti gli scanner di $store.", "Butta via")
                ui.ask(q, m, b, C.RED, Icons.CLOSE) {
                    io.execute {
                        val r = runCatching { api.clearNewDraft() }
                        main.post { if (r.isSuccess) showTransfers() else toast("Serve la connessione") }
                    }
                }
            }, ui.lp(top = 14))
        }
        bar.addView(ui.primary("${if (d.editing != null) "Aggiorna" else "Registra"} · ${d.perStore().size} negozi", C.VIOLET, d.lines.isNotEmpty(),
            whyDisabled = { toast("Scansiona almeno un articolo") }) { askRegister(d) }, ui.lp(w = 0, weight = 1f))
    }

    fun load() {
        io.execute {
            val r = runCatching { api.fetchNewDraft() }
            main.post {
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                NtState.draft = r.getOrNull()
                paint(r.getOrNull(), e?.let { if (it is ApiError) (it.message ?: it.code) else "Serve la connessione: riprova con il Wi-Fi." })
            }
        }
    }
    paint(NtState.draft, null)
    load()
    NtPage.reload = { load() }
    scanHook = { raw -> newTransferScan(raw); true }
    countBack = { showTransfers() }
    showFull(root, dark = false)
    countBack = { showTransfers() }
    scanHook = { raw -> newTransferScan(raw); true }
}

internal object NtPage {
    var reload: (() -> Unit)? = null
}

private fun MainActivity.lineRow(d: NDraft, l: NLine): View {
    val r = ui.row(Gravity.TOP)
    r.setPadding(0, ui.dp(10), 0, ui.dp(10))
    r.addView(ui.photo(l.ean, l.name, 52, C.MUTED), ui.fixed(52, 52))
    val c = ui.col()
    c.addView(ui.text(l.name.ifEmpty { l.ean }, 15f, C.INK, ui.bold).oneLine())
    c.addView(ui.codeText(l.ean), ui.lp(top = 2))
    val chips = ui.row()
    for (s in NewTransfer.SHOPS) {
        val n = l.alloc[s] ?: 0
        if (n <= 0) continue
        val (ink, soft, _) = NewTransfer.colors(s)
        chips.addView(ui.chip("${NewTransfer.short(s)} $n", ink, soft, 12f),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(4) })
    }
    c.addView(chips, ui.lp(top = 6))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    val left = l.left
    val lc = ui.col()
    lc.gravity = Gravity.END
    lc.addView(ui.num(left?.let { "${fmt(it)} pz" } ?: "—", 16f, when {
        left == null -> C.FAINT
        left < 0 -> C.RED_INK
        else -> C.INK
    }))
    lc.addView(ui.text("su ${l.stock?.let { fmt(it) } ?: "?"}", 11f, C.MUTED))
    r.addView(lc, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    ui.tap(r, 12) { newTransferScan(l.ean) }
    return r
}

private fun fmt(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(d)

/**
 * A scan in «Nuovo trasferimento»: the product page (like «Scheda prodotto» of Oggi) with a stepper per store.
 * It is a page, not a window: every scan (also the second, third…) goes to the page and opens the next product,
 * whatever way the scanner sends the code. Scans that arrive while a product is still loading are not lost: the
 * last one wins.
 */
internal fun MainActivity.newTransferScan(raw: String) {
    val ean = Catalog.keys(raw).firstOrNull() ?: raw.trim()
    if (ean.isEmpty()) return
    NtState.leave?.invoke()          // what the page on screen has not saved yet goes first (same queue)
    NtState.want = ean
    io.execute {
        val card = runCatching { api.fetchProduct(ean) }
        val draft = runCatching { api.fetchNewDraft() }
        main.post {
            if (NtState.want != ean) return@post       // a newer scan is on its way
            val e = card.exceptionOrNull() ?: draft.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e != null) { beep(Kind.UNKNOWN); return@post ui.notice("Serve la connessione", "Per vedere le giacenze dei negozi serve il Wi-Fi.").let { } }
            val d = draft.getOrThrow()
            NtState.draft = d
            val c = card.getOrNull()
            val old = d.find(ean)
            if (c == null && old == null) {
                beep(Kind.UNKNOWN)
                ui.notice("Articolo sconosciuto", "$ean non è nel catalogo pubblicato dall'ufficio: non si può trasferire da qui.")
                return@post
            }
            beep(Kind.ORDER)
            showAlloc(ean, c, old, d)
        }
    }
}

/** Pieces per box: the DETERSIVI catalog first (the same number as the list), then the published product table. */
internal fun MainActivity.boxSize(ean: String, card: ProductCard?): Double? =
    (packOf(ean) ?: card?.pack)?.takeIf { it > 0 && it <= 1000 }

private fun MainActivity.showAlloc(ean: String, card: ProductCard?, old: NLine?, d: NDraft) {
    val name = card?.name?.ifEmpty { null } ?: old?.name ?: ean
    val code = card?.code ?: old?.code ?: ""
    val dept = card?.dept ?: old?.dept ?: ""
    val mine = card?.stock?.firstOrNull { it.mine }?.qty ?: card?.stock?.firstOrNull { it.code == d.store }?.qty ?: old?.stock
    // this store's own sales (30 days): to decide how much to keep
    val mySold = (card?.sales?.firstOrNull { it.mine } ?: card?.sales?.firstOrNull { it.code == d.store })?.d30
    val pack = boxSize(ean, card)
    val vals = LinkedHashMap<Int, Int>()
    for (s in NewTransfer.SHOPS) if (s != d.store) vals[s] = old?.alloc?.get(s) ?: 0

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val back = { NtState.leave?.invoke(); NtState.leave = null; showNewTransfer() }
    root.addView(header("Nuovo trasferimento", "Da $store · leggi il prossimo articolo", C.MUTED) { back() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))

    // hero, as on «Scheda prodotto»: photo, department · supplier, name, barcode; the pieces per box under them
    val hero = ui.card(22)
    hero.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    val hr = ui.row(Gravity.TOP)
    hr.addView(ui.photo(ean, name, 80, C.MUTED), ui.fixed(80, 80))
    val ht = ui.col()
    listOfNotNull(card?.dept?.ifEmpty { null }, card?.supplier?.ifEmpty { null }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
        ht.addView(ui.text(it.uppercase(), 11f, C.BLUE_INK, ui.bold).apply { letterSpacing = 0.06f }.oneLine())
    }
    ht.addView(ui.text(name, 18f, C.INK, ui.bold).lines(3), ui.lp(top = 2))
    ht.addView(ui.codeText(ean), ui.lp(top = 4))
    hr.addView(ht, ui.lp(w = 0, weight = 1f, start = 14))
    hero.addView(hr)
    // as on «Scheda prodotto»: the price on the left, the pieces per box on the right («—» = not written in the ERP)
    val pr = ui.row(Gravity.BOTTOM)
    val price = card?.promo?.takeIf { it > 0 } ?: card?.price
    pr.addView(ui.num(eur(price), 22f, if (card?.promo?.takeIf { it > 0 } != null) C.RED_INK else C.INK))
    pr.addView(View(this), ui.lp(w = 0, weight = 1f))
    pr.addView(if (pack != null) packTag(pack) else ui.col().apply {
        gravity = Gravity.END
        addView(ui.text("COLLO", 10f, C.MUTED, ui.bold).apply { letterSpacing = 0.06f; gravity = Gravity.END })
        addView(ui.num("—", 16f, C.FAINT).apply { gravity = Gravity.END })
    })
    hero.addView(pr, ui.lp(top = 8))
    body.addView(hero, ui.lp(top = 6))

    // what stays here
    val stay = ui.card(18)
    stay.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
    val sr = ui.row()
    val sc = ui.col()
    sc.addView(ui.text("Resta a $store", 14f, C.INK, ui.bold).oneLine())
    val sline = ui.text("", 12f, C.MUTED).oneLine()
    sc.addView(sline, ui.lp(top = 1))
    sr.addView(sc, ui.lp(w = 0, weight = 1f))
    val left = ui.num("", 26f, C.INK)
    sr.addView(left)
    stay.addView(sr)
    val warn = ui.text("", 13f, C.RED_INK, ui.bold)
    stay.addView(warn, ui.lp(top = 6))
    body.addView(stay, ui.lp(top = 10))
    fun boxes(q: Int) = pack?.takeIf { it > 1 && q > 0 }?.let { p -> val b = q / p; " · " + (if (b == Math.floor(b)) "${b.toLong()} ${colli(b.toInt())}" else "%.1f colli".format(b)) } ?: ""
    fun refresh() {
        val sum = vals.values.sum()
        sline.text = "ha ${mine?.let { n(it) } ?: "?"} · venduti ${mySold?.let { n(it) } ?: "0"} · da dare $sum${boxes(sum)}"
        val l = mine?.let { it - sum }
        left.text = l?.let { "${n(it)} pz" } ?: "$sum pz"
        left.setTextColor(if (l != null && l < 0) C.RED_INK else C.INK)
        val w = NewTransfer.check(mine, vals)
        warn.text = w ?: ""
        warn.visibility = if (w == null) View.GONE else View.VISIBLE
    }

    // every change is saved by itself (a moment after the last tap): no «Salva»
    val state = ui.text("", 12f, C.MUTED).apply { gravity = Gravity.CENTER }
    var saved = HashMap(vals)
    val saver = Runnable {
        if (vals == saved) return@Runnable
        saved = HashMap(vals)
        state.text = "Salvataggio…"
        saveLine(ean, code, name, dept, HashMap(vals)) { ok -> state.text = if (ok) "✓ Salvato" else "Non salvato: riprova" }
    }
    fun later() { state.text = ""; main.removeCallbacks(saver); main.postDelayed(saver, 700) }
    NtState.leave = { main.removeCallbacks(saver); saver.run() }

    val h = ui.row()
    h.addView(ui.caption("Dai ai negozi"), ui.lp(w = 0, weight = 1f))
    h.addView(ui.text("hanno · venduti 30 gg", 11f, C.MUTED))
    body.addView(h, ui.lp(top = 14))
    for ((st, _) in vals) {
        val (ink, soft, strong) = NewTransfer.colors(st)
        val row = ui.row()
        row.setPadding(ui.dp(12), ui.dp(3), ui.dp(6), ui.dp(3))
        fun tint() { row.background = ui.bg(if ((vals[st] ?: 0) > 0) soft else C.CARD, 14, if ((vals[st] ?: 0) > 0) strong else C.LINE) }
        tint()
        val lc = ui.col()
        lc.addView(ui.text(Transfers.store(st), 15f, ink, ui.bold).oneLine())
        val has = card?.stock?.firstOrNull { it.code == st }?.qty
        val sold = card?.sales?.firstOrNull { it.code == st }?.d30
        lc.addView(ui.text("ha ${has?.let { n(it) } ?: "?"} · venduti ${sold?.let { n(it) } ?: "0"}", 12f, C.MUTED).oneLine())
        val bx = ui.text("", 11f, ink, ui.bold).oneLine()
        lc.addView(bx)
        fun bxText() { val t = boxes(vals[st] ?: 0).removePrefix(" · "); bx.text = t; bx.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }
        bxText()
        row.addView(lc, ui.lp(w = 0, weight = 1f))
        val stp = Stepper(ui, { vals[st] ?: 0 }, { v -> vals[st] = v.coerceIn(0, NewTransfer.MAX) }, 0, 44, 20f, "Pezzi per ${Transfers.store(st)}",
            { tint(); bxText(); refresh(); later() }, {})
        row.addView(stp.view, LinearLayout.LayoutParams(ui.dp(150), ui.dp(46)))
        body.addView(row, ui.lp(top = 6))
    }
    refresh()
    if (old != null) body.addView(ui.ghost("Togli dal trasferimento", C.RED_INK) {
        main.removeCallbacks(saver)
        for (k in vals.keys) vals[k] = 0
        saved = HashMap(vals)
        NtState.leave = null
        saveLine(ean, code, name, dept, emptyMap())
        showNewTransfer()
    }, ui.lp(top = 12))
    body.addView(state, ui.lp(top = 10))

    // a low bar: the four stores must fit above it on the scanner's short screen (every number is saved by itself)
    val bottom = dock()
    bottom.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(10))
    bottom.addView(ui.primary("Fatto", C.VIOLET, icon = Icons.CHECK) { back() })
    root.addView(bottom)

    countBack = { back() }
    showFull(root, dark = false)
    countBack = { back() }
    scanHook = { raw -> newTransferScan(raw); true }
}

private fun MainActivity.saveLine(ean: String, code: String, name: String, dept: String, alloc: Map<Int, Int>, done: ((Boolean) -> Unit)? = null) {
    val by = who().ifEmpty { api.deviceName }.ifEmpty { "Scanner" }.padEnd(2, '.')
    val body = NewTransfer.lineBody(ean, code, name, dept, alloc, by)
    io.execute {
        val r = runCatching { api.putNewLine(body) }
        main.post {
            val e = r.exceptionOrNull()
            done?.invoke(e == null)
            when {
                e == null -> NtPage.reload?.invoke()
                e is ApiError && e.status == 401 -> unpaired()
                else -> ui.notice("Non salvato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
            }
        }
    }
}

/** «Registra»: one transfer per store; who prepared it; then they wait in «Pronti · manca il DDT». */
private fun MainActivity.askRegister(d: NDraft) {
    val per = d.perStore()
    val s = Sheet(ui, if (d.editing != null) "Aggiorna i trasferimenti" else "Registra i trasferimenti", "Da $store · ${d.lines.size} articoli · ${d.pieces} pz")
    val c = ui.card(18)
    c.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(2))
    for ((k, p) in per.withIndex()) {
        if (k > 0) c.addView(ui.divider(56))
        val (ink, soft, _) = NewTransfer.colors(p.first)
        c.addView(ui.listRow(ui.initials(Transfers.store(p.first), ink, soft, 44).apply { layoutParams = LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)) },
            "Per ${Transfers.store(p.first)}", "${p.second} articoli · ${p.third} pz"))
    }
    s.body.addView(c)
    val low = d.lines.filter { (it.left ?: 0.0) < 0 }
    if (low.isNotEmpty()) s.body.addView(ui.text("${low.size} articoli: più pezzi della giacenza (dati di ieri). Controlla che ci siano davvero.", 13f, C.RED_INK, ui.bold), ui.lp(top = 10))
    s.body.addView(ui.caption("Chi ha preparato"), ui.lp(top = 14))
    val who = field(api.counter, "Nome")
    s.body.addView(who, ui.lp(top = 6))
    s.body.addView(ui.text(if (d.editing != null) "Stessi trasferimenti, pezzi nuovi: se la lista era già scaricata per ITO, riscaricala."
        else "Dopo: sul sito del negozio o dal programma si scarica la lista di ogni negozio per ITO (DDT).", 12f, if (d.editing != null) C.RED_INK else C.MUTED), ui.lp(top = 10))
    s.buttons("${if (d.editing != null) "Aggiorna" else "Registra"} ${per.size}", C.VIOLET, Icons.CHECK) {
        val by = who.text.toString().trim()
        if (by.length < 2) return@buttons toast("Scrivi chi ha preparato")
        api.counter = by
        val key = api.newDraftKey ?: UUID.randomUUID().toString().also { api.newDraftKey = it }
        s.close()
        io.execute {
            val r = runCatching { api.submitNewDraft(key, by) }
            main.post {
                val e = r.exceptionOrNull()
                when {
                    e == null -> {
                        api.newDraftKey = null
                        NtState.draft = null
                        beep(Kind.ORDER)
                        toast("${if (d.editing != null) "Aggiornati" else "Registrati"} ${r.getOrThrow()} trasferimenti")
                        showTransfers()
                    }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> {
                        if (e is ApiError) api.newDraftKey = null      // refused (not a network error): a new try gets a new key
                        ui.notice("Non registrato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: la bozza resta salvata, riprova con il Wi-Fi.")
                    }
                }
            }
        }
    }
    s.show()
}

/** Only for the screenshot job (TestHook): the «Registra» window of the loaded draft. */
internal fun MainActivity.testRegister() { NtState.draft?.let { askRegister(it) } }
