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
    var busy = false
    /** The product window on screen: a new scan closes it (its numbers are already saved) and opens the new product. */
    var open: Sheet? = null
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
    }
    return box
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
        sub.text = if (d.lines.isEmpty()) "Da $store · scansiona un articolo" else "Da $store · ${d.lines.size} articoli · ${d.pieces} pz"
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
            body.addView(ui.ghost("Butta via la bozza", C.RED_INK) {
                ui.ask("Buttare via la bozza?", "Si cancellano ${d.lines.size} articoli per tutti gli scanner di $store.", "Butta via", C.RED, Icons.CLOSE) {
                    io.execute {
                        val r = runCatching { api.clearNewDraft() }
                        main.post { if (r.isSuccess) showTransfers() else toast("Serve la connessione") }
                    }
                }
            }, ui.lp(top = 14))
        }
        bar.addView(ui.primary("Registra · ${d.perStore().size} negozi", C.VIOLET, d.lines.isNotEmpty(),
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
    c.addView(ui.codeText(listOf(l.code, l.ean).filter { it.isNotEmpty() }.joinToString(" · ")), ui.lp(top = 2))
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
    ui.tap(r, 12) { allocSheet(l.ean, d) }
    return r
}

private fun fmt(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(d)

/** A scan on the page: the product, its stores, how many to give to each. */
internal fun MainActivity.newTransferScan(raw: String) {
    val ean = Catalog.keys(raw).firstOrNull() ?: raw.trim()
    val d = NtState.draft ?: return toast("Un attimo: carico la bozza")
    NtState.open?.close()
    allocSheet(ean, d)
}

private fun MainActivity.allocSheet(ean: String, d: NDraft) {
    if (NtState.busy) return
    NtState.busy = true
    io.execute {
        val r = runCatching { api.fetchProduct(ean) }
        main.post {
            NtState.busy = false
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e != null) return@post ui.notice("Serve la connessione", "Per vedere le giacenze dei negozi serve il Wi-Fi.").let { }
            val card = r.getOrNull()
            val old = d.find(ean)
            if (card == null && old == null) {
                beep(Kind.UNKNOWN)
                ui.notice("Articolo sconosciuto", "$ean non è nel catalogo pubblicato dall'ufficio: non si può trasferire da qui.")
                return@post
            }
            beep(Kind.ORDER)
            openAlloc(ean, card, old, d)
        }
    }
}

private fun MainActivity.openAlloc(ean: String, card: ProductCard?, old: NLine?, d: NDraft) {
    val name = card?.name?.ifEmpty { null } ?: old?.name ?: ean
    val code = card?.code ?: old?.code ?: ""
    val dept = card?.dept ?: old?.dept ?: ""
    val mine = card?.stock?.firstOrNull { it.mine }?.qty ?: card?.stock?.firstOrNull { it.code == d.store }?.qty ?: old?.stock
    val vals = LinkedHashMap<Int, Int>()
    for (s in NewTransfer.SHOPS) if (s != d.store) vals[s] = old?.alloc?.get(s) ?: 0
    val s = Sheet(ui, name, listOfNotNull(ean, card?.dataDate?.takeIf { it.length == 10 }?.let { "giacenze del ${it.substring(8, 10)}/${it.substring(5, 7)}" }).joinToString(" · "),
        ui.leadPhoto(ean, name))
    // what stays here
    val stay = ui.card(16, C.CANVAS, C.CANVAS)
    stay.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
    val sr = ui.row()
    val sc = ui.col()
    sc.addView(ui.text("Resta a $store", 13f, C.MUTED, ui.bold).oneLine())
    val sline = ui.text("", 12f, C.MUTED).oneLine()
    sc.addView(sline)
    sr.addView(sc, ui.lp(w = 0, weight = 1f))
    val left = ui.num("", 28f, C.INK)
    sr.addView(left)
    stay.addView(sr)
    s.body.addView(stay)
    val warn = ui.text("", 13f, C.RED_INK, ui.bold)
    s.body.addView(warn, ui.lp(top = 6))
    fun refresh() {
        val sum = vals.values.sum()
        sline.text = "giacenza ${mine?.let { fmt(it) } ?: "?"} − da dare $sum"
        val l = mine?.let { it - sum }
        left.text = l?.let { "${fmt(it)} pz" } ?: "${sum} pz"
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
    // the stores
    val h = ui.row()
    h.addView(ui.caption("Dai ai negozi"), ui.lp(w = 0, weight = 1f))
    h.addView(ui.text("hanno · venduti 30 gg", 11f, C.MUTED))
    s.body.addView(h, ui.lp(top = 12))
    for ((st, _) in vals) {
        val (ink, soft, strong) = NewTransfer.colors(st)
        val row = ui.row()
        row.setPadding(ui.dp(12), ui.dp(6), ui.dp(6), ui.dp(6))
        fun tint() { row.background = ui.bg(if ((vals[st] ?: 0) > 0) soft else C.CARD, 14, if ((vals[st] ?: 0) > 0) strong else C.LINE) }
        tint()
        val lc = ui.col()
        lc.addView(ui.text(Transfers.store(st), 15f, ink, ui.bold).oneLine())
        val has = card?.stock?.firstOrNull { it.code == st }?.qty
        val sold = card?.sales?.firstOrNull { it.code == st }?.d30
        lc.addView(ui.text("ha ${has?.let { fmt(it) } ?: "?"} · venduti ${sold?.let { fmt(it) } ?: "0"}", 12f, C.MUTED).oneLine())
        row.addView(lc, ui.lp(w = 0, weight = 1f))
        val stp = Stepper(ui, { vals[st] ?: 0 }, { n -> vals[st] = n.coerceIn(0, NewTransfer.MAX) }, 0, 44, 20f, "Pezzi per ${Transfers.store(st)}",
            { tint(); refresh(); later() }, {})
        row.addView(stp.view, LinearLayout.LayoutParams(ui.dp(150), ui.dp(48)))
        s.body.addView(row, ui.lp(top = 8))
    }
    refresh()
    if (old != null) s.body.addView(ui.ghost("Togli dal trasferimento", C.RED_INK) {
        main.removeCallbacks(saver)
        for (k in vals.keys) vals[k] = 0
        saved = HashMap(vals)
        s.close()
        saveLine(ean, code, name, dept, emptyMap())
    }, ui.lp(top = 10))
    s.body.addView(state, ui.lp(top = 8))
    s.buttons("Fatto", C.VIOLET, Icons.CHECK, cancel = null) { s.close() }
    // closing (or a new scan) writes what is not saved yet
    s.dialog.setOnDismissListener { if (NtState.open === s) NtState.open = null; main.removeCallbacks(saver); saver.run() }
    // the scanner's keys go to the page, not to this window (a scan here used to «tap» the photo and zoom it)
    s.dialog.setOnKeyListener { _, k, ev ->
        if (k == android.view.KeyEvent.KEYCODE_BACK || k == android.view.KeyEvent.KEYCODE_VOLUME_UP || k == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) false
        else { dispatchKeyEvent(ev); true }
    }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    NtState.open = s
    s.show()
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
    val s = Sheet(ui, "Registra i trasferimenti", "Da $store · ${d.lines.size} articoli · ${d.pieces} pz")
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
    s.body.addView(ui.text("Dopo: sul sito del negozio o dal programma si scarica la lista di ogni negozio per ITO (DDT).", 12f, C.MUTED), ui.lp(top = 10))
    s.buttons("Registra ${per.size}", C.VIOLET, Icons.CHECK) {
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
                        toast("Registrati ${r.getOrThrow()} trasferimenti")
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
